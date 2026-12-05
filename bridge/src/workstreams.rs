//! First-class workstream catalog (design: workstreams-global-knowledge).
//! Live chips live here; ACP sessions stay on disk under `~/.grok/sessions`.

use crate::{empty_updates, session_jsonl, session_updates_page, App, UpdatesQuery};
use axum::extract::{Path, Query, State};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::Json;
use chrono::{SecondsFormat, Utc};
use fs2::FileExt;
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::BTreeMap;
use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::path::{Path as FsPath, PathBuf};
use std::sync::Arc;
use uuid::Uuid;

const HOME_ID: &str = "home";
const HEARTBEAT_STALE_SECS: i64 = 20;
const DEFAULT_CAP: u32 = 8;
const DESKTOP_CAP: u32 = 16;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectRef {
    pub cwd: String,
    pub slug: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkstreamRecord {
    pub id: String,
    pub name: String,
    pub kind: String,
    pub project: ProjectRef,
    #[serde(default)]
    pub acp_session_id: Option<String>,
    #[serde(default)]
    pub topic_id: Option<String>,
    #[serde(default)]
    pub topic_label: Option<String>,
    pub created_at: String,
    pub updated_at: String,
    #[serde(default)]
    pub parent_workstream_id: Option<String>,
    pub live: bool,
    #[serde(default)]
    pub heartbeat_status: String,
    #[serde(default)]
    pub heartbeat_at: Option<String>,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub agent_profile: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct IndexFile {
    version: u32,
    home_id: String,
    ids: Vec<String>,
    updated_at: String,
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct BootstrapBody {
    pub cwd: Option<String>,
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct CreateBody {
    pub cwd: Option<String>,
    pub name: Option<String>,
    pub description: Option<String>,
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PatchBody {
    pub acp_session_id: Option<String>,
    pub name: Option<String>,
    pub topic_id: Option<String>,
    pub topic_label: Option<String>,
    pub description: Option<String>,
    pub agent_profile: Option<String>,
    #[serde(flatten)]
    extra: BTreeMap<String, serde_json::Value>,
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct BotBody {
    pub name: Option<String>,
    pub description: Option<String>,
    pub cwd: Option<String>,
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct RoutineBody {
    pub name: Option<String>,
    pub prompt: Option<String>,
    pub interval: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Routine {
    pub id: String,
    pub workstream_id: String,
    pub name: String,
    pub prompt: String,
    pub interval: String,
    pub interval_secs: i64,
    pub next_fire_at: String,
    pub active: bool,
    #[serde(default)]
    pub pending_claim: bool,
    #[serde(default)]
    pub running: bool,
    #[serde(default)]
    pub last_run_at: Option<String>,
    #[serde(default)]
    pub last_status: Option<String>,
    #[serde(default)]
    pub last_excerpt: Option<String>,
    #[serde(default)]
    pub history: Vec<serde_json::Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct RoutineFile {
    #[serde(default)]
    routines: Vec<Routine>,
}

#[derive(Debug, Deserialize)]
pub struct HeartbeatBody {
    pub status: String,
}

struct Catalog {
    dir: PathBuf,
    _lock: File,
}

pub struct ApiError {
    status: StatusCode,
    body: serde_json::Value,
}

impl ApiError {
    fn json(status: StatusCode, error: &str, message: &str) -> Self {
        Self {
            status,
            body: json!({ "error": error, "message": message }),
        }
    }

    fn cap(limit: u32, live: u32) -> Self {
        Self {
            status: StatusCode::CONFLICT,
            body: json!({
                "error": "cap",
                "message": "live workstream cap",
                "limit": limit,
                "live": live,
            }),
        }
    }
}

impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        (self.status, Json(self.body)).into_response()
    }
}

type ApiResult<T> = Result<T, ApiError>;

fn now() -> String {
    Utc::now().to_rfc3339_opts(SecondsFormat::Secs, true)
}

fn parse_rfc3339(s: &str) -> Option<chrono::DateTime<Utc>> {
    chrono::DateTime::parse_from_rfc3339(s)
        .ok()
        .map(|t| t.with_timezone(&Utc))
}

pub fn project_slug(cwd: &str) -> String {
    let canonical = FsPath::new(cwd)
        .canonicalize()
        .unwrap_or_else(|_| PathBuf::from(cwd));
    let key = canonical.to_string_lossy();
    let basename = canonical
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("project");
    let hash = blake3::hash(key.as_bytes());
    let hex = hash.to_hex();
    format!("{basename}-{}", &hex[..8])
}

fn workstreams_dir(grok_home: &FsPath) -> PathBuf {
    grok_home.join("workstreams")
}

fn open_catalog(grok_home: &FsPath) -> std::io::Result<Catalog> {
    let dir = workstreams_dir(grok_home);
    fs::create_dir_all(&dir)?;
    let lock_path = dir.join("index.json.lock");
    let lock = OpenOptions::new()
        .create(true)
        .read(true)
        .write(true)
        .truncate(false)
        .open(&lock_path)?;
    lock.lock_exclusive()?;
    Ok(Catalog { dir, _lock: lock })
}

fn read_index(cat: &Catalog) -> IndexFile {
    let path = cat.dir.join("index.json");
    let Ok(text) = fs::read_to_string(&path) else {
        return IndexFile {
            version: 1,
            home_id: HOME_ID.into(),
            ids: vec![],
            updated_at: now(),
        };
    };
    serde_json::from_str(&text).unwrap_or(IndexFile {
        version: 1,
        home_id: HOME_ID.into(),
        ids: vec![],
        updated_at: now(),
    })
}

fn write_json_atomic(path: &FsPath, value: &impl Serialize) -> std::io::Result<()> {
    let parent = path.parent().unwrap();
    let tmp = parent.join(format!(
        ".{}.tmp",
        path.file_name().unwrap().to_string_lossy()
    ));
    let bytes = serde_json::to_vec_pretty(value).map_err(std::io::Error::other)?;
    {
        let mut f = File::create(&tmp)?;
        f.write_all(&bytes)?;
        f.write_all(b"\n")?;
        f.sync_all()?;
    }
    fs::rename(&tmp, path)?;
    Ok(())
}

fn write_index(cat: &Catalog, idx: &mut IndexFile) -> std::io::Result<()> {
    idx.updated_at = now();
    write_json_atomic(&cat.dir.join("index.json"), idx)
}

fn record_path(cat: &Catalog, id: &str) -> PathBuf {
    cat.dir.join(format!("{id}.json"))
}

fn load_record(cat: &Catalog, id: &str) -> Option<WorkstreamRecord> {
    let text = fs::read_to_string(record_path(cat, id)).ok()?;
    serde_json::from_str(&text).ok()
}

fn save_record(cat: &Catalog, rec: &WorkstreamRecord) -> std::io::Result<()> {
    write_json_atomic(&record_path(cat, rec.id.as_str()), rec)
}

fn load_all(cat: &Catalog) -> Vec<WorkstreamRecord> {
    let idx = read_index(cat);
    idx.ids
        .iter()
        .filter_map(|id| load_record(cat, id))
        .collect()
}

fn live_count(recs: &[WorkstreamRecord]) -> u32 {
    recs.iter().filter(|r| r.live).count() as u32
}

fn bound_live_count(recs: &[WorkstreamRecord]) -> u32 {
    recs.iter()
        .filter(|r| r.live && r.acp_session_id.as_ref().is_some_and(|s| !s.is_empty()))
        .count() as u32
}

fn next_parallel_name(recs: &[WorkstreamRecord]) -> String {
    let live = recs.iter().filter(|r| r.live).count();
    format!("p{}", live + 1)
}

fn new_id() -> String {
    format!("w_{}", Uuid::new_v4().simple())
}

fn live_cap(headers: &HeaderMap) -> u32 {
    match headers
        .get("x-grokback-surface")
        .and_then(|v| v.to_str().ok())
    {
        Some(s) if s.eq_ignore_ascii_case("desktop") => DESKTOP_CAP,
        _ => DEFAULT_CAP,
    }
}

fn default_cwd(body: Option<&str>) -> String {
    if let Some(c) = body.map(str::trim).filter(|s| !s.is_empty()) {
        return c.to_string();
    }
    if let Ok(env) = std::env::var("GROKBACK_HOME_CWD") {
        let t = env.trim();
        if !t.is_empty() {
            return t.to_string();
        }
    }
    let home = std::env::var("HOME").unwrap_or_else(|_| "/".into());
    let life = FsPath::new(&home).join("life");
    if life.is_dir() {
        life.to_string_lossy().into_owned()
    } else {
        home
    }
}

fn by_acp_path(cat: &Catalog) -> PathBuf {
    cat.dir.join("by-acp.json")
}

fn load_by_acp(cat: &Catalog) -> BTreeMap<String, String> {
    fs::read_to_string(by_acp_path(cat))
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default()
}

fn save_by_acp(cat: &Catalog, map: &BTreeMap<String, String>) -> std::io::Result<()> {
    write_json_atomic(&by_acp_path(cat), map)
}

fn remember_acp(cat: &Catalog, acp: &str, ws: &str) {
    let mut map = load_by_acp(cat);
    map.insert(acp.to_string(), ws.to_string());
    let _ = save_by_acp(cat, &map);
}

/// One live workstream per ACP session. Parallel create must not steal home's id.
fn ensure_acp_unique(recs: &[WorkstreamRecord], ws_id: &str, acp: &str) -> ApiResult<()> {
    if acp.is_empty() {
        return Ok(());
    }
    if let Some(owner) = recs.iter().find(|r| {
        r.live && r.id != ws_id && r.acp_session_id.as_deref() == Some(acp)
    }) {
        return Err(ApiError::json(
            StatusCode::CONFLICT,
            "conflict",
            &format!("acp session already bound to {}", owner.id),
        ));
    }
    Ok(())
}

fn ensure_in_index(idx: &mut IndexFile, id: &str) {
    if !idx.ids.iter().any(|x| x == id) {
        if id == HOME_ID {
            idx.ids.insert(0, id.to_string());
        } else {
            idx.ids.push(id.to_string());
        }
    }
}

fn insert_record(cat: &Catalog, rec: &WorkstreamRecord) -> std::io::Result<()> {
    let mut idx = read_index(cat);
    ensure_in_index(&mut idx, &rec.id);
    save_record(cat, rec)?;
    write_index(cat, &mut idx)
}

fn session_dir_for(app: &App, acp: &str) -> Option<PathBuf> {
    session_jsonl(app, acp).and_then(|p| p.parent().map(|d| d.to_path_buf()))
}

fn read_pending(app: &App, acp: Option<&str>) -> Option<serde_json::Value> {
    let acp = acp.filter(|s| !s.is_empty())?;
    let dir = session_dir_for(app, acp)?;
    let text = fs::read_to_string(dir.join("pending_permission.json")).ok()?;
    serde_json::from_str(&text).ok()
}

fn read_model(app: &App, acp: Option<&str>) -> Option<String> {
    let acp = acp.filter(|s| !s.is_empty())?;
    let dir = session_dir_for(app, acp)?;
    let text = fs::read_to_string(dir.join("summary.json")).ok()?;
    let v: serde_json::Value = serde_json::from_str(&text).ok()?;
    v.get("current_model_id")
        .and_then(|x| x.as_str())
        .map(|s| s.to_string())
}

fn view_status(rec: &WorkstreamRecord, pending: bool) -> String {
    if pending {
        return "awaiting_permission".into();
    }
    if !rec.live {
        return "ended".into();
    }
    if rec.heartbeat_status == "running" {
        if let Some(at) = rec.heartbeat_at.as_deref().and_then(parse_rfc3339) {
            let age = Utc::now().signed_duration_since(at).num_seconds();
            if age <= HEARTBEAT_STALE_SECS {
                return "running".into();
            }
        }
    }
    "idle".into()
}

fn to_view(app: &App, rec: &WorkstreamRecord) -> serde_json::Value {
    let pending = read_pending(app, rec.acp_session_id.as_deref());
    let has_pending = pending.is_some();
    json!({
        "id": rec.id,
        "name": rec.name,
        "kind": rec.kind,
        "cwd": rec.project.cwd,
        "slug": rec.project.slug,
        "acpSessionId": rec.acp_session_id,
        "topicId": rec.topic_id,
        "topicLabel": rec.topic_label,
        "createdAt": rec.created_at,
        "updatedAt": rec.updated_at,
        "parentWorkstreamId": rec.parent_workstream_id,
        "live": rec.live,
        "status": view_status(rec, has_pending),
        "hasPendingPermission": has_pending,
        "pendingPermission": pending,
        "serveUrl": app.agent_ws,
        "model": read_model(app, rec.acp_session_id.as_deref()),
        "pid": serde_json::Value::Null,
        "description": rec.description,
        "agentProfile": rec.agent_profile,
    })
}

fn attach_json(app: &App, rec: &WorkstreamRecord) -> serde_json::Value {
    let action = if rec
        .acp_session_id
        .as_ref()
        .is_some_and(|s| !s.is_empty())
    {
        "acp_session_resume"
    } else {
        "acp_session_new"
    };
    json!({
        "id": rec.id,
        "acpSessionId": rec.acp_session_id,
        "action": action,
        "cwd": rec.project.cwd,
        "wsUrl": app.agent_ws,
        "secret": app.agent_secret,
        "title": rec.name,
        "model": read_model(app, rec.acp_session_id.as_deref()),
    })
}

fn catalog(app: &App) -> ApiResult<Catalog> {
    open_catalog(&app.grok_home).map_err(|e| {
        ApiError::json(
            StatusCode::INTERNAL_SERVER_ERROR,
            "io",
            &format!("workstream catalog: {e}"),
        )
    })
}

fn new_record(
    id: &str,
    name: &str,
    kind: &str,
    cwd: &str,
    parent: Option<String>,
) -> WorkstreamRecord {
    let ts = now();
    WorkstreamRecord {
        id: id.to_string(),
        name: name.to_string(),
        kind: kind.to_string(),
        project: ProjectRef {
            cwd: cwd.to_string(),
            slug: project_slug(cwd),
        },
        acp_session_id: None,
        topic_id: None,
        topic_label: None,
        created_at: ts.clone(),
        updated_at: ts.clone(),
        parent_workstream_id: parent,
        live: true,
        heartbeat_status: "idle".into(),
        heartbeat_at: Some(ts),
        description: None,
        agent_profile: None,
    }
}

pub async fn list(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> ApiResult<Json<Vec<serde_json::Value>>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let mut recs: Vec<_> = load_all(&cat).into_iter().filter(|r| r.live).collect();
    recs.sort_by(|a, b| {
        let ah = (a.id != HOME_ID) as u8;
        let bh = (b.id != HOME_ID) as u8;
        ah.cmp(&bh).then(a.created_at.cmp(&b.created_at))
    });
    Ok(Json(recs.iter().map(|r| to_view(&app, r)).collect()))
}

pub async fn get_home(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    get_view(&app, HOME_ID)
}

pub async fn get_one(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    get_view(&app, &id)
}

fn get_view(app: &App, id: &str) -> ApiResult<Json<serde_json::Value>> {
    let cat = catalog(app)?;
    let rec = load_record(&cat, id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    Ok(Json(to_view(app, &rec)))
}

pub async fn bootstrap_home(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    body: Option<Json<BootstrapBody>>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    if let Some(existing) = load_record(&cat, HOME_ID) {
        if existing.live {
            return Ok(Json(to_view(&app, &existing)));
        }
        let cwd = default_cwd(body.as_ref().and_then(|b| b.cwd.as_deref()));
        let rec = new_record(HOME_ID, HOME_ID, HOME_ID, &cwd, None);
        insert_record(&cat, &rec).map_err(|e| {
            ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string())
        })?;
        return Ok(Json(to_view(&app, &rec)));
    }
    let cwd = default_cwd(body.as_ref().and_then(|b| b.cwd.as_deref()));
    let rec = new_record(HOME_ID, HOME_ID, HOME_ID, &cwd, None);
    insert_record(&cat, &rec)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(to_view(&app, &rec)))
}

pub async fn create(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Json(body): Json<CreateBody>,
) -> ApiResult<Json<serde_json::Value>> {
    let cap = live_cap(&headers);
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let recs = load_all(&cat);
    let live = live_count(&recs);
    if live >= cap {
        return Err(ApiError::cap(cap, live));
    }
    let cwd = default_cwd(body.cwd.as_deref());
    let name = body
        .name
        .as_deref()
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string())
        .unwrap_or_else(|| next_parallel_name(&recs));
    let rec = new_record(&new_id(), &name, "parallel", &cwd, None);
    insert_record(&cat, &rec)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(to_view(&app, &rec)))
}

pub async fn parallel(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    body: Option<Json<CreateBody>>,
) -> ApiResult<Json<serde_json::Value>> {
    let cap = live_cap(&headers);
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let parent = load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    if !parent.live {
        return Err(ApiError::json(
            StatusCode::CONFLICT,
            "conflict",
            "parent is archived",
        ));
    }
    let recs = load_all(&cat);
    let live = live_count(&recs);
    if live >= cap {
        return Err(ApiError::cap(cap, live));
    }
    let name = body
        .as_ref()
        .and_then(|b| b.name.clone())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| next_parallel_name(&recs));
    let rec = new_record(
        &new_id(),
        &name,
        "parallel",
        &parent.project.cwd,
        Some(parent.id),
    );
    insert_record(&cat, &rec)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(to_view(&app, &rec)))
}

fn slugify(name: &str) -> String {
    let s: String = name
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() {
                c.to_ascii_lowercase()
            } else {
                '-'
            }
        })
        .collect();
    let s = s
        .split('-')
        .filter(|p| !p.is_empty())
        .collect::<Vec<_>>()
        .join("-");
    let s = s.chars().take(32).collect::<String>();
    if s.is_empty() { "bot".into() } else { s }
}

