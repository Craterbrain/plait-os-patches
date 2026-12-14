package app.plait.listen

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal fun interface AbsKeySource {
    fun key(alias: String): SecretKey
    fun delete(alias: String) {}
}

internal class AbsSecretCodec(private val keys: AbsKeySource) {
    fun encrypt(alias: String, aad: ByteArray, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keys.key(alias))
        cipher.updateAAD(aad)
        return cipher.iv + cipher.doFinal(bytes)
    }

    fun decrypt(alias: String, aad: ByteArray, bytes: ByteArray): ByteArray {
        if (bytes.size < 28) throw IOException("Invalid credential storage.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keys.key(alias), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(aad)
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }
}

internal class AbsSecretFiles(
    private val directory: File,
    private val keys: AbsKeySource,
    private val readFile: (File) -> ByteArray = { AtomicFile(it).readFully() },
    private val writeFile: (File, ByteArray) -> Unit = ::atomicAbsWrite,
    private val deleteFile: (File) -> Unit = { AtomicFile(it).delete() },
) {
    private val codec = AbsSecretCodec(keys)
    private fun filename(server: String, type: String) = File(directory, "$server.$type")
    private fun alias(server: String, type: String) = "app.plait.listen.abs.$server.$type"
    private fun aad(server: String, type: String, endpoint: String) = "$server\n$type\n$endpoint".toByteArray()

    fun write(server: String, type: String, endpoint: String, value: String?) {
        val file = filename(server, type)
        if (value == null) {
            deleteFile(file)
            keys.delete(alias(server, type))
        } else {
            directory.mkdirs()
            writeFile(file, codec.encrypt(alias(server, type), aad(server, type, endpoint), value.toByteArray()))
        }
    }

    fun read(server: String, type: String, endpoint: String): String? {
        val file = filename(server, type)
        if (!file.exists()) return null
        return codec.decrypt(alias(server, type), aad(server, type, endpoint), readFile(file)).toString(Charsets.UTF_8)
    }

    fun wipe(server: String, endpoint: String) {
        for (type in listOf("tokens", "password", "key")) write(server, type, endpoint, null)
    }
}

internal fun atomicAbsWrite(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    val atomic = AtomicFile(file)
    val stream = atomic.startWrite()
    try {
        stream.write(bytes)
        atomic.finishWrite(stream)
    } catch (e: Exception) {
        atomic.failWrite(stream)
        throw e
    }
}

internal fun absSecrets(context: Context) = AbsSecretFiles(File(context.noBackupFilesDir, "abs-secrets"), AndroidAbsKeys)

private object AndroidAbsKeys : AbsKeySource {
    @Synchronized override fun delete(alias: String) {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }

    @Synchronized override fun key(alias: String): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias, null) as? SecretKey)?.let { return it }
        fun create(strong: Boolean): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(false).setIsStrongBoxBacked(strong).build())
            generateKey()
        }
        val key = try { create(true) } catch (_: StrongBoxUnavailableException) { create(false) }
        val info = javax.crypto.SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore")
            .getKeySpec(key, android.security.keystore.KeyInfo::class.java) as android.security.keystore.KeyInfo
        if (info.securityLevel != KeyProperties.SECURITY_LEVEL_STRONGBOX &&
            info.securityLevel != KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT
        ) {
            keys.deleteEntry(alias)
            throw IOException("Hardware-backed credential storage is unavailable.")
        }
        return key
    }
}
