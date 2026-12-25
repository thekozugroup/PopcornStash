//! A parked, owned sort job doubles as the upload publication journal. It
//! reserves the path against watcher jobs and torrent handoffs. Only a verified
//! publication can release it. The download is queued until that same commit.
use std::ffi::CString;
use std::fs::{File, Metadata};
use std::io::{self, Read};
use std::os::fd::AsRawFd;
use std::os::unix::fs::MetadataExt;
use std::path::Path;
use std::time::SystemTime;

use nix::errno::Errno;
use nix::fcntl::{AtFlags, OFlag, open, openat};
use nix::libc;
use nix::sys::stat::Mode;
use nix::unistd::{UnlinkatFlags, linkat, unlinkat};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use sqlx::Connection;
use stash_core::models::{Download, DownloadKind, DownloadState};
use stash_core::paths::{self, COMPLETED, UPLOADS_TMP};
use stash_core::{new_id, now};

use super::{DownloadManager, NewDownload};
use crate::error::{ApiError, ApiResult, ErrorCode};
use crate::uploads::publishing_error;

#[cfg(test)]
#[path = "upload_tests.rs"]
mod tests;

const PARKED: i64 = i64::MAX;
const HELD: &str = "The server could not finish saving this upload. Keep the original and ask the owner to check the server log. The server will retry automatically.";

fn publication_error(error: io::Error) -> ApiError {
    tracing::warn!(%error, "could not publish a received upload");
    let message = match error.raw_os_error() {
        Some(libc::ENOSPC | libc::EDQUOT) => {
            "The upload is waiting for space in Downloads. Ask the owner to free space. Keep the original while the server retries."
        }
        Some(libc::EROFS | libc::EACCES) => {
            "The server cannot write to Downloads. Ask the owner to check the mount and write permissions. Keep the original while the server retries."
        }
        Some(libc::ENOSYS | libc::EOPNOTSUPP | libc::EPERM | libc::EXDEV) => {
            "The server could not safely move this upload. Ask the owner to check permissions and support for exclusive renames or hard links. Keep the original while the server retries."
        }
        Some(libc::ELOOP | libc::ENOENT | libc::EEXIST) | None
            if error.kind() != io::ErrorKind::WriteZero =>
        {
            "The server could not verify the upload or its destination. Keep the original and ask the owner to check the storage mount and any conflicting files before retrying."
        }
        _ => HELD,
    };
    publishing_error(message)
}

fn changed() -> io::Error {
    io::Error::other("Upload publication changed. Keeping all unverified entries.")
}

#[derive(Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
struct Identity {
    dev: u64,
    ino: u64,
    birth: Option<SystemTime>,
    // Omit absent fields so a legacy job still round-trips through the payload CAS.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    access: Option<(u32, u32, u32)>,
}

impl Identity {
    fn of(m: &Metadata) -> Self {
        let birth = m.created().ok();
        #[cfg(test)]
        let birth = birth.filter(|_| !tests::shfs_inode(m));
        Self {
            dev: m.dev(),
            ino: m.ino(),
            birth,
            access: Some((m.uid(), m.gid(), m.mode())),
        }
    }

    fn matches(self, m: &Metadata) -> bool {
        let mut current = Self::of(m);
        if self.access.is_none() {
            current.access = None; // Legacy journals require the original device.
        }
        self == current
    }

    fn has_birth(self) -> bool {
        // An epoch placeholder or a whole-second stamp cannot exclude rapid reuse.
        self.birth.is_some_and(|t| {
            t.duration_since(SystemTime::UNIX_EPOCH)
                .is_ok_and(|age| age.subsec_nanos() != 0)
        })
    }
}

#[derive(Clone, Serialize, Deserialize, PartialEq, Eq)]
struct Stash {
    id: String,
    root: Identity,
    internal: Identity,
    marker: Identity,
    parts: Identity,
    downloads: Identity,
}

#[derive(Serialize, Deserialize)]
struct CopyTarget {
    leaf: String,
    identity: Identity,
    // Only the process that created this staging inode can pin it across
    // the journal update. A restart must prove its identity independently.
    #[serde(skip)]
    pin: Option<File>,
}

enum Publication {
    Stage,
    Ready {
        public: File,
        linked: bool,
        had_source: bool,
        // Only for a copy on a separate inode. Drop before either unlink.
        source_pin: Option<File>,
        ctime: (i64, i64),
    },
}

enum Release {
    Verified,
    Delayed,
}

#[derive(Serialize, Deserialize)]
struct Journal {
    download_id: String,
    rel_path: String,
    upload: Witness,
}

#[derive(Serialize, Deserialize)]
struct Witness {
    source: Identity,
    completed: Identity,
    modified: SystemTime,
    ctime: (i64, i64),
    size: u64,
    sha256: String,
    copy: Option<CopyTarget>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    stash: Option<Stash>,
}

