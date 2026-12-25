<div align="center">
  <img src="brand/popcornstash.png" alt="" width="112" height="112">
  <h1>PopcornStash</h1>
  <p>Watch your videos, browse your photos and pick up where you left off, all from your own server.</p>
  <p>
    <a href="#quick-start"><img src="https://img.shields.io/badge/Server-Docker%20build-475569?style=flat-square" alt="Set up the server with a Docker source build"></a>
    <a href="docs/android.md#download-the-current-test-apk"><img src="https://img.shields.io/badge/Android-manual%20test%20APK-614682?style=flat-square" alt="Download the Android test APK and install it manually"></a>
    <a href="docs/extension.md#install"><img src="https://img.shields.io/badge/Chrome-build%20from%20source-36634c?style=flat-square" alt="Build the Chrome extension from source"></a>
  </p>
  <p>
    <a href="#quick-start"><strong>Quick start</strong></a> &nbsp;·&nbsp;
    <a href="docs/tour.md">Product tour</a> &nbsp;·&nbsp;
    <a href="#guides">Guides</a> &nbsp;·&nbsp;
    <a href="CONTRIBUTING.md">Contribute</a>
  </p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/home-dark.png">
    <img src="docs/images/home-light.png" width="1040" alt="The web app showing a private library, videos in progress with time left, and suggestions">
  </picture>
</div>

PopcornStash is a self-hosted media library for a NAS, Unraid box or Linux PC. One Docker container serves the web app and connects to your media folder. You can use the browser on its own or pair an Android phone, tablet or foldable.

## What you can do

- **Watch across devices.** Resume a video on another screen, preview a moment while seeking or browse by collection. The server adapts playback when your browser needs it.
- **Organize existing files.** Point libraries at folders you already have. Search across libraries, browse folders or select several videos to move together.
- **Choose what to keep.** Add a link, upload a file or share from Android. Review torrent files by type, name and size before starting. Send them to a library or let automatic sorting handle them.
- **Share with family.** Invite people with their own passkeys and choose which libraries they can see.
- **Save space.** Turn on AV1 or H.265 conversion for individual libraries. Follow progress and compare storage before and after. Only smaller, verified MKV files replace originals.

## Quick start

You need Git, Docker with BuildKit and the Compose plugin, two writable folders and a [domain with HTTPS](docs/deployment.md#why-passkeys-need-https-on-a-domain). A plain LAN IP address cannot be used for passkeys. For a test on this computer only, set both `STASH_PUBLIC_URL=http://localhost:8788` and `STASH_PORT=127.0.0.1:8788` in `.env`. Use Docker Engine 28 or newer for this test. [Older versions may expose localhost ports to the LAN](docs/deployment.md#behind-a-proxy).

The supplied setup maps `/dev/net/tun` on the Docker host. If that device is missing, follow [Running without torrents](docs/deployment.md#running-without-torrents) before starting. The server builds locally. Allow about 8 GB for the build cache.

### 1. Get the server

```sh
git clone https://github.com/thekozugroup/PopcornStash.git
cd PopcornStash
cp .env.example .env
```

### 2. Choose where your data lives

Edit [`.env`](.env.example) before starting. Keep application data separate from your media.

| Setting | What to enter |
| --- | --- |
| `STASH_PUBLIC_URL` | The exact address people open, such as `https://stash.example.com` |
| `APPDATA_PATH` | A private folder for the database, settings and thumbnails |
| `STASH_PATH` | The root folder for your media libraries |
| `PUID` and `PGID` | User and group IDs for a non-root account that can write to both folders. Use [nonzero IDs](docs/deployment.md#file-ownership) |

Create both folders first. If you use a reverse proxy, [restrict direct access to the server port](docs/deployment.md#behind-a-proxy) before trusting forwarded addresses. The [setup guide](docs/deployment.md#quick-start-with-docker-compose) includes permission examples and [Unraid settings](docs/deployment.md#unraid).

### 3. Start and sign in

```sh
docker compose up --build --wait
docker compose logs popcornstash | grep -A 1 "setup code"
```

The first command waits for a healthy server. For a local test, open `http://localhost:8788` on the Docker host. For a shared library, [connect your HTTPS address](docs/deployment.md#behind-a-proxy) to port `8788` and open that address.

Enter the private setup code and create your owner passkey. If the code is missing, check [first run](docs/deployment.md#first-run) and [folder permissions](docs/deployment.md#file-ownership).

### 4. Add your first video

Open **Downloads**, select **Upload files** and choose a video. Check **Inbox** if it needs a destination. To use a folder already on the server, open **Settings → Libraries** and create a library from that folder. Open **Home** to start watching.

> [!IMPORTANT]
> Torrents require a [working VPN](docs/vpn.md). The kill switch blocks torrent traffic when the tunnel drops. Web downloads use the VPN when available by default. Review [VPN routing](docs/vpn.md) before adding links.

## Guides

[Browse all guides](docs/README.md)

| I want to… | Start here |
| --- | --- |
| Connect my phone | [Install the manual test APK](docs/android.md#download-the-current-test-apk) and [pair it with a code](docs/android.md#pair-with-a-code). Android requires strong biometrics. |
| Send a link from a browser | [Build and pair the Chrome extension](docs/extension.md) |
| Add someone to my server | [Invite family and set access](docs/deployment.md#inviting-family) |
| Use my GPU | [Enable hardware acceleration](docs/deployment.md#hardware-acceleration) and [choose which videos to convert](docs/tour.md#save-space) |
| Maintain my server | [Back up](docs/deployment.md#backups), [upgrade a checkout](docs/deployment.md#updating-a-clone-of-the-repository) or [recover access](docs/deployment.md#recovery) |
| Understand privacy | [Security and access](docs/security.md) · [VPN behavior](docs/vpn.md) |

Library permissions apply inside PopcornStash. Anyone with direct access to the underlying share can still read its files. Keep a backup before enabling automatic replacement.

## Repository layout

| Location | Purpose |
| --- | --- |
| [`crates/`](crates) | Rust services for the library, API, torrent engine and container startup |
| [`web/`](web) | React and TypeScript web interface with Astryx components |
| [`android/`](android) | Native Kotlin and Jetpack Compose app |
| [`extension/`](extension) | Chrome extension and pairing UI |
| [`tests/`](tests) · [`scripts/`](scripts) | End-to-end tests, sample data, builds and release tools |
| [`docs/`](docs) | [User tour](docs/tour.md), [deployment](docs/deployment.md) and [architecture](docs/architecture.md) |

## Development

See [Contributing](CONTRIBUTING.md) for local setup, a sample library and checks. Please [report security issues privately](docs/security.md#reporting-a-vulnerability).

## Releasing

[Release guide](docs/releasing.md) · [GitHub releases](https://github.com/thekozugroup/PopcornStash/releases) · [Changelog](CHANGELOG.md)

## License

[AGPL-3.0-or-later](LICENSE) © 2026 The PopcornStash authors. See the [notice](NOTICE), [server licenses](THIRD_PARTY_LICENSES), [web licenses](THIRD_PARTY_LICENSES-web) and [preview credits](docs/tour.md#preview-credits).

Part of the Popcorn family of open source video tools.
