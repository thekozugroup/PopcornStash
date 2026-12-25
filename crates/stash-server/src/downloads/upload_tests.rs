//! Exercise real SQLite commits, close the pool and reopen the same stash.
//! No background workers. An independent filesystem operation supplies the
//! crash points inside link/unlink and the separate-inode copy path.
use super::*;
use crate::app::test_state;
use crate::auth::{AuthUser, Scope};
use crate::state::AppState;
use crate::uploads::CreateUpload;
use axum::body::{Body, to_bytes};
use axum::http::StatusCode;
use axum::response::IntoResponse;
use stash_core::library::defs::STARTING_MOVIES;
use stash_core::models::Role;
use std::fs;
use std::time::Duration;

const DEST: &str = "Downloads/Completed/clip (2).mp4";
const DATE: i64 = 1_403_222_400;

async fn received(dir: &Path) -> (AppState, AuthUser, String) {
    let state = test_state(dir).await.unwrap();
    state.uploads.set_space_margin(0);
    let user = AuthUser {
        user_id: new_id(),
        display_name: "Uploader".into(),
        role: Role::Member,
        scopes: vec![Scope::Full],
        session_id: None,
        token_id: None,
    };
    sqlx::query("INSERT INTO users(id,display_name,role,webauthn_id,created_at) VALUES(?,'Uploader','member',?,0)")
        .bind(&user.user_id).bind(new_id()).execute(&state.db).await.unwrap();
    fs::write(state.layout.completed().join("clip.mp4"), b"keep").unwrap();
    let id = state
        .uploads
        .create(
            &user,
            CreateUpload {
                expected_user_id: None,
                library_id: Some(STARTING_MOVIES.into()),
                filename: "clip.mp4".into(),
                size: 4,
                mime: None,
                last_modified: Some(DATE),
            },
        )
        .await
        .unwrap()
        .id;
    state
        .uploads
        .write_chunk(&user, &id, 0, Some(4), Body::from("test"))
        .await
        .unwrap();
    (state, user, id)
}

async fn interrupt(dir: &Path, after_move: bool) -> (AppState, AuthUser, String) {
    let (state, user, id) = received(dir).await;
    // Either withhold eligibility at the first commit or abort release of
    // the sort job after the filesystem operations.
    let trigger = if after_move {
        "CREATE TRIGGER stop_upload BEFORE UPDATE OF run_after ON jobs WHEN OLD.kind='sort'
         BEGIN SELECT RAISE(ABORT,'interrupted release'); END"
    } else {
        "CREATE TRIGGER stop_upload AFTER INSERT ON jobs WHEN NEW.kind='sort'
         BEGIN UPDATE downloads SET state='paused' WHERE id=json_extract(NEW.payload,'$.download_id'); END"
    };
    sqlx::query(trigger).execute(&state.db).await.unwrap();
    let error = state.uploads.complete(&user, &id).await.unwrap_err();
    assert_eq!(error.code, ErrorCode::UploadPublishing);
    assert_eq!(error.code.status(), StatusCode::SERVICE_UNAVAILABLE);
    sqlx::query("DROP TRIGGER stop_upload")
        .execute(&state.db)
        .await
        .unwrap();
    if !after_move {
        state.uploads.recover_uploads().await.unwrap();
        assert!(!state.layout.root().join(DEST).exists());
        sqlx::query(
            "UPDATE downloads SET state='queued' WHERE id=? AND kind='upload' AND state='paused'",
        )
        .bind(&id)
        .execute(&state.db)
        .await
        .unwrap();
    }
    assert_eq!(state.layout.root().join(DEST).exists(), after_move);
    let part = state.layout.uploads_tmp().join(format!("{id}.part"));
    if after_move {
        let public = fs::metadata(state.layout.root().join(DEST)).unwrap();
        assert_eq!(part.exists(), public.nlink() == 2);
        if part.exists() {
            assert_eq!(fs::metadata(&part).unwrap().ino(), public.ino());
        }
    } else {
        assert!(part.exists());
    }
    let status = state.uploads.status(&user, &id).await.unwrap();
    assert_eq!(status.state, "publishing");
    assert_eq!((status.received, status.size), (4, 4));
    if after_move {
        assert_eq!(status.error.as_deref(), Some(error.message.as_str()));
    }
    assert_parked(&state, &id).await;
    (state, user, id)
}