fn component_id(id: &str) -> bool {
    uuid::Uuid::parse_str(id).is_ok_and(|u| !u.is_nil() && u.to_string() == id)
}

fn numbered(name: &str, n: usize) -> String {
    if n == 1 {
        return name.to_owned();
    }
    let path = Path::new(name);
    let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or(name);
    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .map_or(String::new(), |s| format!(".{s}"));
    format!("{stem} ({n}){ext}")
}

pub(super) fn available_name(dir: &Path, name: &str, reserved: &[String]) -> io::Result<String> {
    for n in 1..=10_000 {
        let leaf = numbered(name, n);
        let rel = format!("{COMPLETED}/{leaf}");
        if reserved.iter().any(|p| p.eq_ignore_ascii_case(&rel)) {
            continue;
        }
        match std::fs::symlink_metadata(dir.join(&leaf)) {
            Ok(_) => continue,
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(leaf),
            Err(e) => return Err(e),
        }
    }
    Err(io::Error::other("No free upload destination"))
}

fn flags() -> OFlag {
    OFlag::O_NOFOLLOW | OFlag::O_NONBLOCK | OFlag::O_CLOEXEC
}

struct Dirs {
    parts: File,
    completed: File,
    stash: Stash,
}

impl Dirs {
    fn open(root: &Path) -> io::Result<Self> {
        let flags = flags() | OFlag::O_RDONLY | OFlag::O_DIRECTORY;
        let root = File::from(open(root, flags, Mode::empty())?);
        let child = |parent: &File, name: &str| -> io::Result<File> {
            Ok(openat(parent, name, flags, Mode::empty())?.into())
        };
        let internal = child(&root, paths::INTERNAL)?;
        let downloads = child(&root, paths::DOWNLOADS)?;
        let parts = child(&internal, "uploads")?;
        let m = parts.metadata()?;
        if m.uid() != nix::unistd::geteuid().as_raw() || m.mode() & 0o077 != 0 {
            return Err(changed());
        }
        let marker = entry(&internal, "stash.id")?.ok_or_else(changed)?;
        let mut id = String::new();
        (&marker).take(37).read_to_string(&mut id)?;
        let meta = marker.metadata()?;
        if meta.nlink() != 1 || meta.len() != 36 || !component_id(&id) {
            return Err(changed());
        }
        Ok(Self {
            stash: Stash {
                id,
                root: Identity::of(&root.metadata()?),
                internal: Identity::of(&internal.metadata()?),
                marker: Identity::of(&meta),
                parts: Identity::of(&m),
                downloads: Identity::of(&downloads.metadata()?),
            },
            parts,
            completed: child(&downloads, "Completed")?,
        })
    }
}

// Only ENOENT is absence. In particular a dangling symlink is a conflict.
fn entry(dir: &File, leaf: &str) -> io::Result<Option<File>> {
    match openat(dir, leaf, flags() | OFlag::O_RDONLY, Mode::empty()) {
        Ok(fd) => {
            let file = File::from(fd);
            let m = file.metadata()?;
            if !m.is_file() || m.uid() != nix::unistd::geteuid().as_raw() {
                return Err(changed());
            }
            Ok(Some(file))
        }
        Err(Errno::ENOENT) => Ok(None),
        Err(e) => Err(e.into()),
    }
}

// Like stash-core's private cleanup::rename_exclusive, claim the public
// leaf without a check-then-overwrite race. shfs can instead link a regular
// file exclusively. Only our verified private leaf may subsequently be removed.
#[allow(unsafe_code)]
fn claim(src: &File, name: &str, dst: &File, leaf: &str, prefer_link: bool) -> io::Result<bool> {
    // Without a reliable birth time, retain the private .part as a witness
    // until release. A filesystem without links may still support live rename.
    if prefer_link {
        match linkat(src, name, dst, leaf, AtFlags::empty()) {
            Ok(()) => return Ok(true),
            Err(
                Errno::EOPNOTSUPP
                | Errno::ENOSYS
                | Errno::EINVAL
                | Errno::EPERM
                | Errno::EMLINK
                | Errno::EACCES
                | Errno::EXDEV,
            ) => {}
            Err(e) => return Err(e.into()),
        }
    }
    let from = CString::new(name).map_err(|_| changed())?;
    let to = CString::new(leaf).map_err(|_| changed())?;
    // SAFETY: both directory descriptors and both C strings live through the syscall.
    #[cfg(target_os = "linux")]
    let result = unsafe {
        libc::syscall(
            libc::SYS_renameat2,
            src.as_raw_fd(),
            from.as_ptr(),
            dst.as_raw_fd(),
            to.as_ptr(),
            libc::RENAME_NOREPLACE,
        )
    };
    #[cfg(target_os = "macos")]
    let result = unsafe {
        libc::renameatx_np(
            src.as_raw_fd(),
            from.as_ptr(),
            dst.as_raw_fd(),
            to.as_ptr(),
            libc::RENAME_EXCL,
        )
    };
    if result < 0 {
        let error = io::Error::last_os_error();
        if !matches!(
            error.raw_os_error(),
            Some(libc::EINVAL | libc::EOPNOTSUPP | libc::ENOSYS)
        ) {
            return Err(error);
        }
        linkat(src, name, dst, leaf, AtFlags::empty())?;
        return Ok(true);
    }
    Ok(false)
}

