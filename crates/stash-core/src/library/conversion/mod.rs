//! Opt-in library conversion. Bounded local workers; payload downloads are
//! never candidates. Verified replacements retain item identity and user metadata.
mod process;
mod publication;
mod scheduler;
mod stats;
pub use stats::{Savings, savings};
#[cfg(test)]
mod tests;

use super::{
    Library,
    cleanup::{Root, fingerprint},
    repo,
};
use crate::{
    CoreError, Result,
    db::{Db, begin_write},
    models::{ContentType, ItemRow, ItemStatus, MediaKind},
    new_id, now,
};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use sqlx::{FromRow, Row, SqliteConnection};
use std::sync::Arc;
use tokio_util::sync::CancellationToken;

#[derive(Debug, Clone, Serialize, Deserialize, FromRow, PartialEq, Eq)]
#[serde(deny_unknown_fields)]
pub struct Policy {
    pub enabled: bool,
    pub codec: String,
    pub quality: String,
    pub compute: String,
}
impl Default for Policy {
    fn default() -> Self {
        Self {
            enabled: false,
            codec: "av1".into(),
            quality: "balanced".into(),
            compute: "auto".into(),
        }
    }
}
impl Policy {
    fn validate(&self) -> Result<()> {
        if !["av1", "hevc"].contains(&self.codec.as_str())
            || !["high", "balanced", "small"].contains(&self.quality.as_str())
            || !["auto", "hardware", "cpu"].contains(&self.compute.as_str())
        {
            return Err(CoreError::invalid(
                "Choose AV1 or H.265, a quality preset and an available compute option.",
            ));
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Serialize)]
pub struct Encoder {
    pub codec: String,
    pub name: String,
    pub label: String,
    pub device: Option<String>,
    pub hardware: bool,
}
#[derive(Debug, Serialize, FromRow)]
pub struct JobView {
    pub id: String,
    pub item_id: Option<String>,
    pub title: String,
    pub state: String,
    pub progress: f64,
    pub encoder: Option<String>,
    pub message: Option<String>,
    pub saved_bytes: i64,
    pub original_bytes: i64,
    pub result_bytes: Option<i64>,
    pub updated_at: i64,
}
#[derive(Debug, Serialize)]
pub struct View {
    pub library_name: String,
    pub policy_token: String,
    pub policy: Policy,
    pub encoders: Vec<Encoder>,
    pub pending: i64,
    pub retryable: i64,
    pub savings: Savings,
    pub jobs: Vec<JobView>,
}

struct PolicySnapshot {
    library_name: String,
    content_type: ContentType,
    policy: Policy,
    revision: i64,
}

impl PolicySnapshot {
    // Read the name and the exact policy generation together, including libraries
    // that have never had a policy saved.
    async fn load(conn: &mut SqliteConnection, id: &str) -> Result<Option<Self>> {
        let row = sqlx::query(
            "SELECT l.name, l.content_type, p.enabled, p.codec, p.quality, p.compute, p.revision
             FROM libraries l LEFT JOIN library_conversion p ON p.library_id = l.id
             WHERE l.id = ?",
        )
        .bind(id)
        .fetch_optional(conn)
        .await?;
        let Some(row) = row else {
            return Ok(None);
        };
        let revision: Option<i64> = row.try_get("revision")?;
        Ok(Some(Self {
            library_name: row.try_get("name")?,
            content_type: row.try_get("content_type")?,
            policy: if revision.is_some() {
                Policy::from_row(&row)?
            } else {
                Policy::default()
            },
            revision: revision.unwrap_or(0),
        }))
    }

