# Releasing PopcornStash

[Home](../README.md) · [Development](../CONTRIBUTING.md) · [Release history](../CHANGELOG.md)

**Looking for a download?** The current [GitHub releases](https://github.com/thekozugroup/PopcornStash/releases) offer [manual Android test builds](android.md#download-the-current-test-apk). Build the [server](deployment.md#building-the-image-yourself) and [Chrome extension](extension.md#install) from source.

The steps below are for maintainers. Run commands from the repository root. Releases run locally, with separate paths for the [server and extension](#server-and-extension) and [Android](#the-android-app).

## Server and extension

[scripts/release.sh](../scripts/release.sh) publishes a Docker image for AMD64 and ARM64 and attaches the Chrome extension zip to the GitHub release.

### One-time setup

1. Follow the [Linux setup](../CONTRIBUTING.md#set-up-the-server-on-linux) and [local checks](../CONTRIBUTING.md#run-the-local-checks). Install [Chromium and SQLite](../tests/e2e/README.md#run) and keep `PLAYWRIGHT_BROWSERS_PATH` set in the release shell. The release runs the audits and license checks, so install both Cargo tools.

   ```sh
   cargo install cargo-audit --locked
   cargo install --locked cargo-about --version 0.9.2 --features cli
   ```

2. Set up Docker with Buildx, Compose and [emulation for the other architecture](deployment.md#building-the-image-yourself). The native tests need a Linux kernel with `/dev/net/tun`.
3. Sign in to the GitHub CLI with `gh auth login` using an account with push access. To create the GitHub release by hand, use `--skip-github-release` in both the dry run and publish command. The publish command still pushes images and the Git tag, then prints the remaining steps.
4. For the image push, supply a classic GitHub personal access token with `write:packages` as `GHCR_TOKEN` to the release command. The script checks it before building, keeps it out of checks and builds, and deletes the temporary Docker login on exit.

The project runs checks locally with GitHub Actions disabled. Enable private vulnerability reporting in the repository's Security settings so readers of the [security guide](security.md#reporting-a-vulnerability) can use **Report a vulnerability**.

### Publish a release

Use the intended version in place of `0.2.0` throughout. Start on main and choose a version with an unused image tag and Git tag.

**Prepare the files.** Run `scripts/release.sh --bump 0.2.0`. Review the Cargo workspace and lockfile, the npm manifests and lockfiles in `web`, `extension`, `tests/e2e` and `tests/fullstack`, and `extension/static/manifest.json`. Chrome uses the numeric version. For prereleases the extension build puts the full version in `version_name`.

Add release notes to [CHANGELOG.md](../CHANGELOG.md) under `## [0.2.0] - YYYY-MM-DD` with the release day's date. After changes to `Cargo.lock`, `web/package-lock.json` or the Dockerfile's boringtun version, regenerate the notices.

```sh
npm --prefix web ci
scripts/notices.sh
scripts/notices.sh --check
```

Include changes to `THIRD_PARTY_LICENSES` and `THIRD_PARTY_LICENSES-web` with the release files. Commit and push main. Publishing requires a clean tree at the same commit as `origin/main`.

**Rehearse the release.** With `GHCR_TOKEN` available to the command, run

```sh
scripts/release.sh --dry-run 0.2.0
```

The dry run checks access and runs real builds and tests. It can continue after preflight errors and include uncommitted changes. Check the final result and fix any failures. Find the local `notes.md` and `popcornstash-extension.zip` under `target/releases/v0.2.0/`. Remote images, tags and releases stay unchanged.

**Publish from the same commit.** Run `scripts/release.sh 0.2.0` with the same access. The script repeats the checks before publishing.

- It runs `scripts/check.sh --quick --e2e --audit` and `scripts/notices.sh --check`. Android checks depend on SDK detection.
- It builds both images from the commit, checks versions and licenses, and builds the extension zip from a clean npm install. The native image gets smoke, VPN and full-stack tests. The emulated image gets a smoke test that skips VPN and engine checks and verifies torrents stay off.
- It pushes the architecture images, joins them under `ghcr.io/thekozugroup/popcornstash:0.2.0`, pushes `v0.2.0` and creates the GitHub release with the notes and zip. The newest stable version in a line gets its minor tag. The newest stable version overall gets `latest`. Prereleases leave both tags in place.

**Verify publication.** Check the GitHub release and zip. The script checks anonymous access to the [image](deployment.md#images-and-versions). If the first package is private, review **Package settings → Change visibility → Public**. This change is permanent. Repeat the anonymous check printed by the script. If publication stops partway through, check which steps succeeded and use the recovery instructions it prints.

## The Android app

**Public builds use manual updates.** The production signing key is private. Contributors can [build a local debug APK](android.md#build-the-app) with their own debug key. Installing over an existing test build requires the same signing identity.

### Manual test prereleases

When production signing is unavailable, publish each new Android version from clean, pushed main using the existing test signing identity.

1. Build and check the APK with the intended build number. [Gradle](../android/app/build.gradle.kts) accepts `-PpopcornstashVersionCode` and `-PpopcornstashVersionName`. A plain local build defaults to version code 1.
2. Create a GitHub prerelease tagged `test-build-android-N` at the build commit, replacing `N` with the build number. Label it as a manual update. Attach the tested APK and its SHA-256 checksum. Reserve `android-N` for production signing.
3. Verify the published tag resolves to the build commit and compare GitHub's APK digest with the local SHA-256. Share the release link and [manual update instructions](android.md#download-the-current-test-apk).

### Production updater

Only maintainers with the production key can use [scripts/android-release.sh](../scripts/android-release.sh) for the [in-app updater](android.md#updates). Install Git, `curl`, `jq` and `awk` alongside the [Android prerequisites](../CONTRIBUTING.md#run-the-local-checks). SDK Build Tools must include `apksigner` and `aapt2`. Supply signing details privately through the environment.

| Variable | Value |
| --- | --- |
| `POPCORNSTASH_KEYSTORE` or `POPCORNSTASH_KEYSTORE_B64` | Absolute path to the release keystore or its base64 contents |
| `POPCORNSTASH_KEYSTORE_PASSWORD` | Keystore password |
| `POPCORNSTASH_KEY_ALIAS` | Release key alias |
| `POPCORNSTASH_KEY_PASSWORD` | Key password if different from the keystore password |
| `GITHUB_RELEASE_TOKEN` | Repository token with Contents write access, unless the environment supplies authorization |

After pushing an Android change to main, run `scripts/android-release.sh --dry-run` to build, sign and verify without publishing. Once the rehearsal passes, run `scripts/android-release.sh` to publish.

The script fetches main, completes shallow history and fetches `android-*` tags. It uses `git rev-list --count HEAD` as build number `N` and version code, and the Cargo version plus `+N` as the version name. Publishing stops for a dirty tree, a different branch or commit, or a conflicting build number. An existing tag for this build at HEAD skips publication. `--force` overrides the skip for unchanged Android files.

The script verifies the package, version and signing certificate. It saves `popcornstash-android-N.apk` and its `.sha256` in `target/android-releases/android-N/`, attaches both to a draft, then publishes the `android-N` prerelease. Check the published commit and APK digest before sharing the link.

### Create the initial signing key

Only use this step before the first production release of a new app. Keep the original signing key for existing installations. Losing it can force a reinstall and a new sign-in.

In a secure directory **outside the repository**, use the JDK's `keytool` and keep a protected backup of the keystore and password.

```sh
keytool -genkeypair -keystore release.jks -alias popcornstash \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=PopcornStash"
keytool -list -v -keystore release.jks -alias popcornstash
```

Commit only the public certificate's SHA-256 fingerprint in `android/release-cert.sha256`. Colons are accepted. The script checks the APK against that fingerprint before publishing, and the app uses it to recognize a different signing key.
