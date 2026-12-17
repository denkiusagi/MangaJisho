package app.mangajisho.update

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import android.util.Log
import app.mangajisho.MainActivity
import app.mangajisho.MangaJishoApp

/**
 * Transparent one-shot activity that receives the PackageInstaller status
 * callback. It exists instead of a broadcast receiver so the status is
 * delivered through an activity PendingIntent: after a successful self-update
 * Android starts this activity in the new version's process, which is then
 * allowed to launch [MainActivity] and bring the updated app back up.
 */
class UpdateInstallActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleStatus(intent)
    }

    private fun handleStatus(intent: Intent?) {
        if (intent?.action != PackageInstallerController.ACTION_INSTALL_STATUS) {
            finish()
            return
        }
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = confirmationIntent(intent)
            if (confirmation == null) {
                updateManager().onInstallLaunchFailure("The system did not provide an installer prompt.")
                finish()
                return
            }
            confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(confirmation) }
                .onFailure { error ->
                    Log.e(TAG, "Couldn't open the system installer", error)
                    updateManager().onInstallLaunchFailure(error.message)
                }
            finish()
            return
        }
        updateManager().onInstallResult(status, message)
        if (status == PackageInstaller.STATUS_SUCCESS) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        }
        finish()
    }

    private fun updateManager(): UpdateManager =
        (application as MangaJishoApp).updateManager

    private fun confirmationIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }

    private companion object {
        const val TAG = "UpdateInstall"
    }
}