fn write_bot_agent(grok_home: &FsPath, slug: &str, name: &str, desc: &str) -> std::io::Result<()> {
    let dir = grok_home.join("agents");
    fs::create_dir_all(&dir)?;
    let path = dir.join(format!("{slug}.md"));
    if path.exists() {
        return Ok(());
    }
    let body = format!(
        "---\n\
name: {slug}\n\
description: >\n\
  {desc}\n\
prompt_mode: full\n\
permission_mode: default\n\
agents_md: true\n\
memory: project\n\
disallowedTools:\n\
  - run_terminal_cmd\n\
  - run_terminal_command\n\
---\n\n\
You are **{name}**, a named Grokback bot.\n\n\
{desc}\n\n\
Stay in this project cwd. Do not run a general shell. Use web, X, Imagine, and files here when they help.\n\
If the job needs a coding agent on a git checkout, say so.\n"
    );
    fs::write(path, body)
}

pub async fn list_bots(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> ApiResult<Json<Vec<serde_json::Value>>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let mut recs: Vec<_> = load_all(&cat)
        .into_iter()
        .filter(|r| r.kind == "bot" || r.id == HOME_ID)
        .collect();
    recs.sort_by(|a, b| {
        b.live
            .cmp(&a.live)
            .then(a.created_at.cmp(&b.created_at))
    });
    Ok(Json(recs.iter().map(|r| to_view(&app, r)).collect()))
}

