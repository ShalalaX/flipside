package app.rerun.tv.playback

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import app.rerun.tv.data.Http
import app.rerun.tv.data.JellyfinClient
import app.rerun.tv.data.Media
import app.rerun.tv.data.ServerConfig
import app.rerun.tv.data.ServerKind
import app.rerun.tv.data.SubtitleMode
import app.rerun.tv.schedule.Airing
import app.rerun.tv.schedule.ChannelSchedule
import app.rerun.tv.schedule.Slot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.UUID
import javax.net.ssl.SSLException
import kotlin.math.pow

enum class Phase { LOADING, PLAYING, INTERMISSION, LISTINGS, OFF_AIR, TROUBLE, /** The fireplace on its own: nothing to stream. */ AMBIENT }

enum class StreamKind(val label: String) {
    DIRECT("Direct play"),
    TRANSCODE("Transcoding"),
    WEB("Streaming"),
}

data class TunerState(
    val channelIndex: Int = -1,
    val previousIndex: Int = -1,
    val slot: Slot? = null,
    val airing: Airing? = null,
    val phase: Phase = Phase.LOADING,
    val stream: StreamKind? = null,
    /** Bumped on every channel change; the UI shows the tuning card and the banner when it changes. */
    val tuneCount: Int = 0,
    /** True once the picture (or, for audio-only items, the sound) has started. */
    val videoReady: Boolean = false,
    /** What the player is doing while it starts: "Connecting…", "Buffering…", "Reconnecting…". */
    val detail: String? = null,
    /** Why a program won't play (shown on the "can't play this" card). */
    val trouble: String? = null,
    /** When the next automatic retry happens, for the countdown on that card. */
    val retryAt: Long = 0,
    /** The server itself isn't answering: we're checking every few seconds and will pick up by ourselves. */
    val waitingForServer: Boolean = false,
    /** Bumped whenever ExoPlayer updates its active tracks, so the audio/subtitle panel stays in sync. */
    val tracksVersion: Int = 0,
)

data class TrackOption(val label: String, val group: Tracks.Group?, val index: Int, val selected: Boolean)

data class TunerOptions(
    val tunneled: Boolean = false,
    val audioLanguage: String? = null,
    val subtitleMode: SubtitleMode = SubtitleMode.OFF,
    val subtitleLanguage: String? = null,
    val reportActivity: Boolean = false,
)

/** Builds playback URLs and headers for an item, per server. */
class StreamResolver(servers: List<ServerConfig>, private val deviceId: String) {
    private val clients = servers.filter { it.kind == ServerKind.JELLYFIN }
        .associate { it.id to JellyfinClient(it.baseUrl, deviceId, it.token) }

    fun client(m: Media): JellyfinClient? = clients[m.serverId]

    fun directUrl(m: Media): String? = m.streamUrl ?: client(m)?.let { if (m.isSong) it.directAudioUrl(m.id) else it.directStreamUrl(m.id) }
    fun canTranscode(m: Media): Boolean = client(m) != null
    fun transcodeUrl(m: Media, sessionId: String): String? = client(m)?.let { if (m.isSong) it.transcodeAudioUrl(m.id, sessionId) else it.transcodeUrl(m.id, sessionId) }

    fun headers(m: Media): Map<String, String> =
        client(m)?.let { mapOf("Authorization" to it.authorization) } ?: emptyMap()

    fun directKind(m: Media): StreamKind = if (m.streamUrl != null) StreamKind.WEB else StreamKind.DIRECT
}

/** For goodbyes that must still be sent while the guide is closing (stop reports, ending a transcode). */
private val farewells = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Rides out short interruptions inside the buffer. The stock rules give up after three quick
 * failures; this keeps trying a little longer, treats "server restarting" answers as temporary,
 * and fails at once on answers that won't change, so the real reason reaches the screen.
 */
@OptIn(UnstableApi::class)
private class PatientRetries : DefaultLoadErrorHandlingPolicy(5) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (super.getRetryDelayMsFor(loadErrorInfo) == C.TIME_UNSET) return C.TIME_UNSET
        val code = httpCode(loadErrorInfo.exception)
        if (code != null && code !in TEMPORARY) return C.TIME_UNSET
        return when (loadErrorInfo.errorCount) {
            1 -> 250
            2 -> 750
            3 -> 1_500
            else -> 3_000
        }
    }
}

/** HTTP answers that mean "not right now" rather than "no". */
private val TEMPORARY = setOf(408, 425, 429, 500, 502, 503, 504)

@OptIn(UnstableApi::class)
private fun httpCode(t: Throwable?): Int? =
    generateSequence(t) { it.cause }.take(8).filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

