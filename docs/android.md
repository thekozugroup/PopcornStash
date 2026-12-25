# The Android app

[Install](#download-the-current-test-apk) · [Unlock help](#private-app-lock) · [Pair](#pair-with-a-code) · [Watch](#video-discovery) · [Downloads](#choose-where-a-download-goes) · [Transcoding](#transcoding) · [Updates](#updates) · [Limitations](#what-is-not-done-yet)

PopcornStash brings the videos, photos and downloads from your own server to Android 9 or later. You need a reachable [PopcornStash server](deployment.md), a secure screen lock and an enrolled strong biometric. Your phone can see the libraries your account can access. The app also contacts GitHub to [check for updates](#updates).

## What it does

Home opens first. Tap the gear at the top right for Settings. Hold a navigation icon to see its name. Downloads, Home and Search sit along the bottom on phones and on the leading edge of a wide tablet or unfolded screen. The selected icon has a filled background. Android 12 and later can blur the content behind the bar. Android 9–11 and high contrast use an opaque surface.

- **Home** resumes your videos and suggests what to watch from your collection.
- **Search** looks across the libraries you can access and Inbox. Narrow the results to a single library without retyping the query.
- **Libraries** group videos into collections. The three-dot menu switches views. Photos open in a timeline. You can zoom or save the original to your phone.
- **Downloads** lets you add a link, review torrent files, monitor transfers and import files. Share a link or files from another app to send them here. You can stop a background upload from its notification.
- **Settings** includes sign-out, the app version and updates. Owners can manage libraries, change who sees them and control [transcoding](#transcoding). Administration pages including VPN, users and Trash open in the browser with their own sign-in.

Removing a library keeps its files by default. An owner who chooses **Also remove the folder and all its files** must type the folder name. This moves the folder to recoverable Trash. Older servers reject this option.

## Download the current test APK

[Download the signed test APK](https://github.com/thekozugroup/PopcornStash/releases/download/test-build-android-207/popcornstash-debug.apk) · [Build 207 and checksum](https://github.com/thekozugroup/PopcornStash/releases/tag/test-build-android-207)

1. Download the APK and its `.sha256` file from the same GitHub release. Check the APK’s SHA-256 digest against the one in the checksum file. On a Mac, run `shasum -a 256 -c popcornstash-debug.apk.sha256` in the download folder. On Linux, use `sha256sum -c popcornstash-debug.apk.sha256`. Both should report `OK`. Stop if the values differ.
2. Open the verified APK in Files on your Android device. If prompted, allow this source to install apps only for the installation. Keep [Play Protect](https://support.google.com/googleplay/answer/2812853) enabled. If it flags the app, stop and check the release.
3. Choose **Install** for the first copy or **Update** to keep your data when upgrading a test build signed with the same key. If Android rejects the signature, keep your existing installation while you check which build you have.
4. Open the app and complete the biometric check. If you see the sign-in screen, [pair with a code](#pair-with-a-code).

**Already on build 205?** If the app closes after pairing or opening a library, install the current test APK over your existing copy. It includes the fix for loading server replies. If Home opens after you unlock, your pairing is still active.

For a USB upgrade, use `adb install -r popcornstash-debug.apk`. This prerelease requires a manual update. The in-app updater is for production-signed releases.

## Private app lock

PopcornStash requires strong biometrics on opening and after it goes into the background. PIN, password, pattern and weak biometrics cannot open the app. This applies to the main app, the player and incoming shares, including notification links. There is no switch to disable it. Enroll a strong fingerprint or face in Android Settings before continuing; phones without suitable biometrics cannot open the app. Cancelling verification keeps the app locked. Biometric data stays with Android; PopcornStash never receives or stores it. Android accepts any enrolled strong biometric and does not identify which fingerprint/person matched. Passkey providers can still request screen-lock verification separately. Server sign-in still requires a passkey or an approved pairing.

If the prompt closes and you still see **Unlock**, check the message above it.

1. Unlock the phone itself and return to the app. If Android interrupted verification, tap **Unlock** again. A prompt times out after a minute.
2. If Android could not verify the scan, tap **Unlock** and scan again. This retry uses a new encryption operation if the first signing operation failed. It still requires a fresh strong biometric.
3. If both checks failed, restart the phone, unlock it and try again. Keep the app installed to preserve your server sign-in.

Screenshots, screen recording, casting to insecure displays and Recents previews are blocked by Android's secure-window protection. Videos pause on leaving the app; picture-in-picture is disabled to keep them behind the lock. Background uploads continue. The browser opened from Settings has its own sign-in and Android/browser privacy settings.

## Sign in

Open the app and type the address you open PopcornStash at in a browser (for example `stash.example.com`). The app checks that a PopcornStash server answers there. If the server has no owner yet, finish the setup in a browser first.

### Pair with a code

Use a code if your server is private or the Android passkey provider cannot verify its domain. You need access to a browser signed in to the same server.

1. Choose **Pair with a code**. The app shows a code such as `KQ7M-2XWD`.
2. Choose **Open PopcornStash to approve**. The pairing page opens in the phone's browser with the code filled in. Sign in there if you are asked, check that the codes match and choose **Approve**. You can also approve from a computer. Open `https://<your server>/pair`, type the code under **Code on the device** and choose **Find device**, or find the request in **Settings, Devices**.
3. The app signs in by itself within a few seconds. A code lasts ten minutes.

The phone then appears by model name in **Settings → Devices**. Removing it there signs the app out. Owners who want to enable native passkeys can [connect the Android app to the server domain](#sign-in-with-a-passkey).

## Video discovery

**Continue watching** and **Suggested for you** use your local library. Open a video library for recent videos and collections grouped by download. Choose **See all** to open a collection, including videos in any nested folders. The three-dot menu switches between **Feed**, **Folder view** and **All videos**. Switching views leaves files in place. Watch history and suggestions stay on your server.

### Search and file organization

Open a library's three-dot menu and choose **Folder view**. Search or sort the folders, then open a collection to search its videos separately. Back restores your folder search, sorting and place in the list.

Inside a collection, **Show subfolders** and **Collapse subfolders** change only what you see. Owners can choose **Select videos** or **Organize files** to move items. Open **Browse files** as a member.

- **Rename folder** changes the actual folder on the server. Review the proposed changes before confirming.
- **Flatten files** gathers files under the download folder. Check the preview before choosing **Move files**. Conflicts, stale previews or active work can prevent a move.
- Watch history stays with the item. If your selection is large, narrow the search or use **Load more**.

### Photo controls

Tap the picture to show or hide controls. Pinch or double-tap to zoom, then drag to pan. TalkBack exposes zoom, reset, pan and previous or next actions. With the picture focused, use **Enter** or **Space** to toggle controls, **+** and **−** to zoom, **0** to reset and arrow keys to pan. Left and right switch pictures at normal zoom. **Page Up** and **Page Down** change pictures at any zoom.

### Portrait playback and foldable controls

Videos follow the phone’s rotation setting, including wide videos held upright. In ordinary portrait and landscape, every video stays on a full-screen fitted stage, with the title and menus at the top, play/pause over the picture and seeking at the bottom. Portrait never creates a separate control pane. Tap the seek bar to jump to that point, or drag the thumb; playback stays playing or paused as it was. Double-tap the left/right of the picture to skip back/forward 15 seconds.

On a supported foldable, partly fold the screen with the hinge horizontal. Video stays above the hinge and controls stay below it. Flattening or turning the phone keeps the current video and position. Only flex mode has persistent controls in a separate lower pane; that pane scrolls when space or larger text requires it. Ordinary controls hide after inactivity while playing. Flex detection requires the device to report a half-open horizontal hinge through Android WindowManager.

Press or drag along the seek bar to preview the time and frame. Release to jump or cancel to keep your position. Double-tapping either side jumps 15 seconds, including in the top pane on a folded phone. TalkBack also offers both jumps. Recent preview frames stay in memory while the video is open and the player is in the foreground.

### More videos

Tap **More videos** below the seek bar, or swipe up from the bottom of the player, in portrait or landscape. The drawer lists other videos in the same accessible library, excluding the current one; choosing one saves the current position and opens that video. Nothing starts automatically. Close the drawer or use system Back to return. Loading, empty and retry states stay inside the drawer.

## Choose where a download goes

“Where it goes” defaults to “Sorted automatically”. Choose any library you can see when adding a link or sharing files. Compatible files go there; other file kinds follow the server’s normal sorting rules. Uncertain files wait in Inbox with your choice suggested. A choice never changes where future automatic downloads go. If the library is hidden or deleted before sorting, normal sorting applies.

Open a completed download to see where it went. For a waiting item, check the suggested library and choose **Accept**, **Edit** or **Ignore**. **Manage Inbox** lets owners bulk-select by file type and delete unwanted files, including ignored ones. Confirmed deletions go to Trash. An owner can restore them on the web.

### Resume an upload

Android keeps the upload in **Downloads** during a connection interruption. If the server has already identified the partial upload, the app can keep trying for up to seven days from when you confirmed the share. While files are sending, **Stop** ends the batch. Completed files stay on the server.

**Finishing upload** means the server has received the file and is saving it. Keep the original. The server retries automatically. If the message persists, check free space and write permissions on the server. You can leave the app while it checks the result.

If Android loses access to a file or retries stop, check **Downloads** before sharing it again. Notifications show progress without file names.

### Review torrent files

A magnet link needs a peer to share its file list. When the list arrives, **Review torrent** opens with videos and subtitles selected by default. Payload downloads wait for confirmation.

1. Pick file types and enter optional size limits in MB or GB. A decimal point or comma works. The video filter includes legacy RM, RMVB, WMV and ASF files.
2. Use **Name filters** for words to include or exclude. In a compact window, expand **More rules**. The match uses the file and folder names, ignoring case and punctuation. Separate alternatives with commas.
3. Tap **Filter** to replace the selection across the whole torrent. Pending edits and invalid rules leave your current choices in place. Applying valid rules with no types clears all checkboxes.
4. Adjust individual files, check the selected count and total size, then tap **Start download**. If nothing matches, choose files manually.

On a short screen the count stays beside the action buttons. With a keyboard, **Filter** moves focus to the first visible match. **Find files** narrows the list without changing your choices.

### Viewing a transfer’s files

To check a slow download, open **Files and progress**. Use **Show full path** to tell similar items apart. Choose **Skip** for a file with verified but incomplete progress, or **Edit selection** for several files. If another device changes the selection, review the current list before saving again. Opening a transfer preserves its selection.

When some selected files are complete, **Finish completed** shows how many you can import. Confirming discards unfinished and skipped files. **Keep downloading** leaves the transfer running.

## Transcoding

Owners open **Settings → Transcoding** under **This server**. The Android dashboard shows current storage as a share of the original size, verified savings, live jobs and activity across video libraries. It refreshes on server events and checks every two seconds while open. If the connection drops, the last update stays visible and changes are disabled. Tap **Try again** to reconnect. If the server lacks the dashboard, update it first.

Conversion starts off. Tap a library’s switch to turn it on or off. Tap **Options** beside the library to choose **AV1** or **H.265**. Review the change before confirming. Choosing a format while conversion is off leaves it off. Turning conversion on covers existing videos and new imports. Turning it off stops work before replacement and leaves completed replacements in place.

**Only smaller, verified MKV files replace originals.** If the video already uses the selected codec, the server can copy compatible streams into Matroska (`.mkv`) without recompressing them. Re-encoding can reduce picture quality. Checks cover both full videos, frame counts, timing, streams and copied tracks. Unsupported files and failed checks keep the originals. Completed replacements cannot be undone in the app. Titles, favourites and watch progress stay with the video. Processing stays on the server and excludes unfinished downloads and seeding torrents.

Choose **More options** from the format menu or **Settings → library → Manage video conversion** for quality, processing and retries. Automatic prefers a tested GPU encoder. You can also choose GPU only or CPU only. The server can run two jobs with GPU encoding, including at most one CPU encoder. Full-video checks can use the GPU with a CPU fallback.

Activity shows conversion and verification separately. At 100% video verification, audio and file checks may still be running. **Clear finished** hides finished entries across all libraries after confirmation. Active work, verified savings and the option to retry stopped jobs remain.

If another owner changes a library name or conversion settings during your review, the current server rejects the outdated change. Refresh and review the new settings before saving again. After a failed save, the app keeps your draft and shows the explanation beside the action.

## Updates

Every new Android version is published on GitHub Releases. Builds signed with the project's production key use the `android-N` tag for in-app updates, where N is the increasing build number. When production signing is unavailable, the existing test signing identity is used for a manual prerelease containing the APK and its SHA-256 checksum. The server is updated separately. [Server update instructions](deployment.md)

**Settings, This app** shows the version and build ("Version 0.1.0, build 412") and where updates stand:

- **Check for updates** asks GitHub now: "Up to date, checked 2 minutes ago." or "Build N is available."
- **Update** downloads that build (a notification shows the progress), checks it, then hands it to Android. The first time, Android asks you to let PopcornStash install apps (Settings, Apps, Special app access, Install unknown apps); allow it and come back, and the update carries on. Android may then show its own confirmation; if you leave it, **Install** in Settings shows it again, and if you close it the download is kept for **Install** later. On Android 12 and later the app asks Android to skip that confirmation for its own update, which Android allows under its own rules (not yet tried on a phone). **PopcornStash closes while it updates: open it again afterwards.** You stay signed in.
- **Check for updates automatically** (on by default): the app asks GitHub once a day, on any network, and posts one notification when it finds a newer build it can install ("PopcornStash build 415 is ready to install"); tapping it opens Settings. On Android 13 and later the app asks for permission to post notifications when you turn the switch on, and the first time you check or update; while notifications are off the switch says so, and a new build shows only in Settings. Turn the switch off and the app never asks GitHub by itself.

Before anything is installed, the download must match the SHA-256 published next to it, be this app at the build it claims, and be signed with the same key as the app on the phone. Android itself refuses an update signed with another key. A file that fails a check is deleted at once. On a copy installed from GitHub, a download signed with any other key is refused with "Build 415 was not signed by PopcornStash.": do not install it by hand; tell the owner. The download is deleted once it is installed or the install fails; a download larger than the release list said (or than 200 MB) is stopped.

**What the app sends to GitHub:** once a day (unless turned off) and when you tap Check for updates, a request for the repository's public release list (`api.github.com/repos/thekozugroup/PopcornStash/releases`); when you tap Update, the download of the APK and its checksum. The requests carry the app's name and version (`PopcornStash-Android/0.1.0+412`) and nothing else: no account, no token, nothing about your server, your phone or what is in your libraries. GitHub sees your network's address, as for any web request. The app keeps the last answer's ETag, so an unchanged list comes back empty and saves the download; it still counts towards GitHub's limit of 60 such requests an hour from one network address, and the app says when that limit is reached.

### Updating the GitHub test builds

Go to [the current test APK](#download-the-current-test-apk) and install it over your existing GitHub test build. Android preserves your data for matching signatures. Only production-signed releases use the numeric `android-N` update channel. A personal build may use a different key.

### Switching to production-signed builds

**Owner, before anyone switches:** add the release key's fingerprint (the value in `android/release-cert.sha256`) to `STASH_ANDROID_ASSETLINKS`, next to the debug key's, and recreate the container ([Sign in with a passkey](#sign-in-with-a-passkey)). Until then the switched app signs in by pairing only.

The following steps are for switching from a different signing key to the production signing key. In this case Android requires a fresh installation. Settings shows “Build 415 needs a one-time reinstall” and offers **Open the release page**.

1. In the app, choose **Open the release page** (or open [github.com/thekozugroup/PopcornStash/releases](https://github.com/thekozugroup/PopcornStash/releases) and find the newest "Android app, build N"). Under **Assets**, download `popcornstash-android-N.apk` and its `.sha256` file. Check them as [described above](#download-the-current-test-apk) using the downloaded filenames. Keep the existing installation until you have verified the APK and can sign in again.
2. Uninstall PopcornStash (press and hold its icon, then Uninstall). This signs it out and removes what it kept on the phone. Android will not install the new copy over the old one, because they are signed with different keys.
3. Open the verified APK in Files. Allow installation from this source only for the installation. Stop if Play Protect flags the app.
4. Open PopcornStash and sign in with your passkey or [pair with a code](#pair-with-a-code).

Then remove the old phone entry from **Settings → Devices** on the web. Future production updates can be installed in the app.

## What is not done yet

- **Device coverage is limited.** The Android 17 emulator verified strong biometric enrollment, blocked entry without enrollment, an unrecognized fingerprint, cancellation, successful Keystore unlock and relocking after Home. An in-place update from test build 203 to 205 retained a private test file, the app’s user ID and its original installation time. A sample video played in portrait, landscape and a simulated tabletop layout using the emulator’s software decoder. Earlier checks cover restored drafts, incoming-share protection and blocked screen capture. Hardware playback, a physical foldable, photo zoom, rotation, background uploads and a real passkey prompt still need device testing. Picture-in-picture is disabled for privacy.
- **The frosted toolbar on Android 17 QPR2 has not run.** From Android 17 QPR2 (SDK 37.2) the platform blurs the window behind the bar itself (`RenderNode.setBackdropRenderEffect`). That code compiles and passes lint, but there was no 37.2 phone or emulator image to run it on, and Robolectric runs Android 16, so it has never drawn. The same goes for how the bar fades in and out there: without a layer of its own (`CompositingStrategy.ModulateAlpha`), because the platform would otherwise blur that empty layer instead of the pages. The glass on Android 12 to 17.1 (the app records the pages and blurs them; most phones show this until Android 17 QPR2 reaches Pixels in December 2026) is covered by screenshots and pixel checks, and the opaque bar on Android 9 to 11 by a screenshot.
- **No lock screen or headset controls** (no media session), **no subtitles**, and no background playback.
- **A shared `.torrent` file is uploaded as a file**, not added as a download.
- **Admin pages on the web:** VPN, people, devices, security, system, sorting and the trash open in the phone's browser, which has its own sign-in.
- **Imports for members:** the API does not say who added a waiting file, so a member's row whose suggestion names a library offers only that library, even for a file the member added (the web does the same).
- **Not in a store.** Builds come from GitHub releases ([Updates](#updates)); a copy built on your own computer is signed with your key and cannot update itself from them.
- **The updater has not run on a phone.** The check, the download, the checksum and signature checks and the install session are tested on the build machine (Robolectric, with a real signed APK from a mock GitHub), but Android's own install, its confirmation, the update without a confirmation on Android 12 and later and the notification permission have not been tried on a device. Robolectric cannot read an APK's certificates through PackageManager, so the tests read them with apksig instead; on a phone the app reads them through PackageManager, with GET_SIGNATURES as well on Android 9 and 10, which has not run either. Try one real update on an Android 9 phone or emulator before relying on it there.

## Sign in with a passkey

These steps are for server owners. To sign in immediately, use [pairing](#pair-with-a-code).

The app can use the passkey you already sign in with on the web, once the server tells Android that the app may. The app checks the passkey host, both app-link permissions and its installed signing certificate before offering passkeys. When a check fails, it explains the problem and offers pairing.

1. Find the SHA-256 fingerprint of the certificate your copy of the app is signed with. For a debug build from your own computer:

   ```sh
   keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android | grep 'SHA256:'
   ```

   For any APK (a release build, or one someone else built), with the SDK's build tools:

   ```sh
   $ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs app-debug.apk | grep SHA-256
   ```

   `cd android && ./gradlew :app:signingReport` prints it for every build type too. For a release key, run the `keytool` line on your `.jks` file with your alias and password. If the app is ever installed from Google Play with Play App Signing, use the "App signing key certificate" fingerprint from the Play Console instead. Use 32 bytes in uppercase hex, with a colon between every byte (the format printed by `keytool`).

2. Put it in `STASH_ANDROID_ASSETLINKS`, exactly as below with your fingerprint (list both the debug and the release fingerprint if you use both builds). In `.env`, on one line, in single quotes:

   ```sh
   STASH_ANDROID_ASSETLINKS='[{"relation":["delegate_permission/common.handle_all_urls","delegate_permission/common.get_login_creds"],"target":{"namespace":"android_app","package_name":"com.thekozugroup.popcornstash","sha256_cert_fingerprints":["14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5"]}}]'
   ```

   `compose.yaml` passes it to the container. On Unraid, add a variable named `STASH_ANDROID_ASSETLINKS` to the container with the same value (without the single quotes). Then recreate the container (`docker compose up -d`); a restart keeps the old environment.

3. Check `https://<rp_id>/.well-known/assetlinks.json` on HTTPS port 443, even when the app itself uses another port. The server also accepts the listed certificate's `android:apk-key-hash:` WebAuthn origin; the web's checks stay the same. The app address's host must match `rp_id` from `/api/auth/state`.
4. Check Google's view, replacing the host and fingerprint (URL-encode the fingerprint):

   ```text
   https://digitalassetlinks.googleapis.com/v1/assetlinks:check?source.web.site=https://<rp_id>&relation=delegate_permission/common.handle_all_urls&target.android_app.package_name=com.thekozugroup.popcornstash&target.android_app.certificate.sha256_fingerprint=<FINGERPRINT>
   ```

   Repeat with `delegate_permission/common.get_login_creds`. Both must return `"linked": true`. Google caches fetch failures, so allow about ten minutes after fixing a route.

A private Tailscale address without a public route, home-only DNS, or a certificate trusted only inside your network cannot be verified by Google. Use **Pair with a code** for a private server. The app's local pre-check cannot prove Google's reachability. A provider verification failure explains this and directs the person to pairing. No automatic Google diagnostic request is sent by the app.

Two public alternatives require the owner's approval:

- Expose only the verification file on HTTPS port 443, with Tailscale Funnel or a public proxy, and keep the app private on another HTTPS port. The RP host stays the same, so its existing passkeys remain usable. Bookmarks and paired clients must use the new app port if it changes. A Funnel/file-only arrangement has not been validated here; review its routing before enabling it.
- Use an owned domain and public HTTPS route. A changed RP host requires a new passkey through `popcornstash admin reset-owner`; choose the domain before migrating clients.

Startup logs report malformed certificates, missing permissions, noncanonical fingerprint formatting and probably private RP hosts. Android logs under `PopcornStash.Passkey` contain exception and DOM class names only; provider messages, account data, assertions and challenges are excluded. The app distinguishes cancellation, no credential, verification failure, screen-lock refusal, interruption and an unavailable passkey service. Native sign-in starts and expired unfinished requests are logged by the server; native is inferred from missing Origin/Referer headers, and expiry is reported on the next flow sweep.

## Build the app

You need JDK 17 or later and the Android SDK with SDK Platform 37.2 (Android 17 QPR2). The app compiles against it for the toolbar's frosted glass on Android 17 QPR2 phones. Install it with:

```sh
sdkmanager "platforms;android-37.2"
```

Tell Gradle where the SDK is with `ANDROID_HOME`, or with `sdk.dir=/path/to/sdk` in `android/local.properties` (that file is not committed).

```sh
cd android
./gradlew assembleDebug
```

The app is in `app/build/outputs/apk/debug/app-debug.apk` inside the `android/` directory. A debug build is signed with your computer's debug key (`~/.android/debug.keystore`, made by the Android tools the first time) and also accepts `http://localhost`, `http://127.0.0.1` and `http://10.0.2.2` for a development server; everything else must be https.

A release build (`./gradlew assembleRelease`) is signed only when the signing variables are set ([android/README.md](../android/README.md#release-signing)), and speaks https only.

## Install a debug build

From `android/`, with the phone connected over USB and USB debugging turned on (Settings, About phone, tap Build number seven times, then Developer options, USB debugging):

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Or copy the APK to the phone and open it in the Files app; Android asks you to allow installing apps from that source once. A debug build and a release build of PopcornStash cannot be installed side by side: they have the same package name and different signing keys, so remove one before installing the other.