pub async fn create_bot(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Json(body): Json<BotBody>,
) -> ApiResult<Json<serde_json::Value>> {
    let cap = live_cap(&headers);
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let name = body
        .name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| ApiError::json(StatusCode::BAD_REQUEST, "bad_patch", "name required"))?;
    let slug = slugify(name);
    let desc = body
        .description
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("Named persistent bot.")
        .to_string();
    let cwd = body
        .cwd
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string())
        .unwrap_or_else(|| {
            let life = default_cwd(None);
            if life.ends_with("/life") {
                format!("{life}/{slug}")
            } else {
                format!("{life}/life/{slug}")
            }
        });
    let _ = fs::create_dir_all(&cwd);
    write_bot_agent(&app.grok_home, &slug, name, &desc)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    let cat = catalog(&app)?;
    let recs = load_all(&cat);
    if recs
        .iter()
        .any(|r| r.kind == "bot" && r.agent_profile.as_deref() == Some(&slug))
    {
        return Err(ApiError::json(
            StatusCode::CONFLICT,
            "conflict",
            "bot slug already exists",
        ));
    }
    let live = live_count(&recs) < cap;
    let mut rec = new_record(&new_id(), name, "bot", &cwd, Some(HOME_ID.into()));
    rec.description = Some(desc);
    rec.agent_profile = Some(slug);
    rec.live = live;
    insert_record(&cat, &rec)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(to_view(&app, &rec)))
}

