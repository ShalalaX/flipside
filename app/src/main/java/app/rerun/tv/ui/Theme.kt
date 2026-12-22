package app.rerun.tv.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rerun.tv.data.ThemeId

@Immutable
data class Palette(
    val id: ThemeId,
    val name: String,
    val bg: Color,
    val panel: Color,
    val panelHi: Color,
    val block: Color,
    val blockText: Color,
    val focus: Color,
    val focusText: Color,
    val tuned: Color,
    val accent: Color,
    val text: Color,
    val dim: Color,
    val line: Color,
    val font: FontFamily,
    val caps: Boolean,
    val corner: Dp,
)

object Palettes {
    val midnight = Palette(
        id = ThemeId.MIDNIGHT, name = "Midnight",
        bg = Color(0xFF0B0F17), panel = Color(0xFF131A25), panelHi = Color(0xFF1E2735),
        block = Color(0xFF1B2433), blockText = Color(0xFFDCE3EE),
        focus = Color(0xFFF2A541), focusText = Color(0xFF1A1020),
        tuned = Color(0xFF58D6BE), accent = Color(0xFFF2A541),
        text = Color(0xFFE8ECF2), dim = Color(0xFF8D97A8), line = Color(0xFF263042),
        font = FontFamily.SansSerif, caps = false, corner = 6.dp,
    )
    val phosphor = Palette(
        id = ThemeId.PHOSPHOR, name = "Phosphor",
        bg = Color(0xFF020702), panel = Color(0xFF051108), panelHi = Color(0xFF0B1F10),
        block = Color(0xFF0A1C0F), blockText = Color(0xFF8DF5A6),
        focus = Color(0xFF7CFF9B), focusText = Color(0xFF021004),
        tuned = Color(0xFFFFC857), accent = Color(0xFF7CFF9B),
        text = Color(0xFF9CFFB3), dim = Color(0xFF3E8F55), line = Color(0xFF123A1C),
        font = FontFamily.Monospace, caps = true, corner = 0.dp,
    )
    val woodPanel = Palette(
        id = ThemeId.WOOD_PANEL, name = "Wood Panel",
        bg = Color(0xFF23150D), panel = Color(0xFF341F12), panelHi = Color(0xFF4A2D19),
        block = Color(0xFF5A361D), blockText = Color(0xFFF7E8CF),
        focus = Color(0xFFF4C95D), focusText = Color(0xFF2A1608),
        tuned = Color(0xFFFF8A4C), accent = Color(0xFFF4C95D),
        text = Color(0xFFF7E8CF), dim = Color(0xFFBFA382), line = Color(0xFF5E3B22),
        font = FontFamily.Serif, caps = false, corner = 12.dp,
    )

    val all = listOf(midnight, phosphor, woodPanel)
    fun of(id: ThemeId) = all.firstOrNull { it.id == id } ?: midnight
}

val LocalPalette = staticCompositionLocalOf { Palettes.midnight }
val LocalTextScale = staticCompositionLocalOf { 1f }

/** The style [T] uses, for text that's painted directly instead of composed. */
fun textStyle(p: Palette, size: Float, scale: Float, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontSize = (size * scale).sp,
    fontFamily = p.font,
    fontWeight = weight,
    letterSpacing = if (p.caps) 0.06.sp else 0.sp,
    lineHeight = (size * scale * 1.3f).sp,
)

/** Themed text. Sizes are in sp before the user's text-size setting is applied. */
@Composable
fun T(
    text: String,
    size: Float,
    modifier: Modifier = Modifier,
    color: Color = LocalPalette.current.text,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    align: TextAlign = TextAlign.Start,
    caps: Boolean? = null,
) {
    val p = LocalPalette.current
    val upper = caps ?: p.caps
    BasicText(
        text = if (upper) text.uppercase() else text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = (size * LocalTextScale.current).sp,
            fontFamily = p.font,
            fontWeight = weight,
            textAlign = align,
            letterSpacing = if (upper) 0.06.sp else 0.sp,
            lineHeight = (size * LocalTextScale.current * 1.3f).sp,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
