//! Resumable chunked browser uploads (section 8, /api/uploads).
//!
//! The browser creates an upload, then PUTs chunks at increasing offsets into
//! `.popcornstash/uploads/<id>.part`. A dropped connection keeps what
//! arrived; the next PUT at a stale offset answers 409 with `received` so the client
//! continues from there. Completing hands the part file to the download manager, which
//! moves it straight to `Completed/<name>` and sorts it.

use std::io::SeekFrom;
use std::os::unix::fs::MetadataExt;
use std::path::PathBuf;
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use axum::body::Body;
use dashmap::DashMap;
use futures::StreamExt;
use serde::{Deserialize, Serialize};
use stash_core::db::Db;
use stash_core::models::Download;
use stash_core::paths::{self, StashLayout};
use stash_core::{new_id, now};
use tokio::io::{AsyncSeekExt, AsyncWriteExt, BufWriter};
use tokio::sync::Mutex;
use tokio_util::sync::CancellationToken;

use crate::auth::AuthUser;
use crate::downloads::DownloadManager;
use crate::error::{ApiError, ApiResult, ErrorCode};

mod verify;
pub(crate) use verify::PrefixCheck;

pub const CHUNK_SIZE: u64 = 16 * 1024 * 1024;
pub const MAX_CHUNK: usize = 64 * 1024 * 1024;
/// Free space kept on the stash beyond the file itself.
pub const SPACE_MARGIN: u64 = 1024 * 1024 * 1024;
/// Partial uploads untouched for this long are deleted.
pub const STALE_AFTER_S: i64 = 7 * 86_400;
/// A chunk body that sends nothing for this long counts as a dropped connection.
pub const CHUNK_IDLE: Duration = Duration::from_secs(120);

const MSG_NOT_FOUND: &str = "That upload does not exist.";
const MSG_NO_SPACE: &str = "There is not enough free space on the stash for this file.";
const MSG_WRITE: &str = "The upload could not be saved. Check that the stash has free space.";
const MSG_PUBLISHING: &str = "The server is still saving this upload. Keep the original and check Downloads again. Sending it again could create a duplicate.";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CreateUpload {
    /// Binds a queued browser file to the person who chose it across tab changes.
    pub expected_user_id: Option<String>,
    pub library_id: Option<String>,
    pub filename: String,
    pub size: i64,
    pub mime: Option<String>,
    pub last_modified: Option<i64>,
}