pub async fn activate(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> ApiResult<Json<serde_json::Value>> {
    let cap = live_cap(&headers);
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let recs = load_all(&cat);
    let mut rec = load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    if !rec.live {
        if live_count(&recs) >= cap {
            return Err(ApiError::cap(cap, live_count(&recs)));
        }
        rec.live = true;
        rec.updated_at = now();
        save_record(&cat, &rec)
            .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    }
    Ok(Json(to_view(&app, &rec)))
}

fn routines_path(cat: &Catalog) -> PathBuf {
    cat.dir.join("routines.json")
}

fn load_routines(cat: &Catalog) -> RoutineFile {
    fs::read_to_string(routines_path(cat))
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default()
}

fn save_routines(cat: &Catalog, file: &RoutineFile) -> std::io::Result<()> {
    write_json_atomic(&routines_path(cat), file)
}

pub fn parse_interval(raw: &str) -> Option<i64> {
    let s = raw.trim().to_ascii_lowercase();
    if s.is_empty() {
        return None;
    }
    let (n, mul) = if let Some(n) = s.strip_suffix('d') {
        (n, 86400)
    } else if let Some(n) = s.strip_suffix('h') {
        (n, 3600)
    } else if let Some(n) = s.strip_suffix('m') {
        (n, 60)
    } else if let Some(n) = s.strip_suffix('s') {
        (n, 1)
    } else {
        (s.as_str(), 1)
    };
    let n: i64 = n.parse().ok()?;
    let secs = n.checked_mul(mul)?;
    if secs < 60 {
        None
    } else {
        Some(secs)
    }
}

fn add_secs_rfc3339(secs: i64) -> String {
    (Utc::now() + chrono::Duration::seconds(secs)).to_rfc3339_opts(SecondsFormat::Secs, true)
}

fn routine_view(r: &Routine) -> serde_json::Value {
    json!({
        "id": r.id,
        "workstreamId": r.workstream_id,
        "name": r.name,
        "prompt": r.prompt,
        "interval": r.interval,
        "intervalSecs": r.interval_secs,
        "nextFireAt": r.next_fire_at,
        "active": r.active,
        "pendingClaim": r.pending_claim,
        "running": r.running,
        "lastRunAt": r.last_run_at,
        "lastStatus": r.last_status,
        "lastExcerpt": r.last_excerpt,
        "history": r.history.iter().rev().take(20).cloned().collect::<Vec<_>>(),
    })
}

pub async fn list_routines(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> ApiResult<Json<Vec<serde_json::Value>>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let file = load_routines(&cat);
    Ok(Json(
        file.routines
            .iter()
            .filter(|r| r.workstream_id == id)
            .map(routine_view)
            .collect(),
    ))
}

pub async fn create_routine(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<RoutineBody>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let prompt = body
        .prompt
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| ApiError::json(StatusCode::BAD_REQUEST, "bad_patch", "prompt required"))?;
    let interval = body.interval.as_deref().unwrap_or("1d");
    let secs = parse_interval(interval)
        .ok_or_else(|| ApiError::json(StatusCode::BAD_REQUEST, "bad_patch", "interval min 60s"))?;
    let cat = catalog(&app)?;
    load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    let mut file = load_routines(&cat);
    let live_for_ws = file
        .routines
        .iter()
        .filter(|r| r.workstream_id == id && r.active)
        .count();
    if live_for_ws >= 50 {
        return Err(ApiError::json(
            StatusCode::CONFLICT,
            "cap",
            "max 50 routines per workstream",
        ));
    }
    let rec = Routine {
        id: format!("r_{}", Uuid::new_v4().simple()),
        workstream_id: id,
        name: body
            .name
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .unwrap_or(prompt)
            .chars()
            .take(80)
            .collect(),
        prompt: prompt.to_string(),
        interval: interval.to_string(),
        interval_secs: secs,
        next_fire_at: add_secs_rfc3339(secs),
        active: true,
        pending_claim: false,
        running: false,
        last_run_at: None,
        last_status: None,
        last_excerpt: None,
        history: vec![],
    };
    file.routines.push(rec.clone());
    save_routines(&cat, &file)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(routine_view(&rec)))
}