async fn assert_parked(state: &AppState, id: &str) {
    let d = state.downloads.load_row(id).await.unwrap();
    assert_eq!(d.state, DownloadState::Queued);
    assert_eq!(d.rel_path.as_deref(), Some(DEST));
    let jobs: Vec<i64> = sqlx::query_scalar("SELECT run_after FROM jobs WHERE kind='sort'")
        .fetch_all(&state.db)
        .await
        .unwrap();
    assert_eq!(jobs, [i64::MAX]);
    assert_eq!(
        state.downloads.remove(id, true).await.unwrap_err().code,
        ErrorCode::Conflict
    );
}

async fn replay_twice(dir: &Path, state: AppState, user: &AuthUser, id: &str) {
    state.db.close().await;
    for _ in 0..2 {
        let reopened = test_state(dir).await.unwrap();
        reopened.uploads.recover_uploads().await.unwrap();
        assert_eq!(reopened.uploads.cleanup(60).await.unwrap(), 0);
        reopened.jobs.recover().await.unwrap();
        reopened.library.enqueue_sort(DEST, None).await.unwrap();
        let rows = reopened
            .downloads
            .list(crate::downloads::DownloadFilter::All, 10)
            .await
            .unwrap();
        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].id, id);
        assert_eq!(rows[0].state, DownloadState::Sorting);
        assert!(rows[0].error.is_none());
        let status = reopened.uploads.status(user, id).await.unwrap();
        assert_eq!(status.state, "complete");
        assert!(status.error.is_none());
        assert!(
            serde_json::to_value(&status)
                .unwrap()
                .get("error")
                .is_none()
        );
        assert_eq!(rows[0].created_by.as_ref(), Some(&user.user_id));
        assert_eq!(rows[0].library_id.as_deref(), Some(STARTING_MOVIES));
        let jobs: Vec<(String,String,i64)> = sqlx::query_as(
            "SELECT json_extract(payload,'$.rel_path'),json_extract(payload,'$.download_id'),run_after
             FROM jobs WHERE kind='sort' AND state='queued'"
        ).fetch_all(&reopened.db).await.unwrap();
        assert_eq!(jobs.len(), 1);
        assert_eq!(jobs[0].0, DEST);
        assert_eq!(jobs[0].1, id);
        assert!(jobs[0].2 <= now());
        assert_eq!(
            reopened.uploads.complete(user, id).await.unwrap_err().code,
            ErrorCode::Conflict
        );
        assert_eq!(
            reopened.uploads.cancel(user, id).await.unwrap_err().code,
            ErrorCode::Conflict
        );
        let public = reopened.layout.root().join(DEST);
        assert_eq!(fs::read(&public).unwrap(), b"test");
        let m = fs::metadata(&public).unwrap();
        assert_eq!((m.mtime(), m.nlink()), (DATE, 1));
        assert_eq!(
            fs::read(reopened.layout.completed().join("clip.mp4")).unwrap(),
            b"keep"
        );
        assert!(
            !reopened
                .layout
                .uploads_tmp()
                .join(format!("{id}.part"))
                .exists()
        );
        reopened.db.close().await;
    }
}

#[tokio::test]
async fn upload_restarts_before_link_between_links_and_after_private_unlink() {
    for phase in 0..3 {
        let dir = tempfile::tempdir().unwrap();
        let (state, user, id) = interrupt(dir.path(), phase == 2).await;
        let part = state.layout.uploads_tmp().join(format!("{id}.part"));
        if phase == 1 {
            fs::hard_link(&part, state.layout.root().join(DEST)).unwrap();
        }
        sqlx::query("UPDATE uploads SET updated_at=0")
            .execute(&state.db)
            .await
            .unwrap();
        assert_eq!(state.uploads.cleanup(60).await.unwrap(), 0);
        assert_eq!(
            state.uploads.status(&user, &id).await.unwrap().state,
            "publishing"
        );
        replay_twice(dir.path(), state, &user, &id).await;
    }
}

