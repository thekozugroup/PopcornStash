package com.thekozugroup.popcornstash.privacy

import android.app.KeyguardManager
import android.content.Context
import android.view.WindowManager
import com.thekozugroup.popcornstash.PopcornStashApplication
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PrivateActivityTest {
    class Screen : PrivateActivity() {
        var available = true
        internal var result: ((UnlockResult) -> Unit)? = null
        val cipherAttempts = mutableListOf<Boolean>()
        var current: android.os.CancellationSignal? = null
        override fun hasStrongBiometrics() = available && getSystemService(KeyguardManager::class.java).isDeviceSecure
        override fun confirmBiometric(signal: android.os.CancellationSignal, useCipher: Boolean, onResult: (UnlockResult) -> Unit) {
            cipherAttempts.add(useCipher)
            current = signal
            result = onResult
        }
    }

    private val app get() = (RuntimeEnvironment.getApplication() as PopcornStashApplication)
    private val keyguard get() = shadowOf(app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager)

    @Before fun prepare() {
        app.appLock.lock()
        keyguard.setIsDeviceSecure(true)
        keyguard.setIsDeviceLocked(false)
    }

    private fun foreground() = Robolectric.buildActivity(Screen::class.java).setup().windowFocusChanged(true)

    @Test fun waitForAFocusedWindowAndOneScanPerVisit() {
        val controller = Robolectric.buildActivity(Screen::class.java).setup()
        val screen = controller.get()
        assertNull(screen.current)
        controller.windowFocusChanged(true)
        assertNotNull(screen.current)
        controller.windowFocusChanged(false).windowFocusChanged(true)
        assertEquals(1, screen.cipherAttempts.size)
        controller.pause().stop().destroy()
    }

    @Test fun cancelledChallengeAndBackgroundCannotBypassLock() {
        val controller = foreground()
        val activity = controller.get()
        val challenge = activity.result
        assertNotNull(challenge)
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        assertFalse(app.appLock.unlocked.value)
        challenge!!(UnlockResult.Cancelled)
        assertFalse(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun onlySuccessfulBiometricsUnlocksAndReturnRequiresAnother() {
        val controller = foreground()
        val activity = controller.get()
        val challenge = activity.result
        challenge!!(UnlockResult.Verified)
        assertTrue(app.appLock.unlocked.value)
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        controller.pause().stop()
        assertFalse(app.appLock.unlocked.value)
        controller.start().resume().windowFocusChanged(true)
        assertNotSame(challenge, activity.result)
        assertEquals(2, activity.cipherAttempts.size)
        assertFalse(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun screenOffRejectsALateSuccessfulBiometricResult() {
        val controller = foreground()
        val activity = controller.get()
        val challenge = activity.result
        app.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_SCREEN_OFF))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        challenge!!(UnlockResult.Verified)
        assertFalse(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun homeHintLocksBeforeTheStopAnimationCompletes() {
        val controller = foreground()
        val activity = controller.get()
        val challenge = activity.result
        challenge!!(UnlockResult.Verified)
        assertTrue(app.appLock.unlocked.value)
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(activity, "onUserLeaveHint")
        assertFalse(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun rejectedProofExplainsWhyAnotherScanIsNeeded() {
        val controller = foreground()
        val screen = controller.get()
        screen.result!!(UnlockResult.KeyRejected)
        assertFalse(app.appLock.unlocked.value)
        val problem = screen.problem
        assertFalse("Verification failure returned silently to Unlock", problem.isNullOrBlank())
        screen.requestUnlock()
        assertEquals(listOf(false, true), screen.cipherAttempts)
        assertFalse(app.appLock.unlocked.value)
        screen.result!!(UnlockResult.Verified)
        assertNull(screen.problem)
        assertTrue(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun repeatedKeyRejectionStopsTheReplacementLoopAndStaysLocked() {
        val controller = foreground()
        val screen = controller.get()
        screen.result!!(UnlockResult.KeyRejected)
        screen.requestUnlock()
        screen.result!!(UnlockResult.KeyRejected)
        assertEquals(UnlockResult.BothKeysRejected.message, screen.problem)
        assertFalse(app.appLock.unlocked.value)
        screen.requestUnlock()
        assertEquals(listOf(false, true, false), screen.cipherAttempts)
        assertFalse(app.appLock.unlocked.value)
        screen.result!!(UnlockResult.Verified)
        assertTrue(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun anInterruptedAttemptCannotConsumeANewerRetry() {
        val controller = foreground()
        val screen = controller.get()
        val old = screen.result!!
        old(UnlockResult.Interrupted)
        assertNotNull(screen.problem)
        screen.requestUnlock()
        val retry = screen.result!!
        old(UnlockResult.Verified)
        old(UnlockResult.KeyRejected)
        assertNull(screen.problem)
        assertFalse(app.appLock.unlocked.value)
        retry(UnlockResult.Verified)
        assertTrue(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun missingCallbackReleasesBusyStateAndInvalidatesPreviousScan() {
        val controller = foreground()
        val screen = controller.get()
        val signal = screen.current!!
        val expired = screen.result!!
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(61))
        assertTrue(signal.isCanceled)
        assertNotNull(screen.problem)
        screen.requestUnlock()
        expired(UnlockResult.Verified)
        assertFalse(app.appLock.unlocked.value)
        screen.result!!(UnlockResult.Verified)
        assertTrue(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun verifiedWhileDeviceLocksRequiresFreshScanAfterUnlock() {
        val controller = foreground()
        val screen = controller.get()
        keyguard.setIsDeviceLocked(true)
        screen.result!!(UnlockResult.Verified)
        assertFalse(app.appLock.unlocked.value)
        assertEquals(UnlockResult.PhoneLocked.message, screen.problem)
        keyguard.setIsDeviceLocked(false)
        screen.requestUnlock()
        assertFalse(app.appLock.unlocked.value)
        screen.result!!(UnlockResult.Verified)
        assertTrue(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun sensorBusyDuringDismissalRechecksAvailabilityBeforeOpening() {
        val controller = foreground()
        val screen = controller.get()
        screen.available = false
        screen.result!!(UnlockResult.Verified)
        assertFalse(app.appLock.unlocked.value)
        screen.available = true
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        assertTrue(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }

    @Test fun stoppingDuringAvailabilityRecheckDiscardsProof() {
        val controller = foreground()
        val screen = controller.get()
        screen.available = false
        screen.result!!(UnlockResult.Verified)
        controller.pause().stop()
        screen.available = true
        controller.start().resume().windowFocusChanged(true)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        assertFalse(app.appLock.unlocked.value)
        assertEquals(2, screen.cipherAttempts.size)
        controller.pause().stop().destroy()
    }

    @Test fun sensorStillUnavailableKeepsAppClosed() {
        val controller = foreground()
        val screen = controller.get()
        screen.available = false
        screen.result!!(UnlockResult.Verified)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        assertFalse(app.appLock.unlocked.value)
        assertEquals(UnlockResult.SensorBusy.message, screen.problem)
        controller.pause().stop().destroy()
    }

    @Test fun missingOrUnverifiedBiometricProofNeverUnlocks() {
        val controller = foreground()
        val screen = controller.get()
        for (result in listOf(UnlockResult.MissingProof, UnlockResult.Lockout, UnlockResult.SensorBusy, UnlockResult.Blocked)) {
            screen.requestUnlock()
            screen.result!!(result)
            assertFalse(app.appLock.unlocked.value)
            assertEquals(result.message, screen.problem)
        }
        assertTrue(screen.cipherAttempts.none { it })
        controller.pause().stop().destroy()
    }

    @Test fun noDeviceLockNeverGrantsAccess() {
        keyguard.setIsDeviceSecure(false)
        val controller = foreground()
        assertNull(controller.get().result)
        assertFalse(app.appLock.unlocked.value)
        controller.pause().stop().destroy()
    }
}
