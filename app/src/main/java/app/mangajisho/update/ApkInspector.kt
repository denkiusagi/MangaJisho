package app.mangajisho.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import java.io.File
import java.security.MessageDigest

data class ApkMetadata(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    val signerDigests: Set<String>
)

class UpdateVerificationException(message: String) : Exception(message)

class ApkInspector(private val context: Context) {

    fun inspect(apk: File): ApkMetadata? {
        if (!apk.isFile) return null
        val info = runCatching { archiveInfo(apk) }.getOrNull() ?: return null
        return metadataOf(info)
    }

    fun verify(apk: File, expectedVersion: AppVersion): ApkMetadata {
        val archive = inspect(apk) ?: throw UpdateVerificationException(
            "The downloaded file isn't a valid app package."
        )
        val installedInfo = runCatching { installedInfo() }.getOrNull()
            ?: throw UpdateVerificationException("Couldn't read the installed app's version.")
        val installed = metadataOf(installedInfo)
        val expectedPackage = context.packageName
        if (archive.packageName != expectedPackage) {
            throw UpdateVerificationException("The downloaded app package doesn't match MangaJisho.")
        }
        val archiveVersion = AppVersion.parse(archive.versionName)
        if (archiveVersion == null || archiveVersion != expectedVersion) {
            throw UpdateVerificationException(
                "The downloaded app isn't the expected version (${expectedVersion.tag})."
            )
        }
        if (archive.versionCode < installed.versionCode) {
            throw UpdateVerificationException(
                "This release can't be installed over your current version."
            )
        }
        if (installed.signerDigests.isEmpty() || archive.signerDigests != installed.signerDigests) {
            throw UpdateVerificationException(
                "This update isn't signed with the same key as the installed app."
            )
        }
        return archive
    }

    private fun archiveInfo(apk: File): PackageInfo {
        return context.packageManager.getPackageArchiveInfo(apk.absolutePath, signingFlags())
            ?: throw UpdateVerificationException("The downloaded file isn't a valid app package.")
    }

    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun installedInfo(): PackageInfo {
        val flags = signingFlags()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(flags.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, flags)
        }
    }

    private fun metadataOf(info: PackageInfo): ApkMetadata {
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        return ApkMetadata(
            packageName = info.packageName,
            versionCode = versionCode,
            versionName = info.versionName,
            signerDigests = signerDigestsOf(info)
        )
    }

    private fun signerDigestsOf(info: PackageInfo): Set<String> {
        val signatures: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signing: SigningInfo? = info.signingInfo
            when {
                signing == null -> null
                signing.hasMultipleSigners() -> signing.apkContentsSigners
                else -> signing.apkContentsSigners
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        if (signatures.isNullOrEmpty()) return emptySet()
        val digest = MessageDigest.getInstance("SHA-256")
        return signatures.map { signature ->
            digest.reset()
            digest.digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}
