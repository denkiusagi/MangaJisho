package app.mangajisho.overlay

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import android.view.View

/**
 * Compose content cannot compose inside an accessibility-overlay window out
 * of the box: the window has no Activity decor view, so the view tree finds
 * no `ViewTreeLifecycleOwner` and `AbstractComposeView` refuses to create the
 * window-rooted recomposer ("ViewTreeLifecycleOwner not found" — the factory
 * roots the recomposer at the owner's lifecycle, exactly the one thing an
 * overlay window lacks).
 *
 * This is that owner: a minimal `LifecycleOwner` + `SavedStateRegistryOwner`
 * the popup sets on its Compose views. It is activated while the popup view
 * exists ([activate] before the first attach) and destroyed when the popup's
 * [DictionaryPopupView.destroy] runs, which is what cancels the window's
 * recomposer. Add/remove cycles *within* the popup's life (the screenshot
 * flows detach and re-attach the view) keep the owner RESUMED — the default
 * view-composition strategy merely disposes the composition on detach and
 * re-composes the held snapshot state on re-attach — so only a real popup
 * teardown terminates Compose.
 */
internal class OverlayComposeLifecycle : LifecycleOwner, SavedStateRegistryOwner {
    private val registryController = SavedStateRegistryController.create(this)
    private val lifecycleRegistry = LifecycleRegistry(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = registryController.savedStateRegistry

    /**
     * Marks the owner RESUMED before the Compose view attaches; [dispose]
     * must eventually run or the recomposer's scope leaks.
     */
    fun activate() {
        registryController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    /** Destroys the owner, cancelling the window-rooted recomposer. */
    fun dispose() {
        registryController.performSave(android.os.Bundle())
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
    }

    /** Sets both view-tree owners the compose machinery looks up on attach. */
    fun installOn(view: View) {
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
    }
}