#[tokio::test]
async fn pending_upload_keeps_retry_information_until_the_sort_is_released() {
    let dir = tempfile::tempdir().unwrap();
    let (state, user, id) = interrupt(dir.path(), false).await;
    for (errno, advice) in [
        (libc::ENOSPC, "free space"),
        (libc::EOPNOTSUPP, "hard links"),
        (libc::EROFS, "permissions"),
    ] {
        let issue = publication_error(io::Error::from_raw_os_error(errno));
        state.downloads.hold_upload(&id, issue).await;
        let status = state.uploads.status(&user, &id).await.unwrap();
        assert_eq!(status.state, "publishing");
        let message = status.error.as_deref().unwrap();
        assert!(message.contains(advice), "{message}");
        assert_eq!(state.downloads.get(&id).await.unwrap().error, status.error);
        let error = state.uploads.cancel(&user, &id).await.unwrap_err();
        assert_eq!(error.code, ErrorCode::UploadPublishing);
        assert_eq!(
            error.extra,
            Some(serde_json::json!({"state": "publishing"}))
        );
        let response = error.into_response();
        assert_eq!(response.status(), StatusCode::SERVICE_UNAVAILABLE);
        let body: serde_json::Value =
            serde_json::from_slice(&to_bytes(response.into_body(), 4096).await.unwrap()).unwrap();
        assert_eq!(body["error"]["code"], "upload_publishing");
        assert_eq!(body["error"]["message"], message);
        assert_eq!(body["error"]["state"], "publishing");
        assert_parked(&state, &id).await;
    }
    // Reopening the database before the retry must not discard error details.
    state.db.close().await;
    let reopened = test_state(dir.path()).await.unwrap();
    let status = reopened.uploads.status(&user, &id).await.unwrap();
    assert_eq!(status.state, "publishing");
    assert!(status.error.unwrap().contains("permissions"));
    replay_twice(dir.path(), reopened, &user, &id).await;
}

#[tokio::test]
async fn account_removal_preserves_the_upload_and_its_recovery_authority() {
    use crate::auth::users::{delete_user, load_user};
    use crate::security::ClientIp;
    use axum::extract::{Path as UserId, State};

    let dir = tempfile::tempdir().unwrap();
    let (state, uploader, id) = interrupt(dir.path(), true).await;
    let owner = AuthUser {
        user_id: new_id(),
        role: Role::Owner,
        ..uploader.clone()
    };
    let unrelated = AuthUser {
        user_id: new_id(),
        ..uploader.clone()
    };
    for user in [&owner, &unrelated] {
        sqlx::query(
            "INSERT INTO users(id,display_name,role,webauthn_id,created_at)
             VALUES(?,'Other',?,?,0)",
        )
        .bind(&user.user_id)
        .bind(user.role.as_str())
        .bind(new_id())
        .execute(&state.db)
        .await
        .unwrap();
    }
    let remove = |target: &AuthUser| {
        delete_user(
            State(state.clone()),
            ClientIp(None),
            owner.clone(),
            UserId(target.user_id.clone()),
        )
    };
    assert_eq!(
        state
            .uploads
            .status(&unrelated, &id)
            .await
            .unwrap_err()
            .code,
        ErrorCode::NotFound
    );
    assert_eq!(
        state
            .uploads
            .cancel(&unrelated, &id)
            .await
            .unwrap_err()
            .code,
        ErrorCode::NotFound
    );
    assert_eq!(remove(&unrelated).await.unwrap(), StatusCode::NO_CONTENT);
    assert_eq!(remove(&owner).await.unwrap_err().code, ErrorCode::Conflict);
    let error = remove(&uploader).await.unwrap_err();
    assert_eq!(error.code, ErrorCode::Conflict);
    assert!(error.message.contains("upload"));
    assert!(
        load_user(&state.db, &uploader.user_id)
            .await
            .unwrap()
            .is_some()
    );
    assert_eq!(
        state.uploads.status(&owner, &id).await.unwrap().state,
        "publishing"
    );
    assert_eq!(
        state.downloads.load_row(&id).await.unwrap().created_by,
        Some(uploader.user_id.clone())
    );
    assert_parked(&state, &id).await;
    state.uploads.recover_uploads().await.unwrap();
    assert_eq!(
        state.uploads.status(&owner, &id).await.unwrap().state,
        "complete"
    );
    assert_eq!(remove(&uploader).await.unwrap(), StatusCode::NO_CONTENT);
    assert!(
        load_user(&state.db, &uploader.user_id)
            .await
            .unwrap()
            .is_none()
    );
    assert_eq!(
        state.downloads.get(&id).await.unwrap().state,
        DownloadState::Sorting
    );
}