/// `POST /api/uploads` response.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct UploadCreated {
    pub id: String,
    pub chunk_size: u64,
    pub received: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UploadStatus {
    pub id: String,
    pub filename: String,
    pub size: i64,
    pub received: i64,
    pub state: String,
    /// Present only when the server could not finish publishing a received file.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Clone, sqlx::FromRow)]
struct UploadRow {
    library_id: Option<String>,
    id: String,
    user_id: String,
    filename: String,
    size: i64,
    received: i64,
    state: String,
    error: Option<String>,
    /// When the browser says the file was last changed (unix seconds).
    last_modified: Option<i64>,
}

/// 1990-01-01T00:00:00Z. Earlier "last changed" dates are placeholders (a FAT disk's
/// 1980, a zeroed clock), not the day a photo was scanned or saved.
const EARLIEST_FILE_DATE: i64 = 631_152_000;

/// The browser's last-modified time for an upload, when it can be right: not before
/// 1990 and not in the future. Anything else is ignored and the file keeps the time it
/// arrived, which is what the sorter used before.
fn believable_file_date(last_modified: Option<i64>, now: i64) -> Option<std::time::SystemTime> {
    let secs = last_modified.filter(|t| (EARLIEST_FILE_DATE..=now).contains(t))?;
    Some(std::time::UNIX_EPOCH + Duration::from_secs(u64::try_from(secs).ok()?))
}

impl UploadRow {
    fn status(&self) -> UploadStatus {
        UploadStatus {
            id: self.id.clone(),
            filename: self.filename.clone(),
            size: self.size,
            received: self.received,
            state: self.state.clone(),
            error: self.error.clone(),
        }
    }

    fn check_publishing(&self) -> ApiResult<()> {
        if self.state == "publishing" {
            return Err(publishing_error(
                self.error.as_deref().unwrap_or(MSG_PUBLISHING),
            ));
        }
        Ok(())
    }
}

pub(crate) fn publishing_error(message: &str) -> ApiError {
    ApiError::new(ErrorCode::UploadPublishing, message)
        .with_extra(serde_json::json!({"state": "publishing"}))
}

fn received_conflict(message: &str, received: i64) -> ApiError {
    ApiError::conflict(message).with_extra(serde_json::json!({ "received": received }))
}

/// Bytes available to unprivileged writers on the filesystem holding `path`.
pub fn free_space(path: &std::path::Path) -> std::io::Result<u64> {
    let stat = nix::sys::statvfs::statvfs(path).map_err(std::io::Error::from)?;
    #[allow(clippy::useless_conversion)]
    let free = u64::from(stat.blocks_available()).saturating_mul(u64::from(stat.fragment_size()));
    Ok(free)
}

pub struct UploadService {
    pub db: Db,
    pub layout: Arc<StashLayout>,
    pub downloads: Arc<DownloadManager>,
    /// Serializes writes, completion and cancellation per upload.
    locks: DashMap<String, Arc<Mutex<()>>>,
    /// Free space kept beyond each new upload (bytes). Lowered by tests.
    space_margin: AtomicU64,
    /// A chunk whose body sends nothing for this long is treated as a dropped
    /// connection (milliseconds). Lowered by tests.
    chunk_idle_ms: AtomicU64,
}

impl UploadService {
    pub fn new(db: Db, layout: Arc<StashLayout>, downloads: Arc<DownloadManager>) -> Self {
        Self {
            db,
            layout,
            downloads,
            locks: DashMap::new(),
            space_margin: AtomicU64::new(SPACE_MARGIN),
            chunk_idle_ms: AtomicU64::new(CHUNK_IDLE.as_millis() as u64),
        }
    }

    #[cfg(test)]
    pub(crate) fn set_space_margin(&self, bytes: u64) {
        self.space_margin.store(bytes, Ordering::Relaxed);
    }

    #[cfg(test)]
    pub(crate) fn set_chunk_idle(&self, idle: Duration) {
        self.chunk_idle_ms
            .store(idle.as_millis() as u64, Ordering::Relaxed);
    }

    #[cfg(test)]
    pub(crate) fn lock_count(&self) -> usize {
        self.locks.len()
    }

    fn part_path(&self, id: &str) -> PathBuf {
        self.layout.uploads_tmp().join(format!("{id}.part"))
    }

    fn lock_for(&self, id: &str) -> Arc<Mutex<()>> {
        self.locks.entry(id.to_string()).or_default().clone()
    }

    /// Load an upload the caller may touch: their own, or any when they are the owner.
    async fn load(&self, user: &AuthUser, id: &str) -> ApiResult<UploadRow> {
        let row: Option<UploadRow> = sqlx::query_as(
            // The receipt flag commits with the parked job. Only releasing that
            // job sets completed_at. Read both in one snapshot, including for
            // DELETE, so a pending publication never looks like a finished one.
            "SELECT u.id, u.user_id, u.filename, u.size, u.received, u.last_modified, u.library_id,
                    CASE WHEN d.id IS NOT NULL THEN 'publishing' ELSE u.state END AS state, d.error
             FROM uploads u LEFT JOIN downloads d ON d.id=u.id AND d.kind='upload'
               AND (d.state='queued' OR d.completed_at IS NULL)
             WHERE u.id=?",
        )
        .bind(id)
        .fetch_optional(&self.db)
        .await?;
        match row {
            Some(row) if row.user_id == user.user_id || user.is_owner() => Ok(row),
            // Someone else's upload looks exactly like a missing one.
            _ => Err(ApiError::not_found(MSG_NOT_FOUND)),
        }
    }

    /// `POST /api/uploads`: reserve space and create an empty part file.
    pub async fn create(&self, user: &AuthUser, request: CreateUpload) -> ApiResult<UploadCreated> {
        if request
            .expected_user_id
            .as_ref()
            .is_some_and(|id| id != &user.user_id)
        {
            return Err(ApiError::conflict(
                "The signed-in account changed. Check your account and choose the file again.",
            ));
        }
        self.downloads
            .validate_destination(&user.user_id, request.library_id.as_deref())
            .await?;
        let filename = request.filename.trim();
        if filename.is_empty() {
            return Err(ApiError::bad_request("The file needs a name."));
        }
        if filename.len() > 1024 {
            return Err(ApiError::bad_request("The file name is too long."));
        }
        if request.size < 0 {
            return Err(ApiError::bad_request("The file size is not valid."));
        }
        let dir = self.layout.ensure_uploads_dir().await?;
        let free = {
            let dir = dir.clone();
            tokio::task::spawn_blocking(move || free_space(&dir))
                .await
                .map_err(|e| ApiError::from(anyhow::Error::from(e)))??
        };
        let margin = self.space_margin.load(Ordering::Relaxed);
        let needed = (request.size as u64).saturating_add(margin);
        if free < needed {
            return Err(ApiError::new(ErrorCode::Conflict, MSG_NO_SPACE));
        }
        let id = new_id();
        let mime = request
            .mime
            .as_deref()
            .map(str::trim)
            .filter(|m| !m.is_empty() && m.len() <= 255);
        tokio::fs::OpenOptions::new()
            .create_new(true)
            .write(true)
            .mode(0o600)
            .custom_flags(nix::fcntl::OFlag::O_NOFOLLOW.bits())
            .open(self.part_path(&id))
            .await?;
        let t = now();
        let inserted = sqlx::query(
            "INSERT INTO uploads (id, user_id, filename, size, received, mime, last_modified, state, created_at, updated_at, library_id)
             VALUES (?, ?, ?, ?, 0, ?, ?, 'receiving', ?, ?, ?)",
        )
        .bind(&id)
        .bind(&user.user_id)
        .bind(filename)
        .bind(request.size)
        .bind(mime)
        .bind(request.last_modified)
        .bind(t)
        .bind(t)
        .bind(request.library_id.as_deref())
        .execute(&self.db)
        .await;
        if let Err(e) = inserted {
            let _ = tokio::fs::remove_file(self.part_path(&id)).await;
            return Err(e.into());
        }
        tracing::info!(upload = %id, size = request.size, "upload started");
        Ok(UploadCreated {
            id,
            chunk_size: CHUNK_SIZE,
            received: 0,
        })
    }

    /// Load an upload while holding its lock (the caller's clone of it). An id that does
    /// not exist, or is not the caller's, leaves no lock entry behind unless another
    /// request is waiting on it, so the map does not grow with every id anyone asks about.
    async fn load_locked(&self, user: &AuthUser, id: &str) -> ApiResult<UploadRow> {
        let loaded = self.load(user, id).await;
        if loaded.is_err() {
            // The map's reference plus the caller's: nobody else is waiting.
            self.locks
                .remove_if(id, |_, lock| Arc::strong_count(lock) <= 2);
        }
        loaded
    }

    async fn open_part(&self, id: &str) -> std::io::Result<tokio::fs::File> {
        self.checked_part(id, tokio::fs::OpenOptions::new().write(true))
            .await
    }

    /// Both writes and comparisons reject a link or special file planted in place of a partial.
    async fn checked_part(
        &self,
        id: &str,
        options: &mut tokio::fs::OpenOptions,
    ) -> std::io::Result<tokio::fs::File> {
        let file = options
            .custom_flags((nix::fcntl::OFlag::O_NOFOLLOW | nix::fcntl::OFlag::O_NONBLOCK).bits())
            .open(self.part_path(id))
            .await?;
        let meta = file.metadata().await?;
        if !meta.is_file() || meta.nlink() != 1 || meta.uid() != nix::unistd::geteuid().as_raw() {
            return Err(std::io::Error::other(
                "the partial upload is not a regular file",
            ));
        }
        Ok(file)
    }

    /// The part file holds fewer bytes than the database counted (lost on a crash or
    /// power cut): record what is really there and ask the client to continue from it.
    async fn reconcile_received(&self, id: &str, on_disk: u64) -> ApiResult<ApiError> {
        let received = i64::try_from(on_disk).unwrap_or(i64::MAX);
        tracing::warn!(upload = %id, received, "the partial upload is shorter than recorded");
        sqlx::query("UPDATE uploads SET received = ?, updated_at = ? WHERE id = ?")
            .bind(received)
            .bind(now())
            .bind(id)
            .execute(&self.db)
            .await?;
        Ok(received_conflict(
            "Part of the upload was lost. Continue from where the server is.",
            received,
        ))
    }

    /// `PUT /api/uploads/:id?offset=N`: append one chunk. `offset` must equal what the
    /// server already has. Bytes that arrive before a dropped (or silent) connection are kept.
    pub async fn write_chunk(
        &self,
        user: &AuthUser,
        id: &str,
        offset: i64,
        content_length: Option<u64>,
        body: Body,
    ) -> ApiResult<i64> {
        let lock = self.lock_for(id);
        let _guard = lock.lock().await;
        let row = self.load_locked(user, id).await?;
        row.check_publishing()?;
        if row.state != "receiving" {
            return Err(received_conflict(
                "This upload is not accepting data any more.",
                row.received,
            ));
        }
        if offset != row.received {
            return Err(received_conflict(
                "The upload continues from a different point.",
                row.received,
            ));
        }
        if content_length.is_some_and(|len| len > MAX_CHUNK as u64) {
            return Err(ApiError::new(
                ErrorCode::PayloadTooLarge,
                "Each piece of an upload must be 64 MiB or smaller.",
            ));
        }
        let room = (row.size - row.received).max(0) as u64;
        if content_length.is_some_and(|len| len > room) {
            return Err(ApiError::bad_request(
                "This piece goes past the end of the file.",
            ));
        }

        let opened = async {
            let mut file = self.open_part(id).await?;
            let on_disk = file.metadata().await?.len();
            if on_disk < offset as u64 {
                return Ok(Err(on_disk));
            }
            file.set_len(offset as u64).await?;
            file.seek(SeekFrom::Start(offset as u64)).await?;
            std::io::Result::Ok(Ok(file))
        }
        .await;
        let file = match opened {
            Ok(Ok(file)) => file,
            Ok(Err(on_disk)) => return Err(self.reconcile_received(id, on_disk).await?),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
                tracing::warn!(upload = %id, "the partial upload file is missing");
                if row.received == row.size {
                    return Err(ApiError::new(ErrorCode::Internal, MSG_WRITE));
                }
                self.mark(id, "cancelled").await?;
                return Err(ApiError::conflict("This upload was lost. Start it again."));
            }
            Err(e) => {
                tracing::warn!(error = %e, upload = %id, "could not open the partial upload");
                return Err(ApiError::new(ErrorCode::Internal, MSG_WRITE));
            }
        };
        let idle = Duration::from_millis(self.chunk_idle_ms.load(Ordering::Relaxed));
        let mut writer = BufWriter::with_capacity(1 << 20, file);
        let mut stream = body.into_data_stream();
        let mut written: u64 = 0;
        let mut failure: Option<ApiError> = None;
        loop {
            // A client that vanished without closing the connection would otherwise
            // hold this upload's lock for good.
            let next = match tokio::time::timeout(idle, stream.next()).await {
                Ok(next) => next,
                Err(_) => {
                    tracing::info!(upload = %id, "an upload chunk stalled; keeping what arrived");
                    failure = Some(ApiError::bad_request(
                        "The connection went quiet during the upload. Try again.",
                    ));
                    break;
                }
            };
            let Some(chunk) = next else {
                break;
            };
            let bytes = match chunk {
                Ok(bytes) => bytes,
                Err(e) => {
                    failure = Some(if is_length_limit(&e) {
                        ApiError::new(
                            ErrorCode::PayloadTooLarge,
                            "Each piece of an upload must be 64 MiB or smaller.",
                        )
                    } else {
                        ApiError::bad_request(
                            "The connection dropped during the upload. Try again.",
                        )
                    });
                    break;
                }
            };
            if written + bytes.len() as u64 > room {
                failure = Some(ApiError::bad_request(
                    "This piece goes past the end of the file.",
                ));
                break;
            }
            if let Err(e) = writer.write_all(&bytes).await {
                tracing::warn!(error = %e, upload = %id, "could not write an upload chunk");
                failure = Some(ApiError::new(ErrorCode::Internal, MSG_WRITE));
                break;
            }
            written += bytes.len() as u64;
        }
        if let Err(e) = writer.flush().await {
            tracing::warn!(error = %e, upload = %id, "could not flush an upload chunk");
            // Nothing past the last confirmed offset can be trusted.
            written = 0;
            failure.get_or_insert(ApiError::new(ErrorCode::Internal, MSG_WRITE));
        }
        let received = offset + written as i64;
        sqlx::query("UPDATE uploads SET received = ?, updated_at = ? WHERE id = ?")
            .bind(received)
            .bind(now())
            .bind(id)
            .execute(&self.db)
            .await?;
        match failure {
            Some(error) => Err(error.with_extra(serde_json::json!({ "received": received }))),
            None => Ok(received),
        }
    }

    /// `GET /api/uploads/:id`.
    pub async fn status(&self, user: &AuthUser, id: &str) -> ApiResult<UploadStatus> {
        Ok(self.load(user, id).await?.status())
    }

    /// `POST /api/uploads/:id/complete`: every byte arrived; hand the file to the
    /// download manager, which moves it straight to Completed and queues the sort.
    pub async fn complete(&self, user: &AuthUser, id: &str) -> ApiResult<Download> {
        let lock = self.lock_for(id);
        let _guard = lock.lock().await;
        let row = self.load_locked(user, id).await?;
        row.check_publishing()?;
        if row.state != "receiving" {
            return Err(ApiError::conflict("This upload has already finished."));
        }
        if row.received != row.size {
            return Err(received_conflict(
                "The upload is not finished yet.",
                row.received,
            ));
        }
        let synced = async {
            let file = self.open_part(id).await?;
            let on_disk = file.metadata().await?.len();
            if on_disk < row.size as u64 {
                return Ok(Err(on_disk));
            }
            file.set_len(row.size as u64).await?;
            // The sorter dates a photo with no EXIF or name date by the file's modified
            // time, so the file carries the browser's date instead of the upload's.
            // Moving it to Completed keeps the time (a rename, or a copy that restores it).
            if let Some(modified) = believable_file_date(row.last_modified, now()) {
                file.try_clone()
                    .await?
                    .into_std()
                    .await
                    .set_modified(modified)?;
            }
            file.sync_all().await?;
            std::io::Result::Ok(Ok(file.metadata().await?))
        }
        .await;
        let prepared = match synced {
            Ok(Ok(meta)) => meta,
            Ok(Err(on_disk)) => return Err(self.reconcile_received(id, on_disk).await?),
            Err(e) => {
                tracing::warn!(error = %e, upload = %id, "could not finish the partial upload");
                return Err(ApiError::new(ErrorCode::Internal, MSG_WRITE));
            }
        };

        let download = self
            .downloads
            .publish_upload(
                id,
                &row.user_id,
                &row.filename,
                row.size,
                row.library_id.as_deref(),
                &prepared,
            )
            .await?;
        self.locks.remove(id);
        tracing::info!(upload = %id, download = %download.id, "upload finished");
        Ok(download)
    }

    /// `DELETE /api/uploads/:id`: stop receiving and delete the partial file.
    pub async fn cancel(&self, user: &AuthUser, id: &str) -> ApiResult<()> {
        let lock = self.lock_for(id);
        let _guard = match lock.try_lock() {
            Ok(guard) => guard,
            Err(_) => {
                // A large cross-volume copy may have the lock for minutes.
                // Reject a pending cancellation promptly, then recheck under
                // the lock before touching any still-receiving upload.
                self.load(user, id).await?.check_publishing()?;
                lock.lock().await
            }
        };
        let row = self.load_locked(user, id).await?;
        row.check_publishing()?;
        if row.state == "complete" {
            self.locks.remove(id);
            return Err(ApiError::conflict(
                "This upload has already finished. Check Downloads.",
            ));
        }
        if row.state == "receiving" {
            // A fully received part missing after an interrupted filesystem move
            // could already be in Completed. Never acknowledge its cancellation.
            if !self.discard_part(id, row.received < row.size).await {
                return Err(ApiError::new(
                    ErrorCode::Internal,
                    "Could not confirm cancellation. Check Downloads before uploading again.",
                ));
            }
            self.mark(id, "cancelled").await?;
            tracing::info!(upload = %id, "upload cancelled");
        }
        self.locks.remove(id);
        Ok(())
    }

    async fn mark(&self, id: &str, state: &str) -> ApiResult<()> {
        sqlx::query("UPDATE uploads SET state = ?, updated_at = ? WHERE id = ?")
            .bind(state)
            .bind(now())
            .bind(id)
            .execute(&self.db)
            .await?;
        Ok(())
    }

    // Both explicit cancellation and idle cleanup must account for a crash
    // between publishing a fully received file and recording its completion.
    async fn discard_part(&self, id: &str, incomplete: bool) -> bool {
        match tokio::fs::remove_file(self.part_path(id)).await {
            Ok(()) => true,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => incomplete,
            Err(e) => {
                tracing::warn!(error = %e, "could not delete a partial upload");
                false
            }
        }
    }

    // The cleanup query can race a chunk, a cancellation or completion.
    // Recheck the exact row after acquiring the same lock as those operations.
    async fn expire_if_stale(&self, id: &str, cutoff: i64) -> ApiResult<bool> {
        let lock = self.lock_for(id);
        let _guard = lock.lock().await;
        let stale: Option<bool> = sqlx::query_scalar(
            "SELECT received < size FROM uploads WHERE id=? AND state='receiving' AND updated_at < ?",
        )
        .bind(id)
        .bind(cutoff)
        .fetch_optional(&self.db)
        .await?;
        let removed = match stale {
            Some(incomplete) => self.discard_part(id, incomplete).await,
            None => false,
        };
        if removed {
            self.mark(id, "cancelled").await?;
        }
        self.locks
            .remove_if(id, |_, entry| Arc::strong_count(entry) <= 2);
        Ok(removed)
    }

    // The directory listing may predate a new upload, and the browser's
    // modification date can make a brand-new part look old. Check ownership
    // under the same lock as completion immediately before deleting it.
    async fn discard_orphan(&self, id: &str) -> ApiResult<bool> {
        let lock = self.lock_for(id);
        let Ok(_guard) = lock.try_lock() else {
            return Ok(false);
        };
        let owned: bool = sqlx::query_scalar(
            "SELECT EXISTS(SELECT 1 FROM uploads WHERE id=?1 AND state='receiving'
                UNION ALL SELECT 1 FROM downloads WHERE id=?1 AND kind='upload'
                    AND (state='queued' OR completed_at IS NULL))",
        )
        .bind(id)
        .fetch_one(&self.db)
        .await?;
        let removed = !owned && remove_if_exists(&self.part_path(id)).await;
        self.locks
            .remove_if(id, |_, entry| Arc::strong_count(entry) <= 2);
        Ok(removed)
    }

    /// Delete partial uploads untouched for `max_age_s`, forget finished ones after the
    /// same time, and remove part files no upload owns. Returns how many were deleted.
    pub async fn cleanup(&self, max_age_s: i64) -> ApiResult<u64> {
        let cutoff = now() - max_age_s;
        let stale: Vec<(String,)> =
            sqlx::query_as("SELECT id FROM uploads WHERE state = 'receiving' AND updated_at < ?")
                .bind(cutoff)
                .fetch_all(&self.db)
                .await?;
        let mut removed = 0;
        for (id,) in stale {
            if self.expire_if_stale(&id, cutoff).await? {
                removed += 1;
            }
        }
        sqlx::query(
            "DELETE FROM uploads WHERE state != 'receiving' AND updated_at < ?
            AND NOT EXISTS (SELECT 1 FROM downloads d WHERE d.id=uploads.id AND d.kind='upload'
                AND (d.state='queued' OR d.completed_at IS NULL))",
        )
        .bind(cutoff)
        .execute(&self.db)
        .await?;
        if let Ok(mut entries) = tokio::fs::read_dir(self.layout.uploads_tmp()).await {
            while let Ok(Some(entry)) = entries.next_entry().await {
                let name = entry.file_name();
                let Some(id) = name.to_str().and_then(|s| s.strip_suffix(".part")) else {
                    continue;
                };
                let old = entry
                    .metadata()
                    .await
                    .ok()
                    .filter(|m| {
                        m.is_file() && m.nlink() == 1 && m.uid() == nix::unistd::geteuid().as_raw()
                    })
                    .and_then(|m| m.modified().ok())
                    .and_then(|m| m.elapsed().ok())
                    .is_some_and(|age| age > Duration::from_secs(86_400));
                if old && self.discard_orphan(id).await? {
                    removed += 1;
                }
            }
        }
        if removed > 0 {
            tracing::info!(removed, "removed abandoned uploads");
        }
        Ok(removed)
    }

    /// Move partial uploads from the folder older versions used (inside `Downloads/In
    /// Progress`, which the torrent engine may write) into the private one. Only regular
    /// files this user owns are moved; a link or a file someone else put there is left
    /// alone. The old folder is removed once empty.
    pub async fn migrate_legacy(&self) {
        let legacy = self.layout.root().join(paths::LEGACY_UPLOADS_TMP);
        let Ok(meta) = tokio::fs::symlink_metadata(&legacy).await else {
            return;
        };
        if !meta.is_dir() {
            return;
        }
        let dir = match self.layout.ensure_uploads_dir().await {
            Ok(dir) => dir,
            Err(e) => {
                tracing::warn!(error = %e, "could not prepare the partial uploads folder");
                return;
            }
        };
        let me = nix::unistd::geteuid().as_raw();
        let mut moved = 0u32;
        if let Ok(mut entries) = tokio::fs::read_dir(&legacy).await {
            while let Ok(Some(entry)) = entries.next_entry().await {
                let name = entry.file_name();
                let Some(text) = name.to_str() else { continue };
                if !text.ends_with(".part") || text.starts_with('.') {
                    continue;
                }
                let ours = tokio::fs::symlink_metadata(entry.path())
                    .await
                    .is_ok_and(|m| m.is_file() && m.uid() == me && m.nlink() == 1);
                let target = dir.join(text);
                if !ours || tokio::fs::symlink_metadata(&target).await.is_ok() {
                    continue;
                }
                if tokio::fs::rename(entry.path(), &target).await.is_err() {
                    continue;
                }
                // Checked again in the private folder: a file swapped in meanwhile goes.
                let still_ours = tokio::fs::symlink_metadata(&target)
                    .await
                    .is_ok_and(|m| m.is_file() && m.uid() == me && m.nlink() == 1);
                if !still_ours {
                    let _ = tokio::fs::remove_file(&target).await;
                    continue;
                }
                use std::os::unix::fs::PermissionsExt;
                let _ = tokio::fs::set_permissions(&target, std::fs::Permissions::from_mode(0o600))
                    .await;
                moved += 1;
            }
        }
        if moved > 0 {
            tracing::info!(moved, "moved partial uploads to their private folder");
        }
        let _ = tokio::fs::remove_dir(&legacy).await;
    }

    /// Retry only recorded handoffs. A live completion already owns its lock.
    pub(crate) async fn recover_uploads(&self) -> ApiResult<()> {
        let ids: Vec<String> =
            sqlx::query_scalar("SELECT id FROM downloads WHERE kind='upload' AND state='queued'")
                .fetch_all(&self.db)
                .await?;
        for id in ids {
            let lock = self.lock_for(&id);
            let Ok(_guard) = lock.try_lock() else {
                continue;
            };
            if let Err(error) = self.downloads.recover_upload(&id).await {
                tracing::warn!(upload = %id, error = %error.message, "upload publication held for inspection");
            }
            self.locks
                .remove_if(&id, |_, entry| Arc::strong_count(entry) <= 2);
        }
        Ok(())
    }

    /// Remove partial uploads untouched for 7 days.
    pub fn spawn_cleanup(self: &Arc<Self>, cancel: CancellationToken) {
        let service = self.clone();
        tokio::spawn(async move {
            service.migrate_legacy().await;
            let mut cleanup = tokio::time::interval(Duration::from_secs(3600));
            let mut retry = tokio::time::interval(Duration::from_secs(300));
            retry.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
            retry.tick().await; // Startup already ran recovery before the watcher.
            loop {
                tokio::select! {
                    _ = cancel.cancelled() => break,
                    _ = cleanup.tick() => {
                        if let Err(e) = service.cleanup(STALE_AFTER_S).await {
                            tracing::warn!(error = %e, "upload cleanup failed");
                        }
                    }
                    _ = retry.tick() => {
                        if let Err(e) = service.recover_uploads().await {
                            tracing::warn!(error = %e, "upload recovery failed");
                        }
                    }
                }
            }
        });
    }
}

