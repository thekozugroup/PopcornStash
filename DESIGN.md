---
name: PopcornStash
description: A quiet, private family library where the media itself provides the colour.
colors:
  accent: "#2B282D"
  accent-dark: "#FAF9F8"
  on-accent: "#FFFFFF"
  on-accent-dark: "#161517"
  canvas: "#FAF9F8"
  canvas-dark: "#161517"
  surface: "#FFFFFF"
  surface-dark: "#201E22"
  subtle: "#F1EFED"
  subtle-dark: "#2B282D"
  ink: "#161517"
  ink-dark: "#FAF9F8"
  secondary: "#59555A"
  secondary-dark: "#C7C3C2"
  tint: "#EEE8F5"
  tint-dark: "#362941"
  focus: "#614682"
  focus-dark: "#D7BFF1"
typography:
  headline:
    fontFamily: 'Helvetica Neue, Inter, sans-serif'
    fontSize: "32px"
    fontWeight: 600
    lineHeight: 1.1875
  body:
    fontFamily: 'Inter, sans-serif'
    fontSize: "16px"
    fontWeight: 400
    lineHeight: 1.4118
  action:
    fontFamily: 'Inter, sans-serif'
    fontSize: "14px"
    fontWeight: 600
    lineHeight: 1.4286
  tag:
    fontFamily: 'Inter, sans-serif'
    fontSize: "12px"
    fontWeight: 500
    lineHeight: 1.3333
rounded:
  control: "12px"
  panel: "16px"
  dialog: "24px"
  media: "10px"
  tag: "8px"
  progress: "4px"
spacing:
  field-gap: "8px"
  group-gap: "16px"
  form-gap: "20px"
  section-gap: "24px"
  panel-padding: "28px"
  page-gap: "32px"
  fact-gap: "32px"
  major-gap: "40px"
  settings-columns: "48px"
components:
  button-primary:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.on-accent}"
    typography: "{typography.action}"
    rounded: "{rounded.control}"
    padding: "8px 12px"
    height: "48px"
  button-secondary:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    typography: "{typography.action}"
    rounded: "{rounded.control}"
    padding: "8px 12px"
    height: "48px"
  button-ghost:
    textColor: "{colors.secondary}"
    typography: "{typography.action}"
    rounded: "{rounded.control}"
    padding: "8px 12px"
    height: "48px"
  input:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    typography: "{typography.body}"
    rounded: "{rounded.control}"
    height: "48px"
  status-tag:
    backgroundColor: "{colors.subtle}"
    textColor: "{colors.secondary}"
    typography: "{typography.tag}"
    rounded: "{rounded.tag}"
    padding: "5px 9px"
  panel:
    backgroundColor: "{colors.surface}"
    rounded: "{rounded.panel}"
    padding: "28px"
  media-tile:
    backgroundColor: "{colors.subtle}"
    rounded: "{rounded.media}"
---

# Design System: PopcornStash

## Overview

**Creative North Star: "The family shelf"**

A private shelf for a family's videos and photos. Neutral surfaces step back so posters, frames and photos carry the colour. Every incoming file has a visible, honest path: in progress, completed, sorted. The interface earns trust by saying exactly where things are and whether torrent traffic is protected, once and in plain words.

PopcornStash takes its tonal grouping from the local Covalent console and the quiet paper, charcoal controls and large artwork of Truffle. Kozu supplies the glass material. The web theme maps Kozu tokens onto Astryx (`web/src/themes/popcorn`, rebuilt with `npm --prefix web run theme:build`). Android uses native components and an adaptive shell (`android/DESIGN.md`). Keep library content and bulk workflows familiar.

## Colors

| Role | Light | Dark |
| --- | --- | --- |
| Canvas | `#FAF9F8` | `#161517` |
| Surface | `#FFFFFF` | `#201E22` |
| Subtle fill | `#F1EFED` | `#2B282D` |
| Main ink | `#161517` | `#FAF9F8` |
| Secondary ink | `#59555A` | `#C7C3C2` |
| Primary action | `#2B282D` | `#FAF9F8` |
| On action | `#FFFFFF` | `#161517` |
| Selection tint | `#EEE8F5` | `#362941` |
| Focus ring | `#614682` | `#D7BFF1` |

Primary buttons use charcoal on light surfaces and paper on dark surfaces. Lavender identifies selected destinations, focus and watched progress. Give every VPN or download status a word label. Keep the stage black in both themes. The source of truth for state contrast is `web/src/themes/popcorn/contrast.test.ts`. The companion Chrome extension retains its own tokens.

## Typography

Use Inter for body copy, controls and metadata, with a local font file and system fallback. On the web, the page heading uses Helvetica Neue where available with Inter as fallback. Use 32–34px page titles on desktop and 22–30px on phones, 16px for body, 14px/20px for labels and controls, and 12px for compact captions. Keep tabular figures for status and file sizes. Use a UI monospace face only for literal codes and commands.

