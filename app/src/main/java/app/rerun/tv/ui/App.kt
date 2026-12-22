package app.rerun.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rerun.tv.ui.guide.WorkingBar
import app.rerun.tv.ui.guide.GuideScreen
import app.rerun.tv.ui.screens.HomeScreen
import app.rerun.tv.ui.screens.LineupEditorScreen
import app.rerun.tv.ui.screens.SettingsScreen
import app.rerun.tv.ui.screens.SetupScreen
import app.rerun.tv.ui.screens.WelcomeScreen

@Composable
fun RerunApp(vm: AppViewModel) {
    val palette = Palettes.of(vm.settings.theme)
    val textScale = if (vm.settings.largeText) 1.18f else 1f
    CompositionLocalProvider(LocalPalette provides palette, LocalTextScale provides textScale) {
        Box(Modifier.fillMaxSize().background(palette.bg)) {
            BackHandler(enabled = vm.stack.size > 1) { vm.back() }
            when (val r = vm.route) {
                Route.Welcome -> WelcomeScreen(vm)
                Route.Home -> HomeScreen(vm)
                Route.Setup -> SetupScreen(vm)
                is Route.EditLineup -> key(r.id) { LineupEditorScreen(vm, r.id) }
                Route.Settings -> SettingsScreen(vm)
                is Route.Guide -> key(r.lineupId) { GuideScreen(vm, r.lineupId) }
            }
            vm.busy?.let { BusyOverlay(it) }
            vm.toast?.let { msg ->
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 36.dp)
                        .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(palette.corner))
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                ) {
                    T(msg, 15f, color = Color.White, maxLines = 2, align = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun BusyOverlay(message: String) {
    val p = LocalPalette.current
    val fr = remember { FocusRequester() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.7f))
            .focusRequester(fr)
            .onPreviewKeyEvent { true }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            T(message, 18f, Modifier.width(520.dp), color = Color.White, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 2)
            WorkingBar(Modifier.padding(vertical = 14.dp).width(160.dp).height(4.dp))
            T("This can take a minute on big libraries.", 13f, color = p.dim)
        }
    }
    RequestFocusOnce(fr)
}
