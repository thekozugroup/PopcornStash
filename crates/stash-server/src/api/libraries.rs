//! /api routes: Home and the libraries the owner defines (see docs/architecture.md
//! sections 7 and 8, Libraries).
//!
//! Every `/api/libraries/:id` route answers 404 for a library the caller cannot see
//! before it looks at anything else, so a hidden library's existence and type cannot be
//! probed.

use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode, Uri};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use serde::{Deserialize, Serialize};
use stash_core::CoreError;
use stash_core::library::access::Access;
use stash_core::library::defs::{
    self, CreateLibrary, EditLibrary, LIBRARY_ICONS, LibraryView, Shape, UnassignedFolder,
};
use stash_core::library::repo::{self, Home, PhotoTimeline, ShowDetail, ShowSummary};

use super::items::{JsonBody, parse_query};
use crate::auth::{AuthUser, Scope};
use crate::error::{ApiError, ApiResult};
use crate::security::ClientIp;
use crate::state::AppState;

pub fn routes() -> Router<AppState> {
    Router::new()
        .route("/api/home", get(home))
        .route("/api/libraries/{id}/feed", get(video_feed))
        .route(
            "/api/libraries/{id}/download-folders/create",
            post(create_download_directory),
        )
        .route("/api/libraries", get(list).post(create))
        .route("/api/libraries/icons", get(icons))
        .route("/api/transcoding", get(transcoding))
        .route("/api/transcoding/clear", post(clear_transcoding))
        .route("/api/libraries/folders", get(folders))
        .route("/api/libraries/order", put(order))
        .route("/api/libraries/{id}", get(one).patch(edit).delete(remove))
        .route(
            "/api/libraries/{id}/conversion",
            get(conversion).put(save_conversion),
        )
        .route(
            "/api/libraries/{id}/conversion/clear",
            post(clear_conversion),
        )
        .route(
            "/api/libraries/{id}/conversion/retry",
            post(retry_conversion),
        )
        .route("/api/libraries/{id}/trash", post(remove_folder))
        .route(
            "/api/libraries/{id}/folders",
            get(subfolders).post(create_subfolder),
        )
        .route("/api/libraries/{id}/move", post(move_items))
        .route(
            "/api/libraries/{id}/download-folders",
            get(download_folders).post(name_download_folder),
        )
        .route(
            "/api/libraries/{id}/download-folders/move",
            post(move_download_folder),
        )
        .route(
            "/api/libraries/{id}/download-folders/flatten-preview",
            post(flatten_preview),
        )
        .route(
            "/api/libraries/{id}/download-folders/flatten",
            post(flatten_download),
        )
        .route(
            "/api/libraries/{id}/download-folders/contents",
            get(download_contents),
        )
        .route(
            "/api/libraries/{id}/download-folders/rename-preview",
            post(rename_preview),
        )
        .route(
            "/api/libraries/{id}/download-folders/rename",
            post(rename_directory),
        )
        .route("/api/libraries/{id}/shows", get(shows))
        .route("/api/libraries/{id}/shows/{name}", get(show))
        .route("/api/libraries/{id}/timeline", get(timeline))
}

/// The library `id` when the caller sees it, else the same 404 as for one that never
/// existed.
async fn visible_library(
    state: &AppState,
    access: &Access,
    id: &str,
) -> ApiResult<defs::LibraryDef> {
    if !access.sees_library(id) {
        return Err(ApiError::library_not_found());
    }
    defs::load_one(&state.db, id)
        .await?
        .ok_or_else(ApiError::library_not_found)
}

async fn home(State(state): State<AppState>, user: AuthUser) -> ApiResult<Json<Home>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    Ok(Json(repo::home(&state.db, &state.layout, &access).await?))
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, deny_unknown_fields)]
struct FeedQuery {
    cursor: Option<usize>,
}

async fn video_feed(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    uri: Uri,
) -> ApiResult<Json<repo::VideoFeed>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    let library = visible_library(&state, &access, &id).await?;
    if library.row.content_type != stash_core::models::ContentType::Video {
        return Err(ApiError::library_not_found());
    }
    let query: FeedQuery = parse_query(&uri)?;
    Ok(Json(
        repo::video_feed(&state.library, &access, &id, query.cursor.unwrap_or(0)).await?,
    ))
}

#[derive(Debug, Serialize)]
struct LibraryList {
    libraries: Vec<LibraryView>,
}

async fn list(State(state): State<AppState>, user: AuthUser) -> ApiResult<Json<LibraryList>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    Ok(Json(LibraryList {
        libraries: defs::views(&state.db, &state.layout, &access).await?,
    }))
}

async fn one(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
) -> ApiResult<Json<LibraryView>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    Ok(Json(
        defs::view(&state.db, &state.layout, &access, &id).await?,
    ))
}

#[derive(Debug, Serialize)]
struct Icons {
    icons: &'static [&'static str],
}

async fn icons(user: AuthUser) -> ApiResult<Json<Icons>> {
    user.require(Scope::LibraryRead)?;
    Ok(Json(Icons {
        icons: LIBRARY_ICONS,
    }))
}

#[derive(Debug, Serialize)]
struct Folders {
    folders: Vec<UnassignedFolder>,
}

async fn folders(State(state): State<AppState>, user: AuthUser) -> ApiResult<Json<Folders>> {
    user.require_owner()?;
    Ok(Json(Folders {
        folders: defs::unassigned_folders(&state.library).await?,
    }))
}

async fn create(
    State(state): State<AppState>,
    user: AuthUser,
    ip: ClientIp,
    JsonBody(body): JsonBody<CreateLibrary>,
) -> ApiResult<(StatusCode, Json<LibraryView>)> {
    user.require_owner()?;
    let written = state.library.create_library(body, &user.user_id).await?;
    state
        .auth
        .audit(
            Some(&user.user_id),
            "library_created",
            serde_json::json!({"library_id": written.id, "name": written.name, "folder": written.folder}),
            ip.as_string().as_deref(),
        )
        .await;
    let access = user.access(&state.db).await?;
    Ok((
        StatusCode::CREATED,
        Json(defs::view(&state.db, &state.layout, &access, &written.id).await?),
    ))
}

async fn edit(
    State(state): State<AppState>,
    user: AuthUser,
    ip: ClientIp,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<EditLibrary>,
) -> ApiResult<Json<LibraryView>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    let written = state.library.edit_library(&id, body).await?;
    if !written.changed.is_empty() {
        state
            .auth
            .audit(
                Some(&user.user_id),
                "library_changed",
                serde_json::json!({"library_id": id, "name": written.name, "fields": written.changed}),
                ip.as_string().as_deref(),
            )
            .await;
    }
    let access = user.access(&state.db).await?;
    Ok(Json(
        defs::view(&state.db, &state.layout, &access, &id).await?,
    ))
}

async fn remove(
    State(state): State<AppState>,
    user: AuthUser,
    ip: ClientIp,
    Path(id): Path<String>,
) -> ApiResult<StatusCode> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    let written = state.library.delete_library(&id).await?;
    state
        .auth
        .audit(
            Some(&user.user_id),
            "library_deleted",
            serde_json::json!({"library_id": id, "name": written.name, "folder": written.folder}),
            ip.as_string().as_deref(),
        )
        .await;
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Deserialize)]
struct RemoveFolder {
    confirm_folder: String,
}

