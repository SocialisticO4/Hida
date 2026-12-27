package app.hida.vault.ui.screens.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.util.lerp
import app.hida.vault.BuildConfig
import app.hida.vault.ui.components.GroupPosition
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.MarkShapes
import app.hida.vault.ui.components.RowIcon
import app.hida.vault.ui.components.SegmentedGroup
import app.hida.vault.ui.components.SettingRow
import app.hida.vault.ui.components.VaultMark
import app.hida.vault.ui.components.segmentShapes
import app.hida.vault.ui.theme.GroupGap
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.theme.LocalTitleFaces
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.segmentContainerColor
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * What Hida is and what it promises. The mark and the name stand on the bare page, larger than anything else in
 * Settings; under them the three things worth knowing about a vault, each a row that can be read by its first line.
 */
@Composable
internal fun AboutPage(secretNoun: String, onBack: () -> Unit, onLicences: () -> Unit, onHelp: () -> Unit, onPrivacy: () -> Unit) {
    SettingsPage("About", onBack = onBack) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < SideBySide) {
                Column(verticalArrangement = Arrangement.spacedBy(GroupGap), horizontalAlignment = Alignment.CenterHorizontally) {
                    AboutMark(Modifier.padding(top = 8.dp, bottom = 12.dp))
                    AboutRows(secretNoun, onLicences, onHelp, onPrivacy)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(GroupGap)) {
                    AboutMark(Modifier.weight(2f))
                    Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(GroupGap)) {
                        AboutRows(secretNoun, onLicences, onHelp, onPrivacy)
                    }
                }
            }
        }
    }
}

/** From this width on, a phone on its side or a tablet, the mark stands beside the rows. */
private val SideBySide = 560.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AboutMark(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        DialMark(152.dp)
        Text(
            "Hida",
            // As a page's title is when it is pulled all the way out; letters this large and wide stand closer together.
            style = MaterialTheme.typography.displayMedium.copy(
                fontFamily = LocalTitleFaces.current.last(), fontWeight = FontWeight.Medium, letterSpacing = (-0.02).em,
            ),
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 20.dp).semantics { heading() },
        )
        Text(
            "Version ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun AboutRows(secretNoun: String, onLicences: () -> Unit, onHelp: () -> Unit, onPrivacy: () -> Unit) {
    SegmentedGroup {
        item { FactRow(it, "Every file is encrypted", "256-bit key, kept on this phone.") { RowIcon(HidaIcons.Lock, IconHue.Green) } }
        item { FactRow(it, "Your files stay here", "No uploads, accounts or tracking.") { RowIcon(HidaIcons.PhonelinkLock, IconHue.Blue) } }
        item { FactRow(it, "Keep your $secretNoun safe", "A forgotten $secretNoun can’t be reset.") { RowIcon(HidaIcons.Key, IconHue.Orange) } }
    }
    SegmentedGroup {
        item { SettingRow(it, HidaIcons.CalcHelp, "Calculator help", onHelp, hue = IconHue.Violet, opens = true) }
        item { SettingRow(it, HidaIcons.PrivacyTip, "Privacy", onPrivacy, hue = IconHue.Pink, opens = true) }
        item { SettingRow(it, HidaIcons.Description, "Licences", onLicences, hue = IconHue.Teal, opens = true) }
    }
}

/** A row that only says something: it looks like the rows round it, and does not answer to a finger. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FactRow(position: GroupPosition, title: String, text: String, leading: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = segmentShapes(position).shape, color = segmentContainerColor, modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }) {
        Row(
            Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Hida's mark as the dial of a safe. A finger drawn across it turns it, with a tick for every notch, and let go it
 * coasts to a stop; a tap gives it its next shape. Up and down belong to the page, so it scrolls from here as from
 * anywhere else. Left alone it is still: it draws no frame that nobody asked for.
 *
 * Only for the hand and the eye, so screen readers are not told of it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DialMark(size: Dp, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    var angle by remember { mutableFloatStateOf(0f) }
    var coasting by remember { mutableStateOf<Job?>(null) }
    var held by remember { mutableStateOf(false) }
    val press = animateFloatAsState(if (held) 1f else 0f, motion.fastSpatialSpec(), label = "press")
    var shape by remember { mutableIntStateOf(0) }
    val stage = remember { Animatable(0f) }
    val morph = motion.slowSpatialSpec<Float>()

    VaultMark(
        size,
        modifier
            .graphicsLayer {
                scaleX = lerp(1f, PressedScale, press.value)
                scaleY = scaleX
            }
            .pointerInput(haptics) {
                val middle = Offset(this.size.width / 2f, this.size.height / 2f)
                // Nearer the middle than this the same way round would be a wild spin.
                val nearest = this.size.width * 0.3f
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // A hand laid on it stops it, and that is all such a tap does.
                    val stopped = coasting?.isActive == true
                    coasting?.cancel()
                    held = true
                    val speed = VelocityTracker1D(isDataDifferential = false)
                    var turning = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            if (change.changedToUp()) {
                                change.consume()
                                if (turning) {
                                    val velocity = speed.calculateVelocity().coerceIn(-FastestTurn, FastestTurn)
                                    coasting = scope.launch { animateDecay(angle, velocity, Coast) { value, _ -> angle = value } }
                                } else if (!stopped) {
                                    haptics.select()
                                    shape = (shape + 1) % MarkShapes.size
                                    scope.launch { stage.animateTo(shape.toFloat(), morph) }
                                }
                                break
                            }
                            if (!turning) {
                                val moved = change.position - down.position
                                if (moved.getDistance() <= viewConfiguration.touchSlop) continue
                                if (abs(moved.x) <= abs(moved.y)) break
                                turning = true
                            }
                            val step = turnOf(change.position - middle, change.positionChange(), nearest)
                            change.consume()
                            if (floor((angle + step) / Notch) != floor(angle / Notch)) haptics.select()
                            angle += step
                            speed.addDataPoint(change.uptimeMillis, angle)
                        }
                    } finally {
                        held = false
                    }
                }
            },
        stage = { stage.value },
        angle = { angle },
    )
}

/**
 * How far, in degrees, a finger at [at] (from the middle of a dial) that has just moved by [move] turns it. Only the part
 * of the move that goes round counts. Closer in than [nearest] it is taken to be that far out.
 */
internal fun turnOf(at: Offset, move: Offset, nearest: Float): Float {
    val from = at - move
    val radius = maxOf(from.getDistance(), nearest)
    return Math.toDegrees(((from.x * move.y - from.y * move.x) / (radius * radius)).toDouble()).toFloat()
}

/** One of the nine notches of the shape it opens with. */
private const val Notch = 40f
private const val PressedScale = 0.96f

/** In degrees a second. A turn thrown at full speed goes round about twice more. */
private const val FastestTurn = 1440f
private val Coast = FloatExponentialDecaySpec(frictionMultiplier = 0.5f, absVelocityThreshold = 4f)
