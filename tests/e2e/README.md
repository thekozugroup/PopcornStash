# End-to-end tests

Playwright drives Chromium against the real `popcornstash serve` and a freshly built sample stash. Passkeys use Chrome's virtual WebAuthn authenticator (DevTools protocol: `ctap2`, `internal`, resident keys, user verification), so no hardware or mocks are involved.

## Run

From the repository root:

```sh
npm --prefix web run build          # the debug server serves web/dist from disk
cargo build -p popcornstash         # target/debug/popcornstash
npm --prefix tests/e2e ci           # @playwright/test 1.56.1 (Chromium revision 1194)
npm --prefix tests/e2e test         # or: cd tests/e2e && npx playwright test
```

Needs `ffmpeg`/`ffprobe` on the PATH (exiftool and vips are used when present). The suite uses Playwright's Chromium from `PLAYWRIGHT_BROWSERS_PATH`, which defaults to `/opt/pw-browsers`; elsewhere install it once with `npx playwright install chromium`.

Useful variables:

| Variable | Default | Meaning |
|---|---|---|
| `E2E_PORT` | `8788` | Port for the test server (`http://localhost:<port>`; passkeys need `localhost` or HTTPS) |
| `E2E_SERVER_BIN` | `target/debug/popcornstash` | Server binary to test |
| `E2E_CHROMIUM` | Playwright's Chromium | Another Chromium-based browser binary, for example Chrome with H.264 (see Playback) |
| `E2E_KEEP` | unset | `1` keeps the temporary stash, config and `server.log` after the run |
| `E2E_LOG` | `info,tower_http=warn` | Server log filter (`STASH_LOG`) |

Results land in `test-results/e2e/` (traces and screenshots of failures) and `playwright-report/` at the repository root; both are git-ignored. `npm --prefix tests/e2e run check` type-checks the suite.

## What a run does

`global-setup.ts` makes a temporary folder, builds the sample stash with `scripts/dev-fixture.sh`, makes three small clips for the upload and Inbox tests, and starts `popcornstash serve` with `STASH_ROOT`, `STASH_CONFIG`, `STASH_PUBLIC_URL=http://localhost:8788` and `STASH_BIND=127.0.0.1:8788`. No supervisor runs, so torrents are off. The first-run setup code is read from the server log. Teardown stops the server and deletes the folder.

The `first-run` project registers the owner and saves the owner's cookie and passkey; every other spec depends on it. Specs share one server and run in file order on one worker:

