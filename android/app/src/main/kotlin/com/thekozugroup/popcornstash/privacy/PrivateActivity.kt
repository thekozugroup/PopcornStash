package com.thekozugroup.popcornstash.privacy

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.thekozugroup.popcornstash.PopcornStashApplication
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme

internal enum class UnlockResult(val message: String? = null) {
    Verified,
    Cancelled,
    KeyRejected("Android couldn’t verify the scan. Tap Unlock to try a different key."),
    BothKeysRejected("Android rejected both verification methods. Restart your phone, unlock it, then try again."),
    MissingProof("Android didn’t return a verified biometric scan. Tap Unlock to scan again."),
    Interrupted("Verification was interrupted. Tap Unlock to try again."),
    PhoneLocked("Unlock your phone first, then tap Unlock to scan again."),
    SensorBusy("The biometric sensor is busy. Wait a moment, then tap Unlock."),
    Lockout("Android has paused biometric unlock. Unlock your phone and try again later."),
    Blocked("Android blocked verification. Check your biometric settings and try again."),
    Unavailable("Biometric verification is unavailable. Check your biometrics in Settings and try again."),
}

/** Every production activity must gate its content here, including incoming shares. */
abstract class PrivateActivity : ComponentActivity() {
    protected val appLock get() = (application as PopcornStashApplication).appLock
    private val keyguard get() = getSystemService(KeyguardManager::class.java)
    private var authenticating by mutableStateOf(false)
    private var askedThisVisit = false
    private var resumed = false
    private var useCipher = false
    private var timeout: Job? = null
    private var cancellation: CancellationSignal? = null
    private var secure by mutableStateOf(false)
    internal var problem by mutableStateOf<String?>(null)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addOnUserLeaveHintListener {
            // Home can return before onStop during its animation. Close immediately.
            cancelPrompt()
            askedThisVisit = false
            appLock.lock()
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
    }

    protected fun setPrivateContent(content: @Composable () -> Unit) {
        setContent {
            val unlocked by appLock.unlocked.collectAsStateWithLifecycle()
            PrivateContent(unlocked && secure, locked = {
                PopcornTheme { AppLockScreen(secure, authenticating, problem, ::requestUnlock, ::setScreenLock) }
            }, content = content)
        }
        // This collector remains active while stopped, before Compose removes the player.
        lifecycleScope.launch {
            appLock.unlocked.collect { if (it) onPrivateUnlocked() else onPrivateLocked() }
        }
    }

    protected open fun onPrivateLocked() = Unit
    protected open fun onPrivateUnlocked() = Unit

    override fun onStart() {
        super.onStart()
        appLock.started(this)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        secure = hasStrongBiometrics()
        if (!secure || keyguard?.isDeviceLocked != false) appLock.lock()
        if (hasWindowFocus()) promptWhenReady()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) promptWhenReady()
    }

    private fun promptWhenReady() {
        // Do not start a challenge under the keyguard or during an activity transition.
        if (resumed && !askedThisVisit && !appLock.unlocked.value && keyguard?.isDeviceLocked == false) {
            requestUnlock()
        }
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onStop() {
        cancelPrompt()
        askedThisVisit = false
        appLock.stopped(this, isChangingConfigurations)
        super.onStop()
    }

    override fun onDestroy() {
        cancelPrompt()
        super.onDestroy()
    }

    private fun cancelPrompt() {
        val previous = cancellation
        cancellation = null
        timeout?.cancel()
        timeout = null
        authenticating = false
        previous?.cancel()
    }

    protected open fun hasStrongBiometrics(): Boolean = keyguard?.isDeviceSecure == true &&
        (Build.VERSION.SDK_INT < 30 || getSystemService(BiometricManager::class.java)?.canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS)

    internal fun requestUnlock() {
        if (!resumed || authenticating || appLock.unlocked.value) return
        secure = hasStrongBiometrics()
        if (!secure || keyguard?.isDeviceLocked != false) {
            problem = if (secure) UnlockResult.PhoneLocked.message else null
            appLock.lock()
            return
        }
        askedThisVisit = true
        authenticating = true
        val visit = appLock.beginAuthentication()
        val signal = CancellationSignal()
        cancellation = signal
        problem = null

        fun finish(result: UnlockResult, rechecked: Boolean = false) {
            // A visit can span multiple attempts. Never let an old callback consume a new scan.
            if (signal !== cancellation || isDestroyed) return
            val outcome = when {
                result == UnlockResult.KeyRejected && useCipher -> UnlockResult.BothKeysRejected
                result != UnlockResult.Verified -> result
                keyguard?.isDeviceLocked != false -> UnlockResult.PhoneLocked
                !hasStrongBiometrics() -> {
                    // The sensor can still be busy while the system prompt is being dismissed.
                    // Recheck availability once, with the same visit, signal and verified proof.
                    if (!rechecked) {
                        lifecycleScope.launch {
                            delay(250)
                            finish(result, rechecked = true)
                        }
                        return
                    }
                    UnlockResult.SensorBusy
                }
                !appLock.completeAuthentication(visit, this) -> UnlockResult.Interrupted
                else -> UnlockResult.Verified
            }
            cancellation = null
            timeout?.cancel()
            timeout = null
            authenticating = false
            if (outcome == UnlockResult.Verified) {
                useCipher = false
                return
            }
            when (outcome) {
                UnlockResult.KeyRejected -> useCipher = true
                UnlockResult.BothKeysRejected -> useCipher = false
                else -> Unit
            }
            appLock.lock()
            problem = outcome.message
        }

        timeout = lifecycleScope.launch {
            delay(60_000)
            if (signal === cancellation) {
                finish(UnlockResult.Interrupted)
                signal.cancel()
            }
        }
        try {
            confirmBiometric(signal, useCipher) { finish(it) }
        } catch (_: java.io.IOException) {
            finish(UnlockResult.Unavailable)
        } catch (_: java.security.GeneralSecurityException) {
            finish(UnlockResult.KeyRejected)
        } catch (_: java.security.ProviderException) {
            finish(UnlockResult.KeyRejected)
        } catch (_: IllegalStateException) {
            finish(UnlockResult.Unavailable)
        } catch (_: SecurityException) {
            finish(UnlockResult.Blocked)
        }
    }

    internal open fun confirmBiometric(signal: CancellationSignal, useCipher: Boolean, onResult: (UnlockResult) -> Unit) {
        val scan = BiometricUnlockKey.Scan(useCipher)
        val builder = BiometricPrompt.Builder(this)
            .setTitle("Unlock PopcornStash")
            .setDescription("Use strong biometrics to open your private library.")
            .setNegativeButton("Cancel", mainExecutor) { _, _ -> onResult(UnlockResult.Cancelled) }
        if (Build.VERSION.SDK_INT >= 30) builder.setAllowedAuthenticators(BIOMETRIC_STRONG)
        // CryptoObject restricts Android 9/10 to Keystore-backed Class 3 biometrics too.
        builder.build().authenticate(scan.prompt, signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (signal !== cancellation) return
                val biometric = Build.VERSION.SDK_INT < 30 || result.authenticationType == BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC
                onResult(if (biometric) scan.result(result.cryptoObject) else UnlockResult.MissingProof)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onResult(when (errorCode) {
                    BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> UnlockResult.Cancelled
                    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
                    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT -> UnlockResult.Lockout
                    BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE -> UnlockResult.SensorBusy
                    BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                    BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> UnlockResult.Interrupted
                    else -> UnlockResult.Unavailable
                })
            }
        })
    }

    private fun setScreenLock() {
        try {
            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            problem = "Open your phone Settings and enroll strong biometrics, then return here."
        }
    }
}
