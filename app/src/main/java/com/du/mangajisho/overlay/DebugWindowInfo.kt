package com.du.mangajisho.overlay

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Debug-only window inspector helpers (floating debug button → bottom sheet).
 *
 * Purely additive diagnostics: only exercised when a debuggable build has the
 * inspector enabled in Settings → Debug. Reads window metadata plus the active
 * window's node tree (the service config permits retrieval; production code
 * never queries the tree).
 */
object DebugWindowInfo {
    const val MAX_DEPTH = 16
    const val MAX_NODES = 1500
    private const val TEXT_TRUNCATE = 120

    data class EventSummary(
        val timeMs: Long,
        val typeName: String,
        val packageName: String,
        val className: String,
        val text: String
    )

    fun summarize(event: AccessibilityEvent): EventSummary = EventSummary(
        timeMs = System.currentTimeMillis(),
        typeName = AccessibilityEvent.eventTypeToString(event.eventType),
        packageName = event.packageName?.toString() ?: "-",
        className = event.className?.toString() ?: "-",
        text = event.text.joinToString("; ").take(TEXT_TRUNCATE)
    )

    fun formatEvents(events: List<EventSummary>): String = buildString {
        appendLine("--- last accessibility events (${events.size}) ---")
        if (events.isEmpty()) {
            appendLine("(none yet — switch apps or open/close a window)")
        }
        for (e in events) {
            appendLine("[${e.timeMs}] ${e.typeName} pkg=${e.packageName} cls=${e.className} text=${e.text}")
        }
    }

    fun formatWindows(windows: List<AccessibilityWindowInfo>?, ownPackage: String?): String = buildString {
        appendLine("--- windows (${windows?.size ?: "unavailable"}) ---")
        if (windows.isNullOrEmpty()) {
            appendLine("(no window list — service may be disconnected)")
            return@buildString
        }
        val bounds = Rect()
        for (w in windows) {
            runCatching { w.getBoundsInScreen(bounds) }
            // Probe (and recycle) each window's own root: tells whether the
            // window exposes a node tree at all (secure windows don't).
            // Our own overlay windows are marked so the reader can tell the
            // inspector skipped itself.
            val probe = runCatching { w.root }.getOrNull()
            val hasRoot = probe != null
            val own = probe?.packageName?.toString() == ownPackage
            runCatching { probe?.recycle() }
            appendLine(
                "id=${w.id} type=${windowTypeName(w.type)} " +
                    "focused=${w.isFocused} active=${w.isActive} layer=${w.layer} hasRoot=$hasRoot own=$own bounds=$bounds"
            )
        }
    }

    fun windowTypeName(type: Int): String = when (type) {        AccessibilityWindowInfo.TYPE_APPLICATION -> "application"
        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "input_method"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "accessibility_overlay"
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "split_screen_divider"
        else -> "unknown($type)"
    }

    /** Symbolic name for common accessibility action ids (debug display only). */
    private fun actionName(id: Int): String = when (id) {
        AccessibilityNodeInfo.ACTION_FOCUS -> "FOCUS"
        AccessibilityNodeInfo.ACTION_CLEAR_FOCUS -> "CLEAR_FOCUS"
        AccessibilityNodeInfo.ACTION_SELECT -> "SELECT"
        AccessibilityNodeInfo.ACTION_CLICK -> "CLICK"
        AccessibilityNodeInfo.ACTION_LONG_CLICK -> "LONG_CLICK"
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> "SCROLL_FWD"
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> "SCROLL_BACK"
        AccessibilityNodeInfo.ACTION_COPY -> "COPY"
        AccessibilityNodeInfo.ACTION_PASTE -> "PASTE"
        AccessibilityNodeInfo.ACTION_CUT -> "CUT"
        AccessibilityNodeInfo.ACTION_SET_SELECTION -> "SET_SELECTION"
        AccessibilityNodeInfo.ACTION_EXPAND -> "EXPAND"
        AccessibilityNodeInfo.ACTION_COLLAPSE -> "COLLAPSE"
        AccessibilityNodeInfo.ACTION_DISMISS -> "DISMISS"
        AccessibilityNodeInfo.ACTION_SET_TEXT -> "SET_TEXT"
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id -> "SHOW_ON_SCREEN"
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id -> "SCROLL_TO_POS"
        else -> "id_$id"
    }

