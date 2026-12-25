# Installing PopcornStash

[Quick start](#quick-start-with-docker-compose) · [Unraid](#unraid) · [First run](#first-run) · [Backups](#backups) · [Upgrades](#upgrading)

PopcornStash is one Docker container. It needs two folders, one HTTPS address, and a few container settings that the provided `compose.yaml` and Unraid template already include.

## What you need

- Git and Docker with BuildKit and the Compose plugin. Allow about 8 GB for the build cache.
- A computer that runs Docker: a NAS, an Unraid server or a Linux PC, with an Intel/AMD (amd64) or ARM (arm64) processor. The ARM image passes the Docker smoke test under QEMU emulation on an amd64 PC, apart from the VPN and engine checks that emulation cannot run. It has not run on real ARM hardware yet, so torrents and the VPN on ARM are untested.
- A folder for your library, for example `/mnt/user/PopcornStash` on Unraid. PopcornStash creates its folders inside it.
- A folder for app data (database, thumbnails, settings, VPN files), for example `/mnt/user/appdata/popcornstash`. Fast storage such as an SSD or the Unraid cache pool works best.
- An HTTPS address with a domain name, such as `https://stash.example.com`. Passkeys do not work without it. The next section explains why and shows four ways to get one.
- **Check for `/dev/net/tun` on the Docker host.** The supplied Compose file and Unraid template map this device at startup, even if you never add a torrent. If it’s missing, follow [Running without torrents](#running-without-torrents) before starting. For torrents, keep the device and `NET_ADMIN` permission and [set up a VPN](vpn.md).

## Why passkeys need HTTPS on a domain

Everyone signs in to PopcornStash with a passkey: a key stored on your phone, your computer or your password manager, unlocked with your face, fingerprint or screen lock. There are no passwords.

Browsers only create and use passkeys on secure pages: an `https://` address with a domain name, or `http://localhost` on the same computer. An address like `http://192.168.1.20:8788` has neither, so the browser refuses. PopcornStash says so on the sign-in page.

A passkey also belongs to one domain name. `STASH_PUBLIC_URL` must be exactly the address people open, and passkeys made for `stash.example.com` will not work on another name. Keep the original domain when moving to a new server. If you must change it, the owner can [recover access](#recovery) and register a new passkey. Inviting members again creates new accounts. Their watch history and library permissions stay with their previous accounts, so review access before sending new invitations.

Browser passkeys work on a private home or Tailscale name with a valid certificate. Android app passkeys also require Google to fetch `https://<rp_id>/.well-known/assetlinks.json` publicly on port 443. Keep the server private and use code pairing, or explicitly approve a public metadata route; see [Android passkeys](android.md#sign-in-with-a-passkey).

### Option 1: Tailscale Serve (simplest for private use)

Tailscale gives every device a private network and can issue certificates for your machine's name.

1. Install Tailscale on the server (on Unraid, use the Tailscale plugin) and on every phone and computer that will use PopcornStash.
2. In the Tailscale admin console, open **DNS**, turn on **MagicDNS**, then turn on **HTTPS Certificates**.
3. Set `STASH_PORT=127.0.0.1:8788` in `.env` so the Docker port is available to the host proxy. If you use a separate container for Tailscale, follow [Behind a proxy](#behind-a-proxy) instead.
4. On the host, run `tailscale serve --bg 8788`. Set `STASH_PUBLIC_URL` to the HTTPS address Tailscale prints, such as `https://nas.tail1234.ts.net`.
5. Start the server and [verify port isolation](#behind-a-proxy) before turning on forwarded addresses.

Family members need Tailscale on their devices too, or you can share the server with their Tailscale accounts.

### Option 2: Caddy

When Caddy runs on the host, set `STASH_PORT=127.0.0.1:8788` in `.env` and `STASH_PUBLIC_URL=https://stash.example.com`. Caddy handles certificates. For Caddy in Docker, use [a dedicated proxy network](#behind-a-proxy) and point Caddy at `popcornstash:8788`.

```caddyfile
stash.example.com {
	reverse_proxy 127.0.0.1:8788
}
```

Point the name's DNS record at the computer running Caddy. For a name that only works at home, use Caddy's DNS challenge with your DNS provider and a local DNS record (for example in your router or Pi-hole).

### Option 3: Nginx Proxy Manager or SWAG

1. On the same Docker host, [isolate the two containers](#behind-a-proxy) and remove the published port. Add a proxy host for `stash.example.com` forwarding to `http://popcornstash:8788`. Set `STASH_PUBLIC_URL=https://stash.example.com`. If your proxy runs on a separate machine, restrict port 8788 to that machine first, then use the server’s private address.
2. Request a Let's Encrypt certificate for it and force HTTPS.
3. Add these lines to the host's custom Nginx configuration. Without them, uploads larger than 1 MB fail and live updates stall:

   ```nginx
   client_max_body_size 0;
   proxy_request_buffering off;
   proxy_buffering off;
   proxy_read_timeout 1h;
   ```

With SWAG, copy an included subdomain sample, use the same upstream and add the same lines. Verify that only the proxy reaches port 8788 before trusting forwarded addresses.

### Option 4: Cloudflare Tunnel

A tunnel publishes PopcornStash without opening ports on your router.

1. Choose where the connector runs. For a host process, set `STASH_PORT=127.0.0.1:8788` and use `http://127.0.0.1:8788` as the service. For a container, [remove the port mapping and join a private Docker network](#behind-a-proxy) with PopcornStash. Use `http://popcornstash:8788` as the service.
2. In Cloudflare Zero Trust, create a tunnel and run its connector (`cloudflared`) there. Add the public hostname and the chosen service.
3. Set `STASH_PUBLIC_URL=https://stash.example.com` and [verify port isolation](#behind-a-proxy) before trusting forwarded addresses.

All video then passes through Cloudflare. Check that your Cloudflare plan allows streaming the amount of video you expect.

### Built-in HTTPS

If you already have a certificate for your name (for example from `acme.sh` or your router), PopcornStash can serve HTTPS itself. Put the PEM files in the app data folder and add this to the `environment` section of `compose.yaml`:

```yaml
      STASH_TLS_CERT: /config/tls/fullchain.pem
      STASH_TLS_KEY: /config/tls/privkey.pem
```

Then set `STASH_PUBLIC_URL=https://stash.example.com:8788`. Restart the container after you renew the certificate.

### Behind a proxy

Keep `STASH_TRUST_PROXY=false` until you have isolated the server and verified that the proxy supplies the client address. By default [Docker publishes ports](https://docs.docker.com/engine/network/port-publishing/) on all host interfaces. Pick the arrangement that matches your proxy.

- **A proxy installed on the host itself** (Caddy as a program on the server, Tailscale Serve): publish the port on the loopback address only, by setting `STASH_PORT=127.0.0.1:8788` in `.env`, and point the proxy at `127.0.0.1:8788`.
- **A proxy in a container** (Nginx Proxy Manager, SWAG, `cloudflared`): do not use the loopback address. Other containers cannot reach the host's loopback, so the proxy would answer with 502 or "connection refused". Instead, put both containers on one Docker network, point the proxy at `http://popcornstash:8788`, and remove the `ports:` entry from `compose.yaml`, so nothing outside that network can reach PopcornStash directly.

  Use a [dedicated network](https://docs.docker.com/compose/how-tos/networking/) shared only by these services. For example, run `docker network create stash-proxy` once. Attach the proxy to `stash-proxy` in its configuration, delete the entire `ports` block from the PopcornStash service and merge these network settings into `compose.yaml`:

  ```yaml
  services:
    popcornstash:
      networks: [stash-proxy]
  networks:
    stash-proxy:
      external: true
  ```

For a proxy on another computer, restrict the published port to the proxy’s address using network controls that apply to Docker traffic.

With Compose, run `docker compose up --build --wait` after setting the port and network. On Docker versions older than 28, [loopback publishing has a LAN exposure risk](https://docs.docker.com/engine/network/port-publishing/). Upgrade or isolate the port before relying on loopback. From a different computer on the LAN, check that your HTTPS address works and that `http://SERVER-IP:8788` cannot connect. PopcornStash uses the last `X-Forwarded-For` entry for sign-in limits and the activity log when trust is enabled. Once the proxy reliably sets that address and users cannot bypass it, set `STASH_TRUST_PROXY=true` and run `docker compose up -d` to apply it. Otherwise leave trust off.

## Quick start with Docker Compose

1. Choose a non-root account to own new files. Run `id -u USER` and `id -g USER` with its account name, even from a root shell. Use those two nonzero numbers in place of `1000:1000` below and for `PUID` and `PGID` in step 3. Create the two folders and give that account access.

   ```sh
   sudo mkdir -p /srv/popcornstash/appdata /srv/media/PopcornStash
   sudo chown 1000:1000 /srv/popcornstash/appdata /srv/media/PopcornStash
   ```

2. Clone the source once. The current GitHub test downloads are Android apps. Build the server locally from this checkout.

   ```sh
   git clone https://github.com/thekozugroup/PopcornStash.git
   cd PopcornStash
   cp .env.example .env
   ```

3. Edit `.env`. Set `STASH_PUBLIC_URL`, `APPDATA_PATH`, `STASH_PATH`, `PUID` and `PGID`. For a local test only, use `STASH_PUBLIC_URL=http://localhost:8788` and `STASH_PORT=127.0.0.1:8788` together.
4. If the Docker host lacks `/dev/net/tun`, [remove the tunnel settings](#running-without-torrents) first. Then build and start PopcornStash.

   ```sh
   docker compose up --build --wait
   ```

5. Once healthy, connect your HTTPS address to port 8788 and continue with [First run](#first-run). For a local test, open `http://localhost:8788` on the Docker host.

If no setup code appears and the container never becomes healthy, the library folder probably does not belong to `PUID:PGID`; see [File ownership](#file-ownership).

For a different CPU architecture, see [Building the image yourself](#building-the-image-yourself).

### Without Compose

Build from the root of the checkout, then run the image with these settings. Replace the hostname, paths and [non-root user and group IDs](#file-ownership) first. For a proxy on the host, use `-p 127.0.0.1:8788:8788` in place of `-p 8788:8788`. For other topologies, follow [Behind a proxy](#behind-a-proxy). If the host lacks `/dev/net/tun`, [omit the tunnel options](#running-without-torrents).

```sh
docker build -t popcornstash:local .
docker run -d --name popcornstash --restart unless-stopped \
  -p 8788:8788 \
  -e PUID=1000 -e PGID=1000 \
  -e STASH_PUBLIC_URL=https://stash.example.com \
  -v /srv/popcornstash/appdata:/config \
  -v /srv/media/PopcornStash:/stash \
  --cap-drop=ALL --cap-add=NET_ADMIN --cap-add=CHOWN --cap-add=DAC_OVERRIDE \
  --cap-add=FOWNER --cap-add=SETUID --cap-add=SETGID --cap-add=KILL \
  --device=/dev/net/tun --sysctl net.ipv4.conf.all.rp_filter=2 \
  --read-only --tmpfs /tmp --tmpfs /run:exec,mode=755 \
  --security-opt=no-new-privileges:true \
  --stop-timeout 30 \
  popcornstash:local
```

## Unraid

Use the [Compose instructions](#quick-start-with-docker-compose) with your share paths, or install the [Unraid template](../unraid/popcornstash.xml) with a local image. Run this from the cloned repository on your server first.

```sh
docker build -t popcornstash:local .
```

1. Decide how you will reach PopcornStash over HTTPS: the Tailscale plugin, Nginx Proxy Manager or SWAG, or a Cloudflare Tunnel (see above).
2. Create a share for your library, for example `PopcornStash`. You can also use an existing media share.
3. Open a terminal on the Unraid server (the **>_** icon) and install the template:

   ```sh
   wget -O /boot/config/plugins/dockerMan/templates-user/my-popcornstash.xml \
     https://raw.githubusercontent.com/thekozugroup/PopcornStash/main/unraid/popcornstash.xml
   ```

4. Go to **Docker**, choose **Add Container**, and pick **popcornstash** from the **Template** list (under user templates). Keep the name `popcornstash`: the commands in these docs and in the app (`docker exec popcornstash …`) use it.
5. Check that **Repository** reads `popcornstash:local`. Fill in **Public address** with your HTTPS address. Check **App data** and **Library**. Keep **PUID** 99 and **PGID** 100 unless your share uses other owners.
6. If the host lacks `/dev/net/tun`, [edit Extra Parameters](#running-without-torrents) first. Leave **Behind a reverse proxy** off. Choose a connection below before pressing **Apply**. The template’s default port mapping exposes port 8788 to the LAN.
   - **Proxy in another container on Unraid** — Create a dedicated [Docker bridge](https://docs.docker.com/engine/network/drivers/bridge/) with `docker network create stash-proxy`. Set both containers to that custom network, remove the **Web interface** host port mapping and send requests to `http://popcornstash:8788`. Restrict membership to the two containers.
   - **Proxy running directly on the Unraid host** — Remove the **Web interface** mapping and add `-p 127.0.0.1:8788:8788` in **Extra Parameters**. Use `http://127.0.0.1:8788` on the host.
   - **Proxy on a different computer** — Keep the port mapping. Restrict access to the proxy’s IP with network rules that cover Docker traffic. Point the proxy at `http://UNRAID-IP:8788`.
7. Apply the settings. Open the HTTPS address you entered in **Public address**. The template leaves the WebUI shortcut empty because the correct address depends on your proxy. From another LAN device, verify HTTPS works and direct access to port 8788 fails. Check the proxy sets the client address as [described above](#behind-a-proxy) before enabling **Behind a reverse proxy**. If in doubt, keep it off. Continue with [First run](#first-run).

The template already adds what torrents need in **Extra Parameters** (visible in the advanced view): `NET_ADMIN` and the few other permissions the supervisor uses, the `/dev/net/tun` device, a network setting for the tunnel, a read-only system and no extra privileges. Do not switch the container to **Privileged**; it does not need it.

## First run

1. Find the setup code. On Unraid, click the popcornstash icon and choose **Logs**. With Compose, run:

   ```sh
   docker compose logs popcornstash | grep -A 1 "setup code"
   ```

   If the log has scrolled away, run `docker exec popcornstash popcornstash admin setup-code`. It prints a new code, and the one in the log stops working.
2. Open the address in `STASH_PUBLIC_URL`. PopcornStash asks for the setup code and your name.
3. Create the owner passkey when your browser asks. Use your phone, your computer or your password manager.

The setup code is valid for 24 hours and changes every time the container restarts, until the owner is created. Nobody else on your network can claim a new install without it.

## Inviting family

**Check visibility before sending an invitation.** All four starter libraries default to **Everyone**. Every owner can see every library.

1. Open **Settings → Libraries** and edit each library you want to restrict. Under **Who sees it**, choose **Only some people**. Select existing members who should keep access. Leave the list empty for owners only. Save each change.
2. In **Settings → People**, invite a **Member**. Choose **Owner** only for someone who should manage the whole server and see all content.
3. Send the single-use link privately. Choose an expiry of 1, 3 or 7 days. The default is 3 days.
4. Once the person has joined and created a passkey, reopen each restricted library you want to share. Under **Only some people**, select the new member and save.

Everyone can add more passkeys later (for example a phone and a laptop) under **Settings**, then **Security**. Members can watch and browse the libraries you share with them, upload, add downloads and review the Inbox. Only owners can manage libraries, change the VPN and settings, manage people, delete items and empty the trash.

### On Android

For the native app, [install the Android test APK](android.md#download-the-current-test-apk) and [pair with a code](android.md#pair-with-a-code). To use the web app instead, open your HTTPS address in Chrome, sign in and choose **Install app** or **Add to Home screen**. Both can receive links and files from the Android share menu.

## Recovery

If you still have a signed-in browser, try adding another passkey in **Settings → Security**. For a locked-out owner, the server command below targets the earliest-created owner account. There is no account selector. If several owners exist, confirm which account was created first before using the link. Other owners should use a remaining device or synced passkey.

```sh
docker exec popcornstash popcornstash admin reset-owner
```

It prints a one-time link, valid for 30 minutes, that lets the owner add a new passkey. On Unraid, run it in the server terminal or use the container's **Console**, leaving out the `docker exec popcornstash` part. Keep the link private.

Recovery adds a passkey. Existing passkeys, sessions and paired devices retain access. Verify the new passkey in a second browser. In **Settings → Security**, remove lost passkeys and choose **Sign out everywhere else** to close other browser sessions. In **Settings → Devices**, revoke lost phones and browser extensions.

## Your folders

The folder you set as `STASH_PATH` appears as `/stash` inside the container. Each library uses one top-level folder. You can also make a library from an existing folder. PopcornStash reads the files where they are.

| Folder | What goes there |
|---|---|
| `Movies/`, `Shows/`, `Home Videos/`, `Photos/` | The four starting libraries |
| `Other/` | Standalone files such as music and documents |
| `Inbox/` | Files you copy in for sorting or review |
| `Downloads/In Progress/` | Torrents and web downloads while they arrive |
| `Downloads/Completed/` | Finished downloads waiting to be sorted |
| `.popcornstash/` | The trash (kept 30 days by default), uploads while they arrive (private to `PUID`) and a marker file |

### Where new files go

Automatic sorting takes files only from `Inbox/` and `Downloads/Completed/`. PopcornStash leaves other folders alongside `In Progress/` and `Completed/` alone. Active and seeding torrents keep their paths until the engine releases them.

**Downloads and uploads added through PopcornStash** get one folder named after the download in each destination library. Once imported, selected files sit directly inside it, even if they came from several subfolders. For example, a video and its subtitles might land together in `Movies/Collection/clip.mkv` and `Movies/Collection/clip.en.srt`.

- Selected subtitles, artwork and other companion files follow their video. They stay out of the library listings. If the videos go to different libraries, PopcornStash matches subtitles by filename and uses the original folder structure to place other companions. Accepting a waiting video in **Inbox** brings its companions along.
- A photo-only download keeps its download folder and the photos keep their dates on the timeline.
- If another download already uses the folder name, PopcornStash adds ` (2)`, ` (3)` and so on. It also numbers duplicate filenames and keeps matching subtitles paired with the renamed video.

**Files you copy into `Inbox/`** can still be sorted by movie title, show and season, or year and month for photos and home videos. Open **Inbox** in the app to choose a destination for files that need review.

### Removing a library

Renaming a library changes only its name in the app. By default, **Delete library** removes the library from the app and keeps every file in place.

To move the entire folder to Trash, select **Also remove the folder and all its files**, type the exact folder name and choose **Delete library and folder**. This includes hidden files and anything the library leaves out.

Owners can restore the folder in **Settings → Libraries → Trash** while the original path is free. Make a library from the restored folder and set up sharing again. Trash keeps items for 30 days by default. Emptying it removes them permanently.

Library sharing controls access inside PopcornStash. Anyone with read access to the whole share can see all its folders. Give family members access through the app, or limit share access to writing into `Inbox/`.

## Time zone

The Photos timeline groups pictures by the month on the camera’s clock. Everyone sees the same capture time. When only a UTC timestamp or the file’s last change time is available, PopcornStash uses the server’s time zone to find the local date. This includes Pixel filenames such as `PXL_20240613_...`.

Set `TZ` before adding your files. The container defaults to UTC, so a video taken at 9 pm on June 30 in New York could appear under July 1.

- **Compose** users can set `TZ=America/New_York` in `.env` using their own [time zone name](https://en.wikipedia.org/wiki/List_of_tz_database_time_zones), then run `docker compose up -d`.
- With **Docker**, add `-e TZ=America/New_York` to `docker run`.
- On **Unraid**, check the server’s time zone.

Changing `TZ` leaves existing dates in place. When the camera records a local clock time, PopcornStash displays it as recorded. For some Android videos it can recover the local time by matching a filename such as `VID_20240630_223000.mp4` with the video’s UTC timestamp.

## File ownership

Every file PopcornStash creates in the library and app data belongs to `PUID:PGID`. On Unraid that is 99:100 (nobody:users), the same as your other shares. Use a non-root account that owns your library folder. Avoid zero for either ID. With `PUID=0` the web process runs as root and torrent downloads are disabled.

The library folder itself must belong to `PUID:PGID` (or at least be writable by that user). If it is not, PopcornStash cannot start, no setup code appears, and the log says so in two places: the supervisor says it once at start, and the web app says it each time it tries again. With the compose file's 1000:1000, for example:

```text
The library folder /stash is not writable by PUID 1000, so PopcornStash cannot start: on the host, run `chown 1000:1000` on the folder mounted at /stash, or set PUID and PGID to its owner.
Cannot create /stash/Movies: permission denied. The folder /stash must belong to PUID:PGID (1000:1000).
```

Run `sudo chown 1000:1000 <your STASH_PATH>` on the host (with your `PUID:PGID`) and restart the container.

Torrents are downloaded by a separate user, the engine user (`STASH_TORRENT_UID`, 6881 by default), so torrent traffic can be kept inside the VPN. That user only ever writes into `Downloads/In Progress/` and shares your `PGID` group there. When a torrent finishes, PopcornStash hands its files to `PUID:PGID` before moving them, so your library never contains files owned by the engine user. Because the engine shares the group, the database, the thumbnail and transcode caches, the VPN files and uploads in progress are kept private to `PUID` (files 0600, folders 0700). Where the kernel supports Landlock the engine cannot read the rest of the library either; check the log for "Landlock sandbox enforced" (see [Security](security.md)). If 6881 is already used by another account on your server, set `STASH_TORRENT_UID` to an unused number other than 0 and `PUID`.

With the settings above, the container starts as root to set up the VPN and kill switch. The web app and torrent engine then run as separate unprivileged users.

## Hardware acceleration

Most browsers play most videos directly. PopcornStash only converts a video when the device cannot play it, and by default it uses the processor. A graphics chip can do this faster.

- **Intel or AMD (VAAPI)** and **Intel Quick Sync (QSV)**: add the device line in `compose.yaml` (`- /dev/dri:/dev/dri`), recreate the container with `docker compose up -d`, then choose **VAAPI (Intel and AMD)** or **Intel Quick Sync** in **Settings > System > Streaming > Hardware acceleration**. You can instead set `STASH_HWACCEL=vaapi` or `qsv`; while it is set it decides, and Settings shows it greyed out. Leave it empty to choose in the app. On Unraid, add a **Device** to the template with the value `/dev/dri`. If the chosen encoder is not found (for example `STASH_HWACCEL=vaapi` without the device line), Settings says so under the field and videos are converted on the processor.
- **NVIDIA (NVENC)**: install the NVIDIA Container Toolkit (on Unraid, the Nvidia Driver plugin). In `compose.yaml`, add `runtime: nvidia` and the environment variables `NVIDIA_VISIBLE_DEVICES=all` and `NVIDIA_DRIVER_CAPABILITIES=compute,video,utility`, recreate the container with `docker compose up -d`, then choose **NVIDIA NVENC** in **Settings > System > Streaming > Hardware acceleration**. You can instead set `STASH_HWACCEL=nvenc`; while it is set it decides, and Settings shows it greyed out. Leave it empty to choose in the app. On Unraid, add `--runtime=nvidia` to **Extra Parameters** and the same two variables.

The web app runs as `PUID:PGID`. PopcornStash adds the group of `/dev/dri/renderD128` to the web app by itself, so the usual render device (group `render` or `video`, mode 0660) works without changes on the host. The one exception is a render device owned by group 0: if `ls -ln /dev/dri` shows `renderD128` with group 0, that group is never added, and the device must be readable and writable by your `PGID` or by everyone. **Settings > System** shows which hardware encoders PopcornStash found.

Hardware encoding has not been tested on a real graphics chip yet (see [CHANGELOG.md](../CHANGELOG.md)). If a hardware encoder fails, PopcornStash falls back to the processor for that encoder until the container restarts, so playback still works, only more slowly.

## Backups

For a full backup, stop PopcornStash with `docker stop popcornstash` or **Stop** in Unraid. Wait for it to stop before copying files. Keep these together in a private backup outside the checkout.

| Save | What it protects |
|---|---|
| The whole `APPDATA_PATH` folder (`/config`) | Accounts, passkey registrations, settings, watch progress, download state and VPN files |
| The whole `STASH_PATH` folder (`/stash`), including hidden `.popcornstash/` | Media, downloads, Trash and the marker that identifies this stash |
| `.env` and your working `compose.yaml`, or the Unraid template settings | Your address, folder mappings, user IDs and device choices |

Preserve ownership and permissions. Check that you can read the backup. For a routine backup, start the same container with `docker start popcornstash`. For an upgrade, leave it stopped.

For a database snapshot while the server runs, open `popcornstash.db` from your app data folder in the SQLite shell and use `.backup`. Copying the live database and its `-wal` and `-shm` files one at a time can mix different moments. A database snapshot alone leaves out your media and other app files.

## Images and versions

Build the server from source. The supplied [Compose file](../compose.yaml) uses `build: .` and names the resulting local image `ghcr.io/thekozugroup/popcornstash:latest`. Here `latest` is a local tag that each build can replace. The [Unraid steps](#unraid) use `popcornstash:local`.

For maintainers, [the release script](../scripts/release.sh) defines the version tags for a future server release. For an existing install, [update your clone](#updating-a-clone-of-the-repository).

### Building the image yourself

`docker compose build`, or `docker build -t popcornstash:dev .` in a clone of the repository, builds the image for your own machine. To build for the other architecture, add `--platform`, for example on an amd64 PC (building amd64 on an ARM machine works the same way, but has not been tested yet):

```sh
docker build --platform linux/arm64 -t popcornstash:arm64 .
```

The Rust programs are cross-compiled at full speed (about 7 minutes for the first arm64 build on a 4-core PC). The last stage installs Debian packages for arm64, though, so Docker must be able to run arm64 programs through QEMU, and that stage is slow under emulation (about 18 minutes the first time; Docker caches it afterwards). If that build stops at its first `RUN` step with `exec /bin/sh: exec format error`, turn on emulation:

```sh
sudo apt-get install qemu-user-static binfmt-support
# Only if /proc/sys/fs/binfmt_misc/qemu-aarch64 does not exist now (machines
# without systemd, such as containers and some VMs; repeat after each reboot):
sudo mount -t binfmt_misc binfmt_misc /proc/sys/fs/binfmt_misc   # if it is not mounted yet
sudo sh -c 'cat /usr/lib/binfmt.d/qemu-aarch64.conf > /proc/sys/fs/binfmt_misc/register'
```

On other Linux distributions, install their `qemu-user-static` package (on Arch, `qemu-user-static-binfmt`). `docker run --rm --platform linux/arm64 debian:trixie-slim uname -m` prints `aarch64` once it works. On Docker Desktop for Mac and Windows emulation is already on. An arm64 image started on an amd64 machine this way runs, but QEMU cannot emulate the netlink calls that the VPN kill switch makes, so torrents stay off there. `PLATFORM=linux/arm64 IMAGE=popcornstash:arm64 SKIP_BUILD=1 scripts/docker-smoke.sh` tests such an image: everything except the VPN and engine checks, which QEMU cannot run, plus a check that torrents stay off.

## Upgrading

Read the [changelog](../CHANGELOG.md) and plan a short pause for [backups](#backups). Keep the repository, both data folders and your local settings.

### Updating a clone of the repository

In your install folder, check which branch will receive the update. If you intend to follow `main`, look for `main...origin/main`. Save any local changes, especially edits to `compose.yaml`.

```sh
git status -sb
```

**Keep the current image before rebuilding.** Give the exact image used by the container a second local name. If you already use `popcornstash:before-upgrade` for a backup, choose a fresh name here and use it throughout rollback.

```sh
docker image tag "$(docker container inspect --format '{{.Image}}' popcornstash)" popcornstash:before-upgrade &&
docker image inspect --format '{{.Id}}' popcornstash:before-upgrade
```

Once the tag is saved, [stop the container and back up both folders and your settings](#backups). Record the image name with that backup. The tag lives on this Docker host. Keep the image until you have verified the upgrade.

Run `git pull --ff-only` to update from the branch Git showed after `...`. If Git stops, resolve the branch or local edits before going further. Check that your device and folder mappings still fit this host.

**Compose** users can now build and start the new version.

```sh
docker compose up -d --build
docker compose ps
```

**Unraid** users can run `docker build -t popcornstash:local .` and recreate the container from the same template with `popcornstash:local` as **Repository**. Keep both folder mappings and the previous settings.

**Standalone Docker** users can build the new image with `docker build -t popcornstash:local .`. Once it succeeds, rename the stopped container with `docker rename popcornstash popcornstash-before-upgrade`. Recreate the service with your saved [docker run options](#without-compose) and the new image. Keep both mount paths, user IDs, port bindings, devices and security options unchanged. Leave the previous container stopped. Only one server can use these folders at a time.

The server applies database changes on startup. Wait for a healthy container, sign in and check your libraries and watch progress. After verifying the standalone update and your backup, remove the stopped container with `docker rm popcornstash-before-upgrade`. Keep the saved image tag while you need rollback.

Rebuild and reload the [Chrome extension](extension.md#install) separately.

### Rolling back a local build

1. Stop the new container. Preserve its data separately so you can recover changes made since the upgrade.
2. Restore the saved settings. An older server may reject an upgraded database, so restore the matching pre-upgrade app data into an empty folder and point `APPDATA_PATH` at it. If media changed, restore the matching library into a separate folder and set `STASH_PATH` to that folder.
3. In the saved Compose configuration, set `image: popcornstash:before-upgrade` for the service. Run `docker compose up -d --no-build --pull never` from the same project directory. On Unraid, set **Repository** to the saved tag and recreate the container with the restored folders.
4. For standalone Docker, free up the container name with `docker rename popcornstash popcornstash-after-upgrade` while the new container is stopped. Run your saved [docker run command](#without-compose) with the restored folders mounted at `/config` and `/stash`, and `popcornstash:before-upgrade` as the image. Leave all other copies stopped.
5. Verify sign-in and playback. Before the next build, return the image name to its usual value so the build preserves your rollback tag.

## Running without torrents

Docker checks device mappings before PopcornStash starts. A missing `/dev/net/tun` blocks startup even with no VPN configured. On a Linux Docker host, `ls -l /dev/net/tun` shows whether the device exists.

**With Compose**, edit the `popcornstash` service in `compose.yaml` before [starting it](#quick-start-with-docker-compose).

1. Remove `- /dev/net/tun` under `devices:`. Remove `devices:` too if no other device is enabled. Keep any graphics device you use.
2. Remove only `NET_ADMIN` from `cap_add`. Keep the other permissions.
3. Remove `net.ipv4.conf.all.rp_filter: 2` and the `sysctls:` heading if it becomes empty.

**With `docker run` or Unraid**, omit `--device=/dev/net/tun`, `--cap-add=NET_ADMIN` and `--sysctl net.ipv4.conf.all.rp_filter=2` from the command or **Extra Parameters**.

Leave `STASH_ALLOW_NO_VPN` unset. It enables torrents without the built-in tunnel. After starting or recreating the container, look for **Torrents off** on Downloads. The library, playback, uploads and Inbox still work. [Web downloads](vpn.md#web-downloads) use the normal connection by default and fail if set to **Always**.

Running as a non-root user also disables torrents. Docker still checks every mapped device, and that user needs write access to both folders.

## Settings reference

| Variable | Default | Meaning |
|---|---|---|
| `STASH_PUBLIC_URL` | none (required) | The HTTPS address people open. Passkeys need it |
| `PUID`, `PGID` | 99, 100 (compose file: 1000, 1000) | Owner of every file PopcornStash writes |
| `STASH_TRUST_PROXY` | `false` | Enable only after [verifying proxy isolation and forwarded addresses](#behind-a-proxy) |
| `STASH_HWACCEL` | empty | `none`, `vaapi`, `qsv` or `nvenc`. When set, it overrides **Settings > System > Streaming** |
| `STASH_TORRENT_UID` | `6881` | User the torrent engine runs as |
| `STASH_EXTRA_ORIGINS` | none | Extra allowed addresses on the same domain, comma separated |
| `STASH_ANDROID_ASSETLINKS` | none | The Digital Asset Links statement (JSON) that lets the PopcornStash Android app use your passkeys ([docs/android.md](android.md#sign-in-with-a-passkey) has the full two-permission statement and public-reachability checks). Without it the app signs in by pairing with a code |
| `STASH_TLS_CERT`, `STASH_TLS_KEY` | none | Certificate and key for built-in HTTPS |
| `STASH_LOG` | `info` | Log detail |
| `STASH_ALLOW_NO_VPN` | `false` | See [Running without a VPN](vpn.md#running-without-a-vpn) |
| `STASH_ROOT`, `STASH_CONFIG` | `/stash`, `/config` | Folders inside the container. Leave them alone |
| `STASH_BIND` | `0.0.0.0:8788` | Listen address inside the container |