fn unlink_private(dir: &File, name: &str) -> io::Result<()> {
    #[cfg(test)]
    if tests::defer_unlink(dir, name)? {
        return Ok(());
    }
    unlinkat(dir, name, UnlinkatFlags::NoRemoveDir)?;
    Ok(())
}

fn digest(file: &File, size: u64) -> io::Result<String> {
    let mut hash = Sha256::new();
    if io::copy(&mut file.take(size), &mut hash)? != size {
        return Err(changed());
    }
    Ok(hex::encode(hash.finalize()))
}

impl Witness {
    fn matches_dirs(&self, dirs: &Dirs) -> io::Result<bool> {
        Ok(self.completed.matches(&dirs.completed.metadata()?)
            && self.stash.as_ref().is_none_or(|saved| saved == &dirs.stash))
    }

    // Replay only. Preserve the partition into devices (no split or merge).
    // Rebase in memory: the parked payload remains the CAS key until the
    // files have been rehashed and the names rechecked under the write lock.
    fn remap(&mut self, new: &Stash, completed: Identity, private: bool) -> io::Result<()> {
        let old = self.stash.as_ref().ok_or_else(changed)?;
        let pairs = [
            (old.root, new.root),
            (old.internal, new.internal),
            (old.marker, new.marker),
            (old.parts, new.parts),
            (old.downloads, new.downloads),
            (self.completed, completed),
        ];
        if old.id != new.id
            || self.source.dev != old.parts.dev
            || self.source.access.is_none()
            || (!private && !self.source.has_birth())
            || self.copy.as_ref().is_some_and(|c| {
                c.identity.dev != self.completed.dev
                    || !c.identity.has_birth()
                    || c.identity.access.is_none()
            })
        {
            return Err(changed());
        }
        for (mut before, after) in pairs {
            if (!private && !before.has_birth())
                || pairs
                    .iter()
                    .any(|(a, b)| (before.dev == a.dev) != (after.dev == b.dev))
            {
                return Err(changed());
            }
            before.dev = after.dev;
            if before != after {
                return Err(changed());
            }
        }
        self.source.dev = new.parts.dev;
        if let Some(copy) = &mut self.copy {
            copy.identity.dev = completed.dev;
        }
        self.completed = completed;
        self.stash = Some(new.clone());
        Ok(())
    }

    fn links(&self, file: &File, identity: &Identity) -> io::Result<u64> {
        let m = file.metadata()?;
        if !identity.matches(&m) || m.len() != self.size || m.modified()? != self.modified {
            return Err(changed());
        }
        Ok(m.nlink())
    }

    fn check(&self, file: &File, identity: &Identity, links: u64) -> io::Result<()> {
        if self.links(file, identity)? != links {
            return Err(changed());
        }
        Ok(())
    }

    // A stale count on either descriptor may outlive unlink. Every other
    // discrepancy, including a different inode for the public name, is final.
    fn single_link(&self, public: &File, named: &File, identity: &Identity) -> io::Result<bool> {
        match (self.links(public, identity)?, self.links(named, identity)?) {
            (1, 1) => Ok(true),
            (1 | 2, 1 | 2) => Ok(false),
            _ => Err(changed()),
        }
    }

    fn check_part(&self, part: &File) -> io::Result<()> {
        self.check(part, &self.source, 1)?;
        let m = part.metadata()?;
        if (m.ctime(), m.ctime_nsec()) != self.ctime {
            return Err(changed());
        }
        Ok(())
    }

    fn prepare(dirs: &Dirs, part: &str, m: &Metadata) -> io::Result<Self> {
        let file = entry(&dirs.parts, part)?.ok_or_else(changed)?;
        let witness = Self {
            source: Identity::of(m),
            completed: Identity::of(&dirs.completed.metadata()?),
            modified: m.modified()?,
            ctime: (m.ctime(), m.ctime_nsec()),
            size: m.len(),
            sha256: digest(&file, m.len())?,
            copy: None,
            stash: Some(dirs.stash.clone()),
        };
        witness.check_part(&file)?;
        file.sync_all()?;
        dirs.parts.sync_all()?;
        Ok(witness)
    }
}

