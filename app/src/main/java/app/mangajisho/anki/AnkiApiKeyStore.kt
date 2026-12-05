package app.mangajisho.anki

import android.content.Context
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Device-bound encrypted storage for the optional AnkiConnect API key.
 *
 * The ciphertext lives in `files/anki-secrets/`, which is excluded from both
 * Android Auto Backup and device transfer by the app's backup rules. The AES
 * key is non-exportable and held by Android Keystore. Settings exports never
 * contain the API key; after a restore the user can re-enter it.
 */
internal class AnkiApiKeyStore(
    context: Context,
    storageFile: File? = null,
    private val keyAlias: String = KEY_ALIAS
) {
    private val file = storageFile ?: File(File(context.filesDir, DIRECTORY_NAME), FILE_NAME)
    private val aad = "${context.packageName}:anki-connect-api-key:v$VERSION".toByteArray(Charsets.UTF_8)

    @Synchronized
    fun read(): String? {
        if (!file.isFile) return null
        return try {
            if (file.length() !in MIN_ENVELOPE_BYTES.toLong()..MAX_ENVELOPE_BYTES.toLong()) {
                throw IllegalStateException("Invalid encrypted API-key file size")
            }
            val encoded = file.readBytes()
            val input = DataInputStream(ByteArrayInputStream(encoded))
            val magic = ByteArray(MAGIC.size).also(input::readFully)
            require(magic.contentEquals(MAGIC)) { "Invalid encrypted API-key header" }
            require(input.readUnsignedByte() == VERSION) { "Unsupported encrypted API-key version" }
            val ivSize = input.readUnsignedByte()
            require(ivSize == GCM_IV_BYTES) { "Invalid encrypted API-key nonce" }
            val iv = ByteArray(ivSize).also(input::readFully)
            val ciphertext = ByteArray(input.available()).also(input::readFully)
            require(ciphertext.size in GCM_TAG_BYTES..MAX_CIPHERTEXT_BYTES) {
                "Invalid encrypted API-key payload"
            }

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, loadKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        } catch (e: Exception) {
            // Never log the key or ciphertext. A user can re-enter the key if
            // the device Keystore entry was invalidated or the file was damaged.
            Log.w(TAG, "Could not decrypt the saved AnkiConnect key", e)
            null
        }
    }

    @Synchronized
    fun write(value: String) {
        if (value.isEmpty()) {
            file.delete()
            deleteKey()
            return
        }

        val plaintext = value.toByteArray(Charsets.UTF_8)
        require(plaintext.size <= MAX_PLAINTEXT_BYTES) {
            "AnkiConnect API key exceeds the ${MAX_PLAINTEXT_BYTES}-byte limit"
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        val iv = cipher.iv
        check(iv.size == GCM_IV_BYTES) { "Unexpected Android Keystore nonce size" }

        val encoded = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.write(MAGIC)
                output.writeByte(VERSION)
                output.writeByte(iv.size)
                output.write(iv)
                output.write(ciphertext)
            }
            bytes.toByteArray()
        }
        writeAtomically(encoded)
    }

    private fun writeAtomically(bytes: ByteArray) {
        val parent = file.parentFile ?: error("API-key directory is unavailable")
        check(parent.exists() || parent.mkdirs()) { "Could not create API-key directory" }
        val temp = File(parent, "$FILE_NAME.tmp")
        FileOutputStream(temp).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
        try {
            Files.move(
                temp.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun loadKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return store.getKey(keyAlias, null) as? SecretKey
            ?: throw IllegalStateException("AnkiConnect Keystore key is missing")
    }

    private fun loadOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun deleteKey() {
        runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                .deleteEntry(keyAlias)
        }.onFailure { Log.w(TAG, "Could not remove the AnkiConnect Keystore key", it) }
    }

    private companion object {
        const val TAG = "AnkiApiKeyStore"
        const val DIRECTORY_NAME = "anki-secrets"
        const val FILE_NAME = "ankiconnect-api-key.bin"
        const val KEY_ALIAS = "app.mangajisho.ankiconnect.api-key.v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val VERSION = 1
        const val GCM_TAG_BITS = 128
        const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        const val GCM_IV_BYTES = 12
        const val MAX_PLAINTEXT_BYTES = 4096
        const val MAX_CIPHERTEXT_BYTES = MAX_PLAINTEXT_BYTES + GCM_TAG_BYTES
        const val MIN_ENVELOPE_BYTES = 4 + 1 + 1 + GCM_IV_BYTES + GCM_TAG_BYTES
        const val MAX_ENVELOPE_BYTES = 4 + 1 + 1 + GCM_IV_BYTES + MAX_CIPHERTEXT_BYTES
        val MAGIC = byteArrayOf('M'.code.toByte(), 'J'.code.toByte(), 'A'.code.toByte(), 'K'.code.toByte())
    }
}