**File names** ("Saltwater.Choir.2022.1080p.WEB.webm") in Downloads and the Inbox wrap after their dots, underscores and hyphens, never mid-word; only a long run without separators breaks where it must. **Web addresses and paths** wrap after their slashes, dots, hyphens and other separators, never inside "https://" and never with a line that starts with a separator ("…/live-at-" then "the-pier", not "…live-at-the" then "-pier"); one inside a sentence ("enter this address: http://stash.local:8788") moves to the next line whole and breaks only when it is longer than a line. **Short facts stay whole:** a date ("Oct 14, 2026") never splits inside a sentence, and a folder's name in a list ("Grandma's Slides/") is shown whole: a short one keeps its line, and one too long for the row wraps at its spaces and separators instead of ending in an ellipsis, because a phone shows no tooltip. On phones a folder row's icon sits at the top, beside the name and its counts, with "Make a library" under them.

**Dates and times** of photos and home videos are the camera's clock as written (`taken_local`), the same for every viewer in every time zone ("Jun 14, 2024, 8:18 PM" is what the camera showed); a month heading is the server's month as written. Times the server records (added, last used, expires) are moments, shown in the viewer's own time zone.

**The Sentence Case Rule.** Every label, heading and button is sentence case. No uppercase eyebrows, no letter-spaced labels, no em dashes.

**The Say It Once Rule.** A state is named once per place. A status line has a short name and, only when it adds something, a reason and what still works ("Torrents off" and "Web links and uploads still work.", not "Torrents unavailable" and "Torrents are turned off on this server."). One word per state across the app: "off" when torrents are off on purpose, "unavailable" when the engine is not answering ("Torrents unavailable: the torrent engine is not answering"; "Not answering" for the engine in System), "paused" while the VPN connects, "blocked" when the VPN fails. A VPN reads "Protected · NordVPN · Netherlands", each part once; when it wraps, it wraps between parts and no line starts or ends with a dot. Facts under a status line never repeat it (no "Provider: NordVPN" under "Protected · NordVPN · Netherlands"), a value never repeats its label ("ffmpeg: 6.1.1", not "ffmpeg: ffmpeg version 6.1.1"), and a form's live preview is the one place that says where a file goes ("Will move to Other files", not also "Goes to Other files" above it). What is missing is said once too: while a field shows its own error ("Enter the episode number."), the preview leaves out its hint ("Add the episode number to see where it goes."). A status being checked is its label alone ("Checking VPN", no detail), and one that could not be read says what still works ("VPN status unavailable" and "Web links and uploads still work."). When the server does not answer at all, the page says so once and leaves the VPN line out, because nothing works then.

## Layout

**Shell.** Desktop uses a sticky 228px sidebar with the brand, Home, Search, libraries in the owner's order, Other files, Inbox and Downloads. The circular Settings button sits beside the brand in the navigation header. The foot holds VPN and account status. Only the middle scrolls when the libraries need more space. The main column is at most 1320px with a `clamp(24px, 5vw, 64px)` gutter. Under 800px use a compact top bar with the full navigation drawer and a floating bottom dock for Home, Search, up to two visible libraries and Downloads. The dock uses icon-only links. Settings and the menu remain circular controls at the trailing edge of the top bar. Reserve space under the last page element for the dock and safe area.

**Page header.** One h1, at most one sentence under it, then 24px to the content on desktop or 16px on phones. Trailing actions are rare (Inbox's "Accept all suggestions"); when the action is the page's only way forward ("Go to Home" on a not-found page) it sits under the sentence.

**Settings.** The Settings h1, then a tab strip (one tab per section), then the section's one-sentence lead. Under 640px an owner's six tabs would scroll sideways and hide Libraries and System, so they become one full-width section picker (Astryx Selector) that lists every section; a member's two tabs fit and stay tabs. Every section keeps its own address (`/settings/vpn`). Each section keeps its h2 for the document outline but hides it, because the selected tab already shows the name. Sections are groups: on screens 1100px and wider, a 200-260px intro column (h3, one or two sentences, and the group's action, such as "Invite someone", "Add a passkey" or "Create a token") beside the controls, with 48px between the columns. Groups are separated by a thin top rule and 32px of padding; wide tables (the audit log) stack the intro above.

**Search.** Keep the current scope beside the query. On a narrow phone with large type, shorten the global scope to “All + Inbox” and keep the pressed star on a 48px target. The open picker always spells out the options. On a short landscape screen, use a single row with a sort icon and leave the full names in its menu. Put the zero count by the heading when the recovery actions move ahead of the explanation. Clearing a query preserves the scope, order and favourites filter.