// A distinct verb/path fails closed against older servers which would ignore a new
// DELETE query parameter. Keeping files still uses the original DELETE endpoint.
async fn remove_folder(
    State(state): State<AppState>,
    user: AuthUser,
    ip: ClientIp,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<RemoveFolder>,
) -> ApiResult<StatusCode> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    let written = state
        .library
        .delete_library_with_folder(&id, Some(&body.confirm_folder), Some(&user.user_id))
        .await?;
    state.auth.audit(Some(&user.user_id), "library_deleted", serde_json::json!({"library_id": id, "name": written.name, "folder": written.folder, "folder_trashed": true}), ip.as_string().as_deref()).await;
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Debug, Deserialize)]
struct OrderBody {
    ids: Vec<String>,
}

async fn order(
    State(state): State<AppState>,
    user: AuthUser,
    ip: ClientIp,
    JsonBody(body): JsonBody<OrderBody>,
) -> ApiResult<Json<LibraryList>> {
    user.require_owner()?;
    state.library.reorder_libraries(&body.ids).await?;
    state
        .auth
        .audit(
            Some(&user.user_id),
            "libraries_reordered",
            serde_json::json!({"ids": body.ids}),
            ip.as_string().as_deref(),
        )
        .await;
    let access = user.access(&state.db).await?;
    Ok(Json(LibraryList {
        libraries: defs::views(&state.db, &state.layout, &access).await?,
    }))
}

async fn shows(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
) -> ApiResult<Json<Vec<ShowSummary>>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    let library = visible_library(&state, &access, &id).await?;
    if library.shape() != Shape::Episodes {
        return Err(ApiError::bad_request(
            "Only a library of episodes has shows.",
        ));
    }
    Ok(Json(repo::shows(&state.db, &id).await?))
}

async fn show(
    State(state): State<AppState>,
    user: AuthUser,
    Path((id, name)): Path<(String, String)>,
) -> ApiResult<Json<ShowDetail>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    let library = visible_library(&state, &access, &id).await?;
    let not_found = || ApiError::not_found("That show is not in this library.");
    if library.shape() != Shape::Episodes {
        return Err(not_found());
    }
    // `Path` has already percent-decoded the segment, so "Doctor%20Who" arrives as "Doctor Who".
    if name.trim().is_empty() || name.chars().count() > 500 {
        return Err(not_found());
    }
    // The exact name first: links are built from `/shows`, and a stored name can carry
    // spaces (a "Bluey " folder). Then the trimmed form, for typed addresses.
    let mut candidates = vec![name.as_str()];
    if name.trim() != name {
        candidates.push(name.trim());
    }
    for candidate in candidates {
        match repo::show(&state.db, &id, candidate, &user.user_id).await {
            Ok(detail) if detail.seasons.iter().any(|s| !s.episodes.is_empty()) => {
                return Ok(Json(detail));
            }
            Ok(_) | Err(CoreError::NotFound) => {}
            Err(e) => return Err(e.into()),
        }
    }
    Err(not_found())
}

#[derive(Debug, Default, Deserialize)]
#[serde(default)]
struct TimelineQuery {
    cursor: Option<String>,
    limit: Option<u32>,
}

async fn timeline(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    uri: Uri,
) -> ApiResult<Json<PhotoTimeline>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    let library = visible_library(&state, &access, &id).await?;
    if library.shape() != Shape::Photos {
        return Err(ApiError::bad_request(
            "Only a photos library has a timeline.",
        ));
    }
    let query: TimelineQuery = parse_query(&uri)?;
    // Section 11: 200 photos per page unless the client asks, never more than 500.
    let limit = query
        .limit
        .unwrap_or(repo::DEFAULT_TIMELINE_LIMIT)
        .clamp(1, repo::MAX_TIMELINE_LIMIT);
    Ok(Json(
        repo::photo_timeline(
            &state.db,
            &id,
            query.cursor.as_deref(),
            limit,
            &user.user_id,
        )
        .await?,
    ))
}

#[derive(Deserialize, Default)]
#[serde(default)]
struct FolderQuery {
    folder: String,
}

async fn subfolders(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    uri: Uri,
) -> ApiResult<Json<stash_core::library::folders::FolderList>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    let query: FolderQuery = parse_query(&uri)?;
    Ok(Json(
        state.library.library_folders(&id, &query.folder).await?,
    ))
}

async fn create_subfolder(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::folders::CreateFolder>,
) -> ApiResult<StatusCode> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    state.library.create_library_folder(&id, &body).await?;
    Ok(StatusCode::CREATED)
}

async fn move_items(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::folders::MoveItems>,
) -> ApiResult<Json<stash_core::library::folders::BatchResult>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    Ok(Json(state.library.move_library_items(&id, &body).await?))
}

async fn download_folders(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
) -> ApiResult<Json<Vec<stash_core::library::download_folders::DownloadFolder>>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    Ok(Json(state.library.download_folders(&id).await?))
}
async fn name_download_folder(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::download_folders::NameFolder>,
) -> ApiResult<Json<serde_json::Value>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    let key = state.library.name_download_folder(&id, &body).await?;
    Ok(Json(serde_json::json!({"key":key})))
}
async fn move_download_folder(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::download_folders::MoveToFolder>,
) -> ApiResult<StatusCode> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    state.library.move_to_download_folder(&id, &body).await?;
    Ok(StatusCode::NO_CONTENT)
}

async fn flatten_preview(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::flatten_downloads::FlattenRequest>,
) -> ApiResult<Json<stash_core::library::flatten_downloads::FlattenPreview>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    Ok(Json(
        state
            .library
            .preview_download_flatten(&id, &body.key)
            .await?,
    ))
}
async fn flatten_download(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::flatten_downloads::FlattenRequest>,
) -> ApiResult<Json<stash_core::library::folders::BatchResult>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    // The disk operation owns its lifetime even if the requesting client disconnects.
    let library = state.library.clone();
    let result = tokio::spawn(async move { library.flatten_download(&id, &body).await })
        .await
        .map_err(|e| stash_core::CoreError::external(e.to_string()))??;
    Ok(Json(result))
}

#[derive(Serialize)]
struct TranscodingLibrary {
    id: String,
    name: String,
    policy: stash_core::library::conversion::Policy,
    policy_token: String,
    pending: i64,
    savings: stash_core::library::conversion::Savings,
}
#[derive(Serialize)]
struct TranscodingJob {
    library_id: String,
    library_name: String,
    #[serde(flatten)]
    job: stash_core::library::conversion::JobView,
}
#[derive(Serialize)]
struct Transcoding {
    libraries: Vec<TranscodingLibrary>,
    jobs: Vec<TranscodingJob>,
    savings: stash_core::library::conversion::Savings,
    generated_at: i64,
}
async fn transcoding(
    State(state): State<AppState>,
    user: AuthUser,
) -> ApiResult<Json<Transcoding>> {
    user.require(Scope::LibraryRead)?;
    user.require_owner()?;
    let access = user.access(&state.db).await?;
    let mut result = Transcoding {
        libraries: vec![],
        jobs: vec![],
        savings: Default::default(),
        generated_at: stash_core::now(),
    };
    for library in defs::views(&state.db, &state.layout, &access).await? {
        if library.content_type.as_str() != "video" {
            continue;
        }
        let view = stash_core::library::conversion::view(&state.library, &library.id).await?;
        result.savings.add(&view.savings);
        result
            .jobs
            .extend(view.jobs.into_iter().map(|job| TranscodingJob {
                library_id: library.id.clone(),
                library_name: view.library_name.clone(),
                job,
            }));
        result.libraries.push(TranscodingLibrary {
            id: library.id,
            name: view.library_name,
            policy: view.policy,
            policy_token: view.policy_token,
            pending: view.pending,
            savings: view.savings,
        });
    }
    result.jobs.sort_by_key(|j| {
        (
            !matches!(
                j.job.state.as_str(),
                "encoding" | "verifying" | "publishing"
            ),
            std::cmp::Reverse(j.job.updated_at),
        )
    });
    result.jobs.truncate(30);
    Ok(Json(result))
}