| Spec | Covers |
|---|---|
| `first-run` | `setup_required`, `/setup` with the code from the log (and the hint that `admin setup-code` prints a new one), owner passkey, lands on Home |
| `01-auth` | Sign out and back in with only the passkey; a browser without it stays at `/login`; owner recovery with `popcornstash admin reset-owner` |
| `02-library` | The four starting libraries: the sidebar in order with each library's icon, Home's shelf per library (icon, name, count, See all) and Other files, the old addresses (`/movies`, `/shows/:name`, `/photos`, `/settings/library`) redirecting to the library that takes that kind, Movies, Shows and seasons (one picture per show), Home Videos dates, Photos viewer with arrow keys and readable buttons in light mode, Other files with music and document icons; an item's page marking its library in the sidebar; month headings and camera times as written for a viewer in Los Angeles; an off switch's edge and knob, and an unchecked radio's and checkbox's edge, at 3:1 or more in light and dark; a photo whose EXIF date is rewritten while Photos is open moving to its new month (and back, in order) without a reload (when exiftool is installed); the circular Settings header action and icon-only phone quick links (Home, Search, the first two libraries, Downloads), the phone menu, no sideways scrolling at phone width, and a date kept whole there, a short folder name on one line, a long one wrapped and never cut off, and the folder's icon beside its name above Make a library |
| `03-sorting` | Startup scan moved Inbox files on disk; the owner's own folder is left alone; the ambiguous file in Inbox with its Library selector (the suggestion preselected, only libraries that fit), Edit into Movies with the live preview, and an open Movies page shows it; a file copied into Inbox while running is sorted and Movies updates live; Organize moves an owner-folder file into a chosen library only on request; Trash and restore, with the trashed item's picture and no requests for the gone item |
| `04-playback` | Direct play with range requests; HEVC/AC-3 MKV over HLS; segment alignment and resume; a resume starts at the resume segment (hls.js, even where the browser claims native HLS); progress saving and Continue watching; a show offers Resume only where the player resumes |
| `05-uploads` | Upload from Downloads and by dropping on the page; progress, `Downloads/Completed`, sorting, library; a paused upload keeps its progress, and cancel cleans up |
| `06-links-and-torrents` | Private-address links are refused plainly and never fetched; magnets are refused while torrents are off (`torrents_off`), Settings, the share page and the link field say so; the STASH_ALLOW_NO_VPN warning on every VPN surface and on the share page; the share page for links |
| `07-people-and-devices` | Invite link and member passkey, with the owner's People page updating by itself; members cannot reach owner settings, and their Devices page says to get the app from whoever runs the server; device pairing, token delivered once, scopes |
| `08-security` | Cookie writes need a matching Origin; CSP and other headers; sandboxed library files; cookie flags |
| `09-android-share` | The manifest's files share target; a photo and a video shared through the service worker, confirmed, uploaded and sorted, with the kept copies deleted; Cancel; sign-in first; a reload mid-upload continues by itself; on a shared tablet, Sign out deletes the kept files and cancels the upload, and an upload cut off by the end of a session never continues under the next person; links still use the link flow; Settings, Devices leading with the Android app (where it comes from, pairing first and the passkey once the server is set up for it, every group heading on one line), and the On Android notes |
| `09-system` | Settings, System: the version links to the source code and hardware acceleration can be chosen; with `STASH_HWACCEL` set (the server's `set_by_env` answer, played back to the page) the control is greyed out with the variable named, and saving the other streaming settings leaves it out of the request |
| `10-libraries` | Making a library in Settings (name, icon picker, series, taking TV episodes from Shows after a confirmation, only owners; the checkboxes in the radios' column) and seeing it in the sidebar with its icon; moving it up; a new episode sorted into it and its page following live; a member without access gets "not here" for the library, its show and its item by address, and 404 from every library, item, thumbnail, file, search, Home and progress route, until the owner shares it and her open page follows; a camera video no library takes waits in Inbox ("No library takes camera videos yet.") and is accepted into the library picked in the row; deleting a library keeps its files on disk and offers its folder as a library again |

## Sample stash

`scripts/dev-fixture.sh <dir>` builds the stash on its own too (for development: point `STASH_ROOT` at it). Clips are 320x180 and 3 to 8 seconds long, except one 45 second VP9 clip that is long enough for Continue watching. Titles are invented. The Inbox holds a release-named movie, an `SxxEyy` episode and a phone video (all sorted at startup) and an ambiguous `clip_final_v2.mkv` (waits for review). `Family 2019/beach.mp4` sits in an owner folder at the top level, which PopcornStash indexes in place and never moves on its own. Everything is back-dated an hour so the startup scan treats the Inbox as stable. HEIC is added only when the local vips can write it.

## Playback and H.264

Playwright's Chromium is an open-source build without H.264 or AAC decoders, and HLS output is always H.264/AAC. With that browser the playback specs check everything up to decoding: the server's direct-or-HLS decision, the original file served with range requests, the playlist and segments the player fetched, ffprobe reading the served segments as H.264/AAC with timestamps that line up, and the player's plain "could not be played in this browser" message. A VP9/Opus MP4 in the sample stash plays for real (its `currentTime` advances) and drives the progress and Continue watching checks. Point `E2E_CHROMIUM` at a Chrome build with proprietary codecs to also assert that the H.264 file and the HLS stream advance `currentTime`. To use Chrome without installing it: `dpkg-deb -x google-chrome-stable_current_amd64.deb dir`, then `E2E_CHROMIUM=dir/opt/google/chrome/chrome`.

The cleanup/inactivity regression spec also uses the `sqlite3` CLI to age cookies in its isolated test database, exercising the real 15-minute policy without waiting fifteen minutes. It never modifies a deployed database.
