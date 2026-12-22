package com.collection.tracker.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM với khoá không xuất khỏi Android Keystore. Không ghi log bí mật. */
class KeystoreVault(private val alias: String) {
    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        return generate()
    }

    private fun generate(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    /**
     * Mã hoá; trả null nếu Keystore lỗi thay vì ném exception làm crash màn hình.
     * Khoá có thể bị vô hiệu sau đổi khoá màn hình/OTA (hay gặp trên Xiaomi/HyperOS):
     * xoá entry rồi tạo lại khoá một lần trước khi chịu thua.
     */
    @Synchronized
    fun encrypt(plain: String): String? {
        return try {
            encryptOnce(plain)
        } catch (_: Exception) {
            try {
                val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                store.deleteEntry(alias)
                encryptOnce(plain)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun encryptOnce(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        return Base64.encodeToString(iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    @Synchronized
    fun decrypt(encoded: String): String? {
        return try {
            val dot = encoded.indexOf('.')
            if (dot <= 0) return null
            val iv = Base64.decode(encoded.substring(0, dot), Base64.NO_WRAP)
            val ciphertext = Base64.decode(encoded.substring(dot + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}

/** Kho bí mật trong SharedPreferences riêng; giá trị luôn được mã hoá trước khi ghi. */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("collection_secrets", Context.MODE_PRIVATE)
    private val vault = KeystoreVault("collection_secret_vault_v1")

    /** Trả false nếu không mã hoá được (khoá Keystore lỗi); không ghi bản rõ. */
    fun saveNettruyenCookie(raw: String): Boolean {
        if (raw.isBlank()) return false
        val encrypted = vault.encrypt(raw) ?: return false
        prefs.edit().putString(COOKIE_KEY, encrypted).commit()
        return true
    }

    fun loadNettruyenCookie(): String? {
        val encrypted = prefs.getString(COOKIE_KEY, null) ?: return null
        return vault.decrypt(encrypted)?.takeIf { it.isNotBlank() }
    }

    fun clearNettruyenCookie() {
        prefs.edit().remove(COOKIE_KEY).commit()
    }

    fun putSecret(name: String, value: String): Boolean {
        val encrypted = vault.encrypt(value) ?: return false
        prefs.edit().putString(name, encrypted).commit()
        return true
    }

    fun getSecret(name: String): String? {
        val encrypted = prefs.getString(name, null) ?: return null
        return vault.decrypt(encrypted)
    }

    fun removeSecret(name: String) {
        prefs.edit().remove(name).commit()
    }

    private companion object {
        const val COOKIE_KEY = "nettruyen_cookie"
    }
}