async fn clear_transcoding(
    State(state): State<AppState>,
    user: AuthUser,
) -> ApiResult<Json<Transcoding>> {
    user.require(Scope::LibraryRead)?;
    user.require_owner()?;
    let access = user.access(&state.db).await?;
    for library in defs::views(&state.db, &state.layout, &access).await? {
        if library.content_type.as_str() == "video" {
            stash_core::library::conversion::clear_activity(&state.library, &library.id).await?;
        }
    }
    transcoding(State(state), user).await
}

async fn clear_conversion(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
) -> ApiResult<Json<stash_core::library::conversion::View>> {
    conversion_access(&state, &user, &id).await?;
    Ok(Json(
        stash_core::library::conversion::clear_activity(&state.library, &id).await?,
    ))
}

async fn conversion_access(state: &AppState, user: &AuthUser, id: &str) -> ApiResult<()> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(state, &access, id).await?;
    user.require_owner()?;
    Ok(())
}

async fn conversion(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
) -> ApiResult<Json<stash_core::library::conversion::View>> {
    conversion_access(&state, &user, &id).await?;
    Ok(Json(
        stash_core::library::conversion::view(&state.library, &id).await?,
    ))
}

fn reviewed_policy_token(headers: &HeaderMap) -> ApiResult<Option<&str>> {
    let mut values = headers.get_all("x-stash-policy-token").into_iter();
    let Some(value) = values.next() else {
        return Ok(None);
    };
    let invalid = || {
        ApiError::bad_request("The conversion settings token is invalid. Refresh and try again.")
    };
    let token = value.to_str().map_err(|_| invalid())?;
    if values.next().is_some()
        || token.len() != 64
        || !token
            .bytes()
            .all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
    {
        return Err(invalid());
    }
    Ok(Some(token))
}

async fn save_conversion(
    State(state): State<AppState>,
    user: AuthUser,
    ip: ClientIp,
    Path(id): Path<String>,
    headers: HeaderMap,
    JsonBody(body): JsonBody<stash_core::library::conversion::Policy>,
) -> ApiResult<Json<stash_core::library::conversion::View>> {
    conversion_access(&state, &user, &id).await?;
    let expected = reviewed_policy_token(&headers)?;
    let view =
        stash_core::library::conversion::save_if_current(&state.library, &id, body, expected)
            .await?;
    state
        .auth
        .audit(
            Some(&user.user_id),
            "library_conversion_changed",
            serde_json::json!({"library_id":id,"policy":view.policy}),
            ip.as_string().as_deref(),
        )
        .await;
    Ok(Json(view))
}
async fn retry_conversion(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    headers: HeaderMap,
) -> ApiResult<Json<stash_core::library::conversion::View>> {
    conversion_access(&state, &user, &id).await?;
    let expected = reviewed_policy_token(&headers)?;
    Ok(Json(
        stash_core::library::conversion::retry_if_current(&state.library, &id, expected).await?,
    ))
}

async fn download_contents(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    uri: Uri,
) -> ApiResult<Json<stash_core::library::download_tree::DownloadTree>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    let q: stash_core::library::download_tree::TreeQuery = parse_query(&uri)?;
    Ok(Json(
        state.library.download_tree(&id, &q.key, &q.folder).await?,
    ))
}
async fn rename_preview(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::rename_folder::RenameRequest>,
) -> ApiResult<Json<stash_core::library::rename_folder::RenamePreview>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    Ok(Json(state.library.preview_folder_rename(&id, &body).await?))
}
async fn rename_directory(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::rename_folder::RenameRequest>,
) -> ApiResult<StatusCode> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    let library = state.library.clone();
    tokio::spawn(async move { library.rename_download_directory(&id, &body).await })
        .await
        .map_err(|e| CoreError::external(e.to_string()))??;
    Ok(StatusCode::NO_CONTENT)
}

async fn create_download_directory(
    State(state): State<AppState>,
    user: AuthUser,
    Path(id): Path<String>,
    JsonBody(body): JsonBody<stash_core::library::download_tree::CreateDownloadFolder>,
) -> ApiResult<Json<serde_json::Value>> {
    user.require(Scope::LibraryRead)?;
    let access = user.access(&state.db).await?;
    visible_library(&state, &access, &id).await?;
    user.require_owner()?;
    let library = state.library.clone();
    let key = tokio::spawn(async move { library.create_download_directory(&id, &body).await })
        .await
        .map_err(|e| CoreError::external(e.to_string()))??;
    Ok(Json(serde_json::json!({"key":key})))
}

#[cfg(test)]
mod tests {
    use axum::http::StatusCode;
    use stash_core::library::defs::{
        STARTING_HOME_VIDEOS, STARTING_MOVIES, STARTING_PHOTOS, STARTING_SHOWS,
    };
    use stash_core::models::{Category, ItemStatus, MediaKind};

    use crate::api::library::testing::{TestApp, request};

    #[tokio::test]
    async fn conversion_is_owner_only_hidden_first_and_validated() {
        let app = TestApp::new().await;
        let (owner_id, owner) = app.user("owner").await;
        let (_, member) = app.user("member").await;
        let limited_owner = app.device_token(&owner_id, &["library:read"]).await;
        assert_eq!(
            app.get("/api/transcoding", Some(&limited_owner)).await.0,
            StatusCode::FORBIDDEN
        );
        assert_eq!(
            app.get("/api/transcoding", None).await.0,
            StatusCode::UNAUTHORIZED
        );
        assert_eq!(
            app.get("/api/transcoding", Some(&member)).await.0,
            StatusCode::FORBIDDEN
        );
        let (status, _, body) = app.get("/api/transcoding", Some(&owner)).await;
        assert_eq!(status, StatusCode::OK);
        let overview: serde_json::Value = serde_json::from_slice(&body).unwrap();
        assert_eq!(overview["libraries"].as_array().unwrap().len(), 3);
        assert_eq!(overview["savings"]["percent"], 0.0);
        assert!(
            overview["libraries"]
                .as_array()
                .unwrap()
                .iter()
                .all(|l| l["policy"]["enabled"] == false)
        );
        for clear in [
            "/api/transcoding/clear".to_owned(),
            format!("/api/libraries/{STARTING_MOVIES}/conversion/clear"),
        ] {
            assert_eq!(
                app.send_json("POST", &clear, &member, serde_json::json!({}))
                    .await
                    .0,
                StatusCode::FORBIDDEN
            );
            assert_eq!(
                app.send_json("POST", &clear, &limited_owner, serde_json::json!({}))
                    .await
                    .0,
                StatusCode::FORBIDDEN
            );
            assert_eq!(
                app.send_json("POST", &clear, &owner, serde_json::json!({}))
                    .await
                    .0,
                StatusCode::OK
            );
        }
        let path = format!("/api/libraries/{STARTING_MOVIES}/conversion");
        assert_eq!(app.get(&path, None).await.0, StatusCode::UNAUTHORIZED);
        assert_eq!(app.get(&path, Some(&member)).await.0, StatusCode::FORBIDDEN);
        let (status, _, bytes) = app.get(&path, Some(&owner)).await;
        assert_eq!(status, StatusCode::OK);
        let json: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(json["policy"]["enabled"], false);
        let p = serde_json::json!({"enabled":true,"codec":"av1","quality":"balanced","compute":"hardware"});
        assert_eq!(
            app.send_json("PUT", &path, &owner, p.clone()).await.0,
            StatusCode::OK
        );
        assert_eq!(
            app.send_json("PUT", &path, &member, p.clone()).await.0,
            StatusCode::FORBIDDEN
        );
        let invalid = serde_json::json!({"enabled":true,"codec":"h264","quality":"balanced","compute":"auto"});
        assert_eq!(
            app.send_json("PUT", &path, &owner, invalid).await.0,
            StatusCode::BAD_REQUEST
        );
        let photos = format!("/api/libraries/{STARTING_PHOTOS}/conversion");
        assert_eq!(
            app.send_json("PUT", &photos, &owner, p).await.0,
            StatusCode::BAD_REQUEST
        );
        app.send_json(
            "PATCH",
            &format!("/api/libraries/{STARTING_MOVIES}"),
            &owner,
            serde_json::json!({"visibility":"selected","member_ids":[]}),
        )
        .await;
        assert_eq!(app.get(&path, Some(&member)).await.0, StatusCode::NOT_FOUND);
        for policy in [Some(&json["policy"]), None] {
            assert_eq!(
                conversion_write(&app, &member, policy, &[b"bad"]).await.0,
                StatusCode::NOT_FOUND
            );
        }
        assert_eq!(
            app.send_json(
                "POST",
                &format!("{path}/clear"),
                &member,
                serde_json::json!({})
            )
            .await
            .0,
            StatusCode::NOT_FOUND
        );
    }