    fn token(&self, id: &str) -> Result<String> {
        let bytes = serde_json::to_vec(&(id, &self.library_name, &self.policy, self.revision))?;
        Ok(hex::encode(Sha256::digest(bytes)))
    }
}

async fn policy(db: &Db, id: &str) -> Result<(Policy, i64)> {
    // A worker whose library was deleted must stop as if conversion was disabled.
    let mut conn = db.acquire().await?;
    Ok(PolicySnapshot::load(&mut conn, id)
        .await?
        .map(|s| (s.policy, s.revision))
        .unwrap_or_default())
}

async fn video_policy(db: &Db, id: &str) -> Result<PolicySnapshot> {
    let mut conn = db.acquire().await?;
    video_policy_conn(&mut conn, id, None).await
}

async fn video_policy_conn(
    conn: &mut SqliteConnection,
    id: &str,
    expected: Option<&str>,
) -> Result<PolicySnapshot> {
    let snapshot = PolicySnapshot::load(conn, id)
        .await?
        .ok_or(CoreError::NotFound)?;
    if snapshot.content_type != ContentType::Video {
        return Err(CoreError::invalid(
            "Automatic conversion is available for video libraries.",
        ));
    }
    if let Some(token) = expected
        && token != snapshot.token(id)?
    {
        return Err(CoreError::conflict(
            "The library name or conversion settings changed. Refresh and review them before trying again.",
        ));
    }
    Ok(snapshot)
}

pub async fn view(lib: &Library, id: &str) -> Result<View> {
    let snapshot = video_policy(&lib.db, id).await?;
    view_with_policy(lib, id, snapshot).await
}

async fn view_with_policy(lib: &Library, id: &str, snapshot: PolicySnapshot) -> Result<View> {
    let policy_token = snapshot.token(id)?;
    let PolicySnapshot {
        library_name,
        policy,
        revision,
        ..
    } = snapshot;
    let jobs = sqlx::query_as("SELECT j.id,j.item_id,COALESCE(i.title,'Unavailable video') AS title,j.state,j.progress,j.encoder,j.message,j.saved_bytes,CAST(substr(j.source_version,1,instr(j.source_version,':')-1) AS INTEGER) AS original_bytes,CASE WHEN j.state='complete' THEN CAST(substr(j.source_version,1,instr(j.source_version,':')-1) AS INTEGER)-j.saved_bytes ELSE NULL END AS result_bytes,j.updated_at FROM conversion_jobs j LEFT JOIN items i ON i.id=j.item_id WHERE j.library_id=? AND j.activity_hidden=0 ORDER BY CASE WHEN j.state IN ('encoding','verifying','publishing') THEN 0 ELSE 1 END,j.updated_at DESC,j.rowid DESC LIMIT 30")
        .bind(id).fetch_all(&lib.db).await?;
    let pending = sqlx::query_scalar("SELECT COUNT(*) FROM items i WHERE i.library_id=? AND i.kind='video' AND i.status='ready' AND i.place='library' AND NOT EXISTS (SELECT 1 FROM downloads d WHERE d.state IN ('queued','downloading','paused','seeding','sorting') AND (d.id=i.source_download_id OR EXISTS (SELECT 1 FROM download_items di WHERE di.download_id=d.id AND di.item_id=i.id))) AND NOT EXISTS (SELECT 1 FROM conversion_jobs j WHERE j.item_id=i.id AND j.revision=? AND (j.source_version=CAST(i.size AS TEXT)||':'||CAST(i.mtime AS TEXT)||':'||COALESCE(i.quick_hash,'') OR (j.state='complete' AND j.library_id=i.library_id AND j.output_version=CAST(i.size AS TEXT)||':'||CAST(i.mtime AS TEXT)||':'||COALESCE(i.quick_hash,''))))")
        .bind(id).bind(revision).fetch_one(&lib.db).await?;
    let retryable = sqlx::query_scalar("SELECT COUNT(*) FROM conversion_jobs WHERE library_id=? AND state IN ('failed','cancelled') AND stage IS NULL")
        .bind(id).fetch_one(&lib.db).await?;
    Ok(View {
        library_name,
        policy_token,
        retryable,
        policy,
        encoders: process::encoders().await.clone(),
        pending,
        savings: savings(&lib.db, id).await?,
        jobs,
    })
}

pub async fn save(lib: &Library, id: &str, p: Policy) -> Result<View> {
    save_if_current(lib, id, p, None).await
}

pub async fn save_if_current(
    lib: &Library,
    id: &str,
    p: Policy,
    expected: Option<&str>,
) -> Result<View> {
    p.validate()?;
    let guard = lib.lock_moves().await?;
    // Name-only edits skip the move lock. Take the same SQLite write lock as
    // edit_library before comparing, and keep it through the mutation.
    let mut tx = begin_write(&lib.db).await?;
    let mut snapshot = video_policy_conn(&mut tx, id, expected).await?;
    // Even a no-op save must match the reviewed generation.
    let modified = snapshot.policy != p;
    if modified {
        sqlx::query("INSERT INTO library_conversion(library_id,enabled,codec,quality,compute) VALUES(?,?,?,?,?) ON CONFLICT(library_id) DO UPDATE SET enabled=excluded.enabled,codec=excluded.codec,quality=excluded.quality,compute=excluded.compute,revision=revision+1")
            .bind(id).bind(p.enabled).bind(&p.codec).bind(&p.quality).bind(&p.compute).execute(&mut *tx).await?;
        snapshot = video_policy_conn(&mut tx, id, None).await?;
    }
    tx.commit().await?;
    drop(guard);
    if modified {
        changed(lib, "settings");
    }
    // Keep this writer's policy for the response and audit, even if another
    // writer commits while the activity and encoder information is loading.
    view_with_policy(lib, id, snapshot).await
}

pub async fn retry(lib: &Library, id: &str) -> Result<View> {
    retry_if_current(lib, id, None).await
}

pub async fn retry_if_current(lib: &Library, id: &str, expected: Option<&str>) -> Result<View> {
    let guard = lib.lock_moves().await?;
    let mut tx = begin_write(&lib.db).await?;
    let snapshot = video_policy_conn(&mut tx, id, expected).await?;
    sqlx::query("DELETE FROM conversion_jobs WHERE library_id=? AND state IN ('failed','cancelled') AND stage IS NULL")
        .bind(id).execute(&mut *tx).await?;
    tx.commit().await?;
    drop(guard);
    changed(lib, "retry");
    view_with_policy(lib, id, snapshot).await
}

/// Hide finished activity without erasing deduplication, savings or recovery journals.
pub async fn clear_activity(lib: &Library, id: &str) -> Result<View> {
    video_policy(&lib.db, id).await?;
    sqlx::query("UPDATE conversion_jobs SET activity_hidden=1 WHERE library_id=? AND stage IS NULL AND state IN ('complete','skipped','failed','cancelled') AND activity_hidden=0")
        .bind(id).execute(&lib.db).await?;
    changed(lib, "activity_cleared");
    view(lib, id).await
}

pub(super) fn changed(lib: &Library, state: &str) {
    lib.events.publish(crate::events::Event::Job {
        kind: "library_conversion".into(),
        state: state.into(),
        item_id: None,
    });
}

/// Run before scanning: finish cleanup or restore the original from each durable journal.
pub async fn recover(lib: &Library) -> Result<()> {
    if let Err(error) = publication::recover(lib).await {
        let message = format!("Recovery needs attention. Original backups were kept: {error}");
        sqlx::query("UPDATE conversion_jobs SET message=? WHERE stage IS NOT NULL")
            .bind(message)
            .execute(&lib.db)
            .await?;
        return Err(error);
    }
    Ok(())
}

pub fn start(lib: Arc<Library>, cancel: CancellationToken) {
    scheduler::start(lib, cancel);
}

fn version(item: &ItemRow) -> String {
    format!(
        "{}:{}:{}",
        item.size,
        item.mtime,
        item.quick_hash.as_deref().unwrap_or("")
    )
}

pub(super) async fn current(lib: &Library, job: &Journal) -> Result<bool> {
    let (p, revision) = policy(&lib.db, job.library_id.as_deref().unwrap_or("")).await?;
    let item = repo::get(&lib.db, job.item_id.as_deref().unwrap_or("")).await?;
    Ok(p.enabled
        && revision == job.revision
        && item.is_some_and(|i| {
            i.status == ItemStatus::Ready
                && i.library_id == job.library_id
                && i.rel_path == job.source_path
                && version(&i) == job.source_version
        }))
}

#[derive(Debug, Clone, FromRow)]
pub(super) struct Journal {
    id: String,
    item_id: Option<String>,
    library_id: Option<String>,
    revision: i64,
    source_version: String,
    source_path: String,
    target_path: String,
    state: String,
    stage: Option<String>,
    source_hash: Option<String>,
    output_hash: Option<String>,
}
const JOURNAL_COLUMNS: &str = "id,item_id,library_id,revision,source_version,source_path,target_path,state,stage,source_hash,output_hash";

pub(super) async fn state(
    lib: &Library,
    id: &str,
    state: &str,
    message: Option<&str>,
) -> Result<()> {
    sqlx::query("UPDATE conversion_jobs SET state=?,message=?,updated_at=?,progress=CASE WHEN ?='verifying' THEN 0 ELSE progress END WHERE id=?")
        .bind(state)
        .bind(message)
        .bind(now())
        .bind(state)
        .bind(id)
        .execute(&lib.db)
        .await?;
    changed(lib, state);
    Ok(())
}

pub async fn run_one(lib: &Library, cancel: &CancellationToken) -> Result<bool> {
    // A failed recovery is a hard stop; never work around an unresolved journal.
    recover(lib).await?;
    let Some((item, p, job)) = reserve(lib, false).await? else {
        return Ok(false);
    };
    execute(lib, item, p, job, cancel).await?;
    Ok(true)
}

/// The scheduler serializes claims, and the unique item/revision/version key is
/// a final defence against duplicate work. A second worker may only claim GPU work.
async fn reserve(lib: &Library, gpu_only: bool) -> Result<Option<(ItemRow, Policy, Journal)>> {
    let (av1, hevc) = if gpu_only {
        let encoders = process::encoders().await;
        (
            encoders.iter().any(|e| e.hardware && e.codec == "av1"),
            encoders.iter().any(|e| e.hardware && e.codec == "hevc"),
        )
    } else {
        (false, false)
    };
    // Explicit filesystem organization and claims must agree on the source path.
    let _moves = lib.lock_moves().await?;
    let item = sqlx::query_as::<_, ItemRow>("SELECT i.* FROM items i JOIN library_conversion p ON p.library_id=i.library_id WHERE p.enabled=1 AND (?=0 OR (p.compute<>'cpu' AND ((p.codec='av1' AND ?=1) OR (p.codec='hevc' AND ?=1)))) AND i.kind='video' AND i.status='ready' AND i.place='library' AND NOT EXISTS (SELECT 1 FROM downloads d WHERE d.state IN ('queued','downloading','paused','seeding','sorting') AND (d.id=i.source_download_id OR EXISTS (SELECT 1 FROM download_items di WHERE di.download_id=d.id AND di.item_id=i.id))) AND NOT EXISTS (SELECT 1 FROM conversion_jobs j WHERE j.item_id=i.id AND j.revision=p.revision AND (j.source_version=CAST(i.size AS TEXT)||':'||CAST(i.mtime AS TEXT)||':'||COALESCE(i.quick_hash,'') OR (j.state='complete' AND j.library_id=i.library_id AND j.output_version=CAST(i.size AS TEXT)||':'||CAST(i.mtime AS TEXT)||':'||COALESCE(i.quick_hash,'')))) ORDER BY i.added_at,i.id LIMIT 1")
        .bind(gpu_only).bind(av1).bind(hevc).fetch_optional(&lib.db).await?;
    let Some(item) = item else {
        return Ok(None);
    };
    if item.kind != MediaKind::Video {
        return Ok(None);
    }
    let library_id = item.library_id.clone().ok_or(CoreError::NotFound)?;
    let (p, revision) = policy(&lib.db, &library_id).await?;
    if !p.enabled
        || (gpu_only && (p.compute == "cpu" || !process::choose_encoder(&p).await?.hardware))
    {
        return Ok(None);
    }
    let id = new_id();
    let target = std::path::Path::new(&item.rel_path)
        .with_extension("mkv")
        .to_string_lossy()
        .into_owned();
    let inserted = sqlx::query("INSERT OR IGNORE INTO conversion_jobs(id,item_id,library_id,revision,source_version,source_path,target_path,state,created_at,updated_at) VALUES(?,?,?,?,?,?,?,'encoding',?,?)")
        .bind(&id).bind(&item.id).bind(&library_id).bind(revision).bind(version(&item)).bind(&item.rel_path).bind(&target).bind(now()).bind(now()).execute(&lib.db).await?;
    if inserted.rows_affected() == 0 {
        return Ok(None);
    }
    let job = sqlx::query_as::<_, Journal>(&format!(
        "SELECT {JOURNAL_COLUMNS} FROM conversion_jobs WHERE id=?"
    ))
    .bind(&id)
    .fetch_one(&lib.db)
    .await?;
    changed(lib, "encoding");
    Ok(Some((item, p, job)))
}

async fn execute(
    lib: &Library,
    item: ItemRow,
    p: Policy,
    mut job: Journal,
    cancel: &CancellationToken,
) -> Result<()> {
    let result = convert(lib, &item, &p, &mut job, cancel).await;
    if let Err(e) = result
        && job.state != "complete"
    {
        state(
            lib,
            &job.id,
            if cancel.is_cancelled() || !current(lib, &job).await.unwrap_or(false) {
                "cancelled"
            } else {
                "failed"
            },
            Some(&e.to_string()),
        )
        .await?;
    }
    // Publication owns recovery until it is completely reconciled.
    // Never reconcile another worker's live staging journal.
    publication::recover_job(lib, &job.id).await
}

async fn convert(
    lib: &Library,
    item: &ItemRow,
    p: &Policy,
    job: &mut Journal,
    cancel: &CancellationToken,
) -> Result<()> {
    let root = Root::open(lib.layout.root())?;
    let source = root.file(&item.rel_path)?;
    let before = fingerprint(&source.metadata()?);
    let source_path = process::descriptor_path(&source, &lib.layout.abs(&item.rel_path)?);
    let facts = process::probe(&source_path).await?;
    if let Some(reason) = process::skip_reason(&facts, &p.codec, &item.rel_path) {
        state(lib, &job.id, "skipped", Some(&reason)).await?;
        return Ok(());
    }
    if job.target_path != job.source_path && root.metadata(&job.target_path).is_ok() {
        return Err(CoreError::conflict(
            "An MKV with this name already exists. The original was kept.",
        ));
    }
    let operation = process::Operation::select(p, &facts).await?;
    job.source_hash = Some(process::hash(&source_path).await?);
    let stage = root.new_trash_dir("conversion")?;
    root.directory(".popcornstash/Trash")?.sync_all()?;
    job.stage = Some(stage.clone());
    let journal_written =
        sqlx::query("UPDATE conversion_jobs SET stage=?,source_hash=?,encoder=? WHERE id=?")
            .bind(&stage)
            .bind(&job.source_hash)
            .bind(operation.label())
            .bind(&job.id)
            .execute(&lib.db)
            .await;
    if let Err(error) = journal_written {
        root.remove_conversion_dir(&stage)?;
        return Err(error.into());
    }
    let folder = root.directory(&stage)?;
    let free = nix::sys::statvfs::fstatvfs(&folder).map_err(std::io::Error::from)?;
    if u128::from(free.blocks_available()) * u128::from(free.fragment_size())
        < u128::from(source.metadata()?.len().saturating_add(256 * 1024 * 1024))
    {
        return Err(CoreError::external(
            "Not enough free space to keep both versions during verification. The original was kept.",
        ));
    }
    let output = process::descriptor_path(&folder, &lib.layout.abs(&stage)?).join("output.mkv");
    match &operation {
        process::Operation::Remux { .. } => {
            process::remux(lib, job, &source_path, &output, &facts, cancel).await?;
        }
        process::Operation::Encode(encoder) => {
            process::encode(lib, job, p, encoder, &source_path, &output, &facts, cancel).await?;
        }
    }
    let output_file = root.file(&format!("{stage}/output.mkv"))?;
    // No replacement is possible without a saving. Avoid decoding both complete
    // videos only to discard a larger output afterwards.
    if output_file.metadata()?.len() >= source.metadata()?.len() {
        state(
            lib,
            &job.id,
            "skipped",
            Some("The converted file was not smaller. The original was kept."),
        )
        .await?;
        return Ok(());
    }
    state(lib, &job.id, "verifying", None).await?;
    process::verify(lib, job, &source_path, &output, &facts, &operation, cancel).await?;
    output_file.sync_all()?;
    job.output_hash = Some(process::hash(&output).await?);
    if process::hash(&source_path).await?.as_str() != job.source_hash.as_deref().unwrap_or("")
        || fingerprint(&root.metadata(&item.rel_path)?) != before
    {
        return Err(CoreError::conflict(
            "The video changed during conversion. The original was kept.",
        ));
    }
    publication::publish(lib, job, &before, &root, cancel).await
}
