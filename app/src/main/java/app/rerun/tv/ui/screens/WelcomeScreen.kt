package app.rerun.tv.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rerun.tv.R
import app.rerun.tv.ui.AppViewModel
import app.rerun.tv.ui.Btn
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.RequestFocusOnce
import app.rerun.tv.ui.Route
import app.rerun.tv.ui.SafeH
import app.rerun.tv.ui.SafeV
import app.rerun.tv.ui.T

@Composable
fun WelcomeScreen(vm: AppViewModel) {
    val p = LocalPalette.current
    val fr = remember { FocusRequester() }
    Row(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = SafeH, vertical = SafeV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(R.drawable.hero),
            contentDescription = "Flipside",
            modifier = Modifier.width(400.dp).aspectRatio(16 / 9f).clip(RoundedCornerShape(18.dp)),
        )
        Spacer(Modifier.width(48.dp))
        Column(Modifier.weight(1f)) {
            T("Your Jellyfin library, on the air.", 30f, weight = FontWeight.Black, maxLines = 2)
            Spacer(Modifier.height(10.dp))
            T(
                "Flipside deals your movies, shows and music into cable-style channels with a program guide. " +
                    "Flip around, land on something halfway through, and stay a while.",
                16f, color = p.dim, maxLines = 4,
            )
            Spacer(Modifier.height(26.dp))
            Btn("Connect to Jellyfin", { vm.go(Route.Setup) }, primary = true, focusRequester = fr)
            Spacer(Modifier.height(12.dp))
            Btn("Try the demo channels", {
                vm.addDemo()
                vm.resetTo(Route.Home)
            })
            Spacer(Modifier.height(10.dp))
            T("The demo streams public-domain films and TV from the Internet Archive.", 12f, color = p.dim, maxLines = 2)
        }
    }
    RequestFocusOnce(fr)
}
