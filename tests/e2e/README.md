# End-to-end tests

Playwright opens Chromium against a local `popcornstash serve` with generated media. A virtual passkey lets the browser complete first-time setup and sign in without a phone. Some tests supply browser responses to reproduce errors, slow requests and download states.

## Run

Start at the repository root with the [Linux development tools](../../CONTRIBUTING.md#set-up-the-server-on-linux). The sample needs `ffmpeg` and `ffprobe`. Install the `sqlite3` command for the idle-session test. On Debian or Ubuntu, run `sudo apt-get install sqlite3`. Optional `exiftool` enables the photo date-change test. A HEIC sample appears when `vips` can write one.

### Install Chromium

Install Chromium with the Playwright version pinned in the [lockfile](package-lock.json). The [test configuration](playwright.config.ts) defaults to `/opt/pw-browsers`. For a local install, choose a writable directory and use it for **both installation and tests**.

```sh
export PLAYWRIGHT_BROWSERS_PATH="$HOME/.cache/ms-playwright"
npm --prefix tests/e2e ci
(cd tests/e2e && npx playwright install chromium)
```

Repeat the export in each new shell, including before `scripts/check.sh --e2e` or `--full`. If Chromium reports missing Linux libraries, run `(cd tests/e2e && npx playwright install-deps chromium)` with permission to install system packages. If Playwright cannot find the executable, check the export and repeat the install after lockfile changes.

### Build and run the suite

```sh
npm --prefix web ci
npm --prefix web run build
cargo build --locked -p popcornstash
npm --prefix tests/e2e run check
npm --prefix tests/e2e test
```

The last two commands type-check the suite and run it. For a focused run, use `npm --prefix tests/e2e test -- 04-playback.spec.ts`. If the development server already uses port 8788, run `E2E_PORT=8790 npm --prefix tests/e2e test` with a free port.

Review failures and skips in the terminal or open the HTML report with `npm --prefix tests/e2e run report`. The report lives in `playwright-report/` and failure traces and screenshots in `test-results/e2e/`, both ignored by Git at the repository root.

| Variable | Default | When to change it |
| --- | --- | --- |
| `PLAYWRIGHT_BROWSERS_PATH` | `/opt/pw-browsers` | Point to the directory where Playwright installed Chromium. |
| `E2E_PORT` | `8788` | Choose another local port. Passkeys use the `localhost` address. |
| `E2E_SERVER_BIN` | `target/debug/popcornstash` | Use an absolute path for a custom Cargo target directory. |
| `E2E_CHROMIUM` | Playwright Chromium | Supply the absolute path to a browser executable for [H.264 playback](#playback-and-h264). |
| `E2E_KEEP` | Unset | Set to `1` to keep the temporary library, configuration, test sign-in data and server log. Keep these private. |
| `E2E_LOG` | `info,tower_http=warn` | Adjust the server's `STASH_LOG` filter. Setup needs the first-run code in the output. |

## What a run does

[Global setup](global-setup.ts) checks for the server binary, `web/dist/index.html` and a free port. It creates a temporary library and extra upload clips, clears inherited `STASH_*` settings for the server and binds it to `127.0.0.1`. The browser opens `http://localhost:8788` by default. Torrents stay off.

The `first-run` project reads the setup code collected by global setup and saves the owner's session and passkey. The [virtual authenticator](helpers/passkeys.ts) uses CTAP2, internal transport, resident keys and user verification. The remaining [specs](specs) depend on that setup and share one server on one worker. Teardown stops the server and removes its temporary folder unless you chose `E2E_KEEP=1`.

| Spec | What it checks |
| --- | --- |
| `first-run`, `01-auth` | Setup, passkey sign-in and sign-out, access without a passkey and owner recovery |
| `02-library` | Home shelves, library icons, old links, series and seasons, camera dates and time zones, photo navigation, keyboard controls, contrast and phone layouts |
| `03-sorting` | Startup and live Inbox sorting, edited titles, explicit moves from owner folders, Trash and restore |
| `04-playback`, `04-player-volume` | Direct play, range requests, converted streams, segment timing, previews, resume, Continue watching, lost access and volume controls |
| `05-uploads` | File selection, drag and drop, progress, pause, cancellation and destination after interruption |
| `06-links-and-torrents` | Private address rejection, disabled torrents, VPN warnings and link sharing |
| `07-people-and-devices`, `08-security` | Invites, member permissions, pairing, one-time token delivery, allowed origins, security headers and cookie flags |
| `09-android-share`, `09-system` | Web share target, reloads, cancellation, sign-out, device guidance, source links and hardware acceleration overrides |
| `10-libraries` | Creation, icons, ordering, sorting, restricted access by address and API, live sharing and keeping files after deletion |
| `11-cleanup-idle` | Selected companion files, folder removal, Inbox imports and the 15-minute idle lock. The test uses `sqlite3` to age sessions in the temporary database. |
| `12-organization-search` | Folder moves, watch history, search scope, bulk deletion and double-tap seeking |
| `13-download-files`, `14-folder-download-views`, `15-download-dialogs` | File selection during refresh, Skip, Finish, folder navigation, filters and deletion confirmation |
| `16-restore-position` | Back navigation, paged search results, keyboard input and shelf position |

## Sample stash

Run `scripts/dev-fixture.sh <dir>` with a new or empty directory to [try the sample yourself](../../CONTRIBUTING.md#try-a-sample-library). It creates invented titles, 320×180 clips, photos, audio and a document. Most clips last 3 to 8 seconds. One lasts 45 seconds for Continue watching.

The script backdates files by an hour so the first scan can sort a movie, an episode and a phone video from Inbox. An ambiguous clip waits for review. A clip outside the managed folders stays in place until the owner chooses to move it.

## Playback and H.264

The [playback tests](specs/04-playback.spec.ts) check what the browser can decode. A VP9/Opus clip exercises playback, progress and resume. For H.264/AAC, the tests check the server's playback choice, byte ranges, HLS playlists and segments. `ffprobe` checks the converted segments' codecs and timing.

When decoding is unavailable, the tests check the player's error message. To also check that playback time advances for H.264 and HLS, use a compatible Chrome executable. Replace the path below with your installed browser.

```sh
E2E_CHROMIUM=/absolute/path/to/chrome npm --prefix tests/e2e test -- 04-playback.spec.ts
```
