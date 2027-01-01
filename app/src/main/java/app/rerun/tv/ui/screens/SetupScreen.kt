package app.rerun.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.rerun.tv.data.Address
import app.rerun.tv.data.AuthResult
import app.rerun.tv.data.DiscoveredServer
import app.rerun.tv.data.JellyfinClient
import app.rerun.tv.data.JellyfinDiscovery
import app.rerun.tv.data.JellyfinException
import app.rerun.tv.data.PublicInfo
import app.rerun.tv.data.QuickConnectCode
import app.rerun.tv.ui.AppViewModel
import app.rerun.tv.ui.Btn
import app.rerun.tv.ui.ErrorText
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.OptionRow
import app.rerun.tv.ui.RequestFocusOnce
import app.rerun.tv.ui.Route
import app.rerun.tv.ui.ScreenFrame
import app.rerun.tv.ui.SectionHeader
import app.rerun.tv.ui.T
import app.rerun.tv.ui.TextInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface Step {
    data object Find : Step
    data class SignIn(val url: String, val info: PublicInfo, val quick: Boolean) : Step
    data class Quick(val url: String, val info: PublicInfo, val code: QuickConnectCode) : Step
    data class Finishing(val name: String) : Step
}

@Composable
fun SetupScreen(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Find) }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val deviceId = vm.settings.deviceId

    fun connect(address: String) {
        if (address.isBlank() || working) return
        scope.launch {
            working = true
            error = null
            try {
                val (client, info) = JellyfinClient.connect(address, deviceId)
                step = Step.SignIn(client.base, info, client.quickConnectEnabled())
            } catch (e: Exception) {
                error = e.message ?: "Couldn't connect."
            } finally {
                working = false
            }
        }
    }

    fun finish(url: String, info: PublicInfo, auth: AuthResult) {
        scope.launch {
            step = Step.Finishing(info.name)
            error = null
            try {
                vm.addJellyfin(url, info, auth)
                vm.resetTo(Route.Home)
                vm.showToast("Connected to ${info.name} as ${auth.userName}")
            } catch (e: Exception) {
                error = e.message ?: "Couldn't read your libraries."
                step = Step.SignIn(url, info, false)
            }
        }
    }

    BackHandler(enabled = step !is Step.Find) {
        error = null
        step = when (val s = step) {
            is Step.Quick -> Step.SignIn(s.url, s.info, true)
            else -> Step.Find
        }
    }

    val subtitle = when (val s = step) {
        Step.Find -> "Pick your server, or type its address."
        is Step.SignIn -> "Sign in to ${s.info.name}${if (s.info.version.isNotBlank()) " (Jellyfin ${s.info.version})" else ""}"
        is Step.Quick -> "Approve this TV from another device"
        is Step.Finishing -> "Almost there"
    }
    ScreenFrame("Connect to Jellyfin", subtitle) {
        when (val s = step) {
            Step.Find -> FindStep(working, ::connect)
            is Step.SignIn -> SignInStep(
                s, working,
                onPassword = { user, pw ->
                    scope.launch {
                        working = true
                        error = null
                        try {
                            val auth = JellyfinClient(s.url, deviceId).authenticate(user, pw)
                            finish(s.url, s.info, auth)
                        } catch (e: Exception) {
                            error = e.message
                        } finally {
                            working = false
                        }
                    }
                },
                onQuick = {
                    scope.launch {
                        error = null
                        try {
                            val code = JellyfinClient(s.url, deviceId).quickConnectInitiate()
                            step = Step.Quick(s.url, s.info, code)
                        } catch (e: Exception) {
                            error = e.message
                        }
                    }
                },
            )
            is Step.Quick -> QuickStep(
                s, deviceId,
                onApproved = { auth -> finish(s.url, s.info, auth) },
                onError = { error = it },
                onPassword = { step = Step.SignIn(s.url, s.info, true) },
            )
            is Step.Finishing -> T("Reading the libraries on ${s.name}…", 18f)
        }
        ErrorText(error)
    }
}

