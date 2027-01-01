package app.rerun.tv

import app.rerun.tv.data.AgeLevel
import app.rerun.tv.data.Address
import app.rerun.tv.data.AppJson
import app.rerun.tv.data.JellyfinClient
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.Media
import app.rerun.tv.data.MediaType
import app.rerun.tv.data.PlayOrder
import app.rerun.tv.data.RatingGradient
import app.rerun.tv.data.Secrets
import app.rerun.tv.data.Updater
import app.rerun.tv.playback.Spectrum
import app.rerun.tv.schedule.Channel
import app.rerun.tv.schedule.Scheduler
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class Upgrade20Tests {

    private fun episode(showId: String, ep: Int, minutes: Int, rating: String = "TV-PG"): Media = Media(
        id = "$showId-e$ep",
        serverId = "s1",
        libraryId = "l1",
        type = MediaType.EPISODE,
        title = "Episode $ep",
        showTitle = "Show $showId",
        showId = showId,
        season = 1,
        episode = ep,
        durationMs = minutes * 60_000L,
        rating = rating,
    )

    private fun lineup(slotMinutes: Int, gradient: RatingGradient = RatingGradient()): Lineup = Lineup(
        id = "test",
        name = "Test",
        libraries = listOf("s1/l1"),
        slotMinutes = slotMinutes,
        fillGaps = false,
        gradient = gradient,
        seed = 42L,
        anchor = 1_700_000_000_000L,
    )

    @Test
    fun networkDealerRespectsBackToBackSlotMinutesZero() {
        val items = (1..4).flatMap { s -> (1..10).map { e -> episode("show$s", e, 22 + (e % 5) * 4) } }
        val channel = Channel(2, "net", "Prime Time", null, "TV network", items, PlayOrder.NETWORK)
        val l = lineup(slotMinutes = 0)
        val sched = Scheduler.buildOne(channel, l, emptyList(), l.anchor + 24 * 3_600_000L, TimeZone.getTimeZone("UTC"))
        assertTrue(sched.slots.size > 20)
        for (slot in sched.slots) {
            val lastEnd = slot.fillers.lastOrNull()?.end ?: slot.main.end
            assertEquals("Expected zero dead-air gap in back-to-back mode", lastEnd, slot.end)
        }
    }

    @Test
    fun networkDealerAlignedSlotsNeverLeaveThirtyMinuteHoles() {
        val items = (1..3).flatMap { s -> (1..10).map { e -> episode("show$s", e, if (e % 2 == 0) 28 else 34) } }
        val channel = Channel(2, "net", "Prime Time", null, "TV network", items, PlayOrder.NETWORK)
        val l = lineup(slotMinutes = 15)
        val sched = Scheduler.buildOne(channel, l, emptyList(), l.anchor + 24 * 3_600_000L, TimeZone.getTimeZone("UTC"))
        for (slot in sched.slots) {
            val lastEnd = slot.fillers.lastOrNull()?.end ?: slot.main.end
            val gap = slot.end - lastEnd
            assertTrue("Gap $gap ms exceeded 15 minutes", gap < 15 * 60_000L)
        }
    }

    @Test
    fun inOrderPickerSkipsDisallowedRatingsUnderGradientInsteadOfGoingOffAir() {
        val items = listOf(
            episode("mix", 1, 22, "TV-MA"),
            episode("mix", 2, 22, "TV-G"),
            episode("mix", 3, 22, "TV-MA"),
            episode("mix", 4, 22, "TV-G"),
        )
        val channel = Channel(5, "marathon", "Mixed Marathon", null, "Marathon", items, PlayOrder.IN_ORDER)
        val l = lineup(
            slotMinutes = 0,
            gradient = RatingGradient(enabled = true, daytime = AgeLevel.LITTLE_KIDS, primetime = AgeLevel.LITTLE_KIDS, lateNight = AgeLevel.LITTLE_KIDS),
        )
        val sched = Scheduler.buildOne(channel, l, emptyList(), l.anchor + 4 * 3_600_000L, TimeZone.getTimeZone("UTC"))
        assertTrue(sched.slots.isNotEmpty())
        assertTrue("Channel should play qualifying TV-G episodes instead of going off-air", sched.slots.none { it.media.isPlaceholder })
        assertTrue(sched.slots.all { it.media.rating == "TV-G" })
    }

    @Test
    fun scheduleNeedsMoreDetectsExhaustedHorizon() {
        val items = (1..5).map { episode("s", it, 30) }
        val channel = Channel(3, "c", "Show", null, "Reruns", items, PlayOrder.SHUFFLE)
        val l = lineup(slotMinutes = 0)
        val sched = Scheduler.prepare(listOf(channel), l, emptyList(), TimeZone.getTimeZone("UTC")).first()
        sched.ensure(l.anchor + 2 * 3_600_000L)
        assertFalse(sched.needsMore(l.anchor + 3_600_000L))
        assertTrue(sched.needsMore(l.anchor + 30 * 3_600_000L))
        assertNotNull(sched.slotAt(l.anchor + 3_600_000L))
    }

    @Test
    fun pinHashingAndVerificationWorksAndMigratesLegacy() {
        val hash1 = Secrets.hashPin("1234")
        val hash2 = Secrets.hashPin("1234")
        assertTrue(Secrets.isHashedPin(hash1))
        assertNotEquals("Salted hashes must differ", hash1, hash2)
        assertTrue(Secrets.verifyPin("1234", hash1))
        assertTrue(Secrets.verifyPin("1234", hash2))
        assertFalse(Secrets.verifyPin("9999", hash1))
        // Legacy plaintext verification still succeeds before migration.
        assertTrue(Secrets.verifyPin("4321", "4321"))
        assertFalse(Secrets.verifyPin("1111", "4321"))
    }

    @Test
    fun authHeaderSanitizesQuotesAndControlChars() {
        val header = JellyfinClient.authHeader("dev\"1\r\nX-Injected: yes", "tok\"en\nline2")
        assertFalse(header.contains("\r"))
        assertFalse(header.contains("\n"))
        assertTrue(header.contains("DeviceId=\"dev1X-Injected: yes\""))
        assertTrue(header.contains("Token=\"tokenline2\""))
    }

    @Test
    fun addressPrivacyAndExposureChecks() {
        assertTrue(Address.isPrivate("192.168.1.20"))
        assertTrue(Address.isPrivate("100.64.1.5"))
        assertTrue(Address.isPrivate("jellyfin.local"))
        assertFalse(Address.isPrivate("media.example.com"))
        assertTrue(Address.isExposed("http://media.example.com"))
        assertFalse(Address.isExposed("https://media.example.com"))
        assertFalse(Address.isExposed("http://192.168.1.20:8096"))
    }

    @Test
    fun spectrumHandlesLowAndHighSampleRatesWithoutOutOfBounds() {
        for (rate in listOf(8_000, 11_025, 22_050, 44_100, 48_000, 96_000, 192_000)) {
            var frames = 0
            val s = Spectrum(rate) { bands, _, _ ->
                assertEquals(Spectrum.BANDS, bands.size)
                frames++
            }
            repeat(Spectrum.SIZE + Spectrum.HOP) { i -> s.push(if (i % 2 == 0) 0.5f else -0.5f) }
            assertTrue("Expected frames for sampleRate=$rate", frames >= 2)
        }
    }

    @Test
    fun updaterVersionComparisonAndReleaseParsing() {
        assertTrue(Updater.isNewer("v2.1", "2.0"))
        assertTrue(Updater.isNewer("2.0.1", "2.0"))
        assertTrue(Updater.isNewer("2.10", "2.9"))
        assertTrue(Updater.isNewer("2.0", "2.0-rc1"))
        assertFalse(Updater.isNewer("2.0", "2.0"))
        assertFalse(Updater.isNewer("1.6", "2.0"))
        assertFalse(Updater.isNewer("2.0-beta1", "2.0"))

        assertTrue(Updater.isTrustedDownloadUrl("https://github.com/ShalalaX/flipside/releases/download/v2.1/flipside-2.1.apk"))
        assertTrue(Updater.isTrustedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/flipside.apk"))
        assertFalse(Updater.isTrustedDownloadUrl("http://github.com/ShalalaX/flipside/releases/download/v2.1/flipside.apk"))
        assertFalse(Updater.isTrustedDownloadUrl("https://evil.example.com/flipside.apk"))

        val releaseJson = """
            {
              "tag_name": "v2.1",
              "name": "Flipside 2.1",
              "draft": false,
              "body": "Bug fixes\nFaster guide",
              "html_url": "https://github.com/ShalalaX/flipside/releases/tag/v2.1",
              "assets": [
                {
                  "name": "notes.txt",
                  "size": 120,
                  "browser_download_url": "https://github.com/ShalalaX/flipside/releases/download/v2.1/notes.txt"
                },
                {
                  "name": "flipside-release.apk",
                  "size": 49000000,
                  "digest": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                  "browser_download_url": "https://github.com/ShalalaX/flipside/releases/download/v2.1/flipside-release.apk"
                }
              ]
            }
        """.trimIndent()
        val parsed = Updater.parseRelease(AppJson.parseToJsonElement(releaseJson).jsonObject)
        assertNotNull(parsed)
        assertEquals("2.1", parsed!!.version)
        assertEquals("flipside-release.apk", parsed.apkName)
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", parsed.sha256)
        assertEquals("Bug fixes · Faster guide", parsed.notes)
    }
}