#[tokio::test]
async fn upload_durability_never_changes_the_next_pool_borrowers_settings() {
    use sqlx::sqlite::{SqliteConnectOptions, SqlitePoolOptions, SqliteSynchronous};

    let dir = tempfile::tempdir().unwrap();
    let db = SqlitePoolOptions::new()
        .max_connections(1)
        .connect_with(
            SqliteConnectOptions::new()
                .filename(dir.path().join("durability.db"))
                .create_if_missing(true)
                .synchronous(SqliteSynchronous::Normal),
        )
        .await
        .unwrap();
    for commit in [false, true] {
        {
            let mut conn = db.acquire().await.unwrap();
            let mut tx = durable(&mut conn).await.unwrap();
            let mode: i64 = sqlx::query_scalar("PRAGMA synchronous")
                .fetch_one(&mut *tx)
                .await
                .unwrap();
            assert_eq!(mode, 2);
            if commit {
                tx.commit().await.unwrap();
            } // Otherwise drop a live transaction as a cancelled request would.
        }
        let next: i64 = sqlx::query_scalar("PRAGMA synchronous")
            .fetch_one(&db)
            .await
            .unwrap();
        assert_eq!(next, 1);
    }
    db.close().await;
}

#[tokio::test]
async fn replacement_at_completed_is_never_claimed_even_with_the_same_date_and_bytes() {
    let dir = tempfile::tempdir().unwrap();
    let (state, user, id) = interrupt(dir.path(), true).await;
    let dest = state.layout.root().join(DEST);
    let saved = dir.path().join("original");
    fs::rename(&dest, &saved).unwrap();
    let date = SystemTime::UNIX_EPOCH + Duration::from_secs(DATE as u64);
    fs::write(&dest, b"test").unwrap();
    File::options()
        .write(true)
        .open(&dest)
        .unwrap()
        .set_modified(date)
        .unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    let status = state.uploads.status(&user, &id).await.unwrap();
    assert_eq!(status.state, "publishing");
    let message = status.error.unwrap();
    assert!(message.contains("storage mount"));
    let error = state.uploads.cancel(&user, &id).await.unwrap_err();
    assert_eq!(error.code, ErrorCode::UploadPublishing);
    assert_eq!(error.message, message);
    assert_eq!(fs::read(&dest).unwrap(), b"test");
    fs::remove_file(&dest).unwrap();
    fs::rename(&saved, &dest).unwrap();
    // A same-inode rewrite with the original mtime also cannot pass.
    fs::write(&dest, b"evil").unwrap();
    File::options()
        .write(true)
        .open(&dest)
        .unwrap()
        .set_modified(date)
        .unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    assert_eq!(fs::read(&dest).unwrap(), b"evil");
    fs::write(&dest, b"test").unwrap();
    File::options()
        .write(true)
        .open(&dest)
        .unwrap()
        .set_modified(date)
        .unwrap();
    replay_twice(dir.path(), state, &user, &id).await;
}

#[tokio::test]
async fn occupied_destination_and_replaced_part_both_hold_the_journal() {
    let dir = tempfile::tempdir().unwrap();
    let (state, _, id) = interrupt(dir.path(), false).await;
    let part = state.layout.uploads_tmp().join(format!("{id}.part"));
    let dest = state.layout.root().join(DEST);
    let other = dir.path().join("other");
    fs::write(&other, b"keep").unwrap();
    std::os::unix::fs::symlink(&other, &dest).unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    assert_eq!(fs::read(&part).unwrap(), b"test");
    assert_eq!(fs::read(&dest).unwrap(), b"keep");
    fs::remove_file(&dest).unwrap();
    fs::rename(&part, dir.path().join("saved")).unwrap();
    fs::write(&part, b"evil").unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    assert_eq!(fs::read(&part).unwrap(), b"evil");
    assert!(!dest.exists());
}

