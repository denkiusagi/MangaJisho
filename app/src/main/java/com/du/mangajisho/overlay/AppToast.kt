package com.du.mangajisho.overlay

import android.content.Context
import android.widget.Toast

/**
 * Single entry point for app feedback so in-app screens and the overlay service
 * show the same always-on-top chip ([ToastOverlayView]).
 *
 * When the accessibility service is connected the chip is used (it survives the
 * app being backgrounded, unlike `Toast.makeText`); otherwise it falls back to a
 * system toast, because an accessibility overlay window can only be added by the
 * connected service. Safe to call from any thread.
 */
object AppToast {
    fun show(context: Context, message: String) {
        val service = SideTabAccessibilityService.instance
        if (service != null) {
            service.showToast(message)
        } else {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}
