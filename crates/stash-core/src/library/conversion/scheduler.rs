use super::{Library, execute, recover, reserve};
use std::{
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
    time::Duration,
};
use tokio::sync::Mutex;
use tokio_util::sync::CancellationToken;

#[derive(Default)]
struct Coordinator {
    claims: Mutex<()>,
    blocked: AtomicBool,
}

pub(super) fn start(lib: Arc<Library>, cancel: CancellationToken) {
    tokio::spawn(async move {
        supervise(&lib, &cancel, Duration::from_secs(10)).await;
    });
}

async fn supervise(lib: &Library, cancel: &CancellationToken, retry_after: Duration) {
    while !cancel.is_cancelled() {
        // Reconcile only at startup or after BOTH workers have stopped. A
        // transient filesystem error (e.g. ENOTEMPTY on a NAS) must not leave
        // every library stalled until the next container restart.
        match recover(lib).await {
            Ok(()) => {
                let coordinator = Coordinator::default();
                tokio::join!(
                    worker(lib, cancel, &coordinator, false),
                    worker(lib, cancel, &coordinator, true)
                );
            }
            Err(error) => {
                tracing::warn!(%error, "conversion recovery needs attention; no work started")
            }
        }
        tokio::select! { _ = cancel.cancelled() => return, _ = tokio::time::sleep(retry_after) => {} }
    }
}

async fn worker(
    lib: &Library,
    cancel: &CancellationToken,
    coordinator: &Coordinator,
    gpu_only: bool,
) {
    loop {
        let next = {
            let _claim = coordinator.claims.lock().await;
            if cancel.is_cancelled() || coordinator.blocked.load(Ordering::Acquire) {
                return;
            }
            reserve(lib, gpu_only).await
        };
        let mut worked = false;
        match next {
            Ok(Some((item, policy, job))) => {
                worked = true;
                if let Err(error) = execute(lib, item, policy, job, cancel).await {
                    // Let another already-running job finish safely, but never
                    // start more work around an unreconciled publication.
                    coordinator.blocked.store(true, Ordering::Release);
                    tracing::error!(%error, "conversion cleanup needs attention; new work stopped");
                    return;
                }
            }
            Ok(None) => {}
            Err(error) => tracing::warn!(%error, "conversion could not claim work"),
        }
        let wait = if worked { 1 } else { 10 };
        tokio::select! { _ = cancel.cancelled() => return, _ = tokio::time::sleep(Duration::from_secs(wait)) => {} }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn recovery_waits_for_unexpected_entries_then_resumes_without_restart() {
        let (_tmp, lib) = super::super::tests::harness().await;
        let stage = ".popcornstash/Trash/conversion-wait";
        let path = lib.layout.root().join(stage);
        std::fs::create_dir(&path).unwrap();
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o700)).unwrap();
        std::fs::write(path.join("unrelated"), b"preserve").unwrap();
        sqlx::query("INSERT INTO conversion_jobs(id,revision,source_version,source_path,target_path,state,stage,created_at,updated_at) VALUES('held',1,'test','a','b','failed',?,0,0)")
            .bind(stage).execute(&lib.db).await.unwrap();
        let cancel = CancellationToken::new();
        let watch = async {
            let status = || {
                sqlx::query_as::<_, (Option<String>, Option<String>)>(
                    "SELECT stage,message FROM conversion_jobs WHERE id='held'",
                )
                .fetch_one(&lib.db)
            };
            while status().await.unwrap().1.is_none() {
                tokio::time::sleep(Duration::from_millis(5)).await;
            }
            assert_eq!(status().await.unwrap().0.as_deref(), Some(stage));
            assert_eq!(std::fs::read(path.join("unrelated")).unwrap(), b"preserve");
            std::fs::remove_file(path.join("unrelated")).unwrap();
            while status().await.unwrap().0.is_some() {
                tokio::time::sleep(Duration::from_millis(5)).await;
            }
            assert!(!path.exists());
            cancel.cancel();
        };
        tokio::time::timeout(Duration::from_secs(15), async {
            tokio::join!(supervise(&lib, &cancel, Duration::from_millis(20)), watch);
        })
        .await
        .unwrap();
    }
}
