package com.thekozugroup.popcornstash

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.thekozugroup.popcornstash.privacy.PrivateActivity
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.auth.CredentialManagerAuthenticator
import com.thekozugroup.popcornstash.data.auth.ServerAddress
import com.thekozugroup.popcornstash.data.session.Session
import com.thekozugroup.popcornstash.data.session.SessionState
import com.thekozugroup.popcornstash.feature.downloads.DownloadsTab
import com.thekozugroup.popcornstash.feature.home.HomeRoute
import com.thekozugroup.popcornstash.feature.home.HomeTab
import com.thekozugroup.popcornstash.feature.library.FileFetcher
import com.thekozugroup.popcornstash.feature.library.LibraryServices
import com.thekozugroup.popcornstash.feature.library.connectionLost
import com.thekozugroup.popcornstash.feature.library.reconnects
import com.thekozugroup.popcornstash.feature.player.openPlayer
import com.thekozugroup.popcornstash.feature.settings.SettingsRoute
import com.thekozugroup.popcornstash.feature.settings.SettingsServices
import com.thekozugroup.popcornstash.feature.settings.SettingsTab
import com.thekozugroup.popcornstash.feature.signin.SignInFlow
import com.thekozugroup.popcornstash.feature.signin.SignInViewModel
import com.thekozugroup.popcornstash.navigation.AppShell
import com.thekozugroup.popcornstash.navigation.OpenTab
import com.thekozugroup.popcornstash.navigation.Tab
import com.thekozugroup.popcornstash.share.UploadQueue
import com.thekozugroup.popcornstash.ui.media.LocalPictures
import com.thekozugroup.popcornstash.ui.media.LocalStashImages
import com.thekozugroup.popcornstash.ui.media.Pictures
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornTheme
import com.thekozugroup.popcornstash.update.AppUpdates
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : PrivateActivity() {
    /** A tab asked for by a notification or the share sheet ([OpenTab]), until the shell shows it. */
    private var requestedTab by mutableStateOf<Tab?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) requestedTab = OpenTab.from(intent)
        val container = (application as PopcornStashApplication).container
        setPrivateContent {
            PopcornTheme {
                PopcornStashApp(container, this, requestedTab, onOpenedTab = { requestedTab = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        OpenTab.from(intent)?.let { requestedTab = it }
    }
}

/** Sign-in while nobody is signed in; the three tabs once someone is. */
@Composable
fun PopcornStashApp(container: AppContainer, activity: Activity, openTab: Tab? = null, onOpenedTab: () -> Unit = {}) {
    val state by container.sessions.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openUrl: (String) -> Unit = { url ->
        // The browser has its own sign-in; the app's token is never handed to it.
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, url.toUri())
    }
    when (val current = state) {
        SessionState.Restoring -> Box(Modifier.fillMaxSize().background(Popcorn.colors.page))
        is SessionState.SignedOut -> {
            val model: SignInViewModel = viewModel(
                key = "sign-in ${current.generation}",
                factory = viewModelFactory {
                    initializer { SignInViewModel(container.signInDependencies(), current.lastServer, current.notice) }
                },
            )
            SignInFlow(model.controller, openUrl, passkeys = { CredentialManagerAuthenticator(activity) })
        }
        is SessionState.SignedIn -> key(current.session.id) {
            val scope = rememberCoroutineScope()
            SignedInApp(
                session = current.session,
                ui = container.sessionUi(current.session),
                uploads = container.uploads,
                updates = container.updates,
                openUrl = openUrl,
                onSignOut = { scope.launch { container.sessions.signOut() } },
                openTab = openTab,
                onOpenedTab = onOpenedTab,
            )
        }
    }
}

/** The three tabs for [session]; everything here is made again for the next person. */
@Composable
fun SignedInApp(
    session: Session,
    ui: SessionUi,
    uploads: UploadQueue,
    openUrl: (String) -> Unit,
    onSignOut: () -> Unit,
    updates: AppUpdates? = null,
    openTab: Tab? = null,
    onOpenedTab: () -> Unit = {},
) {
    val user by session.user.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val library = remember(session, ui) {
        LibraryServices(
            api = session.api,
            data = session.data,
            events = session.events.events,
            reconnects = session.events.status.reconnects(),
            files = FileFetcher(session.http),
            openedDir = File(context.cacheDir, "opened"),
            pages = ui.pages,
            connectionLost = session.events.status.connectionLost(),
        )
    }
    val readyToImport by session.data.readyToImport.collectAsStateWithLifecycle()
    val settings = remember(session, ui) { SettingsServices(session.api, session.data, ui.pages) }
    var version by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(session) {
        session.data.refreshHome()
        version = try {
            session.api.health().version
        } catch (_: ApiException) {
            null
        }
    }
    val pictures = remember(session) { Pictures(session.server) }
    val uploadsRunning by uploads.progress.collectAsStateWithLifecycle()
    // One tab asking for a page of another, and the tab a notification or the share sheet asked for.
    val requests = remember { TabRequests() }
    LaunchedEffect(openTab) {
        if (openTab != null) {
            requests.showTab(openTab)
            onOpenedTab()
        }
    }
    CompositionLocalProvider(LocalStashImages provides ui.images, LocalPictures provides pictures) {
        AppShell(readyToImport = readyToImport.toInt(), openTab = requests.tab, onOpenedTab = requests::tabShown) { page ->
            when (page.tab) {
                Tab.Downloads -> DownloadsTab(
                    page = page,
                    session = session,
                    uploads = uploads,
                    openUrl = openUrl,
                    onManageInbox = { requests.openHome(HomeRoute.InboxFiles) },
                    // "In Kids" opens the library in Home; "In Other files", Other files.
                    onOpenPlace = { place ->
                        requests.openHome(place.libraryId?.let { HomeRoute.Library(it, place.name, place.icon.orEmpty()) } ?: HomeRoute.OtherFiles)
                    },
                )
                Tab.Home -> HomeTab(
                    page = page,
                    services = library,
                    user = user,
                    onPlay = { itemId, fromStart -> context.openPlayer(itemId, fromStart) },
                    // "Edit library" and "Make a library" open the editor in Settings (owners).
                    onManageLibrary = { id ->
                        requests.openSettings(if (id == null) SettingsRoute.NewLibrary() else SettingsRoute.EditLibrary(id))
                    },
                    open = requests.home,
                    onOpened = requests::homeOpened,
                )
                Tab.Search -> com.thekozugroup.popcornstash.feature.library.FileBrowserScreen(
                    onSettings = page.openSettings,
                    services = library, bottomClearance = page.bottomClearance,
                    isOwner = user.role == com.thekozugroup.popcornstash.data.api.Role.Owner,
                    onOpen = { requests.openHome(HomeRoute.Item(it.id, it.title)) },
                )
                Tab.Settings -> SettingsTab(
                    page = page,
                    user = user,
                    serverDisplay = ServerAddress.display(session.server),
                    serverVersion = version,
                    onOpenWeb = { web -> openUrl(session.api.url("/${web.path}").toString()) },
                    onSignOut = onSignOut,
                    services = settings,
                    open = requests.settings,
                    onOpened = requests::settingsOpened,
                    updates = updates,
                    uploadsRunning = uploadsRunning.size,
                )
            }
        }
    }
}
