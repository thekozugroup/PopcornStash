# A first look at PopcornStash

[Install the server](../README.md#quick-start) · [Android](android.md) · [Chrome](extension.md)

## Watch and discover

**Home** shows what you were watching, followed by suggestions and library shelves. Select a video to see its details. Select a library to narrow the feed. Open the menu at the top of that library for **All videos** or **Folder view**.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/home-dark.png">
  <img src="images/home-light.png" alt="Two rows show resume progress, time remaining and suggested videos">
</picture>

## Find a file

Start in **Search** to look across your libraries and Inbox. Choose a library to narrow the results while keeping your query. On a library page, the search button starts in that library.

## Choose a download

On the web, paste a magnet link or add a torrent file in **Downloads**. Wait for the file list. Select the file types and size range, then press **Filter**. Adjust the checkboxes for individual files before **Start download**. Applying filters again replaces those manual choices.

<table>
  <tr>
    <td width="33%"><img src="images/search.png" alt="Search with a library selector and a two-column grid of matching videos"></td>
    <td width="33%"><img src="images/downloads.png" alt="Add a link, choose a library and see active downloads with speeds and peer counts"></td>
    <td width="33%"><img src="images/review.png" alt="Review file types and sizes, individual selections and the total before starting"></td>
  </tr>
  <tr><th>Search</th><th>Downloads</th><th>File selection</th></tr>
</table>

### Review files faster

- **Filter** changes the selection across the whole torrent. Open **Name filters** to include or exclude words in file and folder names. Enter sizes without thousands separators. If a decimal could be read two ways, confirm the amount shown.
- **Find files** narrows the list without changing the selection. Use the menu beside it to select or deselect the displayed results. **Show more** reveals another page. Always check the total, including selected files hidden by your search.
- **View files** jumps to the list. In a web list with 100 or more rows displayed, press **Home** on a checkbox to return to the filters or **End** to reach the action buttons.
- To keep individual choices after changing a rule, choose **Discard filter changes**. Applying a conflicting filter asks before replacing manual choices.

### If a transfer stops

For a stalled torrent, open **Files** to check individual progress. **Skip** drops a file from the selection. **Finish completed files** keeps the completed selection and discards unfinished work after confirmation. [Set up the VPN](vpn.md) before starting a torrent.

| What you see | What to do |
| --- | --- |
| A magnet waits for details | Check VPN status. A peer must supply the file list. If you have the matching torrent file, it already contains the list. |
| Another device changed the selection | Check the latest selection before trying again. After a lost reply, recheck progress first. |
| A web upload was interrupted | Open **Downloads** and choose the same source file if asked. The browser checks the saved progress for your account. |
| The web app locked | Sign in again with your passkey. Review what arrived before sharing more files. Server downloads continue while the browser is locked. |

[Android upload recovery](android.md#resume-an-upload) · [Check the VPN](vpn.md#checking-that-it-works)

## Save space

Owners can open **Settings → Transcoding** to see active jobs, the current size of the library and verified savings. Enable automatic conversion one library at a time. The library's options let you choose AV1 or H.265, quality and available hardware.

![Transcoding showing two active jobs and a comparison of used and saved storage](images/transcoding.png)

Conversion is off by default. It can permanently replace originals. Back up your media before enabling it. If the check fails or the output is larger, PopcornStash keeps the original. Clearing finished activity leaves the savings totals intact.

## On Android

[Install the test app](android.md#download-the-current-test-apk), enter your server's HTTPS address and [approve the pairing code](android.md#pair-with-a-code). The gear opens Settings. The three navigation icons move to the left on larger screens. On a supported foldable in tabletop posture, playback stays above the hinge with controls below.

<table>
  <tr>
    <td width="33%"><img src="../android/app/src/test/screenshots/shell-home-light.png" alt="Android Home with a resume shelf and icon-only navigation"></td>
    <td width="33%"><img src="../android/app/src/test/screenshots/torrent-files-filters-light.png" alt="Android file selection sheet with type, size and name filters"></td>
    <td width="33%"><img src="../android/app/src/test/screenshots/transcoding-dark.png" alt="Android Transcoding in dark mode with the per-library controls"></td>
  </tr>
  <tr><th>Home</th><th>Review files</th><th>Transcoding</th></tr>
</table>

## Preview credits

All screens use sample data. The Android examples use the project's test artwork. The web examples use public-domain photographs as sample thumbnails. The photographers and agencies listed below have no affiliation with PopcornStash.

- [Denali Reflections](https://www.usgs.gov/media/images/denali-national-park-and-preserve-1) by Tim Rains / NPS
- [Acadia Sunset](https://www.usgs.gov/media/images/sunset-acadia-national-park) by Kristi Rugg / NPS
- [St. Matthew Fox Kits](https://www.usgs.gov/media/images/red-fox-kits-st-matthew-island-alaska) by Rachel M. Richardson / USGS
- [Milky Way over Firehole](https://www.usgs.gov/media/images/milky-way) by Robert Barth / USGS
- [Yellowstone Autumn Trail](https://www.usgs.gov/media/images/yellowstone-autumn-trails) by Randolph Femmer / USGS
- [Wolverine Glacier Sunrise](https://www.usgs.gov/media/images/wolverine-glacier-sunrise) by Chris McNeil / USGS
- [Arctic Camp](https://www.usgs.gov/media/images/arctic-camp) by Lisa Hupp / USFWS
- [Isle Royale Cabin](https://www.usgs.gov/media/images/view-cabin-across-lake-bright-blue-sky) by National Park Service
- [Mojave Twilight](https://www.usgs.gov/media/images/sunset-over-mojave-desert-0) by Michelle Sneed / USGS
- [Aleutian Tufted Puffin](https://www.usgs.gov/media/images/a-tufted-puffin-swimming-water-aleutian-islands) by Sarah K. Schoen / USGS
- [Toronto from Humber Bay](https://www.usgs.gov/media/images/toronto-sunset-humber-bay) by Alden Tilley / USGS
- [Gibbon River Mist](https://www.usgs.gov/media/images/early-morning-gibbon-river) by USGS Office of Communications
