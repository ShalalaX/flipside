package app.rerun.tv.ui

import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Date

/** Safe-area padding for TVs that overscan. */
val SafeH = 48.dp
val SafeV = 27.dp

fun Modifier.optionalFocusRequester(fr: FocusRequester?): Modifier = if (fr != null) this.focusRequester(fr) else this

/** Asks for focus once the node is attached; harmless if it isn't yet. */
@Composable
fun RequestFocusOnce(fr: FocusRequester, key: Any? = Unit) {
    LaunchedEffect(key) {
        repeat(5) {
            if (runCatching { fr.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(50)
        }
    }
}

@Composable
fun Btn(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    primary: Boolean = false,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, label = "btn")
    val shape = RoundedCornerShape(p.corner)
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .optionalFocusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) p.focus else if (primary) p.panelHi else p.panel, shape)
            .border(1.dp, if (focused) p.focus else if (primary) p.accent.copy(alpha = 0.6f) else p.line, shape)
            .padding(horizontal = if (small) 14.dp else 24.dp, vertical = if (small) 7.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(label, if (small) 13f else 16f, color = if (focused) p.focusText else p.text, weight = FontWeight.SemiBold)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    T(text, 13f, modifier.padding(top = 18.dp, bottom = 6.dp), color = p.accent, weight = FontWeight.Bold, caps = true)
}

/**
 * A settings-style row: label on the left, value on the right. Select cycles the value;
 * when [onLeft]/[onRight] are given, the arrow keys step it.
 */
@Composable
fun OptionRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    focusRequester: FocusRequester? = null,
    swatch: Color? = null,
    onLeft: (() -> Unit)? = null,
    onRight: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
    onClick: () -> Unit = {},
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(p.corner)
    Row(
        modifier
            .fillMaxWidth()
            .optionalFocusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key.nativeKeyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> onLeft?.let { it(); true } ?: false
                    KeyEvent.KEYCODE_DPAD_RIGHT -> onRight?.let { it(); true } ?: false
                    else -> false
                }
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) p.focus else p.panel, shape)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (swatch != null) {
            Box(Modifier.size(16.dp, 28.dp).background(swatch, RoundedCornerShape(4.dp)))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            T(label, 16f, color = if (focused) p.focusText else p.text, weight = FontWeight.SemiBold)
            if (hint != null) T(hint, 12f, color = if (focused) p.focusText.copy(alpha = 0.75f) else p.dim, maxLines = 2)
        }
        Spacer(Modifier.width(16.dp))
        val arrows = focused && (onLeft != null || onRight != null)
        T(if (arrows) "‹  $value  ›" else value, 15f, color = if (focused) p.focusText else p.accent, weight = FontWeight.SemiBold)
    }
}

@Composable
fun TextInput(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    focusRequester: FocusRequester? = null,
    onDone: () -> Unit = {},
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(p.corner)
    Column(modifier) {
        T(label, 13f, color = p.dim, modifier = Modifier.padding(bottom = 4.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = p.text, fontSize = (18 * LocalTextScale.current).sp, fontFamily = p.font),
            cursorBrush = SolidColor(p.accent),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType, imeAction = imeAction, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onAny = { onDone() }),
            modifier = Modifier
                .fillMaxWidth()
                .optionalFocusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused }
                .background(p.panel, shape)
                .border(2.dp, if (focused) p.focus else p.line, shape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty() && placeholder.isNotEmpty()) T(placeholder, 18f, color = p.dim.copy(alpha = 0.6f))
                    inner()
                }
            },
        )
    }
}

@Composable
fun ScreenFrame(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = SafeH, vertical = SafeV),
    ) {
        T(title, 30f, weight = FontWeight.Bold)
        if (subtitle != null) T(subtitle, 15f, color = p.dim, maxLines = 2, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
fun ErrorText(message: String?) {
    if (message == null) return
    T(message, 14f, color = Color(0xFFFF7A6B), maxLines = 3, modifier = Modifier.padding(top = 8.dp))
}

@Composable
fun ButtonRow(content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

// ---------- Time formatting ----------

class TimeFmt(private val tf: java.text.DateFormat) {
    fun time(ms: Long): String = tf.format(Date(ms))

    companion object {
        fun duration(ms: Long): String {
            val totalMin = ((ms + 30_000) / 60_000).toInt()
            val h = totalMin / 60
            val m = totalMin % 60
            return when {
                h == 0 -> "${m}m"
                m == 0 -> "${h}h"
                else -> "${h}h ${m}m"
            }
        }

        fun countdown(ms: Long): String {
            val s = (ms.coerceAtLeast(0) + 999) / 1000
            val h = s / 3600
            val m = (s % 3600) / 60
            val sec = s % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
        }
    }
}

@Composable
fun rememberTimeFmt(): TimeFmt {
    val ctx = LocalContext.current
    return remember { TimeFmt(android.text.format.DateFormat.getTimeFormat(ctx)) }
}

/** Fills the parent; useful as an opaque full-screen backdrop. */
@Composable
fun Backdrop(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(color))
}
