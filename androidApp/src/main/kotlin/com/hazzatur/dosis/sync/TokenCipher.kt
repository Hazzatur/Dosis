package com.hazzatur.dosis.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the sync token with an AndroidKeyStore AES-256-GCM key (alias [ALIAS]). The key never
 * leaves the Keystore and is not copied by backup or device-transfer, so a copied DataStore file is
 * useless elsewhere. No user authentication: sync runs while the phone is locked. No StrongBox (slow,
 * missing on many phones).
 *
 * Stored form: base64(12-byte IV ‖ ciphertext+tag). [decrypt] returns null on ANY failure (missing key
 * after a transfer, AEADBadTagException, KeyPermanentlyInvalidatedException, Keystore glitches seen on
 * some Xiaomi phones): the caller then asks the user to enter the token again.
 */
class TokenCipher {
    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.encodeToByteArray())
        return Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    }

    fun decrypt(stored: String?): String? = try {
        if (stored.isNullOrEmpty()) null
        else {
            val all = Base64.decode(stored, Base64.NO_WRAP)
            if (all.size <= IV_BYTES) null
            else {
                val key = key(create = false)
                if (key == null) null
                else {
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES))
                    cipher.doFinal(all, IV_BYTES, all.size - IV_BYTES).decodeToString()
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    /** Forget the key (disconnect / clone). Never throws. */
    fun deleteKey() {
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        val ks = keyStore()
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        const val ALIAS = "dosis_sync_token"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
