package app.mangajisho.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.io.IOException

class PackageInstallerController(private val context: Context) {

    fun canInstallPackages(): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    fun install(apk: File, beforeCommit: () -> Unit = {}) {
        if (!apk.isFile) throw IOException("The update file is missing")
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0L, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                beforeCommit()
                session.commit(installStatusIntentSender(sessionId))
                committed = true
            }
        } catch (e: Exception) {
            if (!committed) runCatching { installer.abandonSession(sessionId) }
            throw IOException("Couldn't start the installer: ${e.message ?: "unknown error"}", e)
        }
    }

    private fun installStatusIntentSender(sessionId: Int): android.content.IntentSender {
        val intent = Intent(context, UpdateInstallActivity::class.java)
            .setAction(ACTION_INSTALL_STATUS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getActivity(
            context,
            sessionId,
            intent,
            pendingIntentFlags
        )
        return pendingIntent.intentSender
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "app.mangajisho.action.UPDATE_INSTALL_STATUS"
    }
}
