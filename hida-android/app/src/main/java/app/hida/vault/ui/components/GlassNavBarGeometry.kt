package app.hida.vault.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import kotlin.math.abs
import kotlin.math.floor

// Where things sit in the floating glass bar (GlassNavBar). Positions along the bar are counted in slots from its left
// edge: slot 0 is the leftmost destination's place, and a lens at 1.5 sits halfway between the second and the third.
// In a right-to-left layout the first destination takes the rightmost slot.

// The sizes are those of the iPhone's own bar, a point there taken as a dp here.

/**
 * Gap between the bar and the sides of the window: a little more than a page's 16dp margin, so the bar is narrower
 * than the cards under it and reads as floating over them instead of as one more card.
 */
internal val GlassBarSideMargin = 21.dp

/** How far the bar floats above the window's bottom edge where nothing there is tapped: over a gesture handle. */
internal val GlassBarBottomGap = 21.dp

/** The widest the bar grows; a wider window centres it. */
internal val GlassBarMaxWidth = 440.dp

/** Gap between the bar and the system's navigation buttons under it. */
internal val GlassBarGap = 8.dp

/** Height with labels at the usual text size; larger text makes it taller. */
internal val GlassBarHeight = 62.dp

/** Height with the labels hidden. */
internal val GlassBarIconOnlyHeight = 56.dp

/** Space between the bar's edge and the lens. */
internal val GlassLensInset = 4.dp

/** How far the resting lens reaches past its slot on each side: neighbouring places of the lens overlap. */
internal val GlassLensOverlap = 4.dp

/** Space between the bar's edge and the first slot: at an end the lens then keeps [GlassLensInset] all round. */
internal val GlassTrackInset = GlassLensInset + GlassLensOverlap

/** Least space between the lens's edge and an icon or label inside it. */
internal val GlassItemPadding = 6.dp

internal val GlassIconSize = 26.dp

/** Space between an icon and its label. */
internal val GlassLabelGap = 1.dp

/** The slot, from the left, that [tab] sits in. Mirroring is its own inverse, so this also names the tab in a slot. */
internal fun slotOf(tab: Int, count: Int, rtl: Boolean): Int = if (rtl) count - 1 - tab else tab

/** The tab under [x], in pixels from the track's left edge; a finger past either end counts as over the end tab. */
internal fun tabAt(x: Float, trackWidth: Float, count: Int, rtl: Boolean): Int {
    val slot = if (trackWidth > 0f) floor(x / trackWidth * count).toInt().coerceIn(0, count - 1) else 0
    return slotOf(slot, count, rtl)
}

/** The lens position that rests on [tab]. */
internal fun lensPositionOf(tab: Int, count: Int, rtl: Boolean): Float = slotOf(tab, count, rtl).toFloat()

/** The lens position for a finger at [x] (pixels from the track's left edge): centred under it, never past an end. */
internal fun lensPositionForFinger(x: Float, trackWidth: Float, count: Int): Float =
    if (trackWidth > 0f) (x / trackWidth * count - 0.5f).coerceIn(0f, (count - 1).toFloat()) else 0f

/** The tab a lens at [position] settles on when it is let go: the one whose slot holds the lens's centre. */
internal fun tabUnderLens(position: Float, count: Int, rtl: Boolean): Int =
    slotOf(floor(position + 0.5f).toInt().coerceIn(0, count - 1), count, rtl)

/**
 * The tab a slide let go at [position] lands on: the one under the point the lens would coast to at [speed], in slots a
 * second. A flick carries on to the next destination and never past it, however hard; a finger that has stopped leaves
 * the lens where it is.
 */
internal fun tabAfterSlide(position: Float, speed: Float, count: Int, rtl: Boolean): Int {
    val under = floor(position + 0.5f)
    return tabUnderLens((position + speed * LensCoastSeconds).coerceIn(under - 1f, under + 1f), count, rtl)
}

/** How long a lens let go coasts at its speed: short, since one slot is all it may cover. */
private const val LensCoastSeconds = 0.05f

/**
 * How far a finger at [x] has gone past the ends of a track [trackWidth] wide, -1 to 1 and 0 between them. It resists
 * more the further the finger goes, so an end feels soft instead of dead.
 */
internal fun lensOvershoot(x: Float, trackWidth: Float, count: Int): Float {
    if (trackWidth <= 0f) return 0f
    val past = (x / trackWidth * count - 0.5f).let { it - it.coerceIn(0f, (count - 1).toFloat()) }
    return past * 0.55f / (1f + 0.55f * abs(past))
}

/** The lens's middle, in pixels from the track's left edge, for a lens at [position] on a track [trackWidth] wide. */
internal fun lensMiddle(position: Float, trackWidth: Float, count: Int): Float = (position + 0.5f) * trackWidth / count

/**
 * How far above the window's bottom edge the bar floats: clear of the system's navigation bar ([navigationInset]) where
 * that has buttons to tap ([buttons]), else at [GlassBarBottomGap], over the gesture handle as on an iPhone.
 */
internal fun glassBarBottomGap(navigationInset: Dp, buttons: Boolean): Dp =
    if (buttons) max(navigationInset + GlassBarGap, GlassBarBottomGap) else GlassBarBottomGap

/** The bar's height: room in the lens for the icon and, with [showLabels], a label [labelLineHeight] tall. */
internal fun glassBarHeight(showLabels: Boolean, labelLineHeight: Dp): Dp =
    if (!showLabels) GlassBarIconOnlyHeight
    else max(GlassBarHeight, (GlassLensInset + GlassItemPadding) * 2 + GlassIconSize + GlassLabelGap + labelLineHeight)