    async fn conversion_write(
        app: &TestApp,
        owner: &str,
        policy: Option<&serde_json::Value>,
        tokens: &[&[u8]],
    ) -> (StatusCode, serde_json::Value) {
        let path = format!("/api/libraries/{STARTING_MOVIES}/conversion");
        let mut req = match policy {
            Some(p) => request("PUT", &path, Some(owner), Some(p.clone())),
            None => request("POST", &format!("{path}/retry"), Some(owner), None),
        };
        for token in tokens {
            req.headers_mut().append(
                "x-stash-policy-token",
                axum::http::HeaderValue::from_bytes(token).unwrap(),
            );
        }
        let (status, _, bytes) = app.send(req).await;
        (status, serde_json::from_slice(&bytes).unwrap())
    }

    async fn assert_stale_conversion_writes(
        app: &TestApp,
        owner: &str,
        enabled: &serde_json::Value,
        stale: &[u8],
    ) {
        for policy in [Some(enabled), None] {
            let (status, body) = conversion_write(app, owner, policy, &[stale]).await;
            assert_eq!(status, StatusCode::CONFLICT);
            assert_eq!(body["error"]["code"], "conflict");
            assert!(
                body["error"]["message"]
                    .as_str()
                    .unwrap()
                    .contains("Refresh")
            );
        }
    }

    #[tokio::test]
    async fn conversion_writes_require_the_reviewed_policy_and_library_name() {
        let app = TestApp::new().await;
        let (_, owner) = app.user("owner").await;
        let library = format!("/api/libraries/{STARTING_MOVIES}");
        let path = format!("{library}/conversion");
        let (status, original) = app.json(&path, &owner).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(original["library_name"], "Movies");
        let token = original["policy_token"].as_str().unwrap();
        assert_eq!(token.len(), 64);
        assert!(
            token
                .bytes()
                .all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
        );
        let mut enabled = original["policy"].clone();
        enabled["enabled"] = true.into();
        let (status, saved) =
            conversion_write(&app, &owner, Some(&enabled), &[token.as_bytes()]).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(saved["library_name"], "Movies");
        assert_eq!(saved["policy"], enabled);
        assert_ne!(saved["policy_token"], token);
        let saved_token = saved["policy_token"].as_str().unwrap().as_bytes();
        let (status, unchanged) =
            conversion_write(&app, &owner, Some(&enabled), &[saved_token]).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(unchanged["policy_token"], saved["policy_token"]);

        sqlx::query("INSERT INTO conversion_jobs(id,library_id,revision,source_version,source_path,target_path,state,created_at,updated_at) VALUES('failed',?,1,'10:1:hash','Movies/test.rm','Movies/test.mkv','failed',1,1)")
            .bind(STARTING_MOVIES).execute(&app.state.db).await.unwrap();
        // A legacy save disables conversion while another owner is reviewing it.
        let (status, disabled) =
            conversion_write(&app, &owner, Some(&original["policy"]), &[]).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(disabled["policy"], original["policy"]);
        assert_ne!(disabled["policy_token"], original["policy_token"]);
        let disabled_token = disabled["policy_token"].as_str().unwrap().as_bytes();
        assert_stale_conversion_writes(&app, &owner, &enabled, saved_token).await;
        let (_, current) = app.json(&path, &owner).await;
        assert_eq!(current["policy_token"], disabled["policy_token"]);
        assert_eq!(current["retryable"], 1);

        let (status, _) = app
            .send_json(
                "PATCH",
                &library,
                &owner,
                serde_json::json!({"name":"Family films"}),
            )
            .await;
        assert_eq!(status, StatusCode::OK);
        assert_stale_conversion_writes(&app, &owner, &enabled, disabled_token).await;
        let (_, renamed) = app.json(&path, &owner).await;
        assert_eq!(renamed["library_name"], "Family films");
        assert_eq!(renamed["policy"], original["policy"]);
        assert_eq!(renamed["retryable"], 1);
        assert_ne!(renamed["policy_token"], disabled["policy_token"]);
        let (_, overview) = app.json("/api/transcoding", &owner).await;
        let row = overview["libraries"]
            .as_array()
            .unwrap()
            .iter()
            .find(|l| l["id"] == STARTING_MOVIES)
            .unwrap();
        assert_eq!(row["name"], renamed["library_name"]);
        assert_eq!(row["policy"], renamed["policy"]);
        assert_eq!(row["policy_token"], renamed["policy_token"]);
        assert_eq!(overview["jobs"][0]["library_name"], row["name"]);
        let (status, cleared) = app
            .send_json(
                "POST",
                &format!("{path}/clear"),
                &owner,
                serde_json::json!({}),
            )
            .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(cleared["policy_token"], row["policy_token"]);
        assert_eq!(cleared["library_name"], row["name"]);
        assert_eq!(cleared["retryable"], 1);
        let fresh = row["policy_token"].as_str().unwrap().as_bytes();
        let (status, retried) = conversion_write(&app, &owner, None, &[fresh]).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(retried["retryable"], 0);
        assert_eq!(retried["policy_token"], row["policy_token"]);
        assert_eq!(retried["library_name"], row["name"]);
        assert_eq!(
            conversion_write(&app, &owner, None, &[]).await.0,
            StatusCode::OK
        );
    }

    #[tokio::test]
    async fn malformed_and_duplicate_policy_headers_never_use_legacy_writes() {
        let app = TestApp::new().await;
        let (_, owner) = app.user("owner").await;
        let (_, member) = app.user("member").await;
        let path = format!("/api/libraries/{STARTING_MOVIES}/conversion");
        let (_, original) = app.json(&path, &owner).await;
        let valid = original["policy_token"].as_str().unwrap().as_bytes();
        let mut enabled = original["policy"].clone();
        enabled["enabled"] = true.into();
        for policy in [Some(&enabled), None] {
            for invalid in [
                b"".as_slice(),
                b"short",
                &[b'A'; 64],
                &[b'g'; 64],
                &[0xff; 64],
                &[b'0'; 65],
            ] {
                assert_eq!(
                    conversion_write(&app, &owner, policy, &[invalid]).await.0,
                    StatusCode::BAD_REQUEST
                );
            }
            assert_eq!(
                conversion_write(&app, &owner, policy, &[valid, valid])
                    .await
                    .0,
                StatusCode::BAD_REQUEST
            );
            assert_eq!(
                conversion_write(&app, &member, policy, &[b"bad"]).await.0,
                StatusCode::FORBIDDEN
            );
        }
        assert_eq!(
            app.json(&path, &owner).await.1["policy_token"],
            original["policy_token"]
        );
    }