impl Journal {
    // A job and its upload and download must still agree, with no competing
    // claimant. Check again in the release transaction after a long copy.
    async fn validate(
        &self,
        conn: &mut sqlx::SqliteConnection,
        job: i64,
        payload: &str,
    ) -> ApiResult<()> {
        let valid: bool = sqlx::query_scalar(
            "SELECT EXISTS(
                SELECT 1 FROM downloads d JOIN uploads u ON u.id=d.id
                JOIN jobs j ON j.id=?1 AND j.kind='sort' AND j.state='queued' AND j.run_after=?2 AND j.payload=?3
                WHERE d.id=?4 AND d.kind='upload' AND d.state='queued' AND d.rel_path=?5
                  AND u.state='complete' AND u.received=u.size AND u.size=?6 AND d.total_bytes=u.size AND d.done_bytes=u.size
                  AND u.user_id=d.created_by AND u.library_id IS d.library_id
                  AND NOT EXISTS (SELECT 1 FROM downloads WHERE id<>d.id AND rel_path=?5 COLLATE NOCASE
                                  AND state NOT IN ('sorted','cancelled'))
                  AND NOT EXISTS (SELECT 1 FROM torrent_handoffs WHERE destination=?5 AND retirement IN ('active','retiring'))
                  AND NOT EXISTS (SELECT 1 FROM jobs WHERE id<>?1 AND kind='sort' AND state IN ('queued','running')
                                  AND (json_extract(payload,'$.rel_path')=?5 COLLATE NOCASE
                                    OR json_extract(payload,'$.download_id')=?4)))",
        )
        .bind(job)
        .bind(PARKED)
        .bind(payload)
        .bind(&self.download_id)
        .bind(&self.rel_path)
        .bind(i64::try_from(self.upload.size).map_err(|_| changed())?)
        .fetch_one(conn)
        .await?;
        if !valid {
            return Err(changed().into());
        }
        Ok(())
    }

    fn json(&self) -> ApiResult<String> {
        serde_json::to_string(self).map_err(|_| ApiError::internal())
    }

    // Cross-volume publication needs a new inode. Journal that exact hidden
    // file before writing any bytes. Never infer that a same-sized public copy
    // was ours. A crash before the journal update can leave an empty hidden leaf.
    fn new_copy(&self, dir: &File) -> io::Result<CopyTarget> {
        let leaf = format!(".upload-{}.tmp", new_id());
        let file = File::from(openat(
            dir,
            leaf.as_str(),
            flags() | OFlag::O_CREAT | OFlag::O_EXCL | OFlag::O_WRONLY,
            Mode::S_IRUSR | Mode::S_IWUSR,
        )?);
        file.set_modified(self.upload.modified)?;
        file.sync_all()?;
        dir.sync_all()?;
        Ok(CopyTarget {
            leaf,
            identity: Identity::of(&file.metadata()?),
            pin: Some(file),
        })
    }

    fn fill_copy(&self, dir: &File, copy: &CopyTarget, source: &File) -> io::Result<()> {
        let leaf = copy.leaf.as_str();
        let current = entry(dir, leaf)?.ok_or_else(changed)?;
        let m = current.metadata()?;
        let offset = m.len();
        if !copy.identity.matches(&m) || m.nlink() != 1 || offset > self.upload.size {
            return Err(changed());
        }
        // Resume an interrupted copy only after checking its entire prefix.
        if offset != 0 && digest(&current, offset)? != digest(source, offset)? {
            return Err(changed());
        }
        let mut out = File::from(openat(
            dir,
            leaf,
            flags() | OFlag::O_WRONLY | OFlag::O_APPEND,
            Mode::empty(),
        )?);
        let m = out.metadata()?;
        if !copy.identity.matches(&m) || m.nlink() != 1 || m.len() != offset {
            return Err(changed());
        }
        let remaining = self.upload.size - offset;
        if io::copy(&mut source.take(remaining), &mut out)? != remaining {
            return Err(changed());
        }
        out.set_modified(self.upload.modified)?;
        out.sync_all()?;
        let check = entry(dir, leaf)?.ok_or_else(changed)?;
        self.upload.check(&check, &copy.identity, 1)?;
        if digest(&check, self.upload.size)? != self.upload.sha256 {
            return Err(changed());
        }
        Ok(())
    }

    fn publish(&mut self, root: &Path, replay: bool) -> io::Result<Publication> {
        let dirs = Dirs::open(root)?;
        let dest = &dirs.completed;
        let w = &mut self.upload;
        let leaf = self
            .rel_path
            .strip_prefix("Downloads/Completed/")
            .ok_or_else(changed)?;
        if !component_id(&self.download_id)
            || leaf.is_empty()
            || leaf.starts_with('.')
            || leaf.contains(['/', '\\'])
        {
            return Err(changed());
        }
        let part = format!("{}.part", self.download_id);
        let source = entry(&dirs.parts, &part)?;
        let replay = replay && w.copy.as_ref().is_none_or(|copy| copy.pin.is_none());
        let remounted = !w.matches_dirs(&dirs)?;
        if remounted {
            if !replay {
                return Err(changed());
            }
            w.remap(
                &dirs.stash,
                Identity::of(&dest.metadata()?),
                source.is_some() && w.copy.is_none(),
            )?;
        }
        let w = &self.upload;
        let (from, name, identity) = match &w.copy {
            None => (&dirs.parts, part.as_str(), &w.source),
            Some(copy) => {
                let nonce = copy
                    .leaf
                    .strip_prefix(".upload-")
                    .and_then(|s| s.strip_suffix(".tmp"));
                if !nonce.is_some_and(component_id)
                    || (copy.pin.is_none() && !copy.identity.has_birth())
                {
                    return Err(changed());
                }
                (dest, copy.leaf.as_str(), &copy.identity)
            }
        };
        let existing = entry(dest, leaf)?;
        let present = existing.is_some();
        if replay
            && (!present || w.copy.is_some())
            && let Some(original) = &source
        {
            w.check_part(original)?;
            let input = entry(&dirs.parts, &part)?.ok_or_else(changed)?;
            w.check_part(&input)?;
            if digest(&input, w.size)? != w.sha256 {
                return Err(changed());
            }
        }
        let (file, linked) = if let Some(public) = existing {
            // An open handle obtained after restart is not proof of ownership.
            // Without birth time only the protected, still-linked part can vouch
            // for a public file. A cross-device copy is a different inode.
            let linked = if w.copy.is_some() {
                entry(from, name)?.is_some()
            } else if let Some(private) = &source {
                w.check(private, identity, 2)?;
                true
            } else {
                false
            };
            if !replay
                || identity.dev != w.completed.dev
                || (!identity.has_birth() && (!linked || w.copy.is_some()))
            {
                return Err(changed());
            }
            (public, linked)
        } else {
            let original = source.as_ref().ok_or_else(changed)?;
            w.check_part(original)?;
            if let Some(copy) = &w.copy {
                self.fill_copy(dest, copy, original)?;
            }
            w.check_part(&entry(&dirs.parts, &part)?.ok_or_else(changed)?)?;
            // Pin the actual inode through the live rename and SQL release.
            let file = entry(from, name)?.ok_or_else(changed)?;
            w.check(&file, identity, 1)?;
            let prefer_link =
                w.copy.is_none() && !identity.has_birth() && identity.dev == w.completed.dev;
            let linked = match claim(from, name, dest, leaf, prefer_link) {
                Ok(linked) => linked,
                Err(e) if e.raw_os_error() == Some(libc::EXDEV) && w.copy.is_none() => {
                    self.upload.copy = Some(self.new_copy(dest)?);
                    return Ok(Publication::Stage);
                }
                Err(e) => return Err(e),
            };
            (file, linked)
        };
        let meta = file.metadata()?;
        w.check(&file, identity, if linked { 2 } else { 1 })?;
        if (present || remounted) && digest(&file, w.size)? != w.sha256 {
            return Err(changed());
        }
        // FUSE can defer removal of an open dentry. Transfer the pin to
        // the checked public name while the original inode is still pinned.
        // try_clone would retain the private dentry, even after linkat.
        let public = entry(dest, leaf)?.ok_or_else(changed)?;
        w.check(&public, identity, if linked { 2 } else { 1 })?;
        let had_source = source.is_some();
        let source_pin = if w.copy.is_some() {
            source
        } else {
            drop(source);
            None
        };
        drop(file);
        if let Some(copy) = &mut self.upload.copy {
            drop(copy.pin.take());
        }
        dest.sync_all()?;
        from.sync_all()?;
        Ok(Publication::Ready {
            public,
            linked,
            had_source,
            source_pin,
            ctime: (meta.ctime(), meta.ctime_nsec()),
        })
    }

    // No unlink until all SQL guards have passed. Only a verified public
    // descriptor may survive removal of a private name.
    fn verify(&self, root: &Path, publication: &mut Publication) -> io::Result<Release> {
        let dirs = Dirs::open(root)?;
        let w = &self.upload;
        if !w.matches_dirs(&dirs)? {
            return Err(changed());
        }
        let part = format!("{}.part", self.download_id);
        let Publication::Ready {
            public,
            linked,
            had_source,
            source_pin,
            ctime,
        } = publication
        else {
            let copy = w.copy.as_ref().ok_or_else(changed)?;
            w.check_part(&entry(&dirs.parts, &part)?.ok_or_else(changed)?)?;
            let temp = entry(&dirs.completed, &copy.leaf)?.ok_or_else(changed)?;
            let m = temp.metadata()?;
            if !copy.identity.matches(&m) || m.nlink() != 1 || m.len() != 0 {
                return Err(changed());
            }
            return Ok(Release::Verified);
        };
        let leaf = self.rel_path.rsplit('/').next().ok_or_else(changed)?;
        let (from, name, identity) = match &w.copy {
            None => (&dirs.parts, part.as_str(), &w.source),
            Some(copy) => {
                let original = entry(&dirs.parts, &part)?;
                if original.is_some() != *had_source || (*linked && original.is_none()) {
                    return Err(changed());
                }
                if let Some(src) = original {
                    w.check_part(&src)?;
                }
                (&dirs.completed, copy.leaf.as_str(), &copy.identity)
            }
        };
        let named = || entry(&dirs.completed, leaf)?.ok_or_else(changed);
        let links = if *linked { 2 } else { 1 };
        w.check(public, identity, links)?;
        w.check(&named()?, identity, links)?;
        let m = public.metadata()?;
        if (m.ctime(), m.ctime_nsec()) != *ctime {
            return Err(changed());
        }
        drop(source_pin.take());
        if *linked {
            // The temporary private handle must close at this semicolon.
            w.check(&entry(from, name)?.ok_or_else(changed)?, identity, 2)?;
            unlink_private(from, name)?;
            from.sync_all()?;
            *linked = false;
            if entry(from, name)?.is_some() {
                return Err(changed());
            }
            if !w.single_link(public, &named()?, identity)? {
                return Ok(Release::Delayed);
            }
        } else if entry(from, name)?.is_some() {
            return Err(changed());
        }
        w.check(&named()?, identity, 1)?;
        if w.copy.is_some() && *had_source {
            w.check_part(&entry(&dirs.parts, &part)?.ok_or_else(changed)?)?;
            unlink_private(&dirs.parts, &part)?;
            dirs.parts.sync_all()?;
        }
        if entry(&dirs.parts, &part)?.is_some() {
            return Err(changed());
        }
        w.check(public, identity, 1)?;
        w.check(&named()?, identity, 1)?;
        Ok(Release::Verified)
    }

    // FUSE can finish releasing a dentry asynchronously. Wait only for 2 -> 1
    // on the same pinned file, outside the SQLite writer and on a blocking
    // worker. Never search for or remove hidden names. A restart has no pin.
    fn settle_unlink(&self, root: &Path, publication: &mut Publication) -> io::Result<()> {
        let Publication::Ready {
            public,
            linked: false,
            ctime,
            ..
        } = publication
        else {
            return Err(changed());
        };
        let w = &self.upload;
        let identity = w.copy.as_ref().map_or(&w.source, |c| &c.identity);
        let leaf = self.rel_path.rsplit('/').next().ok_or_else(changed)?;
        let part = format!("{}.part", self.download_id);
        for ms in [0, 5, 10, 20, 40, 80, 160, 320, 640] {
            std::thread::sleep(std::time::Duration::from_millis(ms));
            let dirs = Dirs::open(root)?;
            let (from, name) = match &w.copy {
                Some(copy) => (&dirs.completed, copy.leaf.as_str()),
                None => (&dirs.parts, part.as_str()),
            };
            if !w.matches_dirs(&dirs)? || entry(from, name)?.is_some() {
                return Err(changed());
            }
            let named = entry(&dirs.completed, leaf)?.ok_or_else(changed)?;
            if w.single_link(public, &named, identity)? {
                // Unlink changes ctime. Accept its new value only after a
                // full rehash, then check it again in the release transaction.
                let m = public.metadata()?;
                if digest(&named, w.size)? != w.sha256 {
                    return Err(changed());
                }
                *ctime = (m.ctime(), m.ctime_nsec());
                return Ok(());
            }
        }
        Err(changed())
    }
}

