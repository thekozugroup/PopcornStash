# PopcornStash

Part of the Popcorn series of open source video projects (see Popcorn SR).

## Purpose
A secure, private home for a family's videos, photos and downloaded media. One folder on a NAS or Unraid share holds everything. PopcornStash keeps it organized, plays it in any browser, and brings new files in from torrents, links, uploads and drag-and-drop without the family having to think about folders.

## Users
- **The owner:** a self-hoster running Docker on a NAS, Unraid server or home PC. Comfortable with a compose file, not interested in babysitting a media stack. Decides which libraries the stash has, what each one holds and who sees it.
- **Family members:** invited by the owner. They sign in with a passkey on their phone or laptop, watch, browse photos, and add files, in the libraries the owner shares with them. They never see a file path unless they ask for it.

## Design
The Kozu Universal UI Kit guides the shared web and Android design. Paper and charcoal surfaces put the library’s imagery first. Inter keeps titles and controls readable. Primary buttons use strong neutral contrast, with lavender for selection, focus and watched progress. Status has a text label, and keyboard focus has a separate visible outline. Rounded 48px or 48dp interactive targets and consistent spacing work across screen sizes. Frost sits on floating navigation, player chrome and compact web menus, with opaque fallbacks. Dense forms, lists and media grids stay opaque. Web uses Astryx; Android uses native Jetpack Compose. Home prioritizes resuming playback, and Downloads presents destination, selection and progress in that order.