    fn kids(folder: serde_json::Value) -> serde_json::Value {
        serde_json::json!({"name": "Kids", "icon": "baby", "content_type": "video",
            "structure": "one_offs", "claims": ["home_video"], "folder": folder})
    }

    async fn refused(
        app: &TestApp,
        method: &str,
        uri: &str,
        token: &str,
        body: serde_json::Value,
        status: StatusCode,
        field: Option<&str>,
    ) {
        let (got, json) = app.send_json(method, uri, token, body.clone()).await;
        assert_eq!(got, status, "{body}: {json}");
        assert_eq!(json["error"]["field"].as_str(), field, "{body}: {json}");
    }

    #[tokio::test]
    async fn old_fixed_category_routes_are_gone() {
        let app = TestApp::new().await;
        let (_, token) = app.user("owner").await;
        for route in [
            "/api/library/summary",
            "/api/shows",
            "/api/shows/Bluey",
            "/api/photos/timeline",
        ] {
            let (status, _, _) = app.get(route, Some(&token)).await;
            assert_eq!(status, StatusCode::NOT_FOUND, "{route}");
        }
    }

    #[tokio::test]
    async fn libraries_are_created_changed_reordered_and_deleted() {
        let app = TestApp::new().await;
        let (_, owner) = app.user("owner").await;
        let (member_id, member) = app.user("member").await;
        let (owner2_id, _) = app.user("owner").await;

        let (status, json) = app.json("/api/libraries", &owner).await;
        assert_eq!(status, StatusCode::OK);
        let names: Vec<&str> = json["libraries"]
            .as_array()
            .unwrap()
            .iter()
            .map(|l| l["name"].as_str().unwrap())
            .collect();
        assert_eq!(names, ["Movies", "Shows", "Home Videos", "Photos"]);
        let movies = &json["libraries"][0];
        assert_eq!(movies["layout"], "posters");
        assert_eq!(movies["claims"], serde_json::json!(["movie"]));
        assert_eq!(movies["folder"], "Movies");
        assert_eq!(movies["folder_state"], "ok");
        assert_eq!(movies["is_empty"], true);
        assert_eq!(json["libraries"][1]["layout"], "series");
        assert_eq!(json["libraries"][2]["layout"], "frames");
        assert_eq!(json["libraries"][3]["layout"], "timeline");
        assert_eq!(json["libraries"][3]["structure"], serde_json::Value::Null);

        let (status, json) = app.json("/api/libraries/icons", &member).await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(json["icons"][0], "film");
        assert_eq!(json["icons"].as_array().unwrap().len(), 31);
        // The folder glyph marks folders that are not a library; it is never a chosen icon.
        assert!(!json["icons"].as_array().unwrap().contains(&"folder".into()));

        // Only owners write.
        refused(
            &app,
            "POST",
            "/api/libraries",
            &member,
            kids(serde_json::json!({"mode": "new", "name": "Kids"})),
            StatusCode::FORBIDDEN,
            None,
        )
        .await;
        let (status, _) = app.json("/api/libraries/folders", &member).await;
        assert_eq!(status, StatusCode::FORBIDDEN);

        // Each refusal names its field.
        let mut body = kids(serde_json::json!({"mode": "new", "name": "Kids"}));
        body["name"] = "Movies".into();
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::CONFLICT,
            Some("name"),
        )
        .await;
        body["name"] = "inbox".into();
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::CONFLICT,
            Some("name"),
        )
        .await;
        body["name"] = "x".repeat(41).into();
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("name"),
        )
        .await;
        body["name"] = "Kids".into();
        // A fixed place's glyph, and the folder glyph (not a library), are never a library's icon.
        for icon in ["house", "folder"] {
            body["icon"] = icon.into();
            refused(
                &app,
                "POST",
                "/api/libraries",
                &owner,
                body.clone(),
                StatusCode::BAD_REQUEST,
                Some("icon"),
            )
            .await;
        }
        body["icon"] = "baby".into();
        body["structure"] = serde_json::Value::Null;
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("structure"),
        )
        .await;
        body["structure"] = "one_offs".into();
        body["content_type"] = "music".into();
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("content_type"),
        )
        .await;
        body["content_type"] = "video".into();
        body["claims"] = serde_json::json!(["photo"]);
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("claims"),
        )
        .await;
        body["claims"] = serde_json::json!(["home_video"]);
        body["folder"] = serde_json::json!({"mode": "new", "name": "Downloads"});
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("folder.name"),
        )
        .await;
        body["folder"] = serde_json::json!({"mode": "new", "name": "inbox"});
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("folder.name"),
        )
        .await;
        body["folder"] = serde_json::json!({"mode": "new", "name": "movies"});
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::CONFLICT,
            Some("folder.name"),
        )
        .await;
        body["folder"] = serde_json::json!({"mode": "existing", "name": "Nowhere"});
        body["visibility"] = "everyone".into();
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::NOT_FOUND,
            Some("folder.name"),
        )
        .await;
        std::fs::create_dir_all(app.state.config.stash_root.join("Cartoons")).unwrap();
        body["folder"] = serde_json::json!({"mode": "existing", "name": "Cartoons"});
        body["visibility"] = serde_json::Value::Null;
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("visibility"),
        )
        .await;
        body["folder"] = serde_json::json!({"mode": "existing", "name": "Movies"});
        body["visibility"] = "everyone".into();
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::CONFLICT,
            Some("folder.name"),
        )
        .await;
        body["folder"] = serde_json::json!({"mode": "new", "name": "Kids"});
        body["visibility"] = "selected".into();
        body["member_ids"] = serde_json::json!([owner2_id]);
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            body.clone(),
            StatusCode::BAD_REQUEST,
            Some("member_ids"),
        )
        .await;

        // Folders that are not a library, with "Make a library".
        app.item(
            "Cartoons/Bluey/S01E01.mkv",
            MediaKind::Video,
            Category::Episode,
            ItemStatus::Ready,
            None,
        )
        .await;
        let (status, json) = app.json("/api/libraries/folders", &owner).await;
        assert_eq!(status, StatusCode::OK, "{json}");
        assert_eq!(
            json["folders"],
            serde_json::json!([{"name": "Cartoons", "item_count": 1, "video_count": 1, "photo_count": 0,
                "other_count": 0, "suggested": {"content_type": "video", "structure": "episodes"}}])
        );

        // Created: the claim moves, the folder is made, the member is listed.
        body["member_ids"] = serde_json::json!([member_id]);
        body["position"] = 1.into();
        let (status, created) = app.send_json("POST", "/api/libraries", &owner, body).await;
        assert_eq!(status, StatusCode::CREATED, "{created}");
        let id = created["id"].as_str().unwrap().to_string();
        assert_eq!(created["position"], 1);
        assert_eq!(created["member_ids"], serde_json::json!([member_id]));
        assert!(app.state.config.stash_root.join("Kids").is_dir());
        let (_, home_videos) = app
            .json(&format!("/api/libraries/{STARTING_HOME_VIDEOS}"), &owner)
            .await;
        assert_eq!(home_videos["claims"], serde_json::json!([]));
        let (_, seen) = app.json(&format!("/api/libraries/{id}"), &member).await;
        assert_eq!(seen["name"], "Kids", "{seen}");
        assert!(seen["member_ids"].is_null() && seen["folder"].is_null());

        // Edits: a fixed folder; the type changes only while empty.
        refused(
            &app,
            "PATCH",
            &format!("/api/libraries/{id}"),
            &owner,
            serde_json::json!({"folder": {"name": "Elsewhere"}}),
            StatusCode::BAD_REQUEST,
            Some("folder"),
        )
        .await;
        refused(
            &app,
            "PATCH",
            &format!("/api/libraries/{id}"),
            &member,
            serde_json::json!({"name": "Mine"}),
            StatusCode::FORBIDDEN,
            None,
        )
        .await;
        let (status, json) = app.send_json("PATCH", &format!("/api/libraries/{id}"), &owner,
            serde_json::json!({"content_type": "photos", "structure": null, "claims": ["photo"]})).await;
        assert_eq!(status, StatusCode::OK, "{json}");
        assert_eq!(json["layout"], "timeline");
        app.item(
            "Kids/2024/a.jpg",
            MediaKind::Photo,
            Category::Photo,
            ItemStatus::Ready,
            None,
        )
        .await;
        refused(
            &app,
            "PATCH",
            &format!("/api/libraries/{id}"),
            &owner,
            serde_json::json!({"content_type": "video", "structure": "one_offs"}),
            StatusCode::CONFLICT,
            Some("content_type"),
        )
        .await;
        let (_, photos) = app
            .json(&format!("/api/libraries/{STARTING_PHOTOS}"), &owner)
            .await;
        assert_eq!(
            photos["claims"],
            serde_json::json!([]),
            "the photo claim moved"
        );

        // Order.
        refused(
            &app,
            "PUT",
            "/api/libraries/order",
            &owner,
            serde_json::json!({"ids": [STARTING_MOVIES]}),
            StatusCode::BAD_REQUEST,
            Some("ids"),
        )
        .await;
        let order = [
            id.as_str(),
            STARTING_PHOTOS,
            STARTING_HOME_VIDEOS,
            STARTING_SHOWS,
            STARTING_MOVIES,
        ];
        let (status, json) = app
            .send_json(
                "PUT",
                "/api/libraries/order",
                &owner,
                serde_json::json!({"ids": order}),
            )
            .await;
        assert_eq!(status, StatusCode::OK, "{json}");
        let got: Vec<&str> = json["libraries"]
            .as_array()
            .unwrap()
            .iter()
            .map(|l| l["id"].as_str().unwrap())
            .collect();
        assert_eq!(got, order);

        // Delete: the files stay; the folder is no longer a library.
        let (status, _, _) = app
            .send(request(
                "DELETE",
                &format!("/api/libraries/{id}"),
                Some(&owner),
                None,
            ))
            .await;
        assert_eq!(status, StatusCode::NO_CONTENT);
        assert!(app.state.config.stash_root.join("Kids").is_dir());
        let (status, _) = app.json(&format!("/api/libraries/{id}"), &owner).await;
        assert_eq!(status, StatusCode::NOT_FOUND);
        let (_, json) = app.json("/api/libraries/folders", &owner).await;
        assert!(
            json["folders"]
                .as_array()
                .unwrap()
                .iter()
                .any(|f| f["name"] == "Kids"),
            "{json}"
        );
        let (count,): (i64,) = sqlx::query_as(
            "SELECT count(*) FROM audit_log WHERE event IN ('library_created', 'library_changed', 'libraries_reordered', 'library_deleted')",
        )
        .fetch_one(&app.state.db)
        .await
        .unwrap();
        assert_eq!(count, 4);
    }

    #[tokio::test]
    async fn a_stash_has_at_most_24_libraries() {
        let app = TestApp::new().await;
        let (_, owner) = app.user("owner").await;
        for n in 0..20 {
            let (status, json) = app
                .send_json(
                    "POST",
                    "/api/libraries",
                    &owner,
                    serde_json::json!({
                "name": format!("Library {n}"), "icon": "star", "content_type": "photos",
                "folder": {"mode": "new", "name": format!("Library {n}")}}),
                )
                .await;
            assert_eq!(status, StatusCode::CREATED, "{json}");
        }
        refused(
            &app,
            "POST",
            "/api/libraries",
            &owner,
            serde_json::json!({
            "name": "One more", "icon": "star", "content_type": "photos",
            "folder": {"mode": "new", "name": "One more"}}),
            StatusCode::CONFLICT,
            None,
        )
        .await;
        assert!(!app.state.config.stash_root.join("One more").exists());
    }

    #[tokio::test]
    async fn shows_and_timeline_belong_to_their_library() {
        let app = TestApp::new().await;
        let (_, token) = app.user("member").await;
        app.item(
            "Shows/Bluey/Season 01/Bluey - S01E01.mkv",
            MediaKind::Video,
            Category::Episode,
            ItemStatus::Ready,
            None,
        )
        .await;
        app.item(
            "Shows/Bluey /Season 01/Bluey - S01E02.mkv",
            MediaKind::Video,
            Category::Episode,
            ItemStatus::Ready,
            None,
        )
        .await;
        sqlx::query("UPDATE items SET show_name = 'Bluey', season = 1, episode = 1 WHERE rel_path LIKE 'Shows/Bluey/%'")
            .execute(&app.state.db).await.unwrap();
        sqlx::query("UPDATE items SET show_name = 'Bluey ', season = 1, episode = 2 WHERE rel_path LIKE 'Shows/Bluey /%'")
            .execute(&app.state.db).await.unwrap();
        let (status, json) = app
            .json(&format!("/api/libraries/{STARTING_SHOWS}/shows"), &token)
            .await;
        assert_eq!(status, StatusCode::OK, "{json}");
        assert_eq!(json.as_array().unwrap().len(), 2);
        let (status, json) = app
            .json(
                &format!("/api/libraries/{STARTING_SHOWS}/shows/Bluey"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::OK, "{json}");
        // Stored names with stray spaces still belong to the show.
        assert_eq!(json["seasons"][0]["episodes"].as_array().unwrap().len(), 2);
        // The web links to the name exactly as listed, spaces and all.
        let (status, json) = app
            .json(
                &format!("/api/libraries/{STARTING_SHOWS}/shows/Bluey%20"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::OK, "{json}");
        assert_eq!(json["show_name"], "Bluey ");
        let (status, json) = app
            .json(
                &format!("/api/libraries/{STARTING_SHOWS}/shows/Nope"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::NOT_FOUND);
        assert_eq!(
            json["error"]["message"],
            "That show is not in this library."
        );
        let (status, _) = app
            .json(
                &format!("/api/libraries/{STARTING_SHOWS}/shows/%20%20"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::NOT_FOUND);
        // Shows and timelines only where they make sense.
        let (status, _) = app
            .json(&format!("/api/libraries/{STARTING_MOVIES}/shows"), &token)
            .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        let (status, _) = app
            .json(
                &format!("/api/libraries/{STARTING_MOVIES}/timeline"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
    }

    #[tokio::test]
    async fn video_feed_scopes_progress_suggestions_and_pages_every_collection() {
        let app = TestApp::new().await;
        let (user, token) = app.user("member").await;
        for n in 0..14 {
            app.item(
                &format!("Movies/Collection {n}/nested/video.mp4"),
                MediaKind::Video,
                Category::Movie,
                ItemStatus::Ready,
                None,
            )
            .await;
        }
        for n in 0..13 {
            app.item(
                &format!("Movies/Photos/image{n}.jpg"),
                MediaKind::Photo,
                Category::Photo,
                ItemStatus::Ready,
                None,
            )
            .await;
        }
        // A full shelf uses only its eight newest videos even when other groups
        // share timestamps. Empty user-created shelves stay present.
        for n in 1..12 {
            let path = format!("Movies/Collection 1/nested/extra-{n}.mp4");
            let item = app
                .item(
                    &path,
                    MediaKind::Video,
                    Category::Movie,
                    ItemStatus::Ready,
                    None,
                )
                .await;
            sqlx::query("UPDATE items SET added_at=? WHERE id=?")
                .bind(1_000_000_000_i64 + n)
                .bind(item)
                .execute(&app.state.db)
                .await
                .unwrap();
        }
        sqlx::query(
            "INSERT INTO library_download_folders(library_id,group_key,name) VALUES(?,?,?)",
        )
        .bind(STARTING_MOVIES)
        .bind("custom:empty")
        .bind("An empty collection")
        .execute(&app.state.db)
        .await
        .unwrap();
        let watched: String = sqlx::query_scalar(
            "SELECT id FROM items WHERE rel_path='Movies/Collection 0/nested/video.mp4'",
        )
        .fetch_one(&app.state.db)
        .await
        .unwrap();
        stash_core::library::repo::set_progress(&app.state.db, &user, &watched, 60.0, 600.0)
            .await
            .unwrap();
        let (status, first) = app
            .json(&format!("/api/libraries/{STARTING_MOVIES}/feed"), &token)
            .await;
        assert_eq!(status, StatusCode::OK, "{first}");
        assert_eq!(first["continue_watching"][0]["id"], watched);
        assert_eq!(first["recent"].as_array().unwrap().len(), 12);
        assert!(
            first["recent"]
                .as_array()
                .unwrap()
                .iter()
                .all(|i| i["kind"] == "video")
        );
        assert!(
            first["suggested"]
                .as_array()
                .unwrap()
                .iter()
                .all(|i| i["id"] != watched && i["library_id"] == STARTING_MOVIES)
        );
        assert_eq!(first["collections"].as_array().unwrap().len(), 12);
        assert_eq!(first["next_cursor"], "12");
        for row in first["collections"].as_array().unwrap() {
            let recent = row["recent"].as_array().unwrap();
            match row["folder"]["name"].as_str().unwrap() {
                "An empty collection" => assert!(recent.is_empty()),
                "Collection 1" => {
                    assert_eq!(recent.len(), 8);
                    assert!(
                        recent.windows(2).all(
                            |pair| pair[0]["added_at"].as_i64() >= pair[1]["added_at"].as_i64()
                        )
                    );
                }
                _ => assert_eq!(recent.len(), 1),
            }
            assert!(recent.iter().all(|i| i["library_id"] == STARTING_MOVIES));
        }
        let (_, second) = app
            .json(
                &format!("/api/libraries/{STARTING_MOVIES}/feed?cursor=12"),
                &token,
            )
            .await;
        assert_eq!(second["collections"].as_array().unwrap().len(), 3);
        assert!(second["next_cursor"].is_null());
        assert_eq!(second["continue_watching"], serde_json::json!([]));
        assert_eq!(second["suggested"], serde_json::json!([]));
        let (status, _) = app
            .json(
                &format!("/api/libraries/{STARTING_MOVIES}/feed?cursor=9999"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        let (status, _) = app
            .json(
                &format!("/api/libraries/{STARTING_MOVIES}/feed?cursor=bad"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::BAD_REQUEST);
        let (_, home) = app.json("/api/home", &token).await;
        assert!(!home["suggested"].as_array().unwrap().is_empty());
        assert!(
            home["suggested"]
                .as_array()
                .unwrap()
                .iter()
                .all(|i| i["id"] != watched)
        );
    }

    /// The JSON clients read (section 8): a series library's `shows` on Home, and the
    /// capture time of a photo as the moment, the camera's clock and its offset, with the
    /// timeline grouped by that clock's month.
    #[tokio::test]
    async fn home_shows_and_capture_times_in_the_json() {
        let app = TestApp::new().await;
        let (_, token) = app.user("member").await;
        let now = stash_core::now();
        sqlx::query(
            "INSERT INTO items (id, rel_path, kind, category, status, title, sort_title, show_name, season,
                                episode, size, mtime, thumb_state, added_at, updated_at) VALUES
                ('e1', 'Shows/Andor/Season 01/Andor - S01E01.mkv', 'video', 'episode', 'ready', 'Andor S01E01', 'andor', 'Andor', 1, 1, 1, 1, 'pending', ?, ?),
                ('e2', 'Shows/Bluey/Season 01/Bluey - S01E01.mkv', 'video', 'episode', 'ready', 'Bluey S01E01', 'bluey', 'Bluey', 1, 1, 1, 1, 'pending', ?, ?)",
        )
        .bind(now - 10)
        .bind(now)
        .bind(now - 5)
        .bind(now)
        .execute(&app.state.db)
        .await
        .unwrap();
        // 20:00 on June 30 in Los Angeles, which is July 1 in UTC.
        sqlx::query(
            "INSERT INTO items (id, rel_path, kind, category, status, title, sort_title, size, mtime, thumb_state,
                                taken_at, taken_local, taken_offset, added_at, updated_at)
             VALUES ('p1', 'Photos/2024/06/IMG_1.jpg', 'photo', 'photo', 'ready', 'IMG_1', 'img_1', 1, 1, 'pending',
                     1719802800, '2024-06-30T20:00:00', -420, ?, ?)",
        )
        .bind(now)
        .bind(now)
        .execute(&app.state.db)
        .await
        .unwrap();

        let (status, home) = app.json("/api/home", &token).await;
        assert_eq!(status, StatusCode::OK, "{home}");
        let library = |id: &str| {
            home["libraries"]
                .as_array()
                .unwrap()
                .iter()
                .find(|l| l["library"]["id"] == id)
                .unwrap()
                .clone()
        };
        let shows = library(STARTING_SHOWS);
        assert_eq!(shows["shows"].as_array().unwrap().len(), 2, "{shows}");
        let first = &shows["shows"][0];
        assert_eq!(first["show_name"], "Bluey");
        assert_eq!(first["item_count"], 1);
        assert_eq!(first["new_count"], 1);
        assert_eq!(first["poster_item_id"], "e2");
        assert_eq!(first["latest"]["id"], "e2");
        assert_eq!(first["last_added_at"], now - 5);
        assert_eq!(library(STARTING_PHOTOS)["shows"], serde_json::json!([]));
        let photo = &library(STARTING_PHOTOS)["recent"][0];
        assert_eq!(photo["taken_at"], 1_719_802_800);
        assert_eq!(photo["taken_local"], "2024-06-30T20:00:00");
        assert_eq!(photo["taken_offset"], -420);

        let (status, timeline) = app
            .json(
                &format!("/api/libraries/{STARTING_PHOTOS}/timeline"),
                &token,
            )
            .await;
        assert_eq!(status, StatusCode::OK, "{timeline}");
        assert_eq!(timeline["months"][0]["month"], "2024-06", "{timeline}");
    }

    /// A client that does not send `limit` gets the documented 200 photos per page, and
    /// no page holds more than 500 whatever it asks for.
    #[tokio::test]
    async fn timeline_pages_hold_200_photos_by_default_and_500_at_most() {
        let app = TestApp::new().await;
        let (_, token) = app.user("member").await;
        let now = stash_core::now();
        sqlx::query(
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 600)
             INSERT INTO items (id, rel_path, kind, category, status, title, sort_title, size, mtime,
                                thumb_state, taken_at, taken_local, added_at, updated_at)
             SELECT printf('photo-%04d', i), printf('Photos/2024/06/IMG_%04d.jpg', i), 'photo', 'photo',
                    'ready', printf('IMG_%04d', i), printf('img_%04d', i), 10, ?, 'pending',
                    1718236800 + i, strftime('%Y-%m-%dT%H:%M:%S', 1718236800 + i, 'unixepoch'), ?, ? FROM n",
        )
        .bind(now)
        .bind(now)
        .bind(now)
        .execute(&app.state.db)
        .await
        .unwrap();
        let photos = |json: &serde_json::Value| -> usize {
            json["months"]
                .as_array()
                .unwrap()
                .iter()
                .map(|m| m["items"].as_array().unwrap().len())
                .sum()
        };
        let base = format!("/api/libraries/{STARTING_PHOTOS}/timeline");
        let (status, json) = app.json(&base, &token).await;
        assert_eq!(status, StatusCode::OK, "{json}");
        assert_eq!(photos(&json), 200);
        assert_eq!(json["months"][0]["count"], 600);
        assert!(json["next_cursor"].is_string());
        let (status, json) = app.json(&format!("{base}?limit=1000"), &token).await;
        assert_eq!(status, StatusCode::OK, "{json}");
        assert_eq!(photos(&json), 500);
    }
    #[tokio::test]
    async fn folder_routes_are_scoped_owner_only_and_search_excludes_hidden_libraries() {
        let app = TestApp::new().await;
        let (_, owner) = app.user("owner").await;
        let (_, member) = app.user("member").await;
        let base = format!("/api/libraries/{STARTING_MOVIES}");
        let folders = format!("{base}/folders");
        let body = serde_json::json!({"parent": "", "name": "Collection"});
        assert_eq!(app.json(&folders, &member).await.0, StatusCode::OK);
        assert_eq!(
            app.send_json("POST", &folders, &member, body.clone())
                .await
                .0,
            StatusCode::FORBIDDEN
        );
        assert_eq!(
            app.send_json("POST", &folders, &owner, body).await.0,
            StatusCode::CREATED
        );
        let (_, list) = app.json(&folders, &owner).await;
        assert_eq!(list["folders"], serde_json::json!(["Collection"]));
        assert_eq!(
            app.send_json(
                "POST",
                &folders,
                &owner,
                serde_json::json!({"name": "../escape"})
            )
            .await
            .0,
            StatusCode::BAD_REQUEST
        );
        assert_eq!(
            app.send_json(
                "POST",
                &format!("{base}/move"),
                &owner,
                serde_json::json!({"item_ids": [], "folder": "Collection"})
            )
            .await
            .0,
            StatusCode::BAD_REQUEST
        );
        app.send_json(
            "PATCH",
            &base,
            &owner,
            serde_json::json!({"visibility":"selected", "member_ids":[]}),
        )
        .await;
        for route in [&folders, &format!("{folders}?folder=../bad")] {
            assert_eq!(app.json(route, &member).await.0, StatusCode::NOT_FOUND);
        }
        assert_eq!(
            app.send_json(
                "POST",
                &folders,
                &member,
                serde_json::json!({"name":"Other"})
            )
            .await
            .0,
            StatusCode::NOT_FOUND
        );
        assert_eq!(
            app.send_json(
                "POST",
                &format!("{base}/move"),
                &member,
                serde_json::json!({"item_ids":["unknown"],"folder":""})
            )
            .await
            .0,
            StatusCode::NOT_FOUND
        );
        assert_eq!(
            app.json(
                &format!("/api/items?library_id={STARTING_MOVIES}&include_inbox=true&q=test"),
                &member
            )
            .await
            .0,
            StatusCode::NOT_FOUND
        );
        assert_eq!(
            app.json("/api/items?folder=Collection", &owner).await.0,
            StatusCode::BAD_REQUEST
        );
        assert_eq!(
            app.send_json(
                "POST",
                "/api/inbox/trash",
                &member,
                serde_json::json!({"item_ids":["unknown"]})
            )
            .await
            .0,
            StatusCode::FORBIDDEN
        );
    }
    #[tokio::test]
    async fn download_folder_routes_preserve_library_and_owner_boundaries() {
        let app = TestApp::new().await;
        let (owner_id, owner) = app.user("owner").await;
        let (_, member) = app.user("member").await;
        let reader = app.device_token(&owner_id, &["library:read"]).await;
        let base = format!("/api/libraries/{STARTING_MOVIES}");
        let folders = format!("{base}/download-folders");
        assert_eq!(app.get(&folders, None).await.0, StatusCode::UNAUTHORIZED);
        assert_eq!(app.json(&folders, &member).await.0, StatusCode::OK);
        for token in [&member, &reader] {
            assert_eq!(
                app.send_json(
                    "POST",
                    &folders,
                    token,
                    serde_json::json!({"name":"Collection"})
                )
                .await
                .0,
                StatusCode::FORBIDDEN
            );
        }
        let (status, created) = app
            .send_json(
                "POST",
                &folders,
                &owner,
                serde_json::json!({"name":"Collection"}),
            )
            .await;
        assert_eq!(status, StatusCode::OK, "{created}");
        assert!(created["key"].as_str().unwrap().starts_with("custom:"));
        for route in [
            "flatten-preview",
            "flatten",
            "rename-preview",
            "rename",
            "create",
        ] {
            for token in [&member, &reader] {
                assert_eq!(
                    app.send_json(
                        "POST",
                        &format!("{folders}/{route}"),
                        token,
                        if route.starts_with("flatten") {
                            serde_json::json!({"key":created["key"]})
                        } else {
                            serde_json::json!({"key":created["key"],"name":"Renamed"})
                        }
                    )
                    .await
                    .0,
                    StatusCode::FORBIDDEN
                );
            }
        }
        let (status, preview) = app
            .send_json(
                "POST",
                &format!("{folders}/flatten-preview"),
                &owner,
                serde_json::json!({"key":created["key"]}),
            )
            .await;
        assert_eq!(status, StatusCode::OK, "{preview}");
        assert_eq!(
            app.send_json(
                "POST",
                &format!("{folders}/flatten"),
                &owner,
                serde_json::json!({"key":created["key"], "token":"stale"})
            )
            .await
            .0,
            StatusCode::CONFLICT
        );
        let (_, list) = app.json(&folders, &member).await;
        assert_eq!(list[0]["name"], "Collection");
        assert_eq!(list[0]["item_count"], 0);
        assert_eq!(
            app.send_json(
                "POST",
                &format!("{folders}/move"),
                &owner,
                serde_json::json!({"key":created["key"],"item_ids":[]})
            )
            .await
            .0,
            StatusCode::BAD_REQUEST
        );
        assert_eq!(
            app.send_json(
                "POST",
                &folders,
                &owner,
                serde_json::json!({"name":"../outside"})
            )
            .await
            .0,
            StatusCode::BAD_REQUEST
        );
        app.send_json(
            "PATCH",
            &base,
            &owner,
            serde_json::json!({"visibility":"selected","member_ids":[]}),
        )
        .await;
        for route in [
            "flatten-preview",
            "flatten",
            "rename-preview",
            "rename",
            "create",
        ] {
            assert_eq!(
                app.send_json(
                    "POST",
                    &format!("{folders}/{route}"),
                    &member,
                    if route.starts_with("flatten") {
                        serde_json::json!({"key":"invalid"})
                    } else {
                        serde_json::json!({"key":"invalid","name":"Renamed"})
                    }
                )
                .await
                .0,
                StatusCode::NOT_FOUND
            );
        }
        assert_eq!(app.json(&folders, &member).await.0, StatusCode::NOT_FOUND);
        assert_eq!(
            app.send_json(
                "POST",
                &folders,
                &member,
                serde_json::json!({"name":"../outside"})
            )
            .await
            .0,
            StatusCode::NOT_FOUND
        );
        assert_eq!(
            app.send_json(
                "POST",
                &format!("{folders}/move"),
                &member,
                serde_json::json!({"key":"missing","item_ids":["unknown"]})
            )
            .await
            .0,
            StatusCode::NOT_FOUND
        );
        assert_eq!(
            app.json(
                &format!("/api/items?library_id={STARTING_MOVIES}&download_group=loose"),
                &member
            )
            .await
            .0,
            StatusCode::NOT_FOUND
        );
    }
}