async fn durable(
    conn: &mut sqlx::pool::PoolConnection<sqlx::Sqlite>,
) -> ApiResult<sqlx::Transaction<'_, sqlx::Sqlite>> {
    // synchronous is a connection setting. Retire a handle before changing
    // it so neither a rollback nor a cancelled future can leak FULL to the pool.
    let mode: i64 = sqlx::query_scalar("PRAGMA synchronous")
        .fetch_one(&mut **conn)
        .await?;
    if mode < 2 {
        conn.close_on_drop();
        sqlx::query("PRAGMA synchronous=FULL")
            .execute(&mut **conn)
            .await?;
    }
    Ok(conn.begin_with("BEGIN IMMEDIATE").await?)
}

impl DownloadManager {
    pub async fn upload_finished(
        &self,
        user_id: &str,
        filename: &str,
        rel_path: &str,
        size: i64,
    ) -> ApiResult<Download> {
        self.upload_finished_to(user_id, filename, rel_path, size, None)
            .await
    }

    pub async fn upload_finished_to(
        &self,
        user_id: &str,
        filename: &str,
        rel_path: &str,
        size: i64,
        library_id: Option<&str>,
    ) -> ApiResult<Download> {
        let id = rel_path
            .strip_prefix(UPLOADS_TMP)
            .and_then(|s| s.strip_prefix('/'))
            .and_then(|s| s.strip_suffix(".part"))
            .filter(|s| component_id(s))
            .ok_or_else(|| {
                ApiError::bad_request("That upload is not in the partial uploads folder.")
            })?;
        let meta = tokio::fs::symlink_metadata(self.layout.abs(rel_path)?).await?;
        self.publish_upload(id, user_id, filename, size, library_id, &meta)
            .await
    }

