package com.du.mangajisho.anki

import android.util.Log

/**
 * Log facade for anki code that also runs on the JVM (unit tests), where
 * `android.util.Log` is an unimplemented stub that throws. On device it
 * logs normally; on the JVM the calls are dropped.
 */
internal object AnkiLog {
    fun d(tag: String, message: String) {
        runCatching { Log.d(tag, message) }
    }

    fun w(tag: String, message: String, e: Throwable? = null) {
        runCatching {
            if (e == null) Log.w(tag, message) else Log.w(tag, message, e)
        }
    }
}
