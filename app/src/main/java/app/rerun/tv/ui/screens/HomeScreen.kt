package app.rerun.tv.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rerun.tv.R
import app.rerun.tv.data.AgeLevel
import app.rerun.tv.data.Lineup
import app.rerun.tv.data.ServerKind
import app.rerun.tv.ui.AppViewModel
import app.rerun.tv.ui.Btn
import app.rerun.tv.ui.LocalPalette
import app.rerun.tv.ui.RequestFocusOnce
import app.rerun.tv.ui.Route
import app.rerun.tv.ui.SafeH
import app.rerun.tv.ui.SafeV
import app.rerun.tv.ui.T
import app.rerun.tv.ui.optionalFocusRequester

@Composable
fun HomeScreen(vm: AppViewModel) {
    val p = LocalPalette.current
    val lineups = vm.data.lineups
    var selectedId by remember { mutableStateOf(vm.settings.defaultLineupId ?: lineups.firstOrNull()?.id) }
    val selected = lineups.firstOrNull { it.id == selectedId } ?: lineups.firstOrNull()
    var confirmDelete by remember { mutableStateOf(false) }
    val firstFr = remember { FocusRequester() }
    val watchFr = remember { FocusRequester() }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = SafeH, vertical = SafeV),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painterResource(R.drawable.hero), contentDescription = null,
                modifier = Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(16.dp))
            Column {
                T("Lineups", 30f, weight = FontWeight.Black)
                T("Each lineup is its own cable guide. Pick one and start flipping.", 14f, color = p.dim)
            }
            Spacer(Modifier.weight(1f))
            Btn("Add a server", { vm.go(Route.Setup) }, small = true)
            Spacer(Modifier.width(10.dp))
            Btn("Settings", { vm.go(Route.Settings) }, small = true)
        }
        Spacer(Modifier.height(18.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(vertical = 14.dp, horizontal = 8.dp),
        ) {
            itemsIndexed(lineups, key = { _, l -> l.id }) { _, l ->
                LineupCard(
                    vm, l,
                    isDefault = vm.settings.defaultLineupId == l.id,
                    focusRequester = if (l.id == selected?.id) firstFr else null,
                    below = watchFr,
                    onFocused = {
                        if (selectedId != l.id) confirmDelete = false
                        selectedId = l.id
                    },
                    onClick = { vm.go(Route.Guide(l.id)) },
                )
            }
            item(key = "new") {
                NewCard(if (lineups.isEmpty()) firstFr else null) { vm.go(Route.EditLineup(null)) }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (selected != null) {
            T(selected.name, 22f, weight = FontWeight.Bold)
            T(describe(selected), 14f, color = p.dim, maxLines = 2)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("Watch", { vm.go(Route.Guide(selected.id)) }, primary = true, focusRequester = watchFr)
                Btn("Edit", { vm.go(Route.EditLineup(selected.id)) })
                Btn("New schedule", { vm.refreshLineup(selected.id) })
                if (vm.settings.defaultLineupId != selected.id) {
                    Btn("Make default", { vm.updateSettings { it.copy(defaultLineupId = selected.id) } })
                }
                if (lineups.size > 1) {
                    Btn("◀", { vm.moveLineup(selected.id, -1) }, small = true)
                    Btn("▶", { vm.moveLineup(selected.id, +1) }, small = true)
                }
                Btn(if (confirmDelete) "Press again to delete" else "Delete", {
                    if (confirmDelete) {
                        vm.deleteLineup(selected.id)
                        confirmDelete = false
                        selectedId = vm.data.lineups.firstOrNull()?.id
                    } else {
                        confirmDelete = true
                    }
                })
            }
        }
        Spacer(Modifier.weight(1f))
        val servers = vm.data.servers.joinToString("   ·   ") {
            if (it.kind == ServerKind.JELLYFIN) "${it.name} (${it.userName})" else it.name
        }
        T("Connected: $servers", 13f, color = p.dim)
    }
    RequestFocusOnce(firstFr)
}

private fun describe(l: Lineup): String = buildString {
    append("${l.libraries.size} ${if (l.libraries.size == 1) "library" else "libraries"}")
    append(" · ${l.amount.label.lowercase()} channels")
    append(if (l.slotMinutes == 0) " · back-to-back programs" else " · programs start every ${l.slotMinutes} min")
    if (l.maxAge != AgeLevel.OFF) append(" · ${l.maxAge.label.lowercase()}")
}

@Composable
private fun LineupCard(
    vm: AppViewModel,
    l: Lineup,
    isDefault: Boolean,
    focusRequester: FocusRequester?,
    below: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, label = "card")
    val shape = RoundedCornerShape(p.corner * 2)
    val libNames = l.libraries.mapNotNull { key -> vm.data.libraries.firstOrNull { it.key == key }?.name }
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(250.dp, 140.dp)
            // Down goes to Watch, not whichever button happens to sit underneath.
            .focusProperties { down = below }
            .optionalFocusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .clip(shape)
            .background(Brush.linearGradient(listOf(p.panelHi, p.panel)))
            .border(if (focused) 3.dp else 1.dp, if (focused) p.focus else p.line, shape)
            .padding(16.dp),
    ) {
        Column {
            T(l.name, 20f, weight = FontWeight.Black, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            T(libNames.joinToString(" · "), 12f, color = p.dim, maxLines = 2)
        }
        if (isDefault) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .background(p.accent, RoundedCornerShape(p.corner))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                T("Default", 11f, color = p.focusText, weight = FontWeight.Bold)
            }
        }
        T("▶", 18f, Modifier.align(Alignment.BottomEnd), color = if (focused) p.focus else p.dim)
    }
}

@Composable
private fun NewCard(focusRequester: FocusRequester?, onClick: () -> Unit) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, label = "new")
    val shape = RoundedCornerShape(p.corner * 2)
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(180.dp, 140.dp)
            .optionalFocusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .clip(shape)
            .border(if (focused) 3.dp else 1.dp, if (focused) p.focus else p.line, shape)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            T("+", 36f, color = if (focused) p.focus else p.dim, weight = FontWeight.Light)
            T("New lineup", 15f, color = if (focused) p.text else p.dim, weight = FontWeight.SemiBold)
        }
    }
}