    pub(crate) async fn publish_upload(
        &self,
        id: &str,
        user_id: &str,
        filename: &str,
        size: i64,
        library_id: Option<&str>,
        prepared: &Metadata,
    ) -> ApiResult<Download> {
        if !component_id(id)
            || !prepared.is_file()
            || prepared.nlink() != 1
            || i64::try_from(prepared.len()).ok() != Some(size)
        {
            return Err(changed().into());
        }
        let layout = self.layout.clone();
        let meta = prepared.clone();
        let part = format!("{id}.part");
        let upload = tokio::task::spawn_blocking(move || {
            Witness::prepare(&Dirs::open(layout.root())?, &part, &meta)
        })
        .await
        .map_err(anyhow::Error::from)??;
        let mut name = paths::sanitize_filename(filename);
        // Interleaved dots and spaces can expose another leading dot after trimming.
        while name.starts_with('.') {
            name = paths::sanitize_filename(&name);
        }
        // The upload's UUID is also the download id. The existing primary key
        // prevents a second download even on an ambiguous COMMIT.
        let (job, journal) = {
            let _names = self.completed_names.lock().await;
            let mut conn = self.db.acquire().await?;
            let mut tx = durable(&mut conn).await?;
            let changed = sqlx::query(
                "UPDATE uploads SET state='complete', updated_at=?
                 WHERE id=? AND user_id=? AND state='receiving' AND received=size
                 AND size=? AND filename=? AND library_id IS ?",
            )
            .bind(now())
            .bind(id)
            .bind(user_id)
            .bind(size)
            .bind(filename)
            .bind(library_id)
            .execute(&mut *tx)
            .await?;
            if changed.rows_affected() != 1 {
                return Err(ApiError::conflict(
                    "This upload has changed. Check Downloads.",
                ));
            }
            let reserved: Vec<String> = sqlx::query_scalar(
                "SELECT rel_path FROM downloads WHERE rel_path LIKE 'Downloads/Completed/%'
                   AND state NOT IN ('sorted','cancelled')
                 UNION SELECT destination FROM torrent_handoffs WHERE retirement IN ('active','retiring')
                 UNION SELECT json_extract(payload,'$.rel_path') FROM jobs
                   WHERE kind='sort' AND state IN ('queued','running') AND json_extract(payload,'$.rel_path') IS NOT NULL"
            ).fetch_all(&mut *tx).await?;
            let leaf = available_name(&self.layout.completed(), &name, &reserved)?;
            let journal = Journal {
                download_id: id.into(),
                rel_path: format!("{COMPLETED}/{leaf}"),
                upload,
            };
            Self::insert_on(
                &mut tx,
                id,
                NewDownload {
                    library_id,
                    kind: DownloadKind::Upload,
                    name: &name,
                    source: &name,
                    state: DownloadState::Queued,
                    created_by: user_id,
                    rel_path: Some(&journal.rel_path),
                    total_bytes: Some(size),
                    done_bytes: size,
                    error: None,
                },
            )
            .await?;
            let job = sqlx::query(
                "INSERT INTO jobs(kind,payload,state,run_after,created_at,updated_at)
                 VALUES ('sort',?,'queued',?,?,?)",
            )
            .bind(journal.json()?)
            .bind(PARKED)
            .bind(now())
            .bind(now())
            .execute(&mut *tx)
            .await?
            .last_insert_rowid();
            tx.commit().await?;
            (job, journal)
        };
        if let Err(error) = self.finish_upload(job, journal, false).await {
            return Err(self.hold_upload(id, error).await);
        }
        self.publish_id(id).await
    }