**Media grids.** Columns come from `repeat(auto-fill, minmax(…))`, never fixed counts: posters 2:3 at least 148px with 20px columns and 28px rows, 16:9 frames at least 208px, square photos at least 112px with 4px gaps grouped by month. Which one a library uses is its `layout`, decided by the server (docs/architecture.md, Libraries): `posters` and `series` draw posters, `frames` and Other files draw frames, `timeline` draws photos. Home shelves scroll sideways with snap points: posters 168px, frames 288px, photos 148px (132, 232 and 112px on phones, edge to edge with the gutter kept as scroll padding). Shelves with one or two tiles sit side by side instead of taking a row each. Home has one shelf per library, in the owner's order, each holding up to twelve of that library's newest items, so a burst in one library never pushes another off Home; a library of series holds one tile per show instead (up to twelve, the most recently added first, from the server's `shows`), so its shelf agrees with its count; photos are square tiles without captions. A show is pictured by its poster everywhere in its library (Home, the library page, the show's page): the server's choice, its first episode in that library with a picture.

**Facts.** Short facts (a file's video, audio and size; the VPN's server, protocol and kill switch; background jobs) read as columns: label above value, 32px between columns, wrapping on narrow screens. Longer fact lists use label-beside-value rows.

**Rhythm.** 8px inside a field, 16px between related items, 20px between form fields, 24px between a section heading and its content, 32px between page blocks, 48px between Home sections on desktop and 32px on phones.

## Elevation & Depth

Keep reading surfaces opaque. Group rows with spacing, flat fills and the occasional divider. Keep outlines on input fields and keyboard focus. Use a fine divider or whitespace between groups. Floating web navigation and player chrome sample the scrolling content or picture behind them with 28px backdrop blur. Use the Kozu control fill for the header circles (42% light, 34% dark) and toolbar fill for the dock (52% light, 44% dark). Compact menus use 40px blur with the overlay fill (70% light, 60% dark). Compress backdrop contrast before compositing the tint to keep foreground icons legible. Give floating controls a fine edge over flat backgrounds. Fall back to opaque surfaces when backdrop blur is unsupported or reduced transparency is requested. Native behavior and fallbacks are documented in `android/DESIGN.md`.

Use immediate pressed or loading feedback during an action. A short check draw and pulse confirms selected actions after the server accepts them. Reduced motion shows the completed check immediately. Shelf scrolling retains native input behavior.

## Shapes

Use the Kozu 4px spacing grid, with 8px between related controls. Use 12px control, 16px panel and 24px dialog radii as the default. Small status marks and thin progress tracks use tighter geometry. Maintain a quiet radius on media so the imagery still defines the tile. Keep touch targets at least 48px, even when a checkbox or icon is drawn smaller.

## Components

### Reading and control sizes

Keep the picture, its title and the remaining time together. On a short landscape phone, place the title beside a smaller frame so the next shelf heading clears the floating dock. On narrow screens let names wrap at natural breaks and keep a number with its unit. Use the document font size to scale the text. Keep the space for a thumb or keyboard focus independent of the visible icon and corner radius.

When a filter narrows access to a long list, make the current selection count and next action easy to reach. Moving between filters and results preserves manual selections. For bulk imports and Trash, confirm the files and destinations reviewed. If those change, ask for a fresh decision before writing.

### Buttons and fields

Use one primary action per task. Put a field label above its control, supporting copy next to the label and errors under the field. Use the distinct theme focus ring plus a visible selected indicator on controls that toggle. Keep the hit area full size when a compact glyph sits inside it. Provide a programmatic name for icon buttons and dialog triggers. Separate settings groups with space or a divider.

