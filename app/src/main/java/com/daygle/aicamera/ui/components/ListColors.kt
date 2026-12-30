package com.daygle.aicamera.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** The colours chosen on the server by label (`person`, `dog_bark`, `motion`), provided at the app root. */
val LocalLabelColors = compositionLocalOf<Map<String, Color>> { emptyMap() }

/** What an item's type icon or badge is drawn in. */
@Immutable
internal data class ItemColors(val container: Color, val content: Color)

/**
 * The colours for an item called after [label] in a list: a tint of the one
 * chosen for it, or the theme's colour for its type when it has none.
 */
@Composable
internal fun itemColors(label: String?, isSound: Boolean, isMotion: Boolean): ItemColors {
    val scheme = MaterialTheme.colorScheme
    val card = scheme.surfaceContainerLow
    val chosen = label?.let { LocalLabelColors.current[it] }
    if (chosen != null) return remember(chosen, card) { tinted(chosen, card) }
    return when {
        isSound -> ItemColors(scheme.tertiaryContainer, scheme.onTertiaryContainer)
        isMotion -> ItemColors(scheme.secondaryContainer, scheme.onSecondaryContainer)
        else -> ItemColors(scheme.primaryContainer, scheme.onPrimaryContainer)
    }
}

/** The chosen colours by label, for shapes drawn straight on [background] (timeline bars, small icons). */
@Composable
internal fun labelColorsOn(background: Color): Map<String, Color> {
    val chosen = LocalLabelColors.current
    return remember(chosen, background) { chosen.mapValues { (_, color) -> visibleOn(background, color, SHAPE_CONTRAST) } }
}

internal fun tinted(chosen: Color, card: Color): ItemColors {
    val container = chosen.copy(alpha = TINT).compositeOver(card)
    return ItemColors(container, visibleOn(container, chosen, TEXT_CONTRAST))
}

/**
 * [color], made only as much lighter or darker as it takes to stand out from
 * [background]: any colour can be chosen, black and white included, and it
 * has to show in both the light and the dark theme.
 */
internal fun visibleOn(background: Color, color: Color, contrast: Float): Color {
    val towards = if (contrastOf(Color.White, background) > contrastOf(Color.Black, background)) Color.White else Color.Black
    return (0..STEPS).map { lerp(color, towards, it / STEPS.toFloat()) }
        .firstOrNull { contrastOf(it, background) >= contrast } ?: towards
}

/** WCAG contrast ratio, 1 (none) to 21. */
internal fun contrastOf(a: Color, b: Color): Float {
    val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
    return (light + 0.05f) / (dark + 0.05f)
}

private const val TINT = 0.22f
private const val STEPS = 20

/** The WCAG minimums for text and for graphics. */
private const val TEXT_CONTRAST = 4.5f
private const val SHAPE_CONTRAST = 3f