#[tokio::test]
async fn competing_active_download_blocks_publication_until_the_claim_is_gone() {
    let dir = tempfile::tempdir().unwrap();
    let (state, _, id) = interrupt(dir.path(), false).await;
    let other = new_id();
    sqlx::query(
        "INSERT INTO downloads(id,kind,name,source,state,rel_path,created_at,updated_at)
         VALUES(?,'torrent','other','other','seeding',?,0,0)",
    )
    .bind(&other)
    .bind(DEST)
    .execute(&state.db)
    .await
    .unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    assert!(!state.layout.root().join(DEST).exists());
    assert_eq!(
        state.downloads.load_row(&other).await.unwrap().state,
        DownloadState::Seeding
    );
    sqlx::query("UPDATE downloads SET rel_path=NULL WHERE id=?")
        .bind(&other)
        .execute(&state.db)
        .await
        .unwrap();
    // The same running service can retry a transient hold without another POST.
    state.uploads.recover_uploads().await.unwrap();
    assert_eq!(
        state.downloads.load_row(&id).await.unwrap().state,
        DownloadState::Sorting
    );
    assert_eq!(fs::read(state.layout.root().join(DEST)).unwrap(), b"test");
}

// Limit both simulated filesystem behaviours to the one private fixture
// inode. Other tests can publish concurrently using their normal filesystem.
struct ShfsFile {
    dev: u64,
    ino: u64,
    part: String,
}

static SHFS: std::sync::Mutex<Option<ShfsFile>> = std::sync::Mutex::new(None);
const HIDDEN: &str = ".fuse_hidden_fixture";

pub(super) fn shfs_inode(m: &Metadata) -> bool {
    SHFS.lock()
        .unwrap()
        .as_ref()
        .is_some_and(|f| (m.dev(), m.ino()) == (f.dev, f.ino))
}

pub(super) fn defer_unlink(dir: &File, name: &str) -> io::Result<bool> {
    if SHFS.lock().unwrap().as_ref().is_none_or(|f| f.part != name) {
        return Ok(false);
    }
    // Inspect only descriptors for this test inode, including any retained
    // by callers. The only surviving pin must use the public name.
    #[cfg(target_os = "linux")]
    {
        let mut public = false;
        for fd in fs::read_dir("/proc/self/fd")?.flatten() {
            if fs::metadata(fd.path()).is_ok_and(|m| shfs_inode(&m)) {
                let target = fs::read_link(fd.path())?;
                assert!(
                    target.ends_with(DEST),
                    "private upload descriptor still open"
                );
                public = true;
            }
        }
        assert!(public, "missing public pin");
    }
    // Make the private name disappear while the public nlink is still 2.
    nix::fcntl::renameat(dir, name, dir, HIDDEN)?;
    Ok(true)
}