    // Only parked jobs may authorize publication. Never infer a destination
    // for an older unjournaled partial from its name or byte count.
    pub(crate) async fn recover_upload(&self, id: &str) -> ApiResult<()> {
        if let Err(error) = self.replay_upload(id).await {
            return Err(self.hold_upload(id, error).await);
        }
        self.publish_id(id).await?;
        Ok(())
    }

    async fn replay_upload(&self, id: &str) -> ApiResult<()> {
        let jobs: Vec<(i64, String)> = sqlx::query_as(
            "SELECT id,payload FROM jobs WHERE kind='sort' AND state='queued' AND run_after=?
               AND json_extract(payload,'$.download_id')=? LIMIT 2",
        )
        .bind(PARKED)
        .bind(id)
        .fetch_all(&self.db)
        .await?;
        let [(job, payload)] = jobs.as_slice() else {
            return Err(changed().into());
        };
        let journal: Journal = serde_json::from_str(payload).map_err(|_| changed())?;
        self.finish_upload(*job, journal, true).await
    }

    // Never mark the download failed or release its job on a publication error.
    // Persist only user-safe advice and notify clients once per change.
    async fn hold_upload(&self, id: &str, error: ApiError) -> ApiError {
        let pending = if error.code == ErrorCode::UploadPublishing {
            error
        } else {
            publishing_error(HELD)
        };
        let changed = sqlx::query(
            "UPDATE downloads SET error=?1, updated_at=?2 WHERE id=?3 AND kind='upload'
             AND state='queued' AND error IS NOT ?1",
        )
        .bind(&pending.message)
        .bind(now())
        .bind(id)
        .execute(&self.db)
        .await;
        match changed {
            Ok(result) if result.rows_affected() == 1 => {
                let _ = self.publish_id(id).await;
            }
            Err(error) => {
                tracing::warn!(upload = %id, %error, "could not save upload publication error")
            }
            _ => {}
        }
        pending
    }

