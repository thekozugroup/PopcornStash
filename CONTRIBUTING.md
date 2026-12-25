# Contributing to PopcornStash

[Home](README.md) · [Architecture](docs/architecture.md) · [Releases](docs/releasing.md)

Start with the [product brief](PRODUCT.md) and [architecture](docs/architecture.md). Run commands from the repository root. Use generated samples for development. Keep personal files, private screenshots, tokens and signing keys out of commits.

## Submit a change

1. Fork the repository, clone your fork and create a topic branch from current `main` with `git switch -c my-change`. Use your own Git identity.
2. Keep the change focused. Add a test for the behavior and update the guides. For API or data changes, update the [contract](docs/architecture.md) in the same commit.
3. Run the [local checks](#run-the-local-checks). Include the commands, results and any checks you could not run. Use sample data in screenshots of UI changes.
4. Push the branch to your fork and open a pull request against `thekozugroup/PopcornStash` on `main`. Explain the user problem, how to test the change and any migration or rollback steps.

## How it is built

- One Docker container runs a small root supervisor for the VPN and kill switch. It starts the server as `PUID:PGID` and the torrent engine as a separate user.
- The Rust services use axum, SQLite, webauthn-rs, librqbit, FFmpeg and libvips.
- The web app uses React, TypeScript and [Astryx](https://astryx.atmeta.com) with the [Popcorn theme](DESIGN.md). The Chrome extension uses TypeScript and Manifest V3.
- The [Android app](android/README.md) uses Kotlin, Jetpack Compose and [Material 3](android/DESIGN.md).

## Development

### Check just the web app or extension

On Linux or macOS, use **Node.js 22.13.0 or newer in the 22.x line**, or **24.x**, with npm. The [web lockfile](web/package-lock.json) sets the 22.13 minimum through the Astryx CLI. Pick the pair of commands for your change.

```sh
npm --prefix web ci
npm --prefix web run check

npm --prefix extension ci
npm --prefix extension run check
```

The web check covers TypeScript, lint, the theme and unit tests. The extension check covers TypeScript and unit tests. Run `npm --prefix extension run zip` to build `extension/popcornstash-extension.zip`.

### Set up the server on Linux

Use Linux for the Rust workspace, sample library and combined checks. The server depends on the Linux torrent engine even when you run it with torrents off. On macOS, use a Linux environment for these steps. The sample script uses GNU `touch -d` and `mktemp --suffix`, and the Docker checks use Bash's `mapfile`.

Install Git, Bash, the Node.js version above and stable Rust with Cargo (the [workspace](Cargo.toml) declares Rust 1.88). With rustup, run `rustup component add rustfmt clippy`. On Debian or Ubuntu, install the build and media tools with

```sh
sudo apt-get install build-essential clang pkg-config libssl-dev ffmpeg libvips-tools jq curl
```

Keep `jq` on your path even for `--quick`. The license check reads the npm manifests with it. For just the Rust tests, run `cargo test --workspace --locked`. Build the web app first to include the check that serves the built pages.

### Try a sample library

Build the web app and start the server on this computer only. The sample and its settings go into separate folders under one new temporary directory.

```sh
npm --prefix web ci
npm --prefix web run build
sample=$(mktemp -d) &&
scripts/dev-fixture.sh "$sample/stash" &&
STASH_ROOT="$sample/stash" STASH_CONFIG="$sample/config" \
  STASH_BIND=127.0.0.1:8788 STASH_PUBLIC_URL=http://localhost:8788 \
  cargo run --locked -p popcornstash -- serve
```

Open [localhost:8788](http://localhost:8788), enter the setup code from the terminal and create a passkey. Look for the sample titles on Home. Standalone `serve` leaves torrents off. After web edits, rebuild with `npm --prefix web run build` and refresh. The debug server reads `web/dist` from disk. Press Ctrl+C to stop it before running the browser tests.

### Run the local checks

Checks run locally. [scripts/check.sh](scripts/check.sh) installs npm dependencies as needed, stops at the first failure and lists **PASS**, **FAIL** and **SKIP**. Check the skipped steps even when the command succeeds.

| Command | Coverage |
| --- | --- |
| `scripts/check.sh --quick` | Git ignore rules, licenses, Rust formatting, Clippy and tests, web and extension checks and builds, extension zip, Android when available |
| `scripts/check.sh` | Adds the Docker build and smoke test to the quick checks. Run this before shipping. |
| `scripts/check.sh --quick --e2e` | Quick checks plus [browser tests](tests/e2e/README.md#run) and Android server integration when available |
| `scripts/check.sh --e2e` | Includes the Docker smoke test alongside those end-to-end checks |
| `scripts/check.sh --full` | Adds the [VPN](tests/vpn/README.md) and [full-stack](tests/fullstack/README.md) Docker tests to `--e2e`. Use without `--quick`. |

- **Android** needs JDK 17 or later, Android SDK Build Tools and [SDK Platform 37.2](android/README.md) (`sdkmanager "platforms;android-37.2"`). Set `ANDROID_HOME`, `ANDROID_SDK_ROOT` or `sdk.dir` in `android/local.properties`. The script skips Android if it finds no SDK `platforms` directory. With an SDK it runs `(cd android && ./gradlew test lint assembleDebug verifyRoborazziDebug checkLucideGlyphs)`. Run `npm --prefix web ci` first for a standalone glyph check.
- **Docker** needs a running daemon with Buildx and Compose, plus `curl` and `jq`. Both the default Docker smoke test and the VPN tests need `/dev/net/tun` on the Docker host. Behind a TLS-inspecting proxy, set `BUILD_CA=/path/to/ca.pem` for the build. Set `DOCKER_HUB_MIRROR=1` to use the mirror when Docker Hub is unreachable.
- **Browser tests** need [Chromium and SQLite](tests/e2e/README.md#run). Keep the same browser path for `--e2e` and `--full`. The extension's own browser suite runs separately with `npm --prefix extension run test:e2e` after its npm install and the Chromium setup.
- **Dependency audits** are optional for development. Run `cargo install cargo-audit --locked` once, then add `--audit` to any check command for `cargo audit` and `npm audit --omit=dev` in web and extension.

To run the default checks before each push to main, enable the [pre-push hook](.githooks/pre-push) once per clone with `git config core.hooksPath .githooks`. It checks the current working tree. `git push --no-verify` skips the hook for one push.