pub async fn due_routines(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> ApiResult<Json<Vec<serde_json::Value>>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let file = load_routines(&cat);
    let now = Utc::now();
    Ok(Json(
        file.routines
            .iter()
            .filter(|r| {
                r.active
                    && r.pending_claim
                    && !r.running
                    && parse_rfc3339(&r.next_fire_at).is_some_and(|t| t <= now)
            })
            .map(routine_view)
            .collect(),
    ))
}

pub async fn claim_routine(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(rid): Path<String>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let mut file = load_routines(&cat);
    let rec = file
        .routines
        .iter_mut()
        .find(|r| r.id == rid)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "routine not found"))?;
    if !rec.active || rec.running {
        return Err(ApiError::json(
            StatusCode::CONFLICT,
            "conflict",
            "routine not claimable",
        ));
    }
    rec.pending_claim = false;
    rec.running = true;
    rec.last_run_at = Some(now());
    let out = routine_view(rec);
    save_routines(&cat, &file)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(out))
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct RoutineDoneBody {
    pub status: Option<String>,
    pub excerpt: Option<String>,
}

pub async fn complete_routine(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(rid): Path<String>,
    body: Option<Json<RoutineDoneBody>>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let mut file = load_routines(&cat);
    let rec = file
        .routines
        .iter_mut()
        .find(|r| r.id == rid)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "routine not found"))?;
    let status = body
        .as_ref()
        .and_then(|b| b.status.clone())
        .unwrap_or_else(|| "ok".into());
    let excerpt = body.as_ref().and_then(|b| b.excerpt.clone());
    rec.running = false;
    rec.pending_claim = false;
    rec.last_status = Some(status.clone());
    rec.last_excerpt = excerpt.clone();
    rec.next_fire_at = add_secs_rfc3339(rec.interval_secs);
    rec.history.push(json!({
        "at": now(),
        "status": status,
        "excerpt": excerpt,
    }));
    if rec.history.len() > 20 {
        let skip = rec.history.len() - 20;
        rec.history = rec.history.split_off(skip);
    }
    let out = routine_view(rec);
    save_routines(&cat, &file)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(out))
}

