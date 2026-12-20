package com.ishay.summery.summarize

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.ishay.summery.BuildConfig
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.SecretStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** AES-GCM with a non-exportable Android Keystore key; "iv:ciphertext" (Base64) lives in a plain SharedPreferences file. */
@Singleton
class SecretStoreImpl @Inject constructor(
    @ApplicationContext context: Context,
) : SecretStore {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    private val keyLock = Any()

    override fun has(provider: ProviderType): Boolean = prefs.contains(prefKey(provider)) || builtIn(provider) != null

    override fun get(provider: ProviderType): String? = getUserKey(provider) ?: builtIn(provider)

    /** Key shipped in the APK (extractable; restrict and cap it in Google Cloud). A user-entered key always wins. */
    private fun builtIn(provider: ProviderType): String? =
        if (provider == ProviderType.GEMINI) unmask(BuildConfig.GEMINI_DEFAULT_KEY_MASKED).takeIf { it.isNotBlank() } else null

    private fun unmask(hex: String): String {
        val mask = KEY_MASK.toByteArray()
        val bytes = ByteArray(hex.length / 2) { i ->
            (hex.substring(i * 2, i * 2 + 2).toInt(16) xor mask[i % mask.size].toInt()).toByte()
        }
        return String(bytes)
    }

    private fun getUserKey(provider: ProviderType): String? {
        val stored = prefs.getString(prefKey(provider), null) ?: return null
        return try {
            decrypt(provider, stored)
        } catch (e: GeneralSecurityException) {
            // key was invalidated (e.g. lock screen removed); the stored secret is unrecoverable
            prefs.edit().remove(prefKey(provider)).apply()
            null
        } catch (e: IllegalArgumentException) {
            prefs.edit().remove(prefKey(provider)).apply()
            null
        }
    }

    override fun set(provider: ProviderType, key: String?) {
        val value = key?.trim().orEmpty()
        if (value.isEmpty()) {
            prefs.edit().remove(prefKey(provider)).apply()
            return
        }
        prefs.edit().putString(prefKey(provider), encrypt(provider, value)).commit()
    }

    private fun encrypt(provider: ProviderType, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(provider.name.toByteArray())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + SEPARATOR + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(provider: ProviderType, stored: String): String {
        val parts = stored.split(SEPARATOR)
        require(parts.size == 2) { "Malformed secret" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(provider.name.toByteArray())
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey = synchronized(keyLock) {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generator.generateKey()
        }
    }

    private fun prefKey(provider: ProviderType) = "key_${provider.name}"

    private companion object {
        const val KEY_MASK = "s7mm3ry-k3y-m4sk"
        const val PREFS_FILE = "summery_secrets"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "summery_secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val SEPARATOR = ":"
    }
}
