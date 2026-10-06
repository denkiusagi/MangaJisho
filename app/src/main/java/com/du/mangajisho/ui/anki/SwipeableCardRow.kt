package com.du.mangajisho.ui.anki

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.du.mangajisho.anki.AnkiSwipeAction
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far the row settles when an action is armed (confirmed swipe). */
private val RevealWidth = 132.dp

/** Drag distance past which releasing activates the action. */
private val SwipeThreshold = 56.dp

/** Gap between the sliding content edge and the revealed action glyph. */
private val ActionGap = 12.dp

/** Fling speed (per second) that activates an action even below the threshold. */
private val FlingVelocity = 420.dp

/** Rubber-band factor applied past the reveal width (and toward disabled sides). */
private const val OvershootFactor = 0.2f

private val SettleSpec: AnimationSpec<Float> =
    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

/**
 * Swipe-action row for the Anki tab, modelled on Komikku's chapter swipe.
 *
 * Each direction is independently configurable ([swipeLeftAction] /
 * [swipeRightAction]); a [AnkiSwipeAction.NONE] direction is heavily damped and
 * always springs back. Dragging reveals the action colour and glyph right at
 * the moving content edge, with rubber-band resistance past the reveal width
 * and a haptic tick the moment the threshold is crossed. Releasing past the
 * threshold either triggers the action immediately or — with [confirmDeletion]
 * — settles the row open ("armed"), where it can be confirmed with the revealed
 * button or cancelled by swiping back the other way, by tapping the row, or via
 * the revealed cancel button.
 */
@Composable
fun SwipeableCardRow(
    swipeLeftAction: AnkiSwipeAction,
    swipeRightAction: AnkiSwipeAction,
    confirmDeletion: Boolean,
    onDelete: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (armed: Boolean) -> Unit
) {
    val density = LocalDensity.current
    val revealPx = with(density) { RevealWidth.toPx() }
    val thresholdPx = with(density) { SwipeThreshold.toPx() }
    val flingPx = with(density) { FlingVelocity.toPx() }
    val gapPx = with(density) { ActionGap.toPx() }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var offset by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var armedDir by remember { mutableStateOf(0) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    val leftEnabled = swipeLeftAction == AnkiSwipeAction.DELETE
    val rightEnabled = swipeRightAction == AnkiSwipeAction.DELETE
    val dragEnabled = leftEnabled || rightEnabled || armed

    val dir = if (offset < 0f) -1 else 1
    val actionEnabled = if (dir < 0) leftEnabled else rightEnabled
    val progress = (abs(offset) / revealPx).coerceIn(0f, 1f)
    val crossed = abs(offset) >= thresholdPx
    val showAction = offset != 0f && actionEnabled

    // Theme-driven colours: a neutral container while dragging, lighting up to
    // the theme's primary container once the action is ready to fire.
    val actionColor by animateColorAsState(
        if (crossed) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        }
    )
    val iconTint = if (crossed) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val surface = MaterialTheme.colorScheme.background

    fun animateTo(target: Float, after: (() -> Unit)? = null) {
        animJob?.cancel()
        val anim = Animatable(offset)
        animJob = scope.launch {
            anim.animateTo(target, SettleSpec) { offset = value }
            after?.invoke()
        }
    }

    fun cancel() {
        armed = false
        armedDir = 0
        animateTo(0f)
    }

    fun applyResistance(proposed: Float): Float = when {
        proposed > revealPx ->
            (revealPx + (proposed - revealPx) * OvershootFactor).coerceAtMost(revealPx * 1.5f)
        proposed < -revealPx ->
            (-revealPx + (proposed + revealPx) * OvershootFactor).coerceAtLeast(-revealPx * 1.5f)
        else -> proposed
    }

    val dragState = rememberDraggableState { delta ->
        animJob?.cancel()
        val movingRight = delta > 0f
        val enabled = if (movingRight) rightEnabled else leftEnabled
        val effective = if (!enabled && !armed) delta * 0.08f else delta
        val proposed = applyResistance(offset + effective)
        // When armed, only allow pulling back toward the centre (and a little
        // past the reveal on the armed side) — never across to the other action.
        offset = if (armed) {
            if (armedDir < 0) {
                proposed.coerceIn(-revealPx * 1.5f, 0f)
            } else {
                proposed.coerceIn(0f, revealPx * 1.5f)
            }
        } else {
            proposed
        }
    }

    fun settle(velocity: Float) {
        val current = offset
        val swipeDir = if (current < 0f) -1 else 1
        val distance = abs(current)
        val enabled = if (swipeDir < 0) leftEnabled else rightEnabled
        val flung = abs(velocity) >= flingPx && sign(velocity) == swipeDir.toFloat()
        val passed = distance >= thresholdPx ||
            (enabled && flung && distance > thresholdPx * 0.25f)

        if (armed) {
            // Swiping back to the opposite side always cancels; staying on the
            // armed side keeps it open unless pulled back past the midpoint.
            if (swipeDir != armedDir || !enabled || distance < revealPx * 0.55f) {
                cancel()
            } else {
                animateTo(swipeDir * revealPx)
            }
            return
        }
        when {
            !enabled || !passed -> animateTo(0f)
            confirmDeletion -> {
                armed = true
                armedDir = swipeDir
                animateTo(swipeDir * revealPx)
            }
            else -> animateTo(swipeDir * revealPx) { onDelete() }
        }
    }

    LaunchedEffect(crossed, armed) {
        if (crossed && !armed) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
    ) {
        if (showAction) {
            // Full-size action layer. The row's height constraints are
            // unbounded inside the LazyColumn, so `fillMaxHeight` is a no-op —
            // match the parent size explicitly to keep the glyph centred, and
            // position it horizontally at the moving content edge.
            BoxWithConstraints(
                modifier = Modifier
                    .matchParentSize()
                    .background(actionColor)
            ) {
                val widthPx = constraints.maxWidth.toFloat()
                Row(
                    modifier = Modifier
                        .align(if (dir < 0) Alignment.CenterStart else Alignment.CenterEnd)
                        .offset {
                            val dx = if (dir < 0) {
                                widthPx + offset + gapPx
                            } else {
                                offset - gapPx - widthPx
                            }
                            IntOffset(dx.roundToInt(), 0)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    if (armed) {
                        if (dir < 0) {
                            SwipeActionButton(Icons.Filled.Delete, "Delete card", iconTint, onDelete)
                            SwipeActionButton(Icons.Filled.Close, "Cancel", iconTint) { cancel() }
                        } else {
                            SwipeActionButton(Icons.Filled.Close, "Cancel", iconTint) { cancel() }
                            SwipeActionButton(Icons.Filled.Delete, "Delete card", iconTint, onDelete)
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier
                                .size(28.dp)
                                .graphicsLayer {
                                    alpha = progress
                                    scaleX = 0.6f + 0.4f * progress
                                    scaleY = 0.6f + 0.4f * progress
                                }
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(offset.roundToInt(), 0) }
                .fillMaxWidth()
                .background(surface)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    enabled = dragEnabled,
                    onDragStopped = { velocity -> settle(velocity) }
                )
                .clickable { if (armed) cancel() else onClick() }
        ) {
            content(armed)
        }
    }
}

@Composable
private fun SwipeActionButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = contentDescription, tint = tint)
    }
}