@Composable
private fun FindStep(working: Boolean, connect: (String) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var servers by remember { mutableStateOf<List<DiscoveredServer>?>(null) }
    var address by rememberSaveable { mutableStateOf("") }
    val firstFr = remember { FocusRequester() }
    val addressFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { servers = JellyfinDiscovery.discover(ctx) }

    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionHeader("On your network")
            val found = servers
            when {
                found == null -> T("Looking for Jellyfin servers…", 15f, color = p.dim)
                found.isEmpty() -> T("No servers answered. Type the address on the right instead.", 15f, color = p.dim, maxLines = 2)
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    found.forEachIndexed { i, s ->
                        OptionRow(s.name, "Connect", hint = s.address, focusRequester = if (i == 0) firstFr else null) {
                            connect(s.address)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (found != null) {
                Btn("Search again", {
                    servers = null
                    scope.launch { servers = JellyfinDiscovery.discover(ctx) }
                }, small = true)
            }
        }
        Spacer(Modifier.width(40.dp))
        Column(Modifier.weight(1f)) {
            SectionHeader("Or type the address")
            TextInput(
                "Server address", address, { address = it },
                placeholder = "192.168.1.20:8096",
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                focusRequester = addressFr,
                onDone = { connect(address) },
            )
            Spacer(Modifier.height(12.dp))
            Btn(if (working) "Connecting…" else "Connect", { connect(address) }, primary = true)
            Spacer(Modifier.height(10.dp))
            T("Find it in Jellyfin under Dashboard → Networking. Port 8096 is assumed if you leave it out.", 12f, color = p.dim, maxLines = 3)
        }
    }
    val found = servers
    if (found != null) RequestFocusOnce(if (found.isNotEmpty()) firstFr else addressFr, found.size)
}

@Composable
private fun SignInStep(
    s: Step.SignIn,
    working: Boolean,
    onPassword: (String, String) -> Unit,
    onQuick: () -> Unit,
) {
    val p = LocalPalette.current
    var user by rememberSaveable { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    val quickFr = remember { FocusRequester() }
    val userFr = remember { FocusRequester() }
    if (Address.isExposed(s.url)) {
        T(
            "This address isn't encrypted (http) and isn't on your home network, so your sign-in could be read on the way. Use an https address if your server has one, or Quick Connect.",
            14f, color = Color(0xFFFFB454), maxLines = 3, modifier = Modifier.padding(bottom = 10.dp),
        )
    }
    Row(Modifier.fillMaxWidth()) {
        if (s.quick) {
            Column(Modifier.weight(1f)) {
                SectionHeader("Quick Connect")
                T("Approve this TV from the Jellyfin app or website on your phone. No typing with the remote.", 15f, color = p.dim, maxLines = 3)
                Spacer(Modifier.height(14.dp))
                Btn("Use Quick Connect", onQuick, primary = true, focusRequester = quickFr)
            }
            Spacer(Modifier.width(40.dp))
        }
        Column(Modifier.weight(1f)) {
            SectionHeader("Username and password")
            TextInput("Username", user, { user = it }, focusRequester = userFr)
            Spacer(Modifier.height(10.dp))
            TextInput("Password", pw, { pw = it }, password = true, imeAction = ImeAction.Done, onDone = { onPassword(user, pw) })
            Spacer(Modifier.height(14.dp))
            Btn(if (working) "Signing in…" else "Sign in", { if (!working && user.isNotBlank()) onPassword(user, pw) })
        }
    }
    RequestFocusOnce(if (s.quick) quickFr else userFr)
}

@Composable
private fun QuickStep(
    s: Step.Quick,
    deviceId: String,
    onApproved: (AuthResult) -> Unit,
    onError: (String) -> Unit,
    onPassword: () -> Unit,
) {
    val p = LocalPalette.current
    val fr = remember { FocusRequester() }
    LaunchedEffect(s.code.secret) {
        val client = JellyfinClient(s.url, deviceId)
        val deadline = System.currentTimeMillis() + 10 * 60_000L
        var failures = 0
        while (System.currentTimeMillis() < deadline) {
            delay(3000)
            val ok = try {
                client.quickConnectAuthorized(s.code.secret).also { failures = 0 }
            } catch (e: JellyfinException) {
                if (e.code == 404 || e.code == 401 || ++failures >= 10) {
                    onError(if (e.code == 404) "That Quick Connect code expired. Go back to request a new one." else e.message ?: "Quick Connect failed.")
                    return@LaunchedEffect
                }
                false
            } catch (_: Exception) {
                if (++failures >= 10) {
                    onError("Lost contact with the server. Try again.")
                    return@LaunchedEffect
                }
                false
            }
            if (ok) {
                try {
                    onApproved(client.authenticateWithQuickConnect(s.code.secret))
                } catch (e: Exception) {
                    onError(e.message ?: "Quick Connect sign-in failed.")
                }
                return@LaunchedEffect
            }
        }
        onError("That Quick Connect code expired. Go back to request a new one.")
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(10.dp))
        T("Enter this code in Jellyfin", 18f, color = p.dim)
        T(s.code.code.toList().joinToString(" "), 72f, color = p.accent, weight = FontWeight.Black, modifier = Modifier.padding(vertical = 8.dp))
        T(
            "On your phone or computer, open Jellyfin, choose your profile picture → Quick Connect, and type the code. This screen carries on by itself.",
            15f, color = p.dim, maxLines = 3, modifier = Modifier.width(640.dp),
        )
        Spacer(Modifier.height(22.dp))
        Btn("Use a password instead", onPassword, focusRequester = fr)
    }
    RequestFocusOnce(fr)
}
