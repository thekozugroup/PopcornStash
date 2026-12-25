//! Verify the already received bytes of a manually reselected file.
//! File name, length and modification time only identify possible matches.

use serde::Deserialize;
use sha2::{Digest, Sha256};
use tokio::io::{AsyncReadExt, AsyncSeekExt};

use super::{CHUNK_SIZE, UploadService};
use crate::auth::AuthUser;
use crate::error::{ApiError, ApiResult};

#[derive(Deserialize)]
pub(crate) struct PrefixCheck {
    pub offset: i64,
    pub received: i64,
    pub sha256: String,
}

impl UploadService {
    /// Compare at most one normal upload chunk, bound to the same received offset as GET.
    /// This read neither extends a stale upload's life nor returns any bytes or digest.
    pub(crate) async fn verify_prefix(
        &self,
        user: &AuthUser,
        id: &str,
        check: PrefixCheck,
    ) -> ApiResult<bool> {
        let PrefixCheck {
            offset,
            received,
            sha256,
        } = check;
        let mut expected = [0u8; 32];
        if offset < 0 || offset >= received || hex::decode_to_slice(&sha256, &mut expected).is_err()
        {
            return Err(ApiError::bad_request("Invalid upload check."));
        }
        let lock = self.lock_for(id);
        let _guard = lock.lock().await;
        let row = self.load_locked(user, id).await?;
        if row.user_id != user.user_id {
            return Err(ApiError::not_found(super::MSG_NOT_FOUND));
        }
        if row.state != "receiving" || row.received != received || received > row.size {
            return Err(ApiError::conflict("This upload changed. Try again."));
        }
        let mut file = self
            .checked_part(id, tokio::fs::OpenOptions::new().read(true))
            .await?;
        file.seek(std::io::SeekFrom::Start(offset as u64)).await?;
        let mut remaining = ((received - offset) as u64).min(CHUNK_SIZE) as usize;
        let mut digest = Sha256::new();
        let mut buffer = vec![0; remaining.min(128 * 1024)];
        while remaining > 0 {
            let len = remaining.min(buffer.len());
            file.read_exact(&mut buffer[..len]).await?;
            digest.update(&buffer[..len]);
            remaining -= len;
        }
        Ok(digest.finalize()[..] == expected)
    }
}