/** What actually went wrong, in plain words and without any address in it. */
private fun plainCause(t: Throwable?): String {
    httpCode(t)?.let { return "the server answered $it" }
    val chain = generateSequence(t) { it.cause }.take(8).toList()
    return when {
        chain.any { it is SocketTimeoutException } -> "no data arrived in time"
        chain.any { it is UnknownHostException } -> "the server's name couldn't be looked up"
        chain.any { it is ConnectException || it is NoRouteToHostException } -> "the server couldn't be reached"
        chain.any { it is SSLException } -> "the secure connection broke"
        chain.any { it is EOFException || it is ProtocolException } -> "the server closed the connection early"
        chain.any { it is SocketException } -> "the connection was cut"
        chain.any { it is OutOfMemoryError } -> "the TV ran out of memory"
        else -> chain.lastOrNull()?.javaClass?.simpleName ?: "unknown"
    }
}

/**
 * Plays whatever the schedule says is on the tuned channel right now, joining programs
 * mid-way and switching at slot boundaries. It also keeps itself going: it falls back to
 * server transcoding when the TV can't decode a file, rides out dropped connections, waits for a
 * server that's away and picks up the moment it's back, resumes after something else grabs the
 * audio, and catches up if it falls behind.
 */
@OptIn(UnstableApi::class)
class Tuner(
    context: Context,
    private val scope: CoroutineScope,
    private val resolver: StreamResolver,
    private val options: TunerOptions,
    /** Called when a channel is tuned before its schedule has been dealt. */
    private val needSchedule: (Int) -> Unit = {},
) {
    private val appContext = context.applicationContext

    /** Follows the music for the pictures that move with it. */
    val ears = Ears()

    /** The crackle of the fireplace, mixed under whatever else is playing. */
    val fire = FireSound()
    private var crackle = false

    private val trackSelector = DefaultTrackSelector(appContext).apply {
        parameters = buildUponParameters()
            .setTunnelingEnabled(options.tunneled)
            .apply { options.audioLanguage?.let { setPreferredAudioLanguage(it) } }
            .setPreferredTextLanguage(options.subtitleLanguage ?: Locale.getDefault().language)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, options.subtitleMode == SubtitleMode.OFF)
            .build()
    }

    /**
     * Keep 50 s in hand the whole time, topping up in a steady trickle. (Filling to 50 s and then
     * going quiet until 15 s is left looks idle from outside: routers, proxies and servers drop idle
     * connections, and 15 s isn't enough to notice and reconnect.) Memory is capped for this TV.
     */
    private val bufferBytes: Int = run {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        (am.largeMemoryClass * 0.35).toInt().coerceIn(48, 160) * 1024 * 1024
    }

    val player: ExoPlayer = ExoPlayer.Builder(appContext)
        // Try the next decoder if the first one fails (common with odd profiles on TV chips).
        .setRenderersFactory(object : DefaultRenderersFactory(appContext) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? =
                super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)?.let(ears::tap)
        }.setEnableDecoderFallback(true))
        .setTrackSelector(trackSelector)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(MIN_BUFFER_MS, MAX_BUFFER_MS, 1_000, 2_000)
                .setTargetBufferBytes(bufferBytes)
                .build(),
        )
        .build().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            setWakeMode(C.WAKE_MODE_NETWORK)
            // Joining mid-program: jump to the nearest keyframe instead of decoding up to the exact frame.
            setSeekParameters(SeekParameters.CLOSEST_SYNC)
            playWhenReady = true
        }

    private val _state = MutableStateFlow(TunerState())
    val state: StateFlow<TunerState> = _state.asStateFlow()

    private var schedules: List<ChannelSchedule> = emptyList()
    private var current: Airing? = null
    private var transcoding = false
    /** Remembers that the current airing needed server transcoding so reconnects don't loop back to direct play. */
    private var transcodeKey: String? = null
    private var playSession = ""
    private var endedKey: String? = null
    private var failedKey: String? = null
    private val failCounts = HashMap<String, Int>()
    private val earlyEndCounts = HashMap<String, Int>()
    private var tickJob: Job? = null
    private var suspended = false

    /** The music channel playing along with the fireplace, or -1 for just the fire. */
    private var fireMusic = -1

    /** Songs: the next one, already lined up in the player so there's no gap between them. */
    private var queued: Airing? = null
    /** Songs in a row that wouldn't play. */
    private var songsSkipped = 0

    // Watchdog bookkeeping.
    private var startedAt = 0L
    private var bufferingSince = 0L
    private var lastPosMs = -1L
    private var lastProgressAt = 0L
    private var lastCatchUpAt = 0L
    private var lastReportAt = 0L
    private var hiccupAt = 0L
    private var lastHiccup = 0L

    // Waiting out a lost server.
    private var waitJob: Job? = null
    private var lostAt = 0L
    /** Drops in a row without a minute of good playback between them. */
    private var drops = 0
    private val networkBack = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val waiting: Boolean get() = waitJob?.isActive == true
    private val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val networkWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            Http.dropConnections()
            networkBack.trySend(Unit)
        }

        override fun onLost(network: Network) {
            ConnectionLog.add("The TV lost its network connection")
            Http.dropConnections()
        }
    }

    /** Hiccups the buffer absorbed never reach the screen, but they're the clue to a shaky network. */
    private val loadWatch = object : AnalyticsListener {
        override fun onLoadError(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData, error: IOException, wasCanceled: Boolean) {
            if (wasCanceled) return
            // One line per incident, however many tries it takes; the watchdog writes how it ended.
            val now = System.currentTimeMillis()
            if (hiccupAt == 0L) {
                hiccupAt = now
                ConnectionLog.add("Connection hiccup: ${plainCause(error)} (${eventTime.totalBufferedDurationMs / 1000} s of video in hand)")
            }
            lastHiccup = now
            Http.dropConnections()
        }
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            markReady()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Audio-only items never render a frame.
            if (isPlaying && player.currentTracks.groups.none { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }) markReady()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val a = current
                if (a != null && !a.media.isSong) {
                    val dur = a.media.durationMs
                    val pos = player.currentPosition
                    val live = liveOffset(a)
                    // A clean TCP FIN / proxy cutoff mid-episode also fires STATE_ENDED: reconnect
                    // once or twice before accepting that the file is genuinely shorter than listed.
                    if (dur > 60_000L && pos < dur - EARLY_END_MARGIN_MS && live < dur - EARLY_END_MARGIN_MS) {
                        val n = (earlyEndCounts[a.key] ?: 0) + 1
                        earlyEndCounts[a.key] = n
                        if (n <= 2) {
                            lostServer(a, "the stream ended early")
                            return
                        }
                    }
                }
                // The file ran shorter than its listed runtime: sit in the intermission until the next slot.
                endedKey = a?.key
                evaluate()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val next = queued ?: return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && mediaItem?.mediaId == next.key) songChanged(next)
        }

        override fun onPlayerError(error: PlaybackException) {
            val airing = current ?: return
            if (airing.media.isSong && !isConnection(error)) {
                songFailed(airing, error)
                return
            }
            when {
                isConnection(error) -> lostServer(airing, plainCause(error))
                // The TV couldn't play the file as it is: ask the server to convert it.
                !transcoding && resolver.canTranscode(airing.media) && httpCode(error) == null ->
                    play(airing, transcode = true, detail = CONVERTING)
                else -> {
                    ConnectionLog.add("A program wouldn't play: ${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}${httpCode(error)?.let { " ($it)" } ?: ""}")
                    enterTrouble(airing, describe(error))
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val airing = current ?: return
            if (tracks.groups.isEmpty()) return
            // A direct stream whose audio or video the device can't decode plays silently or blank
            // instead of failing, so ask the server to transcode it.
            if (!transcoding) {
                val unplayable = listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO).any { type ->
                    val groups = tracks.groups.filter { it.type == type }
                    groups.isNotEmpty() && groups.none { g -> (0 until g.length).any { g.isTrackSupported(it) } }
                }
                if (unplayable && resolver.canTranscode(airing.media)) {
                    play(airing, transcode = true, detail = CONVERTING, from = if (airing.media.isSong) player.currentPosition else null)
                    return
                }
            }
            if (options.subtitleMode == SubtitleMode.FOREIGN) applyForeignSubtitles(tracks)
            _state.update { it.copy(tracksVersion = it.tracksVersion + 1) }
        }
    }

    init {
        player.addListener(listener)
        player.addAnalyticsListener(loadWatch)
        ConnectionLog.open(appContext)
        runCatching {
            connectivity.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED).build(), networkWatch)
        }
    }

    private fun markReady() {
        if (!_state.value.videoReady) _state.update { it.copy(videoReady = true, detail = null) }
    }

    /** Subtitles on only when the audio isn't in the viewer's language. */
    private fun applyForeignSubtitles(tracks: Tracks) {
        val mine = (options.subtitleLanguage ?: Locale.getDefault().language).take(2).lowercase()
        val audioLang = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language } }
            ?.take(2)?.lowercase()
        val foreign = audioLang != null && audioLang != "un" && audioLang != mine
        val disabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        if (foreign == disabled) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !foreign)
                .build()
        }
    }

    /** Swaps in a new channel list. What's playing carries on, even if its place in the list has moved. */
    fun setSchedules(list: List<ChannelSchedule>) {
        val old = schedules
        schedules = list
        fun moved(i: Int) = old.getOrNull(i)?.channel?.key?.let { key -> list.indexOfFirst { it.channel.key == key } } ?: i
        _state.update { it.copy(channelIndex = moved(it.channelIndex), previousIndex = moved(it.previousIndex)) }
        fireMusic = moved(fireMusic)
        refresh()
    }

    /** Chooses the music channel that plays along with the fireplace; -1 for just the fire. */
    fun setFireMusic(index: Int) {
        if (fireMusic == index) return
        fireMusic = index
        if (schedules.getOrNull(_state.value.channelIndex)?.channel?.isFireplace != true) return
        leave()
        stopWaiting()
        current = null
        transcodeKey = null
        endedKey = null
        failedKey = null
        earlyEndCounts.clear()
        evaluate(force = true)
    }

    /** Turns the fire's crackle on or off. It drops to the background while music plays. */
    fun setCrackle(on: Boolean) {
        crackle = on
        mixFire()
    }

    private fun mixFire() = fire.setVolume(if (!crackle || suspended) 0f else if (_state.value.phase == Phase.AMBIENT) 1f else 0.4f)

    /** The schedule a channel plays from: its own, or for the fireplace the music you chose for it. */
    private fun scheduleFor(index: Int): ChannelSchedule? {
        val own = schedules.getOrNull(index) ?: return null
        return if (own.channel.isFireplace) schedules.getOrNull(fireMusic)?.takeIf { it.channel.isMusic } else own
    }

    /** Look again at what should be on, after more of the schedule has been dealt. */
    fun refresh() {
        if (_state.value.channelIndex >= 0) evaluate()
    }

    fun tune(index: Int) {
        if (index !in schedules.indices) return
        val prev = _state.value.channelIndex
        _state.update {
            it.copy(
                channelIndex = index,
                previousIndex = if (prev != index && prev >= 0) prev else it.previousIndex,
                tuneCount = it.tuneCount + 1,
                videoReady = false,
                phase = Phase.LOADING,
                detail = "Tuning…",
                trouble = null,
                waitingForServer = false,
            )
        }
        leave()
        stopWaiting()
        current = null
        transcodeKey = null
        endedKey = null
        failedKey = null
        earlyEndCounts.clear()
        evaluate(force = true)
        startTicking()
    }

    /** Steps through [order] (channel indexes, e.g. favorites only) from the current channel. */
    fun step(delta: Int, order: List<Int>) {
        if (order.isEmpty()) return
        val i = order.indexOf(_state.value.channelIndex)
        val next = if (i < 0) order.first() else order[Math.floorMod(i + delta, order.size)]
        tune(next)
    }

    fun lastChannel() {
        val prev = _state.value.previousIndex
        if (prev >= 0) tune(prev)
    }

    /** App went to the background: stop streaming. */
    fun suspend() {
        suspended = true
        tickJob?.cancel()
        stopWaiting()
        leave()
        player.stop()
        current = null
        mixFire()
    }

    /** Back in the foreground: rejoin whatever is live now. */
    fun resume() {
        if (!suspended) return
        suspended = false
        mixFire()
        if (_state.value.channelIndex >= 0) {
            _state.update { it.copy(videoReady = false, tuneCount = it.tuneCount + 1, detail = "Tuning…", waitingForServer = false) }
            endedKey = null
            failedKey = null
            earlyEndCounts.clear()
            evaluate(force = true)
            startTicking()
        }
    }

    fun release() {
        tickJob?.cancel()
        fire.setVolume(0f)
        stopWaiting()
        leave()
        runCatching { connectivity.unregisterNetworkCallback(networkWatch) }
        player.removeAnalyticsListener(loadWatch)
        player.removeListener(listener)
        player.release()
    }

    private fun startTicking() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                delay(500)
                // A bug here must never stop the ticking, or the channel would freeze at the next program change.
                runCatching {
                    evaluate()
                    watchdog()
                }
            }
        }
    }

    private fun liveOffset(a: Airing): Long = (System.currentTimeMillis() - a.start).coerceAtLeast(0)

    private fun stopPlayback() {
        if (current != null) {
            leave()
            player.stop()
            current = null
            lastPosMs = -1L
            lastProgressAt = 0L
        }
    }

    private fun evaluate(force: Boolean = false) {
        if (suspended) return
        val idx = _state.value.channelIndex
        if (idx !in schedules.indices) return
        val sched = scheduleFor(idx)
        if (sched == null) {
            if (force) player.stop()
            stopWaiting()
            stopPlayback()
            if (_state.value.phase != Phase.AMBIENT) {
                _state.update { it.copy(phase = Phase.AMBIENT, slot = null, airing = null, stream = null, detail = null, trouble = null, waitingForServer = false) }
                mixFire()
            }
            return
        }
        val now = System.currentTimeMillis()
        if (!force && !waiting && keepSongGoing(sched)) return
        if (!sched.isReady) {
            // Tuned to before the background work got to it: move it to the front of the line.
            if (force) player.stop()
            if (_state.value.phase != Phase.LOADING || force) {
                needSchedule(schedules.indexOf(sched))
                _state.update { it.copy(phase = Phase.LOADING, slot = null, airing = null, stream = null, detail = "Getting this channel ready…") }
            }
            return
        }
        if (sched.isListings) {
            if (force) player.stop()
            stopWaiting()
            stopPlayback()
            if (_state.value.phase != Phase.LISTINGS) {
                _state.update { it.copy(phase = Phase.LISTINGS, slot = null, airing = null, stream = null, detail = null) }
            }
            return
        }
        val slot = sched.slotAt(now)
        if (slot == null && sched.needsMore(now)) {
            // The TV woke up after the pre-dealt schedule ran out: deal more before saying off the air.
            if (force) player.stop()
            stopWaiting()
            stopPlayback()
            if (_state.value.phase != Phase.LOADING || force) {
                needSchedule(schedules.indexOf(sched))
                _state.update { it.copy(phase = Phase.LOADING, slot = null, airing = null, stream = null, detail = "Getting this channel ready…") }
            }
            return
        }
        if (slot == null || slot.media.isPlaceholder) {
            stopWaiting()
            stopPlayback()
            if (_state.value.phase != Phase.OFF_AIR || _state.value.slot !== slot) {
                _state.update { it.copy(phase = Phase.OFF_AIR, slot = slot, airing = null, stream = null, detail = null) }
            }
            return
        }
        val airing = slot.airingAt(now)
        when {
            // The server is away. Keep the card up to date; the waiting job resumes with whatever is on by then.
            waiting -> if (_state.value.slot !== slot) _state.update { it.copy(slot = slot, airing = airing ?: slot.main) }
            airing == null || airing.key == endedKey -> {
                stopPlayback()
                if (_state.value.phase != Phase.INTERMISSION || _state.value.slot !== slot) {
                    _state.update { it.copy(phase = Phase.INTERMISSION, slot = slot, airing = null, stream = null, detail = null) }
                }
            }
            airing.key == failedKey -> {
                if (now >= _state.value.retryAt) {
                    // Time for another try.
                    failedKey = null
                    play(airing, transcode = transcodeKey == airing.key, detail = "Trying again…")
                    _state.update { it.copy(slot = slot) }
                } else if (_state.value.phase != Phase.TROUBLE || _state.value.slot !== slot) {
                    _state.update { it.copy(phase = Phase.TROUBLE, slot = slot, airing = airing) }
                }
            }
            force || current?.key != airing.key -> {
                if (current?.key != airing.key) {
                    failCounts.clear()
                    earlyEndCounts.clear()
                }
                if (transcodeKey != airing.key) transcodeKey = null
                play(airing, transcode = transcodeKey == airing.key)
                _state.update { it.copy(slot = slot) }
            }
            _state.value.slot !== slot -> _state.update { it.copy(slot = slot) }
        }
    }

    // ---------- Songs ----------

    /**
     * The schedule says where to join a music channel; from then on the songs simply follow each
     * other, each lined up before the last one ends. Cutting over by the clock would clip endings.
     * Returns true while a song has things in hand.
     */
    private fun keepSongGoing(sched: ChannelSchedule): Boolean {
        val song = current?.takeIf { it.media.isSong } ?: return false
        when (player.playbackState) {
            Player.STATE_IDLE -> return player.playerError == null
            Player.STATE_ENDED -> {
                val next = songAfter(sched, song)
                if (next == null) {
                    if (sched.needsMore(System.currentTimeMillis())) needSchedule(schedules.indexOf(sched))
                    endedKey = null
                    return false
                }
                play(next, transcode = false, from = 0L)
                _state.update { it.copy(slot = sched.slotAt(next.start)) }
                return true
            }
        }
        if (player.currentMediaItemIndex > 0) player.removeMediaItems(0, player.currentMediaItemIndex)
        if (queued == null && player.playbackState == Player.STATE_READY) songAfter(sched, song)?.let { next ->
            sourceFor(next, transcode = false)?.let {
                queued = next
                player.addMediaSource(it)
            }
        }
        val slot = sched.slotAt(song.start)
        if (slot != null && _state.value.slot !== slot) _state.update { it.copy(slot = slot) }
        return true
    }

    private fun songAfter(sched: ChannelSchedule, song: Airing): Airing? {
        val slot = sched.slotAt(song.start) ?: return null
        return slot.nextAfter(song) ?: sched.after(slot)?.main
    }

    /** The player rolled into the next song by itself. */
    private fun songChanged(next: Airing) {
        val last = current
        val client = last?.let { resolver.client(it.media) }
        if (last != null && client != null) {
            val session = playSession
            val converting = transcoding
            farewells.launch {
                if (options.reportActivity) client.reportStop(last.media.id, last.media.durationMs, session)
                if (converting) client.stopEncoding(session)
            }
        }
        queued = null
        current = next
        transcoding = false
        transcodeKey = null
        endedKey = null
        songsSkipped = 0
        startedAt = System.currentTimeMillis()
        lastPosMs = -1L
        lastProgressAt = 0L
        playSession = UUID.randomUUID().toString().replace("-", "")
        player.volume = volumeFor(next.media)
        _state.update { it.copy(airing = next, slot = scheduleFor(it.channelIndex)?.slotAt(next.start) ?: it.slot, phase = Phase.PLAYING, stream = resolver.directKind(next.media), videoReady = true, detail = null) }
        reportStart(next.media, 0L)
    }

    /** A song that won't play: have the server convert it, or move on to the next one rather than sit in silence. */
    private fun songFailed(song: Airing, error: PlaybackException) {
        // Near the end of a song, the one lined up behind it is the likelier culprit.
        val next = queued
        val culprit = if (next != null && player.currentPosition > song.media.durationMs - 20_000) next else song
        val alreadyConverted = transcoding && culprit === song
        if (!alreadyConverted && httpCode(error) == null && resolver.canTranscode(culprit.media)) {
            play(culprit, transcode = true, detail = CONVERTING, from = if (culprit === song) player.currentPosition else 0L)
            return
        }
        ConnectionLog.add("A song wouldn't play: ${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}${httpCode(error)?.let { " ($it)" } ?: ""}")
        val after = scheduleFor(_state.value.channelIndex)?.let { songAfter(it, culprit) }
        if (after == null || ++songsSkipped > 4) {
            songsSkipped = 0
            enterTrouble(culprit, describe(error))
        } else {
            play(after, transcode = false, from = 0L)
        }
    }

    /** Evens out the loudness between songs, using the levels Jellyfin measured. Songs it hasn't measured sit in the middle. */
    private fun volumeFor(m: Media): Float =
        if (!m.isSong) 1f else m.gain?.let { 10f.pow((it + 6f) / 20f).coerceIn(0.2f, 1f) } ?: 0.75f

    private fun reportStart(m: Media, position: Long) {
        if (!options.reportActivity) return
        lastReportAt = startedAt
        val session = playSession
        val transcode = transcoding
        resolver.client(m)?.let { c -> farewells.launch { c.reportStart(m.id, position, session, transcode) } }
    }

    /** Keeps a playing channel healthy. Runs every half second. */
    private fun watchdog() {
        if (suspended || waiting) return
        val a = current ?: return
        if (_state.value.phase != Phase.PLAYING) return
        val now = System.currentTimeMillis()

        // Something else paused us (the Assistant, another app taking the audio…): carry on, at live.
        if (!player.playWhenReady && player.playerError == null) {
            player.playWhenReady = true
            if (!a.media.isSong) catchUp(a, force = true)
            return
        }
        when (player.playbackState) {
            Player.STATE_BUFFERING -> {
                if (bufferingSince == 0L) bufferingSince = now
                val stalled = now - bufferingSince
                // A server transcode can take a while to get going; a direct file shouldn't.
                if (stalled > if (transcoding) TRANSCODE_STALL_MS else STALL_MS) {
                    lostServer(a, "the stream went quiet for ${stalled / 1000} s")
                    return
                }
                if (!_state.value.videoReady) setDetail(startingDetail(now))
                else if (stalled > 4_000) setDetail("Buffering…")
            }
            Player.STATE_READY -> {
                bufferingSince = 0L
                val pos = player.currentPosition
                if (pos >= 0 && pos != lastPosMs) {
                    lastPosMs = pos
                    lastProgressAt = now
                } else if (lastProgressAt == 0L) {
                    lastPosMs = pos
                    lastProgressAt = now
                }
                val frozen = now - lastProgressAt
                if (player.isPlaying) {
                    if (frozen > FROZEN_MS) {
                        // Hardware decoder / HLS renderer wedged while reporting STATE_READY.
                        lastProgressAt = now
                        if (!transcoding && !_state.value.videoReady && !a.media.isSong && resolver.canTranscode(a.media)) {
                            play(a, transcode = true, detail = CONVERTING)
                        } else {
                            lostServer(a, "playback froze for ${frozen / 1000} s")
                        }
                        return
                    }
                    if (_state.value.detail != null && _state.value.videoReady) setDetail(null)
                    if (drops > 0 && now - startedAt > 60_000) drops = 0
                    if (hiccupAt > 0 && now - lastHiccup > 10_000) {
                        ConnectionLog.add("Recovered in ${((lastHiccup - hiccupAt) / 1000).coerceAtLeast(1)} s without interrupting the picture")
                        hiccupAt = 0L
                    }
                    // Tunneled playback doesn't always report the first frame: going is good enough.
                    if (!_state.value.videoReady && now - startedAt > 3_000) markReady()
                    if (!a.media.isSong) catchUp(a, force = false)
                    if (options.reportActivity && now - lastReportAt > 10_000) {
                        lastReportAt = now
                        resolver.client(a.media)?.let { c -> farewells.launch { c.reportProgress(a.media.id, pos, playSession, transcoding) } }
                    }
                } else if (frozen > SUPPRESSED_STALL_MS) {
                    // Stuck in STATE_READY with playWhenReady=true but !isPlaying (e.g. stuck audio-focus suppression or surface wedge).
                    lastProgressAt = now
                    lostServer(a, "playback stalled")
                    return
                }
            }
            Player.STATE_IDLE -> {
                // Stopped without an error (shouldn't happen): start it again.
                if (player.playerError == null && now - startedAt > 2_000) play(a, transcoding, detail = "Starting again…")
            }
            else -> {}
        }
    }

    private fun startingDetail(now: Long): String {
        val waited = now - startedAt
        return when {
            waited > 10_000 -> "Still working on it. The network or server is slow right now."
            transcoding -> CONVERTING
            player.bufferedPosition > player.currentPosition -> "Buffering…"
            else -> "Connecting…"
        }
    }

    private fun setDetail(text: String?) {
        if (_state.value.detail != text) _state.update { it.copy(detail = text) }
    }

    /** If playback fell well behind the schedule (long buffering, a pause), jump forward to live. */
    private fun catchUp(a: Airing, force: Boolean) {
        val now = System.currentTimeMillis()
        // At most every 30 s, so a stream that can't seek well isn't nudged in a loop.
        if (!force && now - lastCatchUpAt < 30_000) return
        val live = liveOffset(a)
        if (live >= a.media.durationMs) return
        // Some files (old .ts or .avi rips) can't seek at all; leave those playing.
        if (!player.isCurrentMediaItemSeekable) return
        // A jump is cheap in a file but makes the server restart a conversion, so allow those more slack.
        val slack = if (transcoding) 90_000 else 45_000
        val behind = live - player.currentPosition
        if (behind > slack || (force && behind > 5_000)) {
            lastCatchUpAt = now
            player.seekTo(live)
        }
    }

    // ---------- A server that's gone away ----------

    private fun stopWaiting() {
        waitJob?.cancel()
        waitJob = null
        lostAt = 0L
    }

    /**
     * The stream broke and the buffer has run out. Rather than count down to a blind retry, ask the
     * server every few seconds whether it's there (and at once when the network comes back), then
     * rejoin what's on. A short drop only shows a small note over the last picture.
     */
    private fun lostServer(a: Airing, why: String) {
        drops++
        val client = resolver.client(a.media)
        ConnectionLog.add("Playback stopped: $why")
        hiccupAt = 0L
        if (drops > 5 && client != null) {
            // It answers, yet this program keeps dropping: step back and try on a timer instead.
            drops = 0
            enterTrouble(a, "The connection keeps dropping while this plays ($why).")
            return
        }
        if (lostAt == 0L) lostAt = System.currentTimeMillis()
        val since = lostAt
        val songAt = if (a.media.isSong) player.currentPosition.coerceAtLeast(0) else null
        Http.dropConnections()
        bufferingSince = 0L
        _state.update { it.copy(detail = "Reconnecting…") }
        while (networkBack.tryReceive().isSuccess) {
            // Drain stale network notifications before waiting.
        }
        waitJob?.cancel()
        waitJob = scope.launch {
            delay(if (drops <= 1) 0L else minOf(8_000L, 1_000L * (1 shl (drops - 2))))
            var pause = 1_000L
            while (client != null && !client.isUp()) {
                if (System.currentTimeMillis() - since > 4_000 && _state.value.phase != Phase.TROUBLE) {
                    player.stop()
                    _state.update {
                        it.copy(phase = Phase.TROUBLE, stream = null, videoReady = false, detail = null, waitingForServer = true,
                            trouble = "Your Jellyfin server isn't answering. This picks up by itself as soon as it's back.")
                    }
                }
                withTimeoutOrNull(pause) { networkBack.receive() }
                pause = minOf(pause + 1_000, 5_000)
            }
            if (client == null && drops > 1) delay(3_000)
            val away = (System.currentTimeMillis() - since) / 1000
            ConnectionLog.add(if (away < 2) "Reconnected right away" else "Reconnected after $away s")
            lostAt = 0L
            waitJob = null
            // Television moves on without you; a song picks up where it stopped (unless that was ages ago).
            if (songAt != null && current?.key == a.key && away < 600) play(a, transcode = false, detail = "Reconnecting…", from = songAt)
            else evaluate(force = true)
        }
    }

    private fun enterTrouble(a: Airing, reason: String) {
        val n = (failCounts[a.key] ?: 0) + 1
        failCounts[a.key] = n
        val wait = when (n) {
            1 -> 20_000L
            2 -> 45_000L
            else -> 120_000L
        }
        failedKey = a.key
        leave()
        current = null
        player.stop()
        _state.update {
            it.copy(phase = Phase.TROUBLE, airing = a, stream = null, trouble = reason, retryAt = System.currentTimeMillis() + wait, detail = null, waitingForServer = false)
        }
    }

    private fun isConnection(e: PlaybackException): Boolean = httpCode(e)?.let { it in TEMPORARY } ?: (e.errorCode in setOf(
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT,
    ))

    private fun describe(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
            when (val code = httpCode(e)) {
                401, 403 -> "Jellyfin no longer accepts this TV's sign-in. Add the server again in Settings to sign back in."
                404 -> "This file isn't on the server any more. A library refresh will tidy that up."
                null -> "The server answered with an error."
                else -> "The server answered with error $code."
            }
        }
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "This file isn't on the server any more."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This TV can't decode the file, and the server couldn't convert it either."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "The file looks damaged."
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> "The TV's audio output had a problem. Turning off tunneled playback in Settings may help."
        else -> "Playback failed (${e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')})."
    }

    private fun sourceFor(airing: Airing, transcode: Boolean): MediaSource? {
        val m = airing.media
        val url = (if (transcode) resolver.transcodeUrl(m, playSession) else resolver.directUrl(m)) ?: return null
        val factory = OkHttpDataSource.Factory(if (transcode) Http.transcode else Http.playback)
            .setUserAgent("${JellyfinClient.CLIENT}/${JellyfinClient.VERSION} (Android TV)")
            .setDefaultRequestProperties(resolver.headers(m))
        val item = MediaItem.Builder().setUri(url).setMediaId(airing.key)
            .apply { if (transcode) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        return if (transcode) {
            HlsMediaSource.Factory(factory).setLoadErrorHandlingPolicy(PatientRetries()).createMediaSource(item)
        } else {
            // Plenty of MP3s have no seek table; estimating lets us still join them partway through.
            val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(m.isSong)
            ProgressiveMediaSource.Factory(factory, extractors).setLoadErrorHandlingPolicy(PatientRetries()).createMediaSource(item)
        }
    }

    /** Starts [airing], at the point the schedule has reached unless [from] says otherwise. */
    private fun play(airing: Airing, transcode: Boolean, detail: String = "Connecting…", from: Long? = null) {
        val m = airing.media
        val same = current?.key == airing.key
        // Switching programs, switching modes, or restarting a transcode always ends the old server session cleanly.
        if (!same || transcoding != transcode || transcode) leave()
        if (!same || transcode || playSession.isEmpty()) playSession = UUID.randomUUID().toString().replace("-", "")
        if (transcode) transcodeKey = airing.key
        if (!same) endedKey = null
        val source = sourceFor(airing, transcode)
        if (source == null) {
            enterTrouble(airing, "There's no way to play this item.")
            return
        }
        val resuming = _state.value.let { it.videoReady && it.airing?.key == airing.key }
        current = airing
        queued = null
        transcoding = transcode
        startedAt = System.currentTimeMillis()
        bufferingSince = 0L
        lastPosMs = -1L
        lastProgressAt = 0L
        val offset = (from ?: liveOffset(airing)).coerceAtMost((m.durationMs - 1_000L).coerceAtLeast(0L))
        player.volume = volumeFor(m)
        player.setMediaSource(source, offset)
        player.prepare()
        player.playWhenReady = true
        _state.update {
            it.copy(
                phase = Phase.PLAYING,
                airing = airing,
                stream = if (transcode) StreamKind.TRANSCODE else resolver.directKind(m),
                // Rejoining the same program: the last picture stays up with a small note.
                videoReady = resuming,
                detail = detail,
                trouble = null,
                waitingForServer = false,
            )
        }
        reportStart(m, offset)
        mixFire()
    }

    /** Wrap up with the server before moving on: report where we stopped, and end any conversion. */
    private fun leave() {
        val airing = current ?: return
        val client = resolver.client(airing.media) ?: return
        val position = player.currentPosition
        val session = playSession
        val stopEncoding = transcoding
        if (!options.reportActivity && !stopEncoding) return
        farewells.launch {
            if (options.reportActivity) client.reportStop(airing.media.id, position, session)
            if (stopEncoding) client.stopEncoding(session)
        }
        playSession = ""
    }

    // ---------- Audio and subtitle tracks ----------

    fun audioOptions(): List<TrackOption> = trackOptions(C.TRACK_TYPE_AUDIO)

    fun subtitleOptions(): List<TrackOption> {
        val list = trackOptions(C.TRACK_TYPE_TEXT)
        val anySelected = list.any { it.selected }
        return listOf(TrackOption("Off", null, -1, !anySelected)) + list
    }

    private fun trackOptions(type: Int): List<TrackOption> {
        val out = mutableListOf<TrackOption>()
        var n = 1
        for (g in player.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                val lang = f.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage }
                val label = f.label
                val parts = listOfNotNull(
                    label ?: lang ?: "Track $n",
                    if (label != null && lang != null && !label.contains(lang, true)) lang else null,
                    when (f.channelCount) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null },
                )
                out += TrackOption(parts.joinToString(" · "), g, i, g.isTrackSelected(i))
                n++
            }
        }
        return out
    }

    fun select(option: TrackOption, type: Int) {
        val params = player.trackSelectionParameters.buildUpon()
        if (option.group == null) {
            params.setTrackTypeDisabled(type, true)
        } else {
            params.setTrackTypeDisabled(type, false)
            params.setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
        }
        player.trackSelectionParameters = params.build()
    }

    private companion object {
        const val CONVERTING = "Your server is converting this for the TV…"
        const val MIN_BUFFER_MS = 30_000
        const val MAX_BUFFER_MS = 50_000

        /** How long a stream may buffer or freeze before it's reconnected. */
        const val STALL_MS = 20_000L
        const val TRANSCODE_STALL_MS = 50_000L
        const val FROZEN_MS = 12_000L
        const val SUPPRESSED_STALL_MS = 8_000L
        const val EARLY_END_MARGIN_MS = 20_000L
    }
}