#[tokio::test]
async fn delayed_unlink_releases_the_writer_and_requires_the_original_public_file() {
    struct Reset;
    impl Drop for Reset {
        fn drop(&mut self) {
            *SHFS.lock().unwrap() = None;
        }
    }

    for case in ["live", "replay", "replace", "rewrite", "reject", "timeout"] {
        let dir = tempfile::tempdir().unwrap();
        let (state, user, id) = received(dir.path()).await;
        let part = format!("{id}.part");
        let meta = fs::metadata(state.layout.uploads_tmp().join(&part)).unwrap();
        *SHFS.lock().unwrap() = Some(ShfsFile {
            dev: meta.dev(),
            ino: meta.ino(),
            part,
        });
        let _reset = Reset;
        let hidden = state.layout.uploads_tmp().join(HIDDEN);
        let dest = state.layout.root().join(DEST);

        if case == "replay" {
            sqlx::query(
                "CREATE TRIGGER hold_release BEFORE UPDATE OF run_after ON jobs
                BEGIN SELECT RAISE(ABORT,'interrupted release'); END",
            )
            .execute(&state.db)
            .await
            .unwrap();
            state.uploads.complete(&user, &id).await.unwrap_err();
            sqlx::query("DROP TRIGGER hold_release")
                .execute(&state.db)
                .await
                .unwrap();
            let mut journal = parked_journal(&state).await;
            renumber(&mut journal.upload);
            save_journal(&state, &journal).await;
        }

        let finish = async {
            if case == "replay" {
                state.uploads.recover_uploads().await.unwrap();
                state.downloads.get(&id).await
            } else {
                state.uploads.complete(&user, &id).await
            }
        };
        let release = async {
            while !hidden.exists() {
                tokio::time::sleep(Duration::from_millis(1)).await;
            }
            // The database must be writable before the second link goes away.
            let mut tx = stash_core::db::begin_write(&state.db).await.unwrap();
            let parked: i64 = sqlx::query_scalar("SELECT run_after FROM jobs WHERE kind='sort'")
                .fetch_one(&mut *tx)
                .await
                .unwrap();
            assert_eq!(parked, PARKED);
            if case == "reject" {
                // A second release still needs a successful database commit.
                sqlx::query(
                    "CREATE TRIGGER reject_release BEFORE UPDATE OF run_after ON jobs
                    BEGIN SELECT RAISE(ABORT,'rejected release'); END",
                )
                .execute(&mut *tx)
                .await
                .unwrap();
            }
            tx.commit().await.unwrap();
            assert_eq!(fs::metadata(&dest).unwrap().nlink(), 2);
            if case == "replace" {
                fs::rename(&dest, dir.path().join("original")).unwrap();
                fs::write(&dest, b"test").unwrap();
                fs::set_permissions(&dest, meta.permissions()).unwrap();
            } else if case == "rewrite" {
                fs::write(&dest, b"evil").unwrap();
            }
            if matches!(case, "replace" | "rewrite") {
                File::options()
                    .write(true)
                    .open(&dest)
                    .unwrap()
                    .set_modified(SystemTime::UNIX_EPOCH + Duration::from_secs(DATE as u64))
                    .unwrap();
            }
            if case != "timeout" {
                fs::remove_file(&hidden).unwrap();
            }
        };
        let (result, ()) = tokio::time::timeout(Duration::from_secs(6), async {
            tokio::join!(finish, release)
        })
        .await
        .unwrap();
        if matches!(case, "live" | "replay") {
            assert_eq!(result.unwrap().state, DownloadState::Sorting);
            replay_twice(dir.path(), state, &user, &id).await;
        } else {
            assert_eq!(result.unwrap_err().code, ErrorCode::UploadPublishing);
            assert_parked(&state, &id).await;
            if case == "timeout" {
                assert_eq!(fs::metadata(&dest).unwrap().nlink(), 2);
                fs::remove_file(&hidden).unwrap();
            }
            if case == "reject" {
                sqlx::query("DROP TRIGGER reject_release")
                    .execute(&state.db)
                    .await
                    .unwrap();
            }
            // No live pin survives failure. Never adopt a public-only name.
            state.uploads.recover_uploads().await.unwrap();
            assert_parked(&state, &id).await;
            assert_eq!(
                fs::read(&dest).unwrap(),
                if case == "rewrite" { b"evil" } else { b"test" }
            );
        }
    }
}

async fn parked_journal(state: &AppState) -> Journal {
    let payload: String = sqlx::query_scalar("SELECT payload FROM jobs WHERE kind='sort'")
        .fetch_one(&state.db)
        .await
        .unwrap();
    serde_json::from_str(&payload).unwrap()
}

async fn save_journal(state: &AppState, journal: &Journal) {
    sqlx::query("UPDATE jobs SET payload=? WHERE kind='sort'")
        .bind(journal.json().unwrap())
        .execute(&state.db)
        .await
        .unwrap();
}

// Simulate an earlier device namespace, without changing the actual files.
fn renumber(w: &mut Witness) {
    let s = w.stash.as_mut().unwrap();
    for node in [
        &mut s.root,
        &mut s.internal,
        &mut s.marker,
        &mut s.parts,
        &mut s.downloads,
        &mut w.source,
        &mut w.completed,
    ] {
        node.dev ^= 1 << 32;
    }
    if let Some(copy) = &mut w.copy {
        copy.identity.dev ^= 1 << 32;
    }
}

