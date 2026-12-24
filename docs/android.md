# The Android app

PopcornStash for Android shows the family's libraries, the downloads and the owner's library settings on a phone. It talks only to your own server, with the same API and the same rules as the web app: a person sees only the libraries the owner shares with them.

A magnet waiting for its file list says “Fetching torrent details. Waiting for a peer.” instead of “Idle”. Once the size is known, a torrent with no connected peers says “Looking for peers”. A paused download and a download waiting for the VPN keep their own explanations.

It is new. It has been tested on the build machine (unit tests, Compose UI tests on Robolectric, screenshots and runs against a real server), with additional native layout checks on Android emulators. Physical phones have not been tested. Read [What is not done yet](#what-is-not-done-yet) before you hand it to the family.

## What it does

Home opens first. The floating navigation has three icons for Downloads, Home and Search. Tap the gear at the top right to open Settings. Phones and narrow split windows use a bottom bar. Tablets and unfolded windows at least 600dp wide and 480dp tall use a 72dp rail centered vertically on the leading edge, with a separate content gutter. A filled background identifies the current tab. Hold an icon to see its name. Transitions follow the bar's axis and fade when Remove animations is on. Android 12 and later blurs the content underneath the bar. Android 9–11 and higher system contrast settings use an opaque surface.

White and charcoal surfaces keep the focus on your media. Checked filters use a solid fill and a checkmark. The glass popcorn icon uses a deep blue background with separate layers for Android’s launcher shapes and themed icons.

On a foldable in tabletop mode (a horizontal, half-open hinge), playback shows the picture above the hinge and persistent media controls below. Both panes avoid the hinge bounds. Opening flat returns to the normal player. The device must report its fold through Android's WindowManager API.

- **Sign in:** type your server's address, then sign in with your passkey or pair the phone with a code that someone approves on the web.
- **Home:** what you were watching, to carry on with one tap, then every library you can see with its icon, its name and its newest items.
- **A library:** a grid of posters or video frames for films and clips, series then seasons and episodes for shows, and the month timeline for photos with a full-screen viewer (pinch to zoom, save the original to the phone).
- **An item:** its picture, details and favourite, and Play or Resume.
- **The player:** full screen, resumes where you stopped, saves your place as you watch, offers the next episode, and pauses when you leave the app so it stays behind the private app lock. It asks the server for a version this phone can decode.
- **Downloads:** new magnets and .torrent links select videos and subtitles by default, with separate video, subtitle, image and other-file checkboxes. The review sheet shows file types and minimum/maximum sizes (MB or GB). Open **Name filters** for included or excluded names. Saved name rules open automatically. Press **Filter** to select matching files, or adjust individual files before starting. Names match filenames/folders, ignoring case and punctuation; this does not look up cast metadata. Every filled condition must match; a torrent with no matches waits paused. Use Choose files from the torrent menu to adjust filters and individual files in either app. Existing selections are preserved. What is downloading, with live progress, the VPN line in the web app's words, pause, resume, remove and "Add a link" for a web link or a magnet; the files waiting to be imported, each with the server's suggestion, a library picker that lists only what fits, Edit (title, show, season, episode), Accept, Ignore and "Accept all"; finished downloads say which library they went into, and tapping that opens it.
- **The share sheet:** share a link from another app to add it to Downloads, or share photos, videos and other files to upload them (a notification shows the upload, which carries on in the background and can be stopped).
- **Settings:** who is signed in, this server, and sign out. Owners also manage the libraries here: make one (from a new folder or a folder already on the share), edit its name, icon, type, the kinds of new file it takes and who sees it, reorder and delete. Deleting keeps files by default; “Also remove the folder and all its files” requires typing the exact folder name and moves the folder to recoverable Trash. An older server refuses that option rather than only deleting the definition. Clean files (owner file/type cleanup), Sorting and Trash (including owner-only restore), VPN, people, devices, security and system open the web settings in the phone's browser for now. **This app** shows the app's version and build, checks for a newer build and installs it ([Updates](#updates)).

Everything the app keeps (the sign-in, pictures it has loaded, files it opened) is deleted when you sign out, and none of it goes into the phone's backups.

## Private app lock

PopcornStash requires strong biometrics on opening and after it goes into the background. PIN, password, pattern and weak biometrics cannot open the app. This applies to the main app, the player and incoming shares, including notification links. There is no switch to disable it. Enroll a strong fingerprint or face in Android Settings before continuing; phones without suitable biometrics cannot open the app. Cancelling verification keeps the app locked. Biometric data stays with Android; PopcornStash never receives or stores it. Android accepts any enrolled strong biometric and does not identify which fingerprint/person matched. Passkey providers can still request screen-lock verification separately. Server sign-in still requires a passkey or an approved pairing.

If the fingerprint dialog closes and the app stays locked, read the message above **Unlock**. If Android cannot verify the first scan, tap **Unlock** once to try a different biometric key. The app checks a signed challenge first and uses a fresh encryption key only for the retry. If both fail, restart your phone and unlock it before trying again. Neither check changes your saved server credentials. Your server sign-in is separate. If the phone locked or verification was interrupted, return to the app with the phone unlocked and try again. An unanswered prompt times out after a minute. Keep the app installed to preserve its data.

Screenshots, screen recording, casting to insecure displays and Recents previews are blocked by Android's secure-window protection. Videos pause on leaving the app; picture-in-picture is disabled to keep them behind the lock. Background uploads continue. The browser opened from Settings has its own sign-in and Android/browser privacy settings.

## Download the current test APK

[GitHub test build 203](https://github.com/thekozugroup/PopcornStash/releases/tag/test-build-android-203) includes the signed test APK and its SHA-256 checksum. Open the APK on Android and choose **Update**, or use `adb install -r popcornstash-debug.apk`. Install over the existing test build to preserve app data. This prerelease is distributed as a manual update.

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

The app is in `android/app/build/outputs/apk/debug/app-debug.apk`. A debug build is signed with your computer's debug key (`~/.android/debug.keystore`, made by the Android tools the first time) and also accepts `http://localhost`, `http://127.0.0.1` and `http://10.0.2.2` for a development server; everything else must be https.

A release build (`./gradlew assembleRelease`) is signed only when the signing variables are set ([android/README.md](../android/README.md#release-signing)), and speaks https only.

## Install a debug build

With the phone connected over USB and USB debugging turned on (Settings, About phone, tap Build number seven times, then Developer options, USB debugging):

```sh
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

Or copy the APK to the phone and open it in the Files app; Android asks you to allow installing apps from that source once. A debug build and a release build of PopcornStash cannot be installed side by side: they have the same package name and different signing keys, so remove one before installing the other.

## Sign in

Open the app and type the address you open PopcornStash at in a browser (for example `stash.example.com`). The app checks that a PopcornStash server answers there. If the server has no owner yet, finish the setup in a browser first.

### Pair with a code

This always works.

1. Choose **Pair with a code**. The app shows a code such as `KQ7M-2XWD`.
2. Choose **Open PopcornStash to approve**: the pairing page opens in the phone's browser with the code filled in. Sign in there if you are asked, check that the codes match and choose **Approve**. You can also approve from a computer: open `https://<your server>/pair`, type the code under **Code on the device** and choose **Find device**, or find the request in **Settings, Devices**.
3. The app signs in by itself within a few seconds. A code lasts ten minutes.

The phone then appears in **Settings, Devices** under its model name; removing it there signs the app out.

### Sign in with a passkey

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

## Updates

Every new Android version is published on GitHub Releases. Builds signed with the project's production key use the `android-N` tag for in-app updates, where N is the increasing build number. When production signing is unavailable, the existing test signing identity is used for a manual prerelease containing the APK and its SHA-256 checksum. The server is updated separately. [Server update instructions](deployment.md)

**Settings, This app** shows the version and build ("Version 0.1.0, build 412") and where updates stand:

- **Check for updates** asks GitHub now: "Up to date, checked 2 minutes ago." or "Build 415 is available."
- **Update** downloads that build (a notification shows the progress), checks it, then hands it to Android. The first time, Android asks you to let PopcornStash install apps (Settings, Apps, Special app access, Install unknown apps); allow it and come back, and the update carries on. Android may then show its own confirmation; if you leave it, **Install** in Settings shows it again, and if you close it the download is kept for **Install** later. On Android 12 and later the app asks Android to skip that confirmation for its own update, which Android allows under its own rules (not yet tried on a phone). **PopcornStash closes while it updates: open it again afterwards.** You stay signed in.
- **Check for updates automatically** (on by default): the app asks GitHub once a day, on any network, and posts one notification when it finds a newer build it can install ("PopcornStash build 415 is ready to install"); tapping it opens Settings. On Android 13 and later the app asks for permission to post notifications when you turn the switch on, and the first time you check or update; while notifications are off the switch says so, and a new build shows only in Settings. Turn the switch off and the app never asks GitHub by itself.

Before anything is installed, the download must match the SHA-256 published next to it, be this app at the build it claims, and be signed with the same key as the app on the phone. Android itself refuses an update signed with another key. A file that fails a check is deleted at once. On a copy installed from GitHub, a download signed with any other key is refused with "Build 415 was not signed by PopcornStash.": do not install it by hand; tell the owner. The download is deleted once it is installed or the install fails; a download larger than the release list said (or than 200 MB) is stopped.

**What the app sends to GitHub:** once a day (unless turned off) and when you tap Check for updates, a request for the repository's public release list (`api.github.com/repos/thekozugroup/PopcornStash/releases`); when you tap Update, the download of the APK and its checksum. The requests carry the app's name and version (`PopcornStash-Android/0.1.0+412`) and nothing else: no account, no token, nothing about your server, your phone or what is in your libraries. GitHub sees your network's address, as for any web request. The app keeps the last answer's ETag, so an unchanged list comes back empty and saves the download; it still counts towards GitHub's limit of 60 such requests an hour from one network address, and the app says when that limit is reached.

### Updating the GitHub test builds

The updater compiled into debug builds 184 and 187 blocks in-app installation for all debug builds. Moving one of these APKs into the numeric `android-N` feed makes the old app show a reinstall prompt with instructions intended for a change of signing key. For the same-signed GitHub test upgrade from build 184 to build 187, install the APK over the existing app to keep its data.

### Switching to production-signed builds

**Owner, before anyone switches:** add the release key's fingerprint (the value in `android/release-cert.sha256`) to `STASH_ANDROID_ASSETLINKS`, next to the debug key's, and recreate the container ([Sign in with a passkey](#sign-in-with-a-passkey)). Until then the switched app signs in by pairing only.

The following steps are for switching from a different signing key to the production signing key. In this case Android requires a fresh installation. Settings shows “Build 415 needs a one-time reinstall” and offers **Open the release page**.

1. In the app, choose **Open the release page** (or open [github.com/thekozugroup/PopcornStash/releases](https://github.com/thekozugroup/PopcornStash/releases) and find the newest "Android app, build N"). Under **Assets**, download `popcornstash-android-N.apk`. The browser may warn that the file might be harmful; keep it.
2. Uninstall PopcornStash (press and hold its icon, then Uninstall). This signs it out and removes what it kept on the phone. Android will not install the new copy over the old one, because they are signed with different keys.
3. Open the downloaded file from the browser's downloads or the Files app. Android asks you to allow installing apps from that app ("Allow from this source"); allow it and install. Play Protect may ask too; choose to install anyway.
4. Open PopcornStash and sign in again: with your passkey, or pair with a code that you approve on the web ([Pair with a code](#pair-with-a-code)).

Then remove the old copy of this phone from **Settings, Devices** on the web. From now on the app updates itself.

## What is not done yet

- **Device coverage is limited.** The Android 17 emulator verified strong biometric enrollment, blocked entry without enrollment, an unrecognized fingerprint, cancellation, successful Keystore unlock and relocking after Home. Earlier checks cover restored drafts, incoming-share protection and blocked screen capture. Real media decoding, photo zoom, rotation, background uploads and a real passkey prompt still need device testing. Picture-in-picture is disabled for privacy.
- **The frosted toolbar on Android 17 QPR2 has not run.** From Android 17 QPR2 (SDK 37.2) the platform blurs the window behind the bar itself (`RenderNode.setBackdropRenderEffect`). That code compiles and passes lint, but there was no 37.2 phone or emulator image to run it on, and Robolectric runs Android 16, so it has never drawn. The same goes for how the bar fades in and out there: without a layer of its own (`CompositingStrategy.ModulateAlpha`), because the platform would otherwise blur that empty layer instead of the pages. The glass on Android 12 to 17.1 (the app records the pages and blurs them; most phones show this until Android 17 QPR2 reaches Pixels in December 2026) is covered by screenshots and pixel checks, and the opaque bar on Android 9 to 11 by a screenshot.
- **No lock screen or headset controls** (no media session), **no subtitles**, and no background playback.
- **A shared `.torrent` file is uploaded as a file**, not added as a download.
- **Admin pages on the web:** VPN, people, devices, security, system, sorting and the trash open in the phone's browser, which has its own sign-in.
- **Imports for members:** the API does not say who added a waiting file, so a member's row whose suggestion names a library offers only that library, even for a file the member added (the web does the same).
- **Not in a store.** Builds come from GitHub releases ([Updates](#updates)); a copy built on your own computer is signed with your key and cannot update itself from them.
- **The updater has not run on a phone.** The check, the download, the checksum and signature checks and the install session are tested on the build machine (Robolectric, with a real signed APK from a mock GitHub), but Android's own install, its confirmation, the update without a confirmation on Android 12 and later and the notification permission have not been tried on a device. Robolectric cannot read an APK's certificates through PackageManager, so the tests read them with apksig instead; on a phone the app reads them through PackageManager, with GET_SIGNATURES as well on Android 9 and 10, which has not run either. Try one real update on an Android 9 phone or emulator before relying on it there.

## Choose where a download goes

“Where it goes” defaults to “Sorted automatically”. Choose any library you can see when adding a link or sharing files. Compatible files go there; other file kinds follow the server’s normal sorting rules. Uncertain files wait in Inbox with your choice suggested. A choice never changes where future automatic downloads go. If the library is hidden or deleted before sorting, normal sorting applies.

Downloads use a centered magnet glyph, a truncated filename, one status, progress and separate download/upload/peer chips. Unknown peer counts say “Peers pending”. Rates have arrow icons and accessibility labels as well as color; actions retain 48dp targets and chips wrap with large text.

Web admin pages use their own browser passkey session, which locks after 15 minutes without input. This does not end the native Android bearer sign-in or interrupt server downloads.


### Search and file organization

Search is a fourth navigation tab. Choose all accessible libraries and Inbox, or one library; results search titles and filenames. A library also offers Search and Organize files (Browse folders for members) in its top bar. Owners can create subfolders, search, select shown files, and choose an existing destination within the same library. Moves preserve watch history and never overwrite existing filenames. Load more to add files to the selection view, up to 500; narrow the search for larger sets.

Downloads → Manage Inbox opens owner bulk selection, including ignored files. Choose Images, Subtitles, Videos, Audio or Other files, select shown entries and Delete selected. Confirmation moves them to recoverable Trash; failed entries stay selected with a reason. Restore continues to open the web Trash page.

Double tap the left or right of the player picture to go back or forward 15 seconds. Each double tap adds one jump. This also works on the upper picture in foldable tabletop mode. TalkBack exposes Back 15 seconds and Forward 15 seconds actions.

### Portrait playback and foldable controls

Videos follow the phone’s rotation setting, including wide videos held upright. In ordinary portrait and landscape, every video stays on a full-screen fitted stage, with the title and menus at the top, play/pause over the picture and seeking at the bottom. Portrait never creates a separate control pane. Tap the seek bar to jump to that point, or drag the thumb; playback stays playing or paused as it was. Double-tap the left/right of the picture to skip back/forward 15 seconds.

On a supported foldable, partly fold the screen with the hinge horizontal: video stays above the hinge and controls stay below it. Flattening or turning the phone keeps the current video and position. Only flex mode has persistent controls in a separate lower pane; that pane scrolls when space or larger text requires it. Ordinary controls hide after inactivity while playing. Flex detection requires the device to report a half-open horizontal hinge through Android WindowManager.

### Review torrent files

Adding a magnet or torrent link fetches its file list and opens Review torrent. Contents stay stopped until Start download. Edit the visible type, name and size filters, press Filter, then adjust individual checkboxes. Invalid filters block starting until corrected. Subtitles are optional. Find files searches the manifest without changing choices. The footer shows selected count and bytes, and stays visible while the list scrolls. Closing leaves the torrent waiting; reopen Choose files from its menu. Existing torrents use Save and preserve their pause state. Old server versions can still edit selections; metadata-first review requires the updated server.

### More videos

Tap **More videos** below the seek bar, or swipe up from the bottom of the player, in portrait or landscape. The drawer lists other videos in the same accessible library, excluding the current one; choosing one saves the current position and opens that video. Nothing starts automatically. Close the drawer or use system Back to return. Loading, empty and retry states stay inside the drawer.

### Transcoding

Owners open **Settings → Transcoding** under **This server**. The Android dashboard shows current storage as a share of the original size, verified savings, live jobs and activity across video libraries. It refreshes on server events and checks every two seconds while open. If the connection drops, the last update stays visible and changes are disabled. Tap **Try again** to reconnect. If the server lacks the dashboard, update it first.

Conversion starts off. Tap a library’s switch to turn it on or off. Tap its format to choose **AV1** or **H.265**. Review the change before confirming. Choosing a format while conversion is off leaves it off. Turning conversion on covers existing videos and new imports. Turning it off stops work before replacement and leaves completed replacements in place.

**Only smaller, verified MKV files replace originals.** If the video already uses the selected codec, the server can copy compatible streams into Matroska (`.mkv`) without recompressing them. Re-encoding can reduce picture quality. Checks cover both full videos, frame counts, timing, streams and copied tracks. Unsupported files and failed checks keep the originals. Completed replacements cannot be undone in the app. Titles, favourites and watch progress stay with the video. Processing stays on the server and excludes unfinished downloads and seeding torrents.

Choose **More options** from the format menu or **Settings → library → Manage video conversion** for quality, processing and retries. Automatic prefers a tested GPU encoder. You can also choose GPU only or CPU only. The server can run two jobs with GPU encoding, including at most one CPU encoder. Full-video checks can use the GPU with a CPU fallback.

Activity shows conversion and verification separately. At 100% video verification, audio and file checks may still be running. **Clear finished** hides finished entries across all libraries after confirmation. Active work, verified savings and the option to retry stopped jobs remain.

Torrent review shows file types, size bounds and name filters together. Press Filter to select matching files; then adjust individual checkboxes and choose Start download. Invalid filters block confirmation. Opening an existing torrent preserves its current choices.

Video libraries open **By download**. Open a source folder to see all its videos together, including those from nested torrent directories. Use All videos for the existing poster/show view. Owners can create/rename presentation folders and select videos to move between them; original files, source identity and watch history stay unchanged. Organize files retains the separate physical move controls.

Inside a download folder, owners can choose **Flatten files**, inspect the destination and file moves, then choose **Move files**. Previewing alone moves nothing. Busy files and name conflicts must be resolved before retrying; unrelated files and folders stay in place.

Legacy RM/RMVB/WMV/ASF downloads count as videos in server-provided file filters.


Download folders now support nested browsing and a reversible Collapse subfolders option. Folder actions creates real server folders or previews a physical rename, including companions and empty subfolders. Rename on Atlas confirms the displayed plan. Active work, collisions and stale previews block changes. Use Flatten files to consolidate a download that spans physical folders.

Press or drag the seek bar to see a frame and its timestamp. Release to jump there. Playback stays at its original position if you cancel. The player remembers the ten most recent preview frames while this video is open and in the foreground, so scrubbing back over them is immediate. Leaving the player, switching videos or locking the app clears those frames. They stay off disk. Portrait, landscape and foldable tabletop use the same gesture.

## Video discovery

Home shows Continue watching and Suggested for you from your local library. Open a video library for its own resume, suggestions and recent shelves, followed by source-download collections. Tap See all on a collection to show every video inside it, including videos in nested source folders. The three-dot Library view menu switches between Feed, Folder view and All videos. Folder view keeps the existing rename, subfolder and organizing controls; changing a view never moves files. Photos retain their timeline. This feed requires the updated server. Suggestions and watch progress stay on your own server.

### Viewing a transfer’s files

Open Files on an active torrent to see the verified progress of each file. Use Skip to stop requesting a file, or edit the selection to change several choices. When at least one selected file is complete, Finish completed lets you review the count and send the verified files for sorting. Confirming discards the unfinished and skipped files. Keep downloading leaves the torrent running.