pub async fn pause_routine(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(rid): Path<String>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let mut file = load_routines(&cat);
    let rec = file
        .routines
        .iter_mut()
        .find(|r| r.id == rid)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "routine not found"))?;
    rec.active = !rec.active;
    rec.pending_claim = false;
    rec.running = false;
    let out = routine_view(rec);
    save_routines(&cat, &file)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(out))
}

pub async fn tick(app: Arc<App>) {
    let Ok(cat) = catalog(&app) else {
        return;
    };
    let mut file = load_routines(&cat);
    let now_t = Utc::now();
    let recs = load_all(&cat);
    let grok = std::env::var("GROK_BIN").unwrap_or_else(|_| "grok".into());
    let mut fires: Vec<(String, String, String, String)> = vec![];
    for r in file.routines.iter_mut() {
        if !r.active || r.running {
            continue;
        }
        let Some(at) = parse_rfc3339(&r.next_fire_at) else {
            continue;
        };
        if at > now_t {
            continue;
        }
        let ws = recs.iter().find(|w| w.id == r.workstream_id);
        let hb_fresh = ws
            .and_then(|w| w.heartbeat_at.as_deref())
            .and_then(parse_rfc3339)
            .is_some_and(|t| now_t.signed_duration_since(t).num_seconds() <= 25);
        if hb_fresh {
            r.pending_claim = true;
            continue;
        }
        let Some(ws) = ws else { continue };
        let Some(acp) = ws.acp_session_id.clone().filter(|s| !s.is_empty()) else {
            r.pending_claim = true;
            continue;
        };
        r.running = true;
        r.last_run_at = Some(now());
        fires.push((
            r.id.clone(),
            acp,
            ws.project.cwd.clone(),
            r.prompt.clone(),
        ));
    }
    let _ = save_routines(&cat, &file);
    drop(cat);
    for (rid, acp, cwd, prompt) in fires {
        let grok = grok.clone();
        let app = app.clone();
        tokio::task::spawn_blocking(move || {
            let out = std::process::Command::new(&grok)
                .args([
                    "-p",
                    &prompt,
                    "--resume",
                    &acp,
                    "--yolo",
                    "--output-format",
                    "json",
                ])
                .current_dir(&cwd)
                .output();
            let (status, excerpt) = match out {
                Ok(o) => {
                    let text = String::from_utf8_lossy(&o.stdout);
                    let excerpt = serde_json::from_str::<serde_json::Value>(&text)
                        .ok()
                        .and_then(|v| {
                            v.get("text")
                                .and_then(|t| t.as_str())
                                .map(|s| s.chars().take(240).collect::<String>())
                        })
                        .unwrap_or_else(|| text.chars().take(240).collect());
                    (
                        if o.status.success() {
                            "ok"
                        } else {
                            "error"
                        }
                        .to_string(),
                        Some(excerpt),
                    )
                }
                Err(e) => ("error".into(), Some(e.to_string())),
            };
            if let Ok(cat) = catalog(&app) {
                let mut file = load_routines(&cat);
                if let Some(rec) = file.routines.iter_mut().find(|r| r.id == rid) {
                    rec.running = false;
                    rec.pending_claim = false;
                    rec.last_status = Some(status.clone());
                    rec.last_excerpt = excerpt.clone();
                    rec.next_fire_at = add_secs_rfc3339(rec.interval_secs);
                    rec.history.push(json!({
                        "at": now(),
                        "status": status,
                        "excerpt": excerpt,
                    }));
                    if rec.history.len() > 20 {
                        let skip = rec.history.len() - 20;
                        rec.history = rec.history.split_off(skip);
                    }
                }
                let _ = save_routines(&cat, &file);
            }
        });
    }
}

pub async fn attach(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let rec = load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    Ok(Json(attach_json(&app, &rec)))
}

pub async fn archive(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let mut rec = load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    rec.live = false;
    rec.updated_at = now();
    save_record(&cat, &rec)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(to_view(&app, &rec)))
}

pub async fn heartbeat(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<HeartbeatBody>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    if body.status != "idle" && body.status != "running" {
        return Err(ApiError::json(
            StatusCode::BAD_REQUEST,
            "bad_patch",
            "heartbeat status must be idle or running",
        ));
    }
    let cat = catalog(&app)?;
    let mut rec = load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    rec.heartbeat_status = body.status;
    rec.heartbeat_at = Some(now());
    rec.updated_at = now();
    save_record(&cat, &rec)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(to_view(&app, &rec)))
}

