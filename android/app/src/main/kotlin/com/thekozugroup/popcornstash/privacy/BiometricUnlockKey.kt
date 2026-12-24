package com.thekozugroup.popcornstash.privacy

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Each unlock requires a fresh Keystore operation; device credentials cannot authorize it. */
internal object BiometricUnlockKey {
    private const val Alias = "popcornstash.biometric-unlock.v1"

    @Suppress("DEPRECATION")
    fun newCipher(replace: Boolean = false): Cipher {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        fun create(): SecretKey {
            val spec = KeyGenParameterSpec.Builder(Alias, KeyProperties.PURPOSE_ENCRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
            if (Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            else spec.setUserAuthenticationValidityDurationSeconds(-1)
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(spec.build()); generateKey() }
        }
        fun operation(key: SecretKey) = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
        // Only this disposable alias proves local presence. It never protects session data.
        // Generating with the same alias replaces the old key, including its enrollment binding.
        if (!replace) {
            val existing = try {
                store.getKey(Alias, null) as? SecretKey
            } catch (_: UnrecoverableKeyException) { null }
            if (existing != null) {
                try {
                    return operation(existing)
                } catch (_: KeyPermanentlyInvalidatedException) {
                    // Enrollment changed. Discard the failed operation as well as the key.
                }
            }
        }
        return operation(create())
    }

    fun verify(expected: Cipher, authenticated: Cipher?): Boolean {
        if (authenticated !== expected) return false
        return try {
            expected.doFinal(byteArrayOf(1)).isNotEmpty()
        } catch (_: java.security.GeneralSecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        } catch (_: java.security.ProviderException) {
            false
        }
    }
}
