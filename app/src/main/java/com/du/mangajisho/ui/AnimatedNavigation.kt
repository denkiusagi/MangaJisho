package com.du.mangajisho.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import com.du.mangajisho.MangaJishoApp
import com.du.mangajisho.ui.theme.AppearanceState
import com.du.mangajisho.ui.theme.ScreenTransition

/** Shared duration for the tab and push/pop screen transitions (ms). */
const val ScreenAnimationDurationMs = 250

/** Reads the app-scoped [AppearanceState], collected as Compose state. */
@Composable
fun rememberAppearanceState(): AppearanceState {
    val context = LocalContext.current
    val manager = remember {
        (context.applicationContext as MangaJishoApp).appearanceManager
    }
    return manager.state.collectAsState().value
}

/**
 * Komikku-style combined slide + fade used for push/pop navigation between
 * menus (settings root <-> sub-screens, card list <-> detail, ...).
 *
 * [forward] selects the direction: `true` (descending into a sub-screen) enters
 * from the right while the outgoing screen exits to the left; `false` mirrors
 * it for back navigation. The transition *style* comes from the global
 * Appearance setting, so [forward] is only consulted by
 * [ScreenTransition.SLIDE]. When animations are off the screens are swapped
 * instantly (same composition structure, so no state is lost by toggling the
 * setting).
 */
@Composable
fun <T> AnimatedScreenContent(
    targetState: T,
    forward: Boolean,
    modifier: Modifier = Modifier,
    contentKey: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    val appearance = rememberAppearanceState()
    AnimatedContent(
        targetState = targetState,
        modifier = modifier.fillMaxSize(),
        contentKey = contentKey,
        transitionSpec = {
            // Screens always fill the container (an empty state is 0x0), so the
            // default size animation would shrink/grow the content and make it
            // look like it squishes into a corner — disable it.
            screenTransitionSpec(appearance.animationsEnabled, appearance.transition, forward)
                .using(null)
        },
        label = "screenContent",
    ) { state ->
        content(state)
    }
}

/**
 * The one screen transition, shared by the bottom nav and [AnimatedScreenContent]
 * so the Appearance setting applies app-wide. [forward] is the slide direction
 * (`true` = content moves left, entering from the right); it is ignored by
 * [ScreenTransition.FADE].
 */
fun screenTransitionSpec(
    animationsEnabled: Boolean,
    transition: ScreenTransition,
    forward: Boolean,
): ContentTransform = when {
    !animationsEnabled -> EnterTransition.None togetherWith ExitTransition.None
    transition == ScreenTransition.FADE -> {
        val spec = tween<Float>(ScreenAnimationDurationMs)
        fadeIn(spec) togetherWith fadeOut(spec)
    }
    else -> {
        val direction = if (forward) 1 else -1
        val slideSpec = tween<IntOffset>(ScreenAnimationDurationMs)
        val fadeSpec = tween<Float>(ScreenAnimationDurationMs)
        (slideInHorizontally(slideSpec) { it * direction } + fadeIn(fadeSpec))
            .togetherWith(slideOutHorizontally(slideSpec) { it * -direction } + fadeOut(fadeSpec))
    }
}