async fn remove_if_exists(path: &std::path::Path) -> bool {
    if let Err(e) = tokio::fs::remove_file(path).await
        && e.kind() != std::io::ErrorKind::NotFound
    {
        tracing::warn!(error = %e, "could not delete a partial upload");
        return false;
    }
    true
}

/// True when a body error came from the request size limit.
fn is_length_limit(error: &axum::Error) -> bool {
    let mut current: Option<&(dyn std::error::Error + 'static)> = Some(error);
    while let Some(e) = current {
        if e.downcast_ref::<http_body_util::LengthLimitError>()
            .is_some()
        {
            return true;
        }
        current = e.source();
    }
    false
}

#[cfg(test)]
mod tests {
    use stash_core::models::Role;

    use super::*;
    use crate::auth::Scope;
    use crate::state::AppState;

    async fn member(state: &AppState) -> AuthUser {
        let id = new_id();
        sqlx::query(
            "INSERT INTO users (id, display_name, role, webauthn_id, created_at) VALUES (?, 'Member', 'member', ?, ?)",
        )
        .bind(&id)
        .bind(new_id())
        .bind(now())
        .execute(&state.db)
        .await
        .unwrap();
        AuthUser {
            user_id: id,
            display_name: "Member".into(),
            role: Role::Member,
            scopes: vec![Scope::Full],
            session_id: None,
            token_id: None,
        }
    }

    /// Upload a small file the browser says was last changed at `last_modified`, and
    /// return the modification time of what landed in Downloads/Completed, with the
    /// download it belongs to and its path.
    async fn upload(
        state: &AppState,
        user: &AuthUser,
        name: &str,
        last_modified: Option<i64>,
    ) -> (i64, String, String) {
        let data = b"a scan with no EXIF date and no date in its name".to_vec();
        let created = state
            .uploads
            .create(
                user,
                CreateUpload {
                    expected_user_id: None,
                    library_id: None,
                    filename: name.into(),
                    size: data.len() as i64,
                    mime: Some("image/png".into()),
                    last_modified,
                },
            )
            .await
            .unwrap();
        let len = data.len() as u64;
        state
            .uploads
            .write_chunk(user, &created.id, 0, Some(len), Body::from(data))
            .await
            .unwrap();
        let download = state.uploads.complete(user, &created.id).await.unwrap();
        let rel: String = sqlx::query_scalar("SELECT rel_path FROM downloads WHERE id = ?")
            .bind(&download.id)
            .fetch_one(&state.db)
            .await
            .unwrap();
        assert!(rel.starts_with("Downloads/Completed/"), "{rel}");
        let modified = std::fs::metadata(state.layout.abs(&rel).unwrap())
            .unwrap()
            .modified()
            .unwrap();
        let mtime = modified
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_secs() as i64;
        (mtime, download.id, rel)
    }

    fn sample_for(user: &AuthUser) -> CreateUpload {
        CreateUpload {
            expected_user_id: Some(user.user_id.clone()),
            filename: "sample.mp4".into(),
            size: 4,
            mime: None,
            last_modified: None,
            library_id: None,
        }
    }

    #[tokio::test]
    async fn reselected_bytes_must_match_the_same_users_current_partial() {
        use sha2::{Digest, Sha256};
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let creator = member(&state).await;
        let mut other = member(&state).await;
        other.role = Role::Owner;
        let service = &state.uploads;
        let id = service
            .create(&creator, sample_for(&creator))
            .await
            .unwrap()
            .id;
        service
            .write_chunk(&creator, &id, 0, Some(3), Body::from("abc"))
            .await
            .unwrap();
        let check = |offset, bytes: &[u8]| PrefixCheck {
            offset,
            received: 3,
            sha256: hex::encode(Sha256::digest(bytes)),
        };
        assert!(
            service
                .verify_prefix(&creator, &id, check(0, b"abc"))
                .await
                .unwrap()
        );
        assert!(
            service
                .verify_prefix(&creator, &id, check(1, b"bc"))
                .await
                .unwrap()
        );
        assert!(
            !service
                .verify_prefix(&creator, &id, check(0, b"abd"))
                .await
                .unwrap()
        );
        assert_eq!(
            service
                .verify_prefix(&other, &id, check(0, b"abc"))
                .await
                .unwrap_err()
                .code,
            ErrorCode::NotFound
        );
        for offset in [-1, 3, 4] {
            assert_eq!(
                service
                    .verify_prefix(&creator, &id, check(offset, b""))
                    .await
                    .unwrap_err()
                    .code,
                ErrorCode::BadRequest
            );
        }
        assert_eq!(service.status(&creator, &id).await.unwrap().received, 3);
        service
            .write_chunk(&creator, &id, 3, Some(1), Body::from("d"))
            .await
            .unwrap();
        assert_eq!(
            service
                .verify_prefix(&creator, &id, check(0, b"abc"))
                .await
                .unwrap_err()
                .code,
            ErrorCode::Conflict
        );
        assert_eq!(std::fs::read(service.part_path(&id)).unwrap(), b"abcd");
    }

    #[tokio::test]
    async fn a_queued_upload_cannot_start_after_the_session_changes_account() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let before = member(&state).await;
        let after = member(&state).await;
        let err = state
            .uploads
            .create(&after, sample_for(&before))
            .await
            .unwrap_err();
        assert_eq!(err.code, ErrorCode::Conflict);
        assert_eq!(
            sqlx::query_scalar::<_, i64>("SELECT COUNT(*) FROM uploads")
                .fetch_one(&state.db)
                .await
                .unwrap(),
            0
        );
    }

    #[tokio::test]
    async fn upload_completion_and_download_record_commit_together_before_sorting() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let user = member(&state).await;
        let uploads = &state.uploads;
        let id = uploads.create(&user, sample_for(&user)).await.unwrap().id;
        uploads
            .write_chunk(&user, &id, 0, Some(4), Body::from("test"))
            .await
            .unwrap();

        // A failed insert must restore the exact part, and never mark it complete.
        sqlx::query(
            "CREATE TRIGGER fail_upload BEFORE INSERT ON downloads
                      WHEN NEW.kind='upload' BEGIN SELECT RAISE(ABORT, 'insert failed'); END",
        )
        .execute(&state.db)
        .await
        .unwrap();
        assert!(uploads.complete(&user, &id).await.is_err());
        assert_eq!(uploads.status(&user, &id).await.unwrap().state, "receiving");
        assert_eq!(std::fs::read(uploads.part_path(&id)).unwrap(), b"test");
        sqlx::query("DROP TRIGGER fail_upload")
            .execute(&state.db)
            .await
            .unwrap();

        // Simulate a failure after the handoff but before the reply. Neither Stop
        // nor a retry is allowed to hide or duplicate the committed download.
        sqlx::query(
            "CREATE TRIGGER fail_publish BEFORE UPDATE ON downloads
                      WHEN NEW.kind='upload' BEGIN SELECT RAISE(ABORT, 'publish failed'); END",
        )
        .execute(&state.db)
        .await
        .unwrap();
        let pending = ErrorCode::UploadPublishing;
        assert_eq!(
            uploads.complete(&user, &id).await.unwrap_err().code,
            pending
        );
        let status = uploads.status(&user, &id).await.unwrap();
        assert_eq!(status.state, "publishing");
        assert_eq!(status.received, status.size);
        // A client cancelling while a cross-volume transfer holds the lock
        // gets a retryable response immediately. It must retain its original.
        let lock = uploads.lock_for(&id);
        let guard = lock.lock().await;
        let cancel = tokio::time::timeout(Duration::from_secs(2), uploads.cancel(&user, &id))
            .await
            .unwrap()
            .unwrap_err();
        assert_eq!(cancel.code, pending);
        assert_eq!(cancel.message, MSG_PUBLISHING);
        drop(guard);
        assert_eq!(uploads.cancel(&user, &id).await.unwrap_err().code, pending);
        assert_eq!(
            uploads.complete(&user, &id).await.unwrap_err().code,
            pending
        );
        assert_eq!(
            uploads
                .write_chunk(&user, &id, 4, Some(0), Body::empty())
                .await
                .unwrap_err()
                .code,
            pending
        );
        assert_eq!(
            sqlx::query_scalar::<_, i64>("SELECT COUNT(*) FROM downloads WHERE kind='upload'")
                .fetch_one(&state.db)
                .await
                .unwrap(),
            1
        );
        sqlx::query("DROP TRIGGER fail_publish")
            .execute(&state.db)
            .await
            .unwrap();
        uploads.recover_uploads().await.unwrap();
        assert_eq!(uploads.status(&user, &id).await.unwrap().state, "complete");
        assert_eq!(
            uploads.cancel(&user, &id).await.unwrap_err().code,
            ErrorCode::Conflict
        );
    }

    #[tokio::test]
    async fn orphan_cleanup_rechecks_the_upload_lock_and_current_owner() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let user = member(&state).await;
        let uploads = &state.uploads;
        uploads.set_space_margin(0);
        let id = uploads.create(&user, sample_for(&user)).await.unwrap().id;
        assert!(!uploads.discard_orphan(&id).await.unwrap());
        assert!(uploads.part_path(&id).exists());

        let orphan = new_id();
        let path = uploads.part_path(&orphan);
        std::fs::write(&path, b"unclaimed").unwrap();
        let lock = uploads.lock_for(&orphan);
        let guard = lock.lock().await;
        assert!(!uploads.discard_orphan(&orphan).await.unwrap());
        assert!(path.exists());
        drop(guard);
        assert!(uploads.discard_orphan(&orphan).await.unwrap());
        assert!(!path.exists());
    }

    #[tokio::test]
    async fn a_missing_fully_received_part_does_not_prove_cancellation() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let user = member(&state).await;
        let uploads = &state.uploads;
        let id = uploads.create(&user, sample_for(&user)).await.unwrap().id;
        uploads
            .write_chunk(&user, &id, 0, Some(4), Body::from("test"))
            .await
            .unwrap();
        std::fs::remove_file(uploads.part_path(&id)).unwrap();
        assert!(
            uploads
                .write_chunk(&user, &id, 4, Some(0), Body::empty())
                .await
                .is_err()
        );
        assert_eq!(
            uploads.cancel(&user, &id).await.unwrap_err().code,
            ErrorCode::Internal
        );
        assert_eq!(uploads.status(&user, &id).await.unwrap().state, "receiving");
    }

    #[tokio::test]
    async fn stop_and_stale_cleanup_cannot_cancel_completed_or_newly_active_uploads() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let user = member(&state).await;
        let uploads = &state.uploads;
        let created = uploads
            .create(
                &user,
                CreateUpload {
                    expected_user_id: None,
                    filename: "sample.mp4".into(),
                    size: 4,
                    mime: None,
                    last_modified: None,
                    library_id: None,
                },
            )
            .await
            .unwrap();
        let id = &created.id;
        let cutoff = now() - 60;
        sqlx::query("UPDATE uploads SET updated_at=0 WHERE id=?")
            .bind(id)
            .execute(&state.db)
            .await
            .unwrap();
        uploads
            .write_chunk(&user, id, 0, Some(4), Body::from("test"))
            .await
            .unwrap();
        assert!(!uploads.expire_if_stale(id, cutoff).await.unwrap());
        let download = uploads.complete(&user, id).await.unwrap();
        assert_eq!(
            uploads.cancel(&user, id).await.unwrap_err().code,
            ErrorCode::Conflict
        );
        assert!(!uploads.expire_if_stale(id, now() + 1).await.unwrap());
        assert_eq!(uploads.status(&user, id).await.unwrap().state, "complete");
        assert_eq!(
            state.downloads.get(&download.id).await.unwrap().id,
            download.id
        );
    }

    #[tokio::test]
    async fn missing_fully_received_upload_is_never_reported_as_cancelled_by_cleanup() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let user = member(&state).await;
        let uploads = &state.uploads;
        let created = uploads
            .create(
                &user,
                CreateUpload {
                    expected_user_id: None,
                    filename: "sample.mp4".into(),
                    size: 4,
                    mime: None,
                    last_modified: None,
                    library_id: None,
                },
            )
            .await
            .unwrap();
        let id = &created.id;
        uploads
            .write_chunk(&user, id, 0, Some(4), Body::from("test"))
            .await
            .unwrap();
        // Simulate the filesystem move succeeding before the publishing transaction.
        let saved = dir.path().join("published.mp4");
        std::fs::rename(uploads.part_path(id), &saved).unwrap();
        sqlx::query("UPDATE uploads SET updated_at=0 WHERE id=?")
            .bind(id)
            .execute(&state.db)
            .await
            .unwrap();
        assert_eq!(uploads.cleanup(60).await.unwrap(), 0);
        assert_eq!(uploads.status(&user, id).await.unwrap().state, "receiving");
        assert_eq!(
            uploads.cancel(&user, id).await.unwrap_err().code,
            ErrorCode::Internal
        );
        assert_eq!(std::fs::read(saved).unwrap(), b"test");
    }

    #[tokio::test]
    async fn stop_requires_successful_removal_and_is_idempotent() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let user = member(&state).await;
        let uploads = &state.uploads;
        let created = uploads
            .create(
                &user,
                CreateUpload {
                    expected_user_id: None,
                    filename: "resume.mp4".into(),
                    size: 4,
                    mime: None,
                    last_modified: None,
                    library_id: None,
                },
            )
            .await
            .unwrap();
        let id = &created.id;
        let path = uploads.part_path(id);
        std::fs::remove_file(&path).unwrap();
        std::fs::create_dir(&path).unwrap();
        assert_eq!(
            uploads.cancel(&user, id).await.unwrap_err().code,
            ErrorCode::Internal
        );
        assert_eq!(uploads.status(&user, id).await.unwrap().state, "receiving");
        std::fs::remove_dir(&path).unwrap();
        uploads.cancel(&user, id).await.unwrap();
        uploads.cancel(&user, id).await.unwrap();
        assert_eq!(uploads.status(&user, id).await.unwrap().state, "cancelled");
    }

    /// The sorter dates a photo without EXIF by its file's modification time, so an
    /// upload keeps the date the browser reported instead of the time it arrived, and
    /// a scanned print lands in the month it was scanned.
    #[tokio::test]
    async fn uploads_keep_the_date_the_browser_sent() {
        let dir = tempfile::tempdir().unwrap();
        let state = crate::app::test_state(dir.path()).await.unwrap();
        let user = member(&state).await;

        let scanned = 1_403_222_400; // 2014-06-20
        let (mtime, download, rel) = upload(&state, &user, "scan0001.png", Some(scanned)).await;
        assert_eq!(mtime, scanned);
        let ids = state
            .library
            .sort_path(&rel, Some(&download))
            .await
            .unwrap();
        let item = stash_core::library::repo::get(&state.db, &ids[0])
            .await
            .unwrap()
            .unwrap();
        assert_eq!(item.rel_path, "Photos/scan0001.png/scan0001.png");
        assert_eq!(item.taken_at, Some(scanned));

        // Dates that cannot be right are not used: the file keeps its upload time.
        let started = now();
        let recent = |t: i64| (started - 60..=now() + 1).contains(&t);
        let ten_years = 10 * 365 * 86_400;
        let (future, ..) = upload(&state, &user, "future.png", Some(started + ten_years)).await;
        assert!(recent(future), "{future}");
        let (fat_epoch, ..) = upload(&state, &user, "old disk.png", Some(315_532_800)).await;
        assert!(recent(fat_epoch), "{fat_epoch}");
        let (none, ..) = upload(&state, &user, "no date.png", None).await;
        assert!(recent(none), "{none}");
    }
}