    async fn finish_upload(&self, job: i64, mut journal: Journal, replay: bool) -> ApiResult<()> {
        let mut previous = journal.json()?;
        let mut delayed = None;
        loop {
            {
                let mut conn = self.db.acquire().await?;
                journal.validate(&mut conn, job, &previous).await?;
            }
            let layout = self.layout.clone();
            let pending = delayed.take();
            let (next, mut publication) = tokio::task::spawn_blocking(move || {
                let publication = if let Some(mut pin) = pending {
                    journal.settle_unlink(layout.root(), &mut pin)?;
                    pin
                } else {
                    journal.publish(layout.root(), replay)?
                };
                io::Result::Ok((journal, publication))
            })
            .await
            .map_err(anyhow::Error::from)?
            .map_err(publication_error)?;
            journal = next;
            let mut conn = self.db.acquire().await?;
            let mut tx = durable(&mut conn).await?;
            journal.validate(&mut tx, job, &previous).await?;
            let t = now();
            let (payload, run_after) = if let Publication::Stage = &publication {
                (journal.json()?, PARKED)
            } else {
                let updated = sqlx::query(
                    "UPDATE downloads SET state='sorting',completed_at=?,updated_at=?,progress=1.0,error=NULL
                    WHERE id=? AND kind='upload' AND state='queued' AND rel_path=?",
                )
                .bind(t)
                .bind(t)
                .bind(&journal.download_id)
                .bind(&journal.rel_path)
                .execute(&mut *tx)
                .await?;
                if updated.rows_affected() != 1 {
                    return Err(changed().into());
                }
                // A long publication delay must not consume the client's
                // retention window for reconciling a completed upload.
                sqlx::query("UPDATE uploads SET updated_at=? WHERE id=? AND state='complete'")
                    .bind(t)
                    .bind(&journal.download_id)
                    .execute(&mut *tx)
                    .await?;
                (serde_json::json!({"rel_path": journal.rel_path, "download_id": journal.download_id}).to_string(), t)
            };
            let released = sqlx::query(
                "UPDATE jobs SET payload=?,run_after=?,updated_at=?
                 WHERE id=? AND kind='sort' AND state='queued' AND run_after=? AND payload=?",
            )
            .bind(payload)
            .bind(run_after)
            .bind(t)
            .bind(job)
            .bind(PARKED)
            .bind(&previous)
            .execute(&mut *tx)
            .await?;
            if released.rows_affected() != 1 {
                return Err(changed().into());
            }
            if let Release::Delayed = journal
                .verify(self.layout.root(), &mut publication)
                .map_err(publication_error)?
            {
                // Preserve the original CAS payload, including pre-remount
                // device numbers. The same pin can take this branch only once.
                tx.rollback().await?;
                delayed = Some(publication);
                continue;
            }
            tx.commit().await?;
            if run_after != PARKED {
                return Ok(());
            }
            previous = journal.json()?;
        }
    }
}