### Navigation
- **Sidebar rows:** 48px targets with a 16px Lucide line icon at stroke 1.75, then 8px, then the 14px medium label, the icon centred on the label's line. Icon and label share the secondary ink at rest and primary ink on the selection tint. The current destination is the place the page belongs to: its address or anything under it (a show's page is inside its library), and on an item's page (`/item/:id`) the item's library, Other files, or Inbox for a file waiting there; an item outside all of them (a folder that is not a library, the trash) marks nothing. Use each destination’s existing icon in all states. The Inbox count stays a neutral badge at the trailing edge.
- **One icon per destination, everywhere:** fixed places keep fixed glyphs: Home `house`, Other files `file-text`, Inbox `inbox`, Downloads `arrow-down-to-line` (as on Home's downloads notice), Settings `settings`. Each library shows the icon its owner chose from the curated list (docs/architecture.md, Libraries; the four starting libraries use Movies `film`, Shows `tv`, Home Videos `clapperboard`, Photos `image`), and that same glyph is its empty-state icon and the placeholder on its picture-less tiles. The fixed glyphs are not in the list, so no library can look like Home or Inbox, and neither is `folder`, which belongs to folders that are not a library. Fixed places are defined once (`web/src/app/navigation.ts`) and library icons map through one table of names to lucide-react components, so the sidebar, the phone menu, the quick links, Home and the Android app never disagree. A name the web does not know draws `folder`.
- **Library names in navigation:** one line; a long name ends in an ellipsis and keeps its full text in a tooltip and as the link's name. Names are the owner's words, shown as typed (no case change).
- **Phone:** the drawer lists the named destinations. The floating dock centers a 20px glyph in each 48px circular target. The active glyph uses lavender over a filled selection. Keep accessible names, hover titles and an inset keyboard focus ring.
- **Settings:** the gear in the navigation header opens Settings. In the compact header it sits beside the menu button. The opened menu also lists Settings by name.

### Disclosure rows
A Collapsible trigger ("Use a WireGuard or OpenVPN file instead") is a 48px row with the chevron before a semibold label; the theme sets the height (`collapsible-trigger`), so every disclosure keeps the target.

### Status tag
- **Style:** subtle surface fill, pill corners, 12px secondary text, a 7px status dot. One line: in the narrow sidebar a long VPN name ends in an ellipsis, with the whole label in its tooltip (with the detail) and for screen readers. Only a long reason in a narrow column (System) may wrap.
- **Use:** the VPN in the sidebar foot and on Downloads, engine and passkey health in System, failed job counts.

### VPN status panel
The VPN page opens with a panel: a status dot and a title in words ("Protected · NordVPN · Netherlands", "Torrents are off on this server"; a list of names wraps between its parts, each dot staying with the part it introduces and dropping away at the start of a line), one detail sentence only when it adds a reason or says what still works, an explanation of what the tunnel covers, Reconnect and Remove, and the connection facts (public address, server, protocol for NordVPN, connected since, kill switch, and the provider only while the status line does not already name it). With STASH_ALLOW_NO_VPN the title is "No VPN: torrents use this network" with the reason (naming an unused saved VPN), without the tunnel explanation or Reconnect; facts are only the public address and the kill switch; the setup group says "Not used while torrents skip the VPN." and how to turn the VPN back on (recreate the container, never "restart": a restart keeps the old environment), and the Web downloads choice is greyed out under "There is no VPN on this server, so they use this network." The page names the variable twice: once as the reason, once in the way back. On Downloads and the share page the tag "No VPN: torrents use this network" is followed only by the reason ("STASH_ALLOW_NO_VPN is on. Your router must protect the traffic."; for members "The server is set up this way.").

### Media tile
- **Character:** the picture is the tile. Thumbnail at its shape's ratio with a 10px radius, then the title (two lines, then truncated) and one metadata line ("2014 · 1 min", "Jun 13, 2024 · 12 s", "PDF · 592 B").
- **States:** a 4px lavender bar on an opaque Stage Black track along the image's bottom edge shows partial watch progress; hover tints the image; keyboard focus rings the whole tile. Files without a picture show a 22px icon on Zinc Subtle: the library's icon in a library, the file type's (music, document) in Other files.

### Episode rows
A 176px 16:9 frame, then the episode's name, then its state ("Watched", "Up next · 5 min left", or its runtime). Inside its show an untitled episode is "Episode 3"; the code ("S01E03") appears only above a real episode title. The show's Resume or Play button names the code, and the line under it names the episode.

### Rows in panels
Downloads, Inbox decisions, people, devices, passkeys and browsers are rows inside one opaque panel, separated by thin dividers: name, a metadata line, and actions at the trailing edge (a quiet "More" menu for rarer actions).

### Devices
Settings, Devices lists the connected devices, then how to connect each kind, the Android app first: "Android app" (what it does in one sentence; where it comes from: for an owner "It is not in a store, so you build it once." with a link to how, for anyone else "Get the app from whoever runs this server."; enter this server's address; then what always works first, "Choose Pair with a code and approve it on the page it opens, or here.", and the passkey only as what comes once the server is set up for it, with a link to how for an owner), then "Chrome extension", and last "Share without the app" (install PopcornStash from Chrome's menu, which adds it to the phone's share sheet). The steps never offer a way in that a default server does not allow. The share page's "On Android" note says the same in one paragraph. Group headings in the intro column are balanced (`text-wrap: balance`), and short enough to sit on one line there, so none leaves one word on a line of its own.

### Empty states
Astryx EmptyState in a flat panel: a 28px line icon (stroke 1.5, the same icon as the place's tile placeholder: a library's own icon), a short title ("Nothing in Kids yet"), one or two sentences that say how the space fills, and at most one action. Inside an existing panel the frame is dropped. The sentences add to the page's subtitle and the controls above rather than restating them (empty Inbox: "Everything new was sorted on its own."; empty Downloads: "Every file takes the same path into your library." above the three steps).

### Library pages
Each library page is its name as the h1 (exactly as the owner typed it) and one sentence that counts what is there ("214 videos", "12 shows, 140 episodes", "3,214 photos"). Video libraries open in the feed; All videos keeps the arrangement their `layout` names. The page frame, the toolbar and the tiles are the same whatever the library; only the arrangement changes.
- **Video feed:** within the current library, Continue watching when present, Suggested for you when present, Recently added, then collection shelves. All reuse the existing `Shelf` as horizontal 16:9 frame carousels, with Section headings, title and metadata below each picture, the watched bar, touch scrolling, keyboard focus traversal and paging buttons when cards overflow; reduced motion removes smooth scrolling. Continue watching has wider cards with a play affordance and resumes in one step. Left and Right move between tiles, Up and Down move to the nearest visible card in the adjacent row, and Home/End reach the edges. Recently added's "See all" opens All videos. Collections have a folder icon, name, video count and "Open collection" link, which opens the collection's paged videos including every descendant with Collapse subfolders on. Keep empty collection headings with "No videos in this collection yet." Collections arrive twelve at a time with up to eight previews each; "More collections" loads the next page and offers a retry after failure. Loading uses the existing shelf placeholders; a failed feed uses the existing load error and retry.
- **Folder view:** keep collection search and sort beside the content, with a single top-right menu for creating, renaming and flattening folders, showing or collapsing subfolders, and entering or leaving video selection. Open video collections collapsed. Use the up control to return to the parent. The display toggle leaves the actual folders in place.
- **Downloads:** keep the optional Group by library control next to In progress. Apply it to both status sections and label unassigned transfers Automatic sorting. Torrent review scrolls inside the dialog, with the selection summary and actions in its footer.
- **Library options:** a quiet three-dot menu beside Search offers "Video feed", "Folder view" and "All videos", plus "Organize files" for owners or "Browse folders" for members, and "Edit library" for owners. Folder view retains the existing hierarchy, Collapse subfolders and explicit Folder actions for physical creation, previewed renames and flattening.
- **All videos, posters and frames (one-offs):** the search, sort and favourites toolbar over an infinite grid of poster or frame tiles. Metadata: a year and runtime for posters ("2014 · 1 h 52 min"), a date and runtime for frames ("Jun 13, 2024 · 12 s").
- **All videos, series (episodes):** a poster grid of shows ("3 seasons" or "12 episodes" under each), then each show's page: its poster, Resume or Play naming the code, and episode rows grouped under a season picker. The back link names the library.
- **Timeline (photos):** months as `title` headings with their counts, square tiles 4px apart, and the Lightbox viewer.
- **Empty:** the library's icon, "Nothing in Kids yet", and how it fills: "New TV episodes land here on their own." when it takes something; "Files you accept from Inbox into Kids show up here." when it takes nothing. The owner also gets "Edit library" as the one action.
- **Other files** is not a library and has no settings: a frame grid with file-type placeholders, and one sentence under the title: "Music, documents and anything else. Only you and the owners see these." for members (everything a member sees here is a file they added), "Music, documents and anything else. Each file is seen by the person who added it and the owners." for owners.
- **Gone:** a library that is deleted or hidden while open shows the not-found page ("This library is not here any more." and "Go to Home").
- **On Home:** Continue watching first when present, then Suggested for you when present as a frame shelf of unstarted local videos, then one shelf per library in the owner's order. A shelf's heading is the library's 18px icon (Zinc Muted, stroke 1.5) and its name in Section type (16px; on Home it is an h2 in the outline, drawn at Section size, so web and Android agree), the count in Metadata, and "See all" at the trailing edge; a library with nothing yet keeps its heading with "Nothing here yet" in place of the shelf, so the order stays readable. A series shelf has a poster tile for every show (up to twelve) with one line under the name: "New: S01E03" for one episode added in the last 30 days, "6 new episodes" for several, else its count ("5 episodes"), so "3 shows, 18 episodes" shows three shows. Consecutive short shelves (two tiles or fewer, or nothing yet) share one wrapping row, so the order still reads left to right; a short shelf with no short neighbour keeps the full width, so its "See all" lines up with the others. Other files, when the person has any, ends Home as a heading of the same kind (its `file-text` icon, "Other files", the count, "See all") over one quiet sentence, "Music, documents and anything else.": it is not a library and has no shelf. When there are no libraries at all, the owner sees one EmptyState ("No libraries yet", "Make a library") and members see "Nothing has been shared with you yet."
- **In Downloads:** a sorted download names where it went, from the server's `destinations`: "In Kids" as a link to the library, "In Other files", or "2 waiting in Inbox"; a person never sees a library they cannot open. A sorted download with no destination left to show (its files went to a library the person cannot see, or were deleted since) says only "Sorted". Members see their own downloads in every state and someone else's only once it is sorted into something they can see, so Downloads never names a file on its way to a library they cannot see. A row that leaves a person's view (the server's `removed` event) disappears without a message.

### Library settings (owner)
Settings, Libraries (`/settings/libraries`) replaces the old Library tab. Its groups, each with the intro column:
- **Libraries:** "What the sidebar and Home show, in this order." with "Make a library" as the group action (the section's one primary button). One panel of rows: the library icon at 20px on a 40px Zinc Subtle square (8px corners), the name in Label type, and one metadata strip of three facts spaced 16px apart: what it is ("Series", "One-offs", "Photos"), what it takes ("Takes TV episodes", "Takes nothing new"), and who sees it ("Everyone", "Only Ana and Sam", "Only owners"). The row opens the editor; a quiet More menu holds "Move up", "Move down" and "Delete". Moving applies at once and keeps focus on the moved row's More button; a row whose folder is missing or read-only adds the Warning dot and "Folder missing" or "Folder read-only" to its strip.
- **Folders not in a library:** shown only when there are some. "Only owners see what is in them. Make one a library to share it." Rows with the `folder` icon, the folder name in the code font with a trailing slash (`Kids/`) on one line, counts ("124 videos  12 photos"), and "Make a library" as a secondary button (at the row's trailing edge; on a phone under the counts, so the name keeps the row's width) that opens the editor with that folder chosen, the name and type prefilled from the server's suggestion, and "Who sees it" on "Only some people" with nobody chosen.
- **Sorting, Folder layout, Scan the folder, Trash:** as before, except that Folder layout lists only the fixed places (Other, Inbox, Downloads) and how a sorted file is laid out by kind inside any library's folder (`Title (Year)/`, `Show Name/Season 01/`, `2024/06/`), and that a trashed file its library would no longer show has no Restore and says why in its metadata line, in the server's words ("Kids does not show this kind of file any more, so it stays in the trash.").

**The editor** (`/settings/libraries/new`, `/settings/libraries/:id`) is a page inside Settings with a back link ("Libraries"), the library's name (or "New library") as its heading, the same grouped form, and one primary action at the end: "Make library" or "Save changes", with "Cancel" as a ghost beside it. Errors sit under the field the server names (`error.field`).
1. **Name and icon:** a TextInput ("Name", 40 characters) and the icon picker. Under them, captioned "In the sidebar", a preview of the sidebar row as it will look (icon and name on the selected navigation fill), so the owner sees the pair before saving.
2. **What it holds:** a RadioList "Videos" or "Photos"; for videos a second RadioList, "Series" ("Shows with seasons and episodes") or "One-offs" ("Films and clips that stand on their own"). On a library that holds files the type is a fact, not a choice: the group says "The type can change only while the library is empty." and shows a fact row "Holds  Videos, arranged as series" (or "Videos, arranged as one-offs", "Photos") in body text at full contrast, like the folder's fact row, never greyed radios the owner can barely read. Android shows it the same way.
3. **New files:** a CheckboxList "Sort these here" listing only the kinds that fit the chosen type (Series: TV episodes; One-offs: Movies, Camera videos; Photos: Photos). Each item's description says where that kind goes now: "Sorted into Films now", "Not sorted anywhere: these wait in Inbox", or, once checked, "Moves here from Films" ("Sorted here now" for a kind this library already takes, "Sorted here from now on" for one nobody took). Changing the type unchecks kinds that no longer fit. Saving a library that takes a kind from another asks first, in an AlertDialog: "Sort TV episodes into Kids?", "New TV episodes will go to Kids instead of Shows. Files already sorted stay where they are.", with "Move and save" (or "Move and make library") as its primary action.
4. **Folder:** when making a library, a RadioList "Make a new folder" (a TextInput, "Folder name", that follows the name until the owner edits it) or "Use a folder that is already there" (a Selector of the folders not in a library, with counts), and the live preview "Files stay in Kids/. Nothing is moved." for an existing folder. When the chosen type will not show some of that folder's files (from the folder's counts: photos in a Videos library, other files anywhere), the preview adds one sentence: "12 photos and 3 other files there will not show in this library." When editing, a fact row "Folder  Kids/" and "Renaming the library keeps this folder."
5. **Who sees it:** a RadioList "Everyone" or "Only some people"; the second reveals a CheckboxList of members by name, with "Owners see every library." under it. Choosing nobody is allowed and reads "Only owners" in the list. A library with a new folder starts on "Everyone" (there is nothing in it yet). A library made from a folder that is already there starts on "Only some people" with nobody chosen, because its files were seen by owners only until now; the group's live preview then says who will see what is there: "Only owners will see its 124 videos.", "Everyone will see its 124 videos.", "Ana and Sam will see its 124 videos." (counting only what the chosen type shows).
6. **Delete library** (editing only), last and apart: "Takes Kids out of the app. Its files stay in Kids/ and only owners will see them." and a destructive secondary "Delete library", confirmed in an AlertDialog titled "Delete Kids?" with the same sentence, "Delete library" and "Cancel".

### Icon picker
An Astryx ToggleButtonGroup (`type="single"`) of icon-only ToggleButtons, one per name in the curated list, in the server's order (screen, photos, people and home, places, pastimes, general). Each button is a 44px square with the 20px Lucide glyph at stroke 1.5, 8px corners and 4px between buttons, wrapping in rows (8 per row in the 400px form column on desktop, as many as fit on phones). At rest the glyph is Zinc Muted; hover takes the quiet fill; the chosen icon sits on the selected navigation fill with a Zinc Ink glyph and a 1px Zinc Ink inner ring, so it reads as chosen without blue (The One Accent Rule); focus keeps the 2px lavender ring. Every button's label is the icon's plain name in sentence case ("Party popper", "Paw print"), the same name on the web and Android (docs/architecture.md, Icons), shown as its tooltip and read by screen readers; arrow keys move between buttons, and Space or Enter chooses. A new library starts on `film` for videos and `image` for photos until the owner picks.

### Choosing a library in Inbox
Each Inbox row's destination is a Selector labelled "Library" (the label read by screen readers; the row's file name and reason already frame it) that lists, with their icons, only the libraries the person can see that fit the file, then Other files after a divider; the suggestion is preselected, and the Selector is the row's one statement of where the file goes. It leads the row's action line, 280px wide (the full width on phones), followed by Accept, Edit and Ignore. With one place to go (a document can only go to Other files) the Selector is read-only. When the chosen library is a series and the file has no show or episode number yet, Accept reads "Add details" and opens the Edit form instead of failing. When someone else added the file and the person sees it only because a library they see takes that kind, the Selector lists that one library and nothing else: sending it anywhere else is for the person who added it and the owners. The API does not say who added a file, so for members any row whose suggestion names a library is treated this way (docs/architecture.md section 10). The Edit form (title, year, show, season, episode) keeps the same Selector and its live preview is the one place that says it in words ("Will move to Kids"). Accept sends the library the row shows, never a later guess.