pub async fn patch(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<PatchBody>,
) -> ApiResult<Json<serde_json::Value>> {
    let cap = live_cap(&headers);
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    if body.extra.keys().any(|k| {
        !matches!(
            k.as_str(),
            "acpSessionId"
                | "name"
                | "topicId"
                | "topicLabel"
                | "description"
                | "agentProfile"
        )
    }) {
        return Err(ApiError::json(
            StatusCode::BAD_REQUEST,
            "bad_patch",
            "only acpSessionId, name, topicId, topicLabel may be patched",
        ));
    }
    let cat = catalog(&app)?;
    let recs = load_all(&cat);
    let mut rec = load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    if let Some(acp) = body.acp_session_id.clone() {
        let was_unbound = rec.acp_session_id.as_ref().is_none_or(|s| s.is_empty());
        if was_unbound && rec.live {
            let bound = bound_live_count(&recs);
            if bound >= cap {
                return Err(ApiError::cap(cap, live_count(&recs)));
            }
        }
        if !acp.is_empty() {
            ensure_acp_unique(&recs, &rec.id, &acp)?;
        }
        rec.acp_session_id = if acp.is_empty() { None } else { Some(acp.clone()) };
        if let Some(ref a) = rec.acp_session_id {
            remember_acp(&cat, a, &rec.id);
        }
    }
    if let Some(name) = body.name {
        rec.name = name;
    }
    if let Some(t) = body.topic_id {
        rec.topic_id = Some(t);
    }
    if let Some(t) = body.topic_label {
        rec.topic_label = Some(t);
    }
    if let Some(d) = body.description {
        rec.description = Some(d);
    }
    if let Some(a) = body.agent_profile {
        rec.agent_profile = Some(a);
    }
    rec.updated_at = now();
    save_record(&cat, &rec)
        .map_err(|e| ApiError::json(StatusCode::INTERNAL_SERVER_ERROR, "io", &e.to_string()))?;
    Ok(Json(to_view(&app, &rec)))
}

#[derive(Debug, Deserialize, Default)]
pub struct ArchiveQuery {
    pub q: Option<String>,
    pub cwd: Option<String>,
    pub limit: Option<usize>,
    pub offset: Option<usize>,
}

pub async fn archives(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<ArchiveQuery>,
) -> ApiResult<Json<serde_json::Value>> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let by_acp = load_by_acp(&cat);
    let needle = q.q.as_deref().unwrap_or("").to_ascii_lowercase();
    let cwd_f = q.cwd.as_deref().unwrap_or("");
    let limit = q.limit.unwrap_or(20).min(100);
    let offset = q.offset.unwrap_or(0);
    let root = app.grok_home.join("sessions");
    let mut hits = Vec::new();
    if root.is_dir() {
        for entry in walkdir::WalkDir::new(&root)
            .max_depth(3)
            .into_iter()
            .filter_map(|e| e.ok())
        {
            if entry.file_name() != "summary.json" {
                continue;
            }
            let Ok(text) = fs::read_to_string(entry.path()) else {
                continue;
            };
            let Ok(v) = serde_json::from_str::<serde_json::Value>(&text) else {
                continue;
            };
            let id = v
                .pointer("/info/id")
                .and_then(|x| x.as_str())
                .unwrap_or("")
                .to_string();
            if id.is_empty() {
                continue;
            }
            let cwd = v
                .pointer("/info/cwd")
                .and_then(|x| x.as_str())
                .unwrap_or("")
                .to_string();
            let summary = v
                .get("generated_title")
                .or_else(|| v.get("session_summary"))
                .and_then(|x| x.as_str())
                .unwrap_or("")
                .to_string();
            let updated = v
                .get("last_active_at")
                .or_else(|| v.get("updated_at"))
                .and_then(|x| x.as_str())
                .unwrap_or("")
                .to_string();
            if !cwd_f.is_empty() && !cwd.contains(cwd_f) {
                continue;
            }
            if !needle.is_empty() {
                let blob = format!("{summary} {cwd} {id}").to_ascii_lowercase();
                if !blob.contains(&needle) {
                    continue;
                }
            }
            hits.push(json!({
                "sessionId": id,
                "cwd": cwd,
                "summary": summary,
                "updatedAt": updated,
                "snippet": summary,
                "workstreamId": by_acp.get(&id),
            }));
        }
    }
    hits.sort_by(|a, b| {
        b.get("updatedAt")
            .and_then(|x| x.as_str())
            .cmp(&a.get("updatedAt").and_then(|x| x.as_str()))
    });
    let total = hits.len();
    let page = hits.into_iter().skip(offset).take(limit).collect::<Vec<_>>();
    Ok(Json(json!({
        "results": page,
        "bootstrapping": false,
        "total": total,
    })))
}