#[tokio::test]
async fn device_remap_is_replay_only_and_requires_continuity_at_each_crash_point() {
    for phase in 0..3 {
        let dir = tempfile::tempdir().unwrap();
        let (state, user, id) = interrupt(dir.path(), false).await;
        let root = state.layout.root();
        let part = state.layout.uploads_tmp().join(format!("{id}.part"));
        let mut journal = parked_journal(&state).await;
        if phase == 1 {
            let dirs = Dirs::open(root).unwrap();
            let name = format!("{id}.part");
            let leaf = "clip (2).mp4";
            assert!(claim(&dirs.parts, &name, &dirs.completed, leaf, true).unwrap());
            assert!(claim(&dirs.parts, &name, &dirs.completed, leaf, true).is_err());
            assert_eq!(fs::metadata(&part).unwrap().nlink(), 2);
        } else if phase == 2 {
            fs::rename(&part, root.join(DEST)).unwrap();
        }
        renumber(&mut journal.upload);
        save_journal(&state, &journal).await;
        assert!(journal.publish(root, false).is_err());
        let w = &journal.upload;
        let s = w.stash.as_ref().unwrap();
        if phase == 2
            && ![
                s.root,
                s.internal,
                s.marker,
                s.parts,
                s.downloads,
                w.completed,
                w.source,
            ]
            .into_iter()
            .all(Identity::has_birth)
        {
            state.uploads.recover_uploads().await.unwrap();
            assert_parked(&state, &id).await;
            assert_eq!(fs::read(root.join(DEST)).unwrap(), b"test");
        } else {
            replay_twice(dir.path(), state, &user, &id).await;
        }
    }
}

#[tokio::test]
async fn remount_rejects_inconsistent_devices_replacements_and_legacy_guesses() {
    let dir = tempfile::tempdir().unwrap();
    let (state, user, id) = interrupt(dir.path(), false).await;
    let part = state.layout.uploads_tmp().join(format!("{id}.part"));
    let dest = state.layout.root().join(DEST);
    fs::hard_link(&part, &dest).unwrap();
    let mut journal = parked_journal(&state).await;
    renumber(&mut journal.upload);
    let saved = journal.json().unwrap();
    for defect in 0..10 {
        let mut bad: Journal = serde_json::from_str(&saved).unwrap();
        let w = &mut bad.upload;
        match defect {
            0 => w.stash.as_mut().unwrap().id = new_id(),
            1 => w.stash.as_mut().unwrap().downloads.dev ^= 1,
            2 => w.completed.ino ^= 1,
            3 => w.source.dev ^= 1,
            4 => w.source.ino ^= 1,
            5 => w.source.birth = Some(SystemTime::UNIX_EPOCH + Duration::from_nanos(1)),
            6 => w.source.access.as_mut().unwrap().0 ^= 1,
            7 => w.source.access.as_mut().unwrap().2 ^= 0o040,
            8 => w.sha256 = hex::encode(Sha256::digest(b"evil")),
            _ => {
                w.stash = None;
                w.completed.access = None;
                w.source.access = None;
            }
        }
        save_journal(&state, &bad).await;
        state.uploads.recover_uploads().await.unwrap();
        assert_parked(&state, &id).await;
        assert_eq!(fs::read(&part).unwrap(), b"test");
        assert_eq!(fs::metadata(&dest).unwrap().nlink(), 2);
        assert_eq!(
            parked_journal(&state).await.json().unwrap(),
            bad.json().unwrap()
        );
    }
    save_journal(&state, &journal).await;
    let extra = dir.path().join("extra");
    fs::hard_link(&dest, &extra).unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    fs::remove_file(extra).unwrap();
    replay_twice(dir.path(), state, &user, &id).await;
}