## Journey
1. **Start:** run the container, open the HTTPS address, enter the one-time setup code from the logs, create the owner passkey.
2. **Protect downloads:** paste a NordVPN access token (or upload a WireGuard/OpenVPN file). Torrent traffic only flows through the tunnel; the page shows the VPN's public address as proof.
3. **Shape the libraries:** a new stash starts with Movies, Shows, Home Videos and Photos. The owner can rename them, give each its own icon, add more (Kids, Holidays, Grandma's photos), reorder them, and choose who sees each one. A library is videos or photos; videos are either series with seasons and episodes or one-offs. Each library can take one or more kinds of new file (movies, TV episodes, camera videos, photos), and each kind goes to one library at most. An existing folder on the share can become a library without moving a file.
4. **Bring media in:** magnet links, .torrent files, web links, the Chrome extension, the Android app's share sheet, browser uploads, or files copied into `Inbox/`. Everything passes through `Downloads/In Progress` and `Downloads/Completed`, then gets sorted into the library you chose or the one that takes that kind of file. “Sorted automatically” is the default; a choice applies only to compatible files in that download. Music, documents and everything else go to Other files. New torrents fetch their file list first and wait for review. One picker combines visible filters, an explicit Filter button that selects matching files, and individual file checkboxes; Start download fetches only the selected files. Torrent file rules can combine file types, included/excluded names and minimum/maximum file size before downloading payload; names match the relative filename or folder, not cast metadata. No matching files pauses the torrent for review.
5. **Enjoy:** every library you can see, organized automatically, on the web and in the Android app. Without a compatible library choice, anything uncertain or a kind no library takes waits in Inbox, where you pick the library with one tap. Videos play in the browser and the app, transcoded only when the device needs it.
6. **Share with family:** invite people; each person adds their own passkeys and sees the libraries shared with everyone or with them.

## Honest boundaries
- Passkeys need HTTPS on a domain name (or `localhost`). A bare LAN IP cannot use passkeys; say so plainly and point to the fix.
- Torrents stop when the VPN is down. There is no silent fallback to the home connection.
- Files outside `Inbox/` and `Downloads/` are indexed where they are and never moved without an explicit action.
- Libraries are views of folders. Making, renaming or reordering a library never moves, renames or deletes a file; deleting keeps files by default, with an explicit owner option to move the whole folder to recoverable Trash; the server follows an externally renamed library folder when it can verify the same directory and its contents. A library's type changes only while it is empty.
- Only owners manage libraries. A library shown to "only selected people" is invisible to everyone else everywhere in PopcornStash: pages, search, Home, downloads, live updates. Hiding it stops new access at once, but a device keeps what it has already loaded.
- Library access lives in the app, not on the disk. Anyone who can open the share or the server's disk reads every folder, hidden libraries included. Give family members no share access, or write access to `Inbox/` only.
- Owners decide where each kind of file goes by default. When adding files, people may choose a library they can see; compatible files move there immediately even when identification is uncertain or automatic sorting is off. An unavailable folder still leaves the file in Inbox with that choice suggested. A file you add can be sorted into a library you cannot see; it then leaves your view, and your download says only that it was sorted.
- Downloads, uploads and shares are seen by the person who added them and the owners. Other people see a download only once it is sorted into something they can see.
- Other files (music, documents) are private: each file is seen by the person who added it and the owners. Folders on the share that are not a library are seen by owners only, until an owner makes them a library.
- No online metadata scraping by default: nothing about the library leaves the server.
- Owners may enable local AV1 or H.265 conversion per video library. Up to two conversions can run when hardware encoding is available; CPU encoding is limited to one job. GPU decoding accelerates conversion and complete video checks where supported. Only smaller files that pass the full integrity checks replace originals; failed checks keep originals. No media is uploaded to a remote worker.
- The Android app asks GitHub once a day whether a newer build of the app is out, unless that is turned off in Settings, This app. It sends only the app's name and version, and downloads the update from GitHub when the person taps Update; apart from that the app talks only to your own server. The server does not update itself: the owner updates the container.
- The Android app requires strong biometrics with no PIN, password or pattern fallback to open and after backgrounding; private previews are hidden and videos pause when leaving the app. Server passkeys remain required.
- The Android app opens on Home. Downloads, Home and Search appear in its floating navigation. The gear in the top bar opens Settings.

- Browser sessions lock after 15 minutes without keyboard, pointer, scrolling or touch input. A fresh passkey is required; background requests and media playback do not keep them open. Native bearer sessions keep their existing lifetime.
- Inbox supports selection by source download, file type and review state, then import to each row’s chosen destination or one compatible library. Owners can inspect unindexed companions in Clean files and select the exact files to move to Trash. Cleanup never scans unfinished downloads.


Owners can create subfolders inside a library and explicitly move selected indexed files into them. Search works across accessible libraries and Inbox, or within one library. Inbox offers file-type selection and recoverable bulk deletion. Both players seek 15 seconds back or forward when the left or right of the picture is double tapped.

Home offers Continue watching and local suggestions. Video libraries open as feeds with Continue watching, suggestions, recent additions and a carousel for each source-download collection. Opening a collection shows all its videos; Folder view and All videos are available in the top three-dot menu. Folder view retains source subfolders beneath each download. Collapse subfolders shows every video together one level below its download without moving files. Bulk assignments between download groups retain their existing disk paths. All videos retains the existing media layouts. Owners may explicitly preview and confirm Flatten files to move videos and matching sidecars into one download folder on disk. Collisions and active downloads/conversions block the move; unrelated files stay in place. Organize files retains individual physical moves.

Folder actions creates real folders on the server and previews actual folder renames, including nested folders, companions and empty directories. Watch history and metadata stay with the files. Conflicts and active work block affected moves. Scattered downloads can first be consolidated with the explicit Flatten files preview. No deployment automatically reorganizes existing media.

Completed downloads use a main source folder with selected files directly inside it. Numbered filenames/folders resolve collisions without overwriting; paired subtitles follow their videos. Selected companions stay with videos in their destination collection. In-progress and seeding torrents keep their engine paths until completion. Photo-only downloads keep their compatible library and capture dates, while their physical organization follows the source download. Unrelated manually organized folders stay as they are unless the owner explicitly asks to flatten them.

An active torrent shows verified progress for its selected files. Skip drops one file from the selection. Finish completed files lets the person who added the torrent or an owner stop waiting for unavailable pieces and send complete selected files for sorting. The confirmation explains that unfinished and skipped files are discarded.