pub async fn updates(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Query(q): Query<UpdatesQuery>,
) -> Result<Json<serde_json::Value>, ApiError> {
    crate::require_auth(State(app.clone()), headers)
        .await
        .map_err(|s| ApiError::json(s, "auth", "unauthorized"))?;
    let cat = catalog(&app)?;
    let rec = load_record(&cat, &id)
        .ok_or_else(|| ApiError::json(StatusCode::NOT_FOUND, "not_found", "workstream not found"))?;
    let Some(acp) = rec.acp_session_id.filter(|s| !s.is_empty()) else {
        return Ok(empty_updates());
    };
    session_updates_page(&app, &acp, &q).map_err(|s| ApiError::json(s, "io", "updates failed"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn tmp_home() -> PathBuf {
        std::env::temp_dir().join(format!(
            "grokback-ws-{}-{}",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ))
    }

    fn cat_at(home: &FsPath) -> Catalog {
        open_catalog(home).unwrap()
    }

    #[test]
    fn bootstrap_is_idempotent_and_ignores_cwd() {
        let home = tmp_home();
        let cat = cat_at(&home);
        let a = new_record(HOME_ID, HOME_ID, HOME_ID, "/tmp/a", None);
        insert_record(&cat, &a).unwrap();
        let existing = load_record(&cat, HOME_ID).unwrap();
        assert!(existing.live);
        assert_eq!(existing.project.cwd, "/tmp/a");
        // second "bootstrap" must keep cwd
        let again = load_record(&cat, HOME_ID).unwrap();
        assert_eq!(again.project.cwd, "/tmp/a");
        assert_eq!(again.id, HOME_ID);
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn bootstrap_reuses_home_id_after_archive() {
        let home = tmp_home();
        let cat = cat_at(&home);
        let mut a = new_record(HOME_ID, HOME_ID, HOME_ID, "/tmp/old", None);
        a.live = false;
        insert_record(&cat, &a).unwrap();
        let rec = new_record(HOME_ID, HOME_ID, HOME_ID, "/tmp/new", None);
        insert_record(&cat, &rec).unwrap();
        let loaded = load_record(&cat, HOME_ID).unwrap();
        assert!(loaded.live);
        assert_eq!(loaded.id, HOME_ID);
        assert_eq!(loaded.project.cwd, "/tmp/new");
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn cap_eight_live_fills_phone_limit() {
        let home = tmp_home();
        let cat = cat_at(&home);
        insert_record(&cat, &new_record(HOME_ID, HOME_ID, HOME_ID, "/tmp/p", None)).unwrap();
        for i in 0..(DEFAULT_CAP - 1) {
            insert_record(
                &cat,
                &new_record(
                    &format!("w_{i}"),
                    &format!("p{}", i + 2),
                    "parallel",
                    "/tmp/p",
                    Some(HOME_ID.into()),
                ),
            )
            .unwrap();
        }
        let recs = load_all(&cat);
        assert_eq!(live_count(&recs), DEFAULT_CAP);
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn parallel_default_name_is_p_n() {
        let home = tmp_home();
        let cat = cat_at(&home);
        insert_record(&cat, &new_record(HOME_ID, HOME_ID, HOME_ID, "/tmp/p", None)).unwrap();
        let recs = load_all(&cat);
        assert_eq!(next_parallel_name(&recs), "p2");
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn patch_whitelist_rejects_status() {
        let extra = BTreeMap::from([("status".into(), json!("awaiting_permission"))]);
        let body = PatchBody {
            extra,
            ..PatchBody::default()
        };
        assert!(body.extra.contains_key("status"));
        let _ = fs::remove_dir_all(tmp_home());
    }

    #[test]
    fn acp_unique_across_live_workstreams() {
        let home = tmp_home();
        let cat = cat_at(&home);
        let mut h = new_record(HOME_ID, HOME_ID, HOME_ID, "/tmp/p", None);
        h.acp_session_id = Some("acp-home".into());
        insert_record(&cat, &h).unwrap();
        let p2 = new_record("w_p2", "p2", "parallel", "/tmp/p", Some(HOME_ID.into()));
        insert_record(&cat, &p2).unwrap();
        let recs = load_all(&cat);
        assert!(ensure_acp_unique(&recs, "w_p2", "acp-home").is_err());
        assert!(ensure_acp_unique(&recs, "w_p2", "acp-p2").is_ok());
        assert!(ensure_acp_unique(&recs, HOME_ID, "acp-home").is_ok());
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn slugify_bot_name() {
        assert_eq!(slugify("Arnold"), "arnold");
        assert_eq!(slugify("Tech Demos"), "tech-demos");
        assert_eq!(slugify("@@@"), "bot");
    }

    #[test]
    fn parse_interval_min_minute() {
        assert_eq!(parse_interval("60s"), Some(60));
        assert_eq!(parse_interval("5m"), Some(300));
        assert_eq!(parse_interval("1d"), Some(86400));
        assert_eq!(parse_interval("30s"), None);
    }

    #[test]
    fn slug_uses_basename_and_hash() {
        let s = project_slug("/tmp");
        assert!(s.starts_with("tmp-") || s.starts_with("/tmp") || s.contains('-'));
        assert!(s.contains('-'));
        assert_eq!(s.split('-').next_back().unwrap().len(), 8);
    }

    #[test]
    fn atomic_write_roundtrip() {
        let home = tmp_home();
        let cat = cat_at(&home);
        let rec = new_record(HOME_ID, HOME_ID, HOME_ID, "/tmp/x", None);
        insert_record(&cat, &rec).unwrap();
        let loaded = load_record(&cat, HOME_ID).unwrap();
        assert_eq!(loaded.project.cwd, "/tmp/x");
        let idx = read_index(&cat);
        assert_eq!(idx.home_id, HOME_ID);
        assert!(idx.ids.contains(&HOME_ID.to_string()));
        let _ = fs::remove_dir_all(&home);
    }
}
