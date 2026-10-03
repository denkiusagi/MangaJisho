package com.du.mangajisho.ui.anki

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.du.mangajisho.anki.AnkiSwipeDirection
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Width of the revealed delete panel. */
private val ActionWidth = 132.dp

/**
 * Swipe-to-delete row for the Anki tab, modelled on Komikku's chapter
 * read/unread swipe: dragging the row aside reveals a coloured action panel at
 * the row's own position. With [confirmDeletion] the row stays highlighted
 * ("armed") with explicit delete/cancel buttons until the user confirms;
 * otherwise releasing past the threshold deletes straight away. The swipe
 * direction is user-configurable ([AnkiSwipeDirection]).
 */
@Composable
fun SwipeToDeleteCardRow(
    direction: AnkiSwipeDirection,
    confirmDeletion: Boolean,
    onDelete: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (armed: Boolean) -> Unit
) {
    val density = LocalDensity.current
    val actionWidthPx = with(density) { ActionWidth.toPx() }
    val isLeft = direction == AnkiSwipeDirection.LEFT
    val sign = if (isLeft) -1f else 1f

    var offset by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var animJob by remember { mutableStateOf<Job?>(null) }

    fun animateTo(target: Float) {
        animJob?.cancel()
        animJob = scope.launch {
            animate(offset, target, animationSpec = tween(200)) { value, _ -> offset = value }
        }
    }

    fun reset() {
        armed = false
        animateTo(0f)
    }

    Box(modifier = modifier.fillMaxWidth()) {
        // Revealed action panel (highlight, like a swiped chapter row).
        Row(
            modifier = Modifier
                .matchParentSize()
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(horizontal = 8.dp),
            horizontalArrangement = if (isLeft) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val delete: @Composable () -> Unit = {
                IconButton(onClick = {
                    reset()
                    onDelete()
                }) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "Delete card",
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
            val cancel: @Composable () -> Unit = {
                IconButton(onClick = { reset() }) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Cancel",
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
            if (armed) {
                if (isLeft) {
                    cancel()
                    delete()
                } else {
                    delete()
                    cancel()
                }
            } else {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }

        // Sliding card content.
        Box(
            modifier = Modifier
                .offset { IntOffset(offset.roundToInt(), 0) }
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(direction, armed) {
                    if (armed) return@pointerInput
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val proposed = offset + dragAmount
                            offset = if (isLeft) {
                                proposed.coerceIn(-actionWidthPx, 0f)
                            } else {
                                proposed.coerceIn(0f, actionWidthPx)
                            }
                        },
                        onDragEnd = {
                            val reached = abs(offset) >= actionWidthPx * 0.5f
                            when {
                                !reached -> animateTo(0f)
                                confirmDeletion -> {
                                    armed = true
                                    animateTo(sign * actionWidthPx)
                                }
                                else -> {
                                    onDelete()
                                    reset()
                                }
                            }
                        },
                        onDragCancel = { animateTo(if (armed) sign * actionWidthPx else 0f) }
                    )
                }
                .clickable { if (armed) reset() else onClick() }
        ) {
            content(armed)
        }
    }
}
