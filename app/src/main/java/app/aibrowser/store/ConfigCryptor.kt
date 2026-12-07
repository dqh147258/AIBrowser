package app.aibrowser.store

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class ConfigCryptor(databaseName: String) {
    private val encryptionAlias = "app.aibrowser.$databaseName.aes-gcm.v1"
    private val fingerprintAlias = "app.aibrowser.$databaseName.hmac-sha256.v1"
    private val keyStore by lazy { KeyStore.getInstance(KEYSTORE).apply { load(null) } }

    fun encrypt(domain: String, id: String, bytes: ByteArray): ByteArray = cryptography {
        val key = encryptionKey(create = true)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad(domain, id))
        val iv = cipher.iv
        if (iv.size != IV_BYTES) throw StoreException("KEY_UNAVAILABLE")
        byteArrayOf(VERSION) + iv + cipher.doFinal(bytes)
    }

    fun decrypt(domain: String, id: String, envelope: ByteArray): ByteArray {
        if (envelope.size < 1 + IV_BYTES + TAG_BITS / 8 || envelope[0] != VERSION) {
            throw StoreException("CONFIG_CORRUPT")
        }
        return cryptography {
            val key = encryptionKey(create = false)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = GCMParameterSpec(TAG_BITS, envelope, 1, IV_BYTES)
            cipher.init(Cipher.DECRYPT_MODE, key, iv)
            cipher.updateAAD(aad(domain, id))
            try {
                cipher.doFinal(envelope, 1 + IV_BYTES, envelope.size - 1 - IV_BYTES)
            } catch (_: BadPaddingException) {
                throw StoreException("CONFIG_CORRUPT")
            }
        }
    }

    fun fingerprints(nodes: List<Pair<Int, ByteArray>>): List<ByteArray> = cryptography {
        if (nodes.isEmpty()) return@cryptography emptyList()
        val key = key(fingerprintAlias, create = true) {
            generate(
                KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
                KeyGenParameterSpec.Builder(
                    fingerprintAlias,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
                )
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build(),
            )
        }
        val mac = Mac.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256).apply { init(key) }
        nodes.map { (type, content) ->
            mac.update((type ushr 24).toByte())
            mac.update((type ushr 16).toByte())
            mac.update((type ushr 8).toByte())
            mac.update(type.toByte())
            mac.doFinal(content)
        }
    }

    private fun encryptionKey(create: Boolean): SecretKey = key(encryptionAlias, create) {
        generate(
            KeyProperties.KEY_ALGORITHM_AES,
            KeyGenParameterSpec.Builder(
                encryptionAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
    }

    private fun key(alias: String, create: Boolean, generateKey: () -> SecretKey): SecretKey {
        val existing = keyStore.getKey(alias, null)
        if (existing is SecretKey) return existing
        if (!create || existing != null) throw StoreException("KEY_UNAVAILABLE")
        return generateKey()
    }

    private fun generate(algorithm: String, spec: KeyGenParameterSpec): SecretKey =
        KeyGenerator.getInstance(algorithm, KEYSTORE).run {
            init(spec)
            generateKey()
        }

    private fun aad(domain: String, id: String): ByteArray = "$domain:$VERSION:$id".encodeToByteArray()

    private inline fun <T> cryptography(block: () -> T): T {
        try {
            return block()
        } catch (_: GeneralSecurityException) {
            throw StoreException("KEY_UNAVAILABLE")
        } catch (_: IOException) {
            throw StoreException("KEY_UNAVAILABLE")
        } catch (_: ProviderException) {
            throw StoreException("KEY_UNAVAILABLE")
        }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
