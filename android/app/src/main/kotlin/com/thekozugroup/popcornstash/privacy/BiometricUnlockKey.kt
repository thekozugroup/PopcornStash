package com.thekozugroup.popcornstash.privacy

import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.SecureRandom
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

/** The prompt must authorize this exact operation. Neither alias stores or encrypts session data. */
internal object BiometricUnlockKey {
    private const val SigningAlias = "popcornstash.biometric-unlock.sign.v2"
    private const val CipherAlias = "popcornstash.biometric-unlock.v1"
    private const val AndroidStore = "AndroidKeyStore"

    @Suppress("DEPRECATION")
    private fun KeyGenParameterSpec.Builder.biometricOnly(): KeyGenParameterSpec {
        setUserAuthenticationRequired(true)
        setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        else setUserAuthenticationValidityDurationSeconds(-1)
        return build()
    }

    fun challenge(): SignedChallenge {
        val store = KeyStore.getInstance(AndroidStore).apply { load(null) }
        try {
            val key = store.getKey(SigningAlias, null) as? PrivateKey
            val public = store.getCertificate(SigningAlias)?.publicKey
            if (key != null && public != null) return SignedChallenge(KeyPair(public, key))
        } catch (_: UnrecoverableKeyException) {
            // The old key can no longer be loaded.
        } catch (_: KeyPermanentlyInvalidatedException) {
            // A change in enrollment invalidates the old operation.
        }
        val spec = KeyGenParameterSpec.Builder(SigningAlias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .biometricOnly()
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, AndroidStore).run {
            initialize(spec)
            generateKeyPair()
        }
        return SignedChallenge(pair)
    }

    class SignedChallenge(pair: KeyPair) {
        private val nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        private val publicKey = pair.public
        val signer: Signature = Signature.getInstance("SHA256withECDSA").apply { initSign(pair.private) }
        private var consumed = false

        @Synchronized
        fun verify(returned: Signature?): Boolean {
            if (consumed || returned !== signer) return false
            consumed = true
            return checked {
                signer.update(nonce)
                val proof = signer.sign()
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(publicKey)
                    update(nonce)
                    verify(proof)
                }
            }
        }
    }

    // A separate auth-per-use operation for devices that reject signing. Never reuse a failed scan.
    fun freshCipher(): Cipher {
        val spec = KeyGenParameterSpec.Builder(CipherAlias, KeyProperties.PURPOSE_ENCRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .biometricOnly()
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, AndroidStore).run {
            init(spec)
            generateKey()
        }
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    fun verify(expected: Cipher, authenticated: Cipher?): Boolean =
        authenticated === expected && checked { expected.doFinal(byteArrayOf(1)).isNotEmpty() }

    private inline fun checked(operation: () -> Boolean): Boolean = try {
        operation()
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IllegalStateException) {
        false
    } catch (_: ProviderException) {
        false
    }

    internal class Scan(useCipher: Boolean) {
        private val signature = if (useCipher) null else challenge()
        private val cipher = if (useCipher) freshCipher() else null
        val prompt = if (signature != null) BiometricPrompt.CryptoObject(signature.signer)
            else BiometricPrompt.CryptoObject(requireNotNull(cipher))

        fun result(returned: BiometricPrompt.CryptoObject?): UnlockResult = when {
            signature != null && returned?.signature !== signature.signer -> UnlockResult.MissingProof
            cipher != null && returned?.cipher !== cipher -> UnlockResult.MissingProof
            signature != null && signature.verify(returned?.signature) -> UnlockResult.Verified
            cipher != null && verify(cipher, returned?.cipher) -> UnlockResult.Verified
            else -> UnlockResult.KeyRejected
        }
    }
}
