package com.du.mangajisho.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class SideTabAccessibilityService : AccessibilityService() {
    private lateinit var windowManager: WindowManager
    private var sideTabView: SideTabView? = null
    private var sideTabParams: WindowManager.LayoutParams? = null
    private var dragBaseX: Int? = null
    private var dragBaseY: Int? = null
    private var selectionOverlayView: SelectionOverlayView? = null
    private var selectionOverlayParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = this
        if (prefs().getBoolean(KEY_SIDE_TAB, false)) {
            showSideTab()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        removeSideTab()
        dismissSelectionOverlay()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeSideTab()
        dismissSelectionOverlay()
        instance = null
        super.onDestroy()
    }

    fun setSideTabVisible(visible: Boolean) {
        if (visible) showSideTab() else removeSideTab()
    }

    fun showSelectionOverlay() {
        if (selectionOverlayView != null) return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        val view = SelectionOverlayView(this)
        view.onCancel = {
            dismissSelectionOverlay()
        }
        view.onConfirm = { rect ->
            Toast.makeText(
                this@SideTabAccessibilityService,
                "Selected ${rect.width()}x${rect.height()} at (${rect.left},${rect.top})",
                Toast.LENGTH_SHORT
            ).show()
            dismissSelectionOverlay()
        }

        try {
            windowManager.addView(view, params)
            selectionOverlayView = view
            selectionOverlayParams = params
        } catch (e: Exception) {
            // no-op: overlay window could not be created
        }
    }

    private fun dismissSelectionOverlay() {
        selectionOverlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        selectionOverlayView = null
        selectionOverlayParams = null
    }

    private fun prefs() =
        getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

    private fun showSideTab() {
        if (sideTabView != null) return

        val density = resources.displayMetrics.density
        val tabWidth = (40 * density).toInt()
        val tabHeight = (140 * density).toInt()
        val edgeOverlap = (10 * density).toInt()
        val screenWidth = screenWidth()
        val screenHeight = screenHeight()

        val prefs = prefs()
        val onRightEdge = prefs.getBoolean(KEY_SIDE_TAB_EDGE, true)
        val yFraction = prefs.getFloat(KEY_SIDE_TAB_Y, 0.5f)

        val params = WindowManager.LayoutParams(
            tabWidth,
            tabHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = edgeX(onRightEdge, screenWidth, tabWidth, edgeOverlap)
            y = ((screenHeight - tabHeight) * yFraction).toInt()
        }

        val view = SideTabView(this)
        view.onTap = {
            showSelectionOverlay()
        }
        view.onDrag = { deltaX, deltaY ->
            val baseX = dragBaseX ?: params.x.also { dragBaseX = it }
            val baseY = dragBaseY ?: params.y.also { dragBaseY = it }
            params.x = baseX + deltaX
            params.y = baseY + deltaY
            windowManager.updateViewLayout(view, params)
        }
        view.onDragEnd = {
            dragBaseX = null
            dragBaseY = null
            snapToEdge(params, screenWidth, screenHeight, tabWidth, tabHeight, edgeOverlap)
        }

        try {
            windowManager.addView(view, params)
            sideTabView = view
            sideTabParams = params
        } catch (e: Exception) {
            // no-op: overlay window could not be created
        }
    }

    private fun snapToEdge(
        params: WindowManager.LayoutParams,
        screenWidth: Int,
        screenHeight: Int,
        tabWidth: Int,
        tabHeight: Int,
        edgeOverlap: Int
    ) {
        val centerX = params.x + tabWidth / 2
        val onRightEdge = centerX >= screenWidth / 2
        val y = params.y.coerceIn(0, screenHeight - tabHeight)

        params.x = edgeX(onRightEdge, screenWidth, tabWidth, edgeOverlap)
        params.y = y

        val maxY = (screenHeight - tabHeight).coerceAtLeast(1)
        prefs().edit()
            .putBoolean(KEY_SIDE_TAB_EDGE, onRightEdge)
            .putFloat(KEY_SIDE_TAB_Y, y.toFloat() / maxY)
            .apply()

        sideTabView?.let { view ->
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    private fun edgeX(onRightEdge: Boolean, screenWidth: Int, tabWidth: Int, edgeOverlap: Int): Int {
        return if (onRightEdge) screenWidth - tabWidth + edgeOverlap else -edgeOverlap
    }

    private fun removeSideTab() {
        sideTabView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        sideTabView = null
        sideTabParams = null
        dragBaseX = null
        dragBaseY = null
    }

    private fun screenWidth(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.width
        }
    }

    private fun screenHeight(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.height
        }
    }

    companion object {
        const val PREFS_NAME = "mangajisho_prefs"
        const val KEY_SIDE_TAB = "side_tab_enabled"
        const val KEY_SIDE_TAB_EDGE = "side_tab_edge"
        const val KEY_SIDE_TAB_Y = "side_tab_y"

        var instance: SideTabAccessibilityService? = null
            private set

        fun isEnabled(context: android.content.Context): Boolean {
            val expectedComponent = android.content.ComponentName(
                context,
                SideTabAccessibilityService::class.java
            )
            val enabledServices = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = android.text.TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val componentName = splitter.next()
                if (android.content.ComponentName.unflattenFromString(componentName) == expectedComponent) {
                    return true
                }
            }
            return false
        }
    }
}