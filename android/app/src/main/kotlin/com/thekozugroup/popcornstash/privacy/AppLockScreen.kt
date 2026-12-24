package com.thekozugroup.popcornstash.privacy

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.R
import com.thekozugroup.popcornstash.ui.components.PrimaryButton
import com.thekozugroup.popcornstash.ui.theme.Popcorn

/** Contains no server address, account name, poster, download name or other private content. */
@Composable
fun AppLockScreen(secure: Boolean, busy: Boolean, problem: String?, onUnlock: () -> Unit, onSetLock: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(Popcorn.colors.page).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(Popcorn.spacing.gutter),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 400.dp).fillMaxWidth()) {
            Image(painterResource(R.drawable.ic_launcher_flat), null, Modifier.size(64.dp))
            Spacer(Modifier.height(Popcorn.spacing.xl))
            Text(if (secure) "PopcornStash is locked" else "Protect your library", style = Popcorn.type.headline,
                color = Popcorn.colors.text, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Popcorn.spacing.xs))
            Text(if (secure) "Use your fingerprint or face to unlock."
                else "Set up a strong fingerprint or face unlock in Android Settings.",
                style = Popcorn.type.body, color = Popcorn.colors.textMuted)
            if (problem != null) {
                Spacer(Modifier.height(Popcorn.spacing.m))
                Text(problem, style = Popcorn.type.body, color = Popcorn.colors.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Spacer(Modifier.height(Popcorn.spacing.l))
            PrimaryButton(if (secure) "Unlock" else "Set up biometrics", if (secure) onUnlock else onSetLock,
                modifier = Modifier.fillMaxWidth(), busy = busy)
        }
    }
}