The row's reason line comes from the server's `waiting`: the classifier's sentence when it is unsure ("Not sure this is a movie."); "No library takes TV episodes yet." for owners, or "Choose a library for this file." for members, when no library the person can see takes that kind (the Selector then reads "Choose a library" and Accept waits for a choice); "The library's folder is not available." when the library's folder is missing or read-only; and no reason line when the suggestion only needs accepting. "Accept all suggestions" skips rows without a library and says "Choose a library for 2 files." Ignored files sit after the waiting ones under a closed disclosure, "Left where they are (3)", with the same row and Accept.

### Organize
Owners move a file into a library, or to another one, from the item's More menu ("Organize into library", or "Move to another library" for a file already in one). The dialog says where the file is now, then holds the same Library selector, details and live preview as the Inbox edit form; its primary action names the destination ("Move to Home Videos").

### Player and lightbox
Native `<video>` playback (HLS through hls.js wherever Media Source Extensions work; the browser's own HLS only where they do not) on the Stage Black stage, with Astryx Button and Slider controls in dark MediaTheme; Play or "Resume from 0:31" as the primary button over the poster with "Start from the beginning" as a ghost below it; quality, audio and "Next episode" in a bar under the stage. A photo's page shows it on the same stage (24px of black around it on desktop, edge to edge on phones) with a full-screen button on the photo's own top-right corner; photos open in Astryx's Lightbox with arrow keys, a count, the date and camera, and "Download original". In the viewer the photo keeps the same inset on every side on desktop (the controls' 12px offset, their 44px size and 12px again), and runs edge to edge on phones; the close, previous and next controls are 44px Media Control discs, and an arrow at the first or last photo stays in place at 40% opacity.

Playback controls keep play/pause, seeking, mute and volume, and fullscreen, with 48px button and seek targets. Keep elapsed time and duration visible whenever the controls show, including on compact screens; move the times above the track rather than shrinking targets. Element fullscreen includes the controls and previews; Safari native video fullscreen is the fallback, and the fullscreen action is omitted when neither API exists. Keyboard and focus access remain available when the chrome hides.

Hovering the seek track or changing its position shows a compact preview above the track: a fitted 16:9 frame and tabular target timestamp, on Stage Black with the existing media corners. The preview follows the target within the control strip's edges and shrinks on narrow screens. Dragging changes a draft position until release; direct taps and keyboard slider changes seek normally. Frames come from the signed-in server after a short debounce, without browser caching; stale frames are hidden, and loading or failure keeps the target timestamp visible.

### Drop overlay
The whole app accepts dropped files; a full-window overlay says where they will go.

## Do's and Don'ts

### Do:
- **Do** let posters, frames and photos provide the colour. Keep the chrome graphite.
- **Do** show the real state of downloads and the VPN in words, with the dot as a second signal.
- **Do** keep one primary action per view, 48px targets and a visible 2px focus ring.
- **Do** say where a file will move before moving it ("Will move to Kids", "Will move to Other files").
- **Do** show each library with the icon and the name its owner chose, everywhere it appears, and nothing about a library a person cannot see.
- **Do** give each page one h1 and at most one sentence under it, wrapped so no word sits alone on the last line.
- **Do** put a settings group's action under its description, and a lone way forward under the page's sentence.

### Don't:
- **Don't** put blur behind dense lists and workspace panels. Reserve it for floating chrome and overlays.
- **Don't** use status colours as action colours.
- **Don't** repeat a state, a name or a code twice in one place (a title and detail that say the same thing, "NordVPN · Netherlands · nl812 · Netherlands", "S01E01" above "The Lantern Keepers S01E01").
- **Don't** nest boxed cards inside a panel.
- **Don't** hide the VPN state when torrents exist.
- **Don't** show file paths to family members unless they open details.

## Popcorn family assets

The web header, sidebar and sign-in page use the standalone Lucide Popcorn symbol in the text color: 26px in the brand lockup, 40px for a large standalone mark, stroke 1.75. Keep the full contour visible. The flattened gradient app tile is for launcher/install surfaces, not in-page branding.

The shared handoff template is `design-family/DESIGN.md`. The app icon uses the merged popcorn silhouette in `brand/popcorn.png`, rendered and exported by Apple Icon Composer from `brand/PopcornStash.icon`. Material, lighting and the blue gradient are flattened in `brand/popcornstash.png`. PopcornSR uses violet and PopcornBatch uses orange (`brand/family/`); The app tile gradients are independent of the Kozu workspace palette.

### Download destination

Add and Share offer “Where it goes”, default “Sorted automatically”, before the confirmation action. Use the existing library names and icons, equal control targets and normal flat surfaces. The choice applies to links and files from that form; loading or a failed library fetch leaves automatic sorting available. Interrupted uploads keep their original choice.

### Transfer row layout and hierarchy

Use the Apple HIG layout principles of clear hierarchy, alignment and adaptive spacing, while retaining platform controls (48dp touch targets on Android). The name leads, one changing status follows, and a single determinate dot-matrix track and percentage anchor the web row. Allow two lines for long download names and preserve the complete accessible name. A centered magnet glyph identifies torrents. Desktop content fits beside its 64px icon; on phones the status and telemetry use the available width below the filename and actions. Large text may increase row height. Never shrink actions to force density.

Download and upload rates and connected peers are quiet, noninteractive chips. Green denotes incoming bytes, blue outgoing bytes; arrows and accessible labels convey direction independently of color. Zero rates are neutral. Unknown peers say “Peers pending”; they are not reported as zero. Metadata waits say “Fetching torrent details”, known-size discovery says “Looking for peers”, and paused/queued reasons take precedence. No duplicated kind/status labels or “Idle” line. Keep errors visible below progress.

References: [Apple layout](https://developer.apple.com/design/human-interface-guidelines/layout), [progress indicators](https://developer.apple.com/design/human-interface-guidelines/progress-indicators).

The Files action opens the same manifest used during torrent review. Keep the file name above its verified progress and give each unfinished selection a Skip action. Show the number of files to keep in the Finish completed confirmation. Preserve the reader’s search and draft choices when new progress arrives.

### Concentric geometry

Keep all custom corners on the shared semantic radius tokens: controls 12px, panels 16px and dialogs 24px. Media and glyph wells use the tighter media scale. When a surface closely frames another,
use `outer radius = inner radius + inset` on every adjacent edge; include a real layout
border in the inset. Astryx menus and segmented controls already derive their inner radius
from their own padding; retain that behavior. A full-bleed layer inherits its parent's
corners, circular controls share one center, and progress fills clip within their track.
Separate form fields deep inside a panel retain the control radius rather than taking a
negative corner. Episode hover surfaces use an equal 8px inset around 10px frames, hence
an 18px derived outer corner. Do not give unrelated nested layers the same radius.

The transfer percentage is the first neutral telemetry chip, beside the down/up/peer
chips with the same height and vertical center. The filename owns its line; the percentage
never floats at its trailing edge. Narrow windows may wrap complete chips, keeping icons
and text centered; actions retain their full touch targets.

The optional public-tracker setting lives with the existing torrent settings and Save
action. State the daily refresh, VPN use, private-torrent exception and brief reconnect
in the switch's description; link the maintained source, without showing a wall of URLs.


### Search and explicit organization

Search is always one tap away. Use one labeled scope selector and the existing search/list patterns. Library folder browsing shows the current path, Up one folder and immediate child folders. Owners select files with named checkboxes and an explicit selected count. Destination browsing and confirmation state where the files will move; partial failures stay visible and selected. Inbox deletion uses the same selection pattern and a recoverable Trash confirmation. Android shows a circular Settings button in the top bar. Downloads, Home and Search have evenly spaced icon-only targets; compact windows keep the bottom row and large windows keep the centered left rail. Player double-tap feedback is brief, on the chosen side, with no decorative motion; physical left means back and right means forward in every language.

Shared layout refinements: desktop brand and page-title/action rows begin at 28px and share a 48px header height. Mobile retains its compact top bar and 20px content inset. Web checkbox indicators are 20px with a 5px radius; the whole label row has a minimum 48px press target. Reduce marks, never hit areas. Torrent review shows types and per-file size bounds. Optional name rules open from Name filters and are visible by default when saved. Filter updates the local selection explicitly, followed by manual overrides and one final Start/Save action. Keep the file search separate: it narrows the visible list without changing selections.


### Download folder organization
The source download is the main folder. Show its videos together by default. Put Show subfolders, Collapse subfolders, Select videos and folder actions in the library menu. Use counts and breadcrumbs when browsing child folders. Keep changes to the view separate from physical moves and renames. A rename shows source/destination, file/folder counts and blockers before Rename on Atlas. Cancel never writes; a failure requires a fresh preview. Maintain Astryx controls, compact checkbox marks with 48px targets, wrapping toolbars and Kozu typography.