#[tokio::test]
async fn remount_rechecks_private_witness_and_marker_before_unlink() {
    let dir = tempfile::tempdir().unwrap();
    let (state, user, id) = interrupt(dir.path(), false).await;
    let root = state.layout.root();
    let part = state.layout.uploads_tmp().join(format!("{id}.part"));
    let dest = root.join(DEST);
    fs::hard_link(&part, &dest).unwrap();
    let mut journal = parked_journal(&state).await;
    let current = journal.upload.stash.clone().unwrap();
    let completed = journal.upload.completed;
    renumber(&mut journal.upload);
    save_journal(&state, &journal).await;

    // Simulate shfs even on a host whose temporary directory has birth times.
    let mut unknown = parked_journal(&state).await;
    unknown.upload.source.birth = None;
    assert!(unknown.upload.remap(&current, completed, false).is_err());
    unknown.upload.remap(&current, completed, true).unwrap();

    let mut proof = journal.publish(root, true).unwrap();
    fs::write(root.join(paths::MARKER), new_id()).unwrap();
    assert!(journal.verify(root, &mut proof).is_err());
    drop(proof);
    assert_eq!(fs::metadata(&part).unwrap().nlink(), 2);
    fs::write(root.join(paths::MARKER), &current.id).unwrap();

    sqlx::query(
        "CREATE TRIGGER hold_link BEFORE UPDATE OF run_after ON jobs
        BEGIN SELECT RAISE(ABORT,'release failed'); END",
    )
    .execute(&state.db)
    .await
    .unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    assert_eq!(fs::metadata(&part).unwrap().nlink(), 2);
    sqlx::query("DROP TRIGGER hold_link")
        .execute(&state.db)
        .await
        .unwrap();
    replay_twice(dir.path(), state, &user, &id).await;
}

#[tokio::test]
async fn live_copy_transfers_the_staging_pin_and_drops_the_part_before_unlink() {
    let dir = tempfile::tempdir().unwrap();
    let (state, _, id) = interrupt(dir.path(), false).await;
    let root = state.layout.root();
    let mut journal = parked_journal(&state).await;
    let copy = journal
        .new_copy(&File::open(state.layout.completed()).unwrap())
        .unwrap();
    let hidden = state.layout.completed().join(&copy.leaf);
    let part = state.layout.uploads_tmp().join(format!("{id}.part"));
    assert!(copy.pin.is_some());
    journal.upload.copy = Some(copy);
    let mut proof = journal.publish(root, false).unwrap();
    assert!(journal.upload.copy.as_ref().unwrap().pin.is_none());
    assert!(matches!(
        &proof,
        Publication::Ready {
            source_pin: Some(_),
            ..
        }
    ));
    assert_eq!(fs::read(&part).unwrap(), b"test");
    if let Release::Delayed = journal.verify(root, &mut proof).unwrap() {
        journal.settle_unlink(root, &mut proof).unwrap();
        assert!(matches!(
            journal.verify(root, &mut proof).unwrap(),
            Release::Verified
        ));
    }
    assert!(matches!(
        &proof,
        Publication::Ready {
            source_pin: None,
            ..
        }
    ));
    assert!(!hidden.exists() && !part.exists());
    assert_eq!(fs::read(root.join(DEST)).unwrap(), b"test");
}

#[tokio::test]
async fn copy_replay_checks_the_recorded_inode_and_existing_prefix_before_appending() {
    let dir = tempfile::tempdir().unwrap();
    let (state, user, id) = interrupt(dir.path(), false).await;
    // Model EXDEV with a distinct inode on the same test disk.
    let mut journal = parked_journal(&state).await;
    let copy = journal
        .new_copy(&File::open(state.layout.completed()).unwrap())
        .unwrap();
    let hidden = state.layout.completed().join(&copy.leaf);
    let identifiable = copy.identity.has_birth();
    journal.upload.copy = Some(copy);
    save_journal(&state, &journal).await;
    drop(journal); // A restart also closes the creator's staging descriptor.
    fs::write(&hidden, b"no").unwrap();
    state.uploads.recover_uploads().await.unwrap();
    assert_parked(&state, &id).await;
    assert_eq!(fs::read(&hidden).unwrap(), b"no");
    assert_eq!(
        fs::read(state.layout.uploads_tmp().join(format!("{id}.part"))).unwrap(),
        b"test"
    );
    fs::write(&hidden, b"te").unwrap();
    if identifiable {
        replay_twice(dir.path(), state, &user, &id).await;
        assert!(!hidden.exists());
    } else {
        // The original is on another volume. It cannot authenticate a
        // separate, publicly reachable staging inode after process loss.
        state.uploads.recover_uploads().await.unwrap();
        assert_parked(&state, &id).await;
        assert_eq!(fs::read(&hidden).unwrap(), b"te");
        assert!(!state.layout.root().join(DEST).exists());
    }
}
