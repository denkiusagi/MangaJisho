package com.du.mangajisho.ocr.models

/**
 * Runs a model download, keeping a failure from escaping.
 *
 * [ModelRepository.download] already publishes every failure as
 * [ModelStatus.Failed] so the row can show it, but it rethrows so callers can
 * react. Hosts launch it from `rememberCoroutineScope`, whose coroutines have no
 * [kotlinx.coroutines.CoroutineExceptionHandler]: an unhandled exception there
 * goes to the process' default handler and kills the app. Tapping Download with
 * no network therefore crashed instead of showing "Download failed: No internet
 * connection".
 *
 * [CancellationException] is deliberately rethrown — swallowing it would leave a
 * cancelled scope running its cleanup and hide real cancellation (leaving the
 * screen would otherwise not stop anything anyway).
 */
suspend fun guardModelDownload(block: suspend () -> Unit) {
    try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // Already recorded as ModelStatus.Failed with a user-facing message.
    }
}