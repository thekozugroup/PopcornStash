package com.thekozugroup.popcornstash.privacy

import java.security.KeyPair
import java.security.KeyPairGenerator
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricUnlockKeyTest {
    private fun pair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

    @Test fun signatureIsBoundToOnePromptAndCannotBeReplayed() {
        val keys = pair()
        val first = BiometricUnlockKey.SignedChallenge(keys)
        val second = BiometricUnlockKey.SignedChallenge(keys)
        assertFalse(first.verify(null))
        assertFalse(first.verify(second.signer))
        assertTrue(first.verify(first.signer))
        assertFalse(first.verify(first.signer))
        assertTrue(second.verify(second.signer))
    }

    @Test fun wrongPublicKeyNeverAcceptsTheScan() {
        val challenge = BiometricUnlockKey.SignedChallenge(KeyPair(pair().public, pair().private))
        assertFalse(challenge.verify(challenge.signer))
    }

    @Test fun rejectsMissingMismatchedAndUnusableOperations() {
        val expected = Cipher.getInstance("AES/GCM/NoPadding")
        assertFalse(BiometricUnlockKey.verify(expected, null))
        assertFalse(BiometricUnlockKey.verify(expected, Cipher.getInstance("AES/GCM/NoPadding")))
        assertFalse(BiometricUnlockKey.verify(expected, expected))
    }
    @Test fun requiresTheSameUsableCipherOperation() {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, KeyGenerator.getInstance("AES").generateKey())
        assertTrue(BiometricUnlockKey.verify(cipher, cipher))
    }
}