    /** Best-effort node-tree dump with depth/node caps; recycles traversed children. */
    fun dumpNode(root: AccessibilityNodeInfo, source: String): String = buildString {
        appendLine("--- active window content (via $source, pkg=${root.packageName ?: "-"}) ---")
        val stats = DumpStats()
        dumpRecursive(root, 0, intArrayOf(MAX_NODES), stats)
        appendLine(
            "[stats nodes=${stats.nodes} withText=${stats.withText} hidden=${stats.hidden} " +
                (if (stats.truncated) "TRUNCATED at $MAX_NODES nodes/depth $MAX_DEPTH" else "complete") + "]"
        )
    }

    private class DumpStats {
        var nodes = 0
        var withText = 0
        var hidden = 0
        var truncated = false
    }

    private fun StringBuilder.dumpRecursive(
        node: AccessibilityNodeInfo,
        depth: Int,
        budget: IntArray,
        stats: DumpStats
    ) {
        if (budget[0]-- <= 0 || depth > MAX_DEPTH) {
            stats.truncated = true
            return
        }
        stats.nodes++
        if (!node.isVisibleToUser) stats.hidden++
        val hasText = !node.text.isNullOrEmpty() ||
            !node.contentDescription.isNullOrEmpty() ||
            !runCatching { node.hintText }.getOrNull().isNullOrEmpty()
        if (hasText) stats.withText++
        val bounds = Rect()
        runCatching { node.getBoundsInScreen(bounds) }
        append("  ".repeat(depth.coerceAtMost(MAX_DEPTH)))
        append("${node.className ?: "-"}")
        // Text-like content: text, description, hint, tooltip, pane title,
        // state description — apps put their visible strings in different
        // slots, so dump them all.
        node.text?.takeIf { it.isNotEmpty() }?.let { append(" text=\"${it.take(TEXT_TRUNCATE)}\"") }
        node.contentDescription?.takeIf { it.isNotEmpty() }?.let { append(" desc=\"${it.take(60)}\"") }
        runCatching { node.hintText }.getOrNull()
            ?.takeIf { it.isNotEmpty() }?.let { append(" hint=\"${it.take(60)}\"") }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { node.tooltipText }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { append(" tip=\"${it.take(60)}\"") }
            runCatching { node.paneTitle }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { append(" pane=\"${it.take(60)}\"") }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { node.stateDescription }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { append(" state=\"${it.take(60)}\"") }
        }
        node.viewIdResourceName?.let { append(" id=$it") }
        val states = ArrayList<String>(6)
        if (!node.isEnabled) states.add("disabled")
        if (!node.isVisibleToUser) states.add("hidden")
        if (node.isPassword) states.add("password")
        if (node.isEditable) states.add("editable")
        if (node.isCheckable) states.add(if (node.isChecked) "checked" else "checkable")
        if (node.isScrollable) states.add("scrollable")
        if (node.isSelected) states.add("selected")
        if (states.isNotEmpty()) append(" [${states.joinToString(",")}]")
        runCatching { node.collectionItemInfo }.getOrNull()?.let {
            append(" cell=${it.rowIndex},${it.columnIndex}")
        }
        runCatching { node.rangeInfo }.getOrNull()?.let {
            append(" range=${it.current}")
        }
        val actions = node.actionList.mapNotNull { action: AccessibilityNodeInfo.AccessibilityAction ->
            actionName(action.id)
        }
        if (actions.isNotEmpty()) append(" actions=${actions.joinToString(",")}")
        appendLine(" clickable=${node.isClickable} focusable=${node.isFocusable} bounds=$bounds")
        if (depth >= MAX_DEPTH) return
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            try {
                dumpRecursive(child, depth + 1, budget, stats)
                if (budget[0] <= 0) {
                    stats.truncated = true
                    return
                }
            } finally {
                runCatching { child.recycle() }
            }
        }
    }
}
