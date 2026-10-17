//! Thin host bridge for Grokback (SPEC §9).
//! Lists `~/.grok/sessions`, hands back attach info, indexes host artifacts by kind + MIME.
//! Does not embed xAI credentials.

use axum::body::{Body, Bytes};
use axum::extract::{DefaultBodyLimit, Path, Query, State};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::Response;
mod knowledge;
mod plan;
mod speech;
mod workstreams;

use axum::routing::{get, patch, post};
use axum::{Json, Router};
use clap::Parser;
use serde::{Deserialize, Serialize};
use std::io::{Read, Seek, SeekFrom};
use std::net::SocketAddr;
use std::path::{Path as FsPath, PathBuf};
use std::sync::Arc;
use walkdir::WalkDir;

#[derive(Parser, Debug, Clone)]
#[command(name = "grokback-bridge")]
struct Args {
    /// TOML config (`GROKBACK_BRIDGE_CONFIG`). Flags override the file.
    #[arg(short, long, env = "GROKBACK_BRIDGE_CONFIG")]
    config: Option<PathBuf>,
    /// Same as `--config` (positional).
    #[arg(value_name = "CONFIG")]
    config_positional: Option<PathBuf>,
    /// Bind address. Use a Tailscale IP to reach from the phone.
    #[arg(long)]
    bind: Option<SocketAddr>,
    /// Pairing bearer token (generated if omitted). Printed once at startup.
    #[arg(long, env = "GROKBACK_BRIDGE_TOKEN")]
    token: Option<String>,
    /// `grok agent serve` WebSocket URL handed to the phone on attach.
    #[arg(long, env = "GROKBACK_AGENT_WS")]
    agent_ws: Option<String>,
    /// Same secret as `GROK_AGENT_SECRET` / `--secret` on agent serve.
    #[arg(long, env = "GROK_AGENT_SECRET")]
    agent_secret: Option<String>,
    /// Override Grok home (default `$GROK_HOME` or `~/.grok`).
    #[arg(long, env = "GROK_HOME")]
    grok_home: Option<PathBuf>,
    /// Hostname shown in pairing payload.
    #[arg(long)]
    host_name: Option<String>,
    /// Public ACP URL for the phone (Tailscale Serve). Defaults to --agent-ws.
    #[arg(long, env = "GROKBACK_PAIR_WS")]
    pair_ws: Option<String>,
    /// Public bridge HTTP URL for the phone (Tailscale Serve).
    #[arg(long, env = "GROKBACK_PAIR_BRIDGE")]
    pair_bridge: Option<String>,
    /// Artifact index root. Default: `~/agent-artifacts/local/artifacts` if it
    /// exists, else `~/agent-artifacts`. Kinds: kicad/, plots/, docs/, builds/.
    #[arg(long, env = "GROKBACK_ARTIFACTS_ROOT")]
    artifacts_root: Option<PathBuf>,
    /// APK the phone can self-update from (`GROKBACK_APK`). File or a directory
    /// containing `app-debug.apk`. Version comes from sibling
    /// `output-metadata.json` unless overridden.
    #[arg(long, env = "GROKBACK_APK")]
    apk: Option<PathBuf>,
    #[arg(long, env = "GROKBACK_APK_VERSION_CODE")]
    apk_version_code: Option<i64>,
    #[arg(long, env = "GROKBACK_APK_VERSION_NAME")]
    apk_version_name: Option<String>,
    /// `whisper-cli` binary for host STT.
    #[arg(long, env = "GROKBACK_WHISPER_BIN")]
    whisper_bin: Option<PathBuf>,
    /// ggml Whisper model (`ggml-base.bin`).
    #[arg(long, env = "GROKBACK_WHISPER_MODEL")]
    whisper_model: Option<PathBuf>,
    /// Piper TTS binary.
    #[arg(long, env = "GROKBACK_PIPER_BIN")]
    piper_bin: Option<PathBuf>,
    /// Directory of Piper `.onnx` voices.
    #[arg(long, env = "GROKBACK_PIPER_DIR")]
    piper_dir: Option<PathBuf>,
}

/// On-disk config. CLI / env win over these keys. Never commit a filled copy.
#[derive(Debug, Default, Deserialize)]
#[serde(default)]
struct FileConfig {
    bind: Option<String>,
    token: Option<String>,
    agent_ws: Option<String>,
    #[serde(alias = "GROK_AGENT_SECRET")]
    agent_secret: Option<String>,
    grok_home: Option<PathBuf>,
    host_name: Option<String>,
    pair_ws: Option<String>,
    pair_bridge: Option<String>,
    artifacts_root: Option<PathBuf>,
    apk: Option<PathBuf>,
    apk_version_code: Option<i64>,
    apk_version_name: Option<String>,
    whisper_bin: Option<PathBuf>,
    whisper_model: Option<PathBuf>,
    piper_bin: Option<PathBuf>,
    piper_dir: Option<PathBuf>,
}

struct Settings {
    bind: SocketAddr,
    token: Option<String>,
    agent_ws: String,
    agent_secret: Option<String>,
    grok_home: Option<PathBuf>,
    host_name: String,
    pair_ws: Option<String>,
    pair_bridge: Option<String>,
    artifacts_root: Option<PathBuf>,
    apk: Option<PathBuf>,
    apk_version_code: Option<i64>,
    apk_version_name: Option<String>,
    whisper_bin: Option<PathBuf>,
    whisper_model: Option<PathBuf>,
    piper_bin: Option<PathBuf>,
    piper_dir: Option<PathBuf>,
}

#[derive(Clone)]
pub(crate) struct App {
    pub(crate) token: String,
    pub(crate) agent_ws: String,
    pub(crate) agent_secret: String,
    pub(crate) grok_home: PathBuf,
    pub(crate) host_name: String,
    pub(crate) pair_ws: String,
    pub(crate) pair_bridge: String,
    pub(crate) artifacts_root: PathBuf,
    apk: Option<PathBuf>,
    apk_version_code: Option<i64>,
    apk_version_name: Option<String>,
    pub(crate) whisper_bin: PathBuf,
    pub(crate) whisper_model: PathBuf,
    pub(crate) piper_bin: PathBuf,
    pub(crate) piper_dir: PathBuf,
}

#[derive(Debug, Clone)]
struct ApkInfo {
    path: PathBuf,
    version_code: i64,
    version_name: String,
    size: u64,
    sha256: String,
}

#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
struct SessionObj {
    id: String,
    title: String,
    cwd: String,
    status: String,
    updated_at: String,
    has_pending_permission: bool,
    model: Option<String>,
    pid: Option<u32>,
    serve_url: String,
    kind: String,
}

#[derive(Deserialize)]
struct NewSessionBody {
    cwd: String,
}

#[derive(Deserialize)]
struct ArtifactQuery {
    session: Option<String>,
    /// Ignored. Kept so older phones that still send cwd basename keep working.
    /// The index is host-global (kind folders), not per workstream/cwd.
    #[allow(dead_code)]
    project: Option<String>,
}

#[derive(Deserialize)]
pub(crate) struct UpdatesQuery {
    /// Byte offset into updates.jsonl. `-1` or omitted = jump to EOF (live follow).
    after: Option<i64>,
    /// Return a page of events whose last byte is <= this offset (older history).
    before: Option<i64>,
    /// Read this many bytes from EOF and keep the newest events (first paint).
    tail: Option<u64>,
}

fn grok_home(override_path: Option<&PathBuf>) -> PathBuf {
    if let Some(p) = override_path {
        return p.clone();
    }
    std::env::var_os("GROK_HOME")
        .map(PathBuf::from)
        .unwrap_or_else(|| dirs_home().join(".grok"))
}

fn load_file_config(path: &FsPath) -> FileConfig {
    let text = std::fs::read_to_string(path).unwrap_or_else(|e| {
        panic!("read config {}: {e}", path.display())
    });
    toml::from_str(&text).unwrap_or_else(|e| panic!("parse config {}: {e}", path.display()))
}

fn discover_config(args: &Args) -> Option<PathBuf> {
    if let Some(p) = args.config.clone().or(args.config_positional.clone()) {
        return Some(p);
    }
    let candidates = [
        PathBuf::from("grokback-bridge.toml"),
        PathBuf::from("bridge/grokback-bridge.toml"),
        dirs_home().join(".grok").join("grokback-bridge.toml"),
    ];
    candidates.into_iter().find(|p| p.is_file())
}

fn pick<T>(cli: Option<T>, file: Option<T>) -> Option<T> {
    cli.or(file)
}

fn merge_settings(args: Args, file: FileConfig) -> Settings {
    let bind = args
        .bind
        .or_else(|| {
            file.bind.as_deref().map(|s| {
                s.parse::<SocketAddr>()
                    .unwrap_or_else(|e| panic!("config bind {s:?}: {e}"))
            })
        })
        .unwrap_or_else(|| "127.0.0.1:7429".parse().unwrap());
    Settings {
        bind,
        token: pick(args.token, file.token),
        agent_ws: pick(args.agent_ws, file.agent_ws)
            .unwrap_or_else(|| "ws://127.0.0.1:2419/ws".into()),
        agent_secret: pick(args.agent_secret, file.agent_secret),
        grok_home: pick(args.grok_home, file.grok_home),
        host_name: pick(args.host_name, file.host_name).unwrap_or_else(|| "desk".into()),
        pair_ws: pick(args.pair_ws, file.pair_ws),
        pair_bridge: pick(args.pair_bridge, file.pair_bridge),
        artifacts_root: pick(args.artifacts_root, file.artifacts_root),
        apk: pick(args.apk, file.apk),
        apk_version_code: pick(args.apk_version_code, file.apk_version_code),
        apk_version_name: pick(args.apk_version_name, file.apk_version_name),
        whisper_bin: pick(args.whisper_bin, file.whisper_bin),
        whisper_model: pick(args.whisper_model, file.whisper_model),
        piper_bin: pick(args.piper_bin, file.piper_bin),
        piper_dir: pick(args.piper_dir, file.piper_dir),
    }
}

pub(crate) fn dirs_home() -> PathBuf {
    std::env::var_os("HOME")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("."))
}

fn authorized(headers: &HeaderMap, expected: &str) -> bool {
    headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .is_some_and(|t| t == expected)
}

pub(crate) async fn require_auth(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> Result<(), StatusCode> {
    if authorized(&headers, &app.token) {
        Ok(())
    } else {
        Err(StatusCode::UNAUTHORIZED)
    }
}

fn load_or_create_token(configured: Option<&str>, grok: &FsPath) -> String {
    if let Some(t) = configured.map(str::trim).filter(|s| !s.is_empty()) {
        return t.to_string();
    }
    let path = grok.join("bridge.token");
    if let Ok(existing) = std::fs::read_to_string(&path) {
        let t = existing.trim();
        if !t.is_empty() {
            return t.to_string();
        }
    }
    let t = uuid::Uuid::new_v4().to_string().replace('-', "");
    let _ = std::fs::create_dir_all(grok);
    let _ = std::fs::write(&path, format!("{t}\n"));
    t
}

fn parse_mcp_servers(toml_text: &str) -> Vec<serde_json::Value> {
    let v: toml::Value = toml::from_str(toml_text).unwrap_or(toml::Value::Table(Default::default()));
    let Some(tbl) = v.get("mcp_servers").and_then(|x| x.as_table()) else {
        return vec![];
    };
    let mut out: Vec<_> = tbl
        .iter()
        .map(|(name, spec)| {
            let enabled = spec.get("enabled").and_then(|x| x.as_bool()).unwrap_or(true);
            let command = spec.get("command").and_then(|x| x.as_str());
            let url = spec.get("url").and_then(|x| x.as_str());
            serde_json::json!({
                "name": name,
                "enabled": enabled,
                "command": command,
                "url": url,
            })
        })
        .collect();
    out.sort_by(|a, b| {
        a.get("name")
            .and_then(|x| x.as_str())
            .cmp(&b.get("name").and_then(|x| x.as_str()))
    });
    out
}

async fn list_mcp(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> Result<Json<Vec<serde_json::Value>>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    let path = app.grok_home.join("config.toml");
    let text = std::fs::read_to_string(&path).unwrap_or_default();
    Ok(Json(parse_mcp_servers(&text)))
}

async fn health(State(app): State<Arc<App>>) -> Json<serde_json::Value> {
    Json(serde_json::json!({
        "ok": true,
        "apk": inspect_apk(app.as_ref()).is_some(),
        "whisper": speech::available(app.as_ref()),
        "whisperModel": if speech::available(app.as_ref()) {
            speech::model_label(app.as_ref())
        } else {
            String::new()
        },
        "piper": speech::piper_available(app.as_ref()),
        "piperVoice": if speech::piper_available(app.as_ref()) {
            speech::piper_label(app.as_ref())
        } else {
            String::new()
        },
    }))
}

fn life_root() -> PathBuf {
    if let Ok(p) = std::env::var("GROKBACK_LIFE_ROOT") {
        let t = p.trim();
        if !t.is_empty() {
            return PathBuf::from(t);
        }
    }
    PathBuf::from(std::env::var("HOME").unwrap_or_else(|_| "/".into())).join("life")
}

fn safe_filename(raw: &str) -> String {
    let base = raw.rsplit(['/', '\\']).next().unwrap_or(raw);
    let cleaned: String = base
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') {
                c
            } else {
                '_'
            }
        })
        .collect();
    let trimmed = cleaned.trim_matches(|c| c == '.' || c == '_');
    if trimmed.is_empty() {
        "file".into()
    } else {
        trimmed.chars().take(80).collect()
    }
}

async fn upload(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    body: Bytes,
) -> Result<Json<serde_json::Value>, StatusCode> {
    require_auth(State(app.clone()), headers.clone()).await?;
    const MAX: usize = 64 * 1024 * 1024;
    if body.len() > MAX {
        return Err(StatusCode::PAYLOAD_TOO_LARGE);
    }
    if body.is_empty() {
        return Err(StatusCode::BAD_REQUEST);
    }
    let name = headers
        .get("x-filename")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("file");
    let mime = headers
        .get(header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let inbox = life_root().join("inbox");
    std::fs::create_dir_all(&inbox).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    let ts = chrono::Utc::now().timestamp();
    let dest = inbox.join(format!("{}-{}", ts, safe_filename(name)));
    std::fs::write(&dest, &body).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    Ok(Json(serde_json::json!({
        "path": dest.to_string_lossy(),
        "name": dest.file_name().and_then(|n| n.to_str()).unwrap_or("file"),
        "mime": mime,
        "size": body.len(),
    })))
}

fn read_sessions(app: &App) -> Vec<SessionObj> {
    let root = app.grok_home.join("sessions");
    let mut out = Vec::new();
    if !root.is_dir() {
        return out;
    }
    for entry in WalkDir::new(&root).max_depth(3).into_iter().filter_map(|e| e.ok()) {
        if entry.file_name() != "summary.json" {
            continue;
        }
        let Ok(text) = std::fs::read_to_string(entry.path()) else {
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
        let title = v
            .get("generated_title")
            .or_else(|| v.get("session_summary"))
            .and_then(|x| x.as_str())
            .unwrap_or("untitled")
            .to_string();
        let updated = v
            .get("last_active_at")
            .or_else(|| v.get("updated_at"))
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string();
        let model = v
            .get("current_model_id")
            .and_then(|x| x.as_str())
            .map(|s| s.to_string());
        let kind = v.get("session_kind").and_then(|x| x.as_str()).unwrap_or("");
        let status = if kind == "subagent" {
            "ended"
        } else if v.get("last_active_at").is_some() {
            "idle"
        } else {
            "unknown"
        };
        out.push(SessionObj {
            id,
            title,
            cwd,
            status: status.to_string(),
            updated_at: updated,
            has_pending_permission: false,
            model,
            pid: None,
            serve_url: app.agent_ws.clone(),
            kind: if kind.is_empty() { "session".to_string() } else { kind.to_string() },
        });
    }
    out.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
    out
}

async fn list_sessions(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> Result<Json<Vec<SessionObj>>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    Ok(Json(read_sessions(&app)))
}

async fn new_session(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Json(body): Json<NewSessionBody>,
) -> Result<Json<serde_json::Value>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    Ok(Json(serde_json::json!({
        "action": "acp_session_new",
        "cwd": body.cwd,
        "wsUrl": app.agent_ws,
    })))
}

async fn attach(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Result<Json<serde_json::Value>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    let found = read_sessions(&app).into_iter().find(|s| s.id == id);
    Ok(Json(serde_json::json!({
        "id": id,
        "cwd": found.as_ref().map(|s| s.cwd.clone()),
        "wsUrl": app.agent_ws,
        "secret": app.agent_secret,
        "title": found.as_ref().map(|s| s.title.clone()),
        "model": found.as_ref().and_then(|s| s.model.clone()),
    })))
}

async fn get_session(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Result<Json<SessionObj>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    read_sessions(&app)
        .into_iter()
        .find(|s| s.id == id)
        .map(Json)
        .ok_or(StatusCode::NOT_FOUND)
}

async fn session_plan(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Result<Json<plan::PlanSnapshot>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    let jsonl = session_jsonl(&app, &id).ok_or(StatusCode::NOT_FOUND)?;
    let dir = jsonl.parent().ok_or(StatusCode::NOT_FOUND)?;
    Ok(Json(plan::snapshot(dir)))
}

const DOMAIN_KINDS: &[&str] = &["kicad", "plots", "docs", "builds"];

const SKIP_DIRS: &[&str] = &[
    "node_modules",
    "target",
    ".git",
    ".gradle",
    "__pycache__",
    ".venv",
];

fn artifacts_root(override_path: Option<&PathBuf>) -> PathBuf {
    if let Some(p) = override_path {
        return p.clone();
    }
    let home = dirs_home();
    let local = home.join("agent-artifacts").join("local").join("artifacts");
    if local.is_dir() {
        local
    } else {
        home.join("agent-artifacts")
    }
}

fn ensure_domain_dirs(root: &FsPath) {
    for kind in DOMAIN_KINDS {
        let _ = std::fs::create_dir_all(root.join(kind));
    }
}

fn is_previewable_ext(ext: &str) -> bool {
    matches!(
        ext,
        "html"
            | "htm"
            | "svg"
            | "png"
            | "jpg"
            | "jpeg"
            | "gif"
            | "webp"
            | "md"
            | "txt"
            | "pdf"
    )
}

fn relative_under(root: &FsPath, path: &FsPath) -> Option<String> {
    let rel = path.strip_prefix(root).ok()?;
    Some(rel.to_string_lossy().replace('\\', "/"))
}

fn kind_of(relative: &str) -> String {
    relative
        .split('/')
        .next()
        .filter(|s| !s.is_empty())
        .unwrap_or("other")
        .to_string()
}

fn under_root(root: &FsPath, path: &FsPath) -> bool {
    let Ok(root) = root.canonicalize() else {
        return false;
    };
    let Ok(p) = path.canonicalize() else {
        return false;
    };
    p.starts_with(root)
}

struct ArtifactFile {
    path: PathBuf,
    relative: String,
    kind: String,
}

fn list_previewable(root: &FsPath) -> Vec<ArtifactFile> {
    if !root.is_dir() {
        return Vec::new();
    }
    WalkDir::new(root)
        .max_depth(10)
        .into_iter()
        .filter_entry(|e| {
            let name = e.file_name().to_string_lossy();
            !SKIP_DIRS.iter().any(|s| name == *s)
        })
        .filter_map(|e| e.ok())
        .filter(|e| e.file_type().is_file())
        .filter(|e| {
            e.path()
                .extension()
                .and_then(|x| x.to_str())
                .map(|ext| ext.to_ascii_lowercase())
                .is_some_and(|ext| is_previewable_ext(&ext))
        })
        .filter_map(|e| {
            let p = e.path().to_path_buf();
            let relative = relative_under(root, &p)?;
            let kind = kind_of(&relative);
            Some(ArtifactFile {
                path: p,
                relative,
                kind,
            })
        })
        .take(400)
        .collect()
}

fn artifact_json(f: &ArtifactFile, session_id: &str) -> serde_json::Value {
    serde_json::json!({
        "id": f.path.to_string_lossy(),
        "sessionId": session_id,
        "path": f.path.to_string_lossy(),
        "relative": f.relative,
        "kind": f.kind,
        "mime": mime_of(&f.path),
        "title": f.path.file_name().and_then(|n| n.to_str()).unwrap_or("artifact"),
    })
}

fn kinds_summary(files: &[ArtifactFile]) -> Vec<serde_json::Value> {
    let mut counts: std::collections::BTreeMap<String, usize> = DOMAIN_KINDS
        .iter()
        .map(|k| ((*k).to_string(), 0usize))
        .collect();
    for f in files {
        *counts.entry(f.kind.clone()).or_insert(0) += 1;
    }
    counts
        .into_iter()
        .map(|(name, count)| serde_json::json!({ "name": name, "count": count }))
        .collect()
}

async fn list_artifacts(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<ArtifactQuery>,
) -> Result<Json<Vec<serde_json::Value>>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    let sid = q.session.unwrap_or_default();
    let items = list_previewable(&app.artifacts_root)
        .iter()
        .map(|f| artifact_json(f, &sid))
        .collect();
    Ok(Json(items))
}

async fn artifacts_index(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<ArtifactQuery>,
) -> Result<Json<serde_json::Value>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    let sid = q.session.unwrap_or_default();
    let files: Vec<_> = list_previewable(&app.artifacts_root);
    let kinds = kinds_summary(&files);
    let listed: Vec<_> = files.iter().map(|f| artifact_json(f, &sid)).collect();
    Ok(Json(serde_json::json!({
        "root": app.artifacts_root.to_string_lossy(),
        "kinds": kinds,
        "files": listed,
    })))
}

fn mime_of(p: &FsPath) -> &'static str {
    match p
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .as_deref()
    {
        Some("html") | Some("htm") => "text/html",
        Some("svg") => "image/svg+xml",
        Some("png") => "image/png",
        Some("jpg") | Some("jpeg") => "image/jpeg",
        Some("gif") => "image/gif",
        Some("webp") => "image/webp",
        Some("md") => "text/markdown",
        Some("txt") => "text/plain",
        Some("pdf") => "application/pdf",
        _ => "application/octet-stream",
    }
}

async fn get_artifact(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> Result<Response, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    let decoded = percent_decode(&id);
    let path = PathBuf::from(&decoded);
    if !path.is_absolute() || !path.is_file() {
        return Err(StatusCode::NOT_FOUND);
    }
    if !under_root(&app.artifacts_root, &path) {
        return Err(StatusCode::FORBIDDEN);
    }
    let bytes = std::fs::read(&path).map_err(|_| StatusCode::NOT_FOUND)?;
    Ok(Response::builder()
        .status(StatusCode::OK)
        .header(header::CONTENT_TYPE, mime_of(&path))
        .header(header::CONTENT_DISPOSITION, content_disposition(&path))
        .header(header::CONTENT_LENGTH, bytes.len())
        .body(Body::from(bytes))
        .unwrap())
}

fn content_disposition(path: &FsPath) -> String {
    let name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("artifact");
    let ascii: String = name
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-' | '+') {
                c
            } else {
                '_'
            }
        })
        .collect();
    let ascii = ascii.trim_matches(|c| c == '_' || c == '.');
    let ascii = if ascii.is_empty() { "artifact" } else { ascii };
    format!("attachment; filename=\"{ascii}\"")
}

fn inspect_apk(app: &App) -> Option<ApkInfo> {
    let raw = app.apk.as_ref()?;
    let path = resolve_apk_path(raw)?;
    let (mut code, mut name) = read_gradle_metadata(&path);
    if let Some(c) = app.apk_version_code {
        code = Some(c);
    }
    if let Some(n) = &app.apk_version_name {
        name = Some(n.clone());
    }
    let version_code = code?;
    let version_name = name.unwrap_or_else(|| version_code.to_string());
    let size = std::fs::metadata(&path).ok()?.len();
    let sha256 = sha256_file(&path).ok()?;
    Some(ApkInfo {
        path,
        version_code,
        version_name,
        size,
        sha256,
    })
}

fn resolve_apk_path(raw: &FsPath) -> Option<PathBuf> {
    if raw.is_file() {
        return Some(raw.to_path_buf());
    }
    if raw.is_dir() {
        let named = raw.join("app-debug.apk");
        if named.is_file() {
            return Some(named);
        }
        return std::fs::read_dir(raw).ok()?.filter_map(|e| e.ok()).find_map(|e| {
            let p = e.path();
            if p.extension().and_then(|x| x.to_str()) == Some("apk") {
                Some(p)
            } else {
                None
            }
        });
    }
    None
}

fn read_gradle_metadata(apk: &FsPath) -> (Option<i64>, Option<String>) {
    let Some(dir) = apk.parent() else {
        return (None, None);
    };
    match std::fs::read_to_string(dir.join("output-metadata.json")) {
        Ok(text) => parse_gradle_output_metadata(&text),
        Err(_) => (None, None),
    }
}

fn parse_gradle_output_metadata(text: &str) -> (Option<i64>, Option<String>) {
    let v: serde_json::Value = serde_json::from_str(text).unwrap_or(serde_json::Value::Null);
    let el = v
        .get("elements")
        .and_then(|e| e.as_array())
        .and_then(|a| a.first());
    let code = el
        .and_then(|e| e.get("versionCode"))
        .and_then(|n| n.as_i64())
        .or_else(|| v.get("versionCode").and_then(|n| n.as_i64()));
    let name = el
        .and_then(|e| e.get("versionName"))
        .and_then(|n| n.as_str())
        .or_else(|| v.get("versionName").and_then(|n| n.as_str()))
        .map(|s| s.to_string());
    (code, name)
}

fn sha256_file(path: &FsPath) -> std::io::Result<String> {
    use sha2::{Digest, Sha256};
    let mut f = std::fs::File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 32 * 1024];
    loop {
        let n = f.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(format!("{:x}", hasher.finalize()))
}

async fn app_latest(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> Result<Json<serde_json::Value>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    match inspect_apk(app.as_ref()) {
        Some(info) => Ok(Json(serde_json::json!({
            "available": true,
            "versionCode": info.version_code,
            "versionName": info.version_name,
            "sha256": info.sha256,
            "size": info.size,
        }))),
        None => Ok(Json(serde_json::json!({ "available": false }))),
    }
}

async fn app_apk(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> Result<Response, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    let info = inspect_apk(app.as_ref()).ok_or(StatusCode::NOT_FOUND)?;
    let bytes = tokio::fs::read(&info.path)
        .await
        .map_err(|_| StatusCode::NOT_FOUND)?;
    Ok(Response::builder()
        .status(StatusCode::OK)
        .header(header::CONTENT_TYPE, "application/vnd.android.package-archive")
        .header(header::CONTENT_LENGTH, bytes.len().to_string())
        .header(
            header::CONTENT_DISPOSITION,
            "attachment; filename=\"grokback.apk\"",
        )
        .body(Body::from(bytes))
        .unwrap())
}

fn percent_decode(s: &str) -> String {
    let mut out = String::new();
    let b = s.as_bytes();
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'%' && i + 2 < b.len() {
            if let Ok(c) = u8::from_str_radix(std::str::from_utf8(&b[i + 1..i + 3]).unwrap_or(""), 16)
            {
                out.push(c as char);
                i += 3;
                continue;
            }
        }
        out.push(b[i] as char);
        i += 1;
    }
    out
}

fn pairing_payload(app: &App) -> serde_json::Value {
    serde_json::json!({
        "grokback": 1,
        "name": app.host_name,
        "ws": app.pair_ws,
        "secret": app.agent_secret,
        "bridge": app.pair_bridge,
        "bridgeToken": app.token,
    })
}

fn print_pairing_qr(app: &App) {
    let json = pairing_payload(app).to_string();
    match qrcode::QrCode::new(json.as_bytes()) {
        Ok(code) => {
            let image = code
                .render::<qrcode::render::unicode::Dense1x2>()
                .dark_color(qrcode::render::unicode::Dense1x2::Dark)
                .light_color(qrcode::render::unicode::Dense1x2::Light)
                .build();
            eprintln!("scan this QR in Grokback (ACP + bridge in one payload)");
            eprintln!("{image}");
        }
        Err(e) => eprintln!("qr encode failed: {e}"),
    }
    if app.pair_ws.contains("127.0.0.1")
        || app.pair_bridge.contains("127.0.0.1")
        || app.pair_bridge.contains("0.0.0.0")
    {
        eprintln!("warning: pairing URLs are not reachable from a phone — pass --pair-ws / --pair-bridge");
    }
    eprintln!("pair ws:     {}", app.pair_ws);
    eprintln!("pair bridge: {}", app.pair_bridge);
}

pub(crate) fn session_jsonl(app: &App, id: &str) -> Option<PathBuf> {
    let root = app.grok_home.join("sessions");
    WalkDir::new(root)
        .max_depth(4)
        .into_iter()
        .filter_map(|e| e.ok())
        .find(|e| {
            e.file_name() == "updates.jsonl"
                && e.path()
                    .parent()
                    .and_then(|p| p.file_name())
                    .is_some_and(|n| n == id)
        })
        .map(|e| e.into_path())
}

const JSONL_WINDOW: u64 = 384 * 1024;
const JSONL_WINDOW_MAX: u64 = 8 * 1024 * 1024;
const JSONL_LIMIT: usize = 40;

struct JsonlPage {
    start: u64,
    after: u64,
    events: Vec<serde_json::Value>,
}

fn skip_to_line(file: &mut std::fs::File, guessed: u64) -> std::io::Result<u64> {
    if guessed == 0 {
        file.seek(SeekFrom::Start(0))?;
        return Ok(0);
    }
    // Live follow passes the byte after a complete line (or EOF). That is
    // already a line start — do not skip the next record. Only discard a
    // torn line when the cursor landed in the middle of one.
    file.seek(SeekFrom::Start(guessed - 1))?;
    let mut prev = [0u8; 1];
    let n = file.read(&mut prev)?;
    if n == 1 && prev[0] == b'\n' {
        return Ok(guessed);
    }
    let mut buf = [0u8; 1024];
    let mut skipped = 0u64;
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            return Ok(guessed + skipped);
        }
        if let Some(i) = buf[..n].iter().position(|&b| b == b'\n') {
            return Ok(guessed + skipped + i as u64 + 1);
        }
        skipped += n as u64;
    }
}

fn parse_update_lines(complete: &str, start: u64) -> Vec<(u64, u64, serde_json::Value)> {
    let mut pos = start;
    let mut out = Vec::new();
    for line in complete.lines() {
        let end = pos + line.len() as u64 + 1;
        // Tool dumps are multi-MB jsonl rows; skip them so history pages stay
        // small and the phone WS does not get reset mid-read.
        if line.len() <= 256 * 1024 {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(line) {
                let method = v.get("method").and_then(|m| m.as_str()).unwrap_or("");
                if method == "session/update" || method == "_x.ai/session/update" {
                    if let Some(params) = v.get("params") {
                        if is_transcript_params(params) {
                            out.push((pos, end, params.clone()));
                        }
                    }
                }
            }
        }
        pos = end;
    }
    out
}

fn is_transcript_params(params: &serde_json::Value) -> bool {
    let kind = params
        .get("update")
        .and_then(|u| u.get("sessionUpdate"))
        .and_then(|k| k.as_str())
        .unwrap_or("");
    matches!(
        kind,
        "user_message_chunk" | "agent_message_chunk" | "turn_completed" | "plan"
    )
}

fn read_rows(
    file: &mut std::fs::File,
    from: u64,
    to: u64,
) -> std::io::Result<Vec<(u64, u64, serde_json::Value)>> {
    let from = skip_to_line(file, from)?;
    if from >= to {
        return Ok(vec![]);
    }
    file.seek(SeekFrom::Start(from))?;
    let mut buf = vec![0u8; (to.saturating_sub(from)) as usize];
    let n = file.read(&mut buf)?;
    buf.truncate(n);
    let text = String::from_utf8_lossy(&buf);
    let consumed = text.rfind('\n').map(|i| i + 1).unwrap_or(0);
    Ok(parse_update_lines(&text[..consumed], from))
}

fn page_from_rows(mut rows: Vec<(u64, u64, serde_json::Value)>, newest: bool, limit: usize) -> JsonlPage {
    if rows.len() > limit {
        if newest {
            rows = rows.split_off(rows.len() - limit);
        } else {
            rows.truncate(limit);
        }
    }
    let start = rows.first().map(|r| r.0).unwrap_or(0);
    let after = rows.last().map(|r| r.1).unwrap_or(start);
    JsonlPage {
        start,
        after,
        events: rows.into_iter().map(|r| r.2).collect(),
    }
}

fn page_before(
    file: &mut std::fs::File,
    before: u64,
    limit: usize,
) -> std::io::Result<JsonlPage> {
    let mut window = JSONL_WINDOW;
    loop {
        let from = before.saturating_sub(window);
        let rows = read_rows(file, from, before)?;
        let mut page = page_from_rows(rows, true, limit);
        if page.events.len() >= limit {
            return Ok(page);
        }
        if from == 0 || window >= JSONL_WINDOW_MAX || window >= before {
            if page.events.is_empty() {
                page.start = from;
                page.after = before;
            }
            return Ok(page);
        }
        window = window
            .saturating_mul(2)
            .max(window + JSONL_WINDOW)
            .min(JSONL_WINDOW_MAX);
    }
}

pub(crate) fn empty_updates() -> Json<serde_json::Value> {
    Json(serde_json::json!({ "start": 0, "after": 0, "events": [] }))
}

async fn tail_updates(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Query(q): Query<UpdatesQuery>,
) -> Result<Json<serde_json::Value>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    session_updates_page(&app, &id, &q)
}

pub(crate) fn session_updates_page(
    app: &App,
    id: &str,
    q: &UpdatesQuery,
) -> Result<Json<serde_json::Value>, StatusCode> {
    let Some(path) = session_jsonl(app, id) else {
        return Ok(empty_updates());
    };
    let mut file = std::fs::File::open(&path).map_err(|_| StatusCode::NOT_FOUND)?;
    let len = file.metadata().map(|m| m.len()).unwrap_or(0);
    let page = if let Some(tail) = q.tail.filter(|t| *t > 0) {
        let from = len.saturating_sub(tail.max(JSONL_WINDOW));
        let rows = read_rows(&mut file, from, len).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
        let mut p = page_from_rows(rows, true, JSONL_LIMIT);
        p.after = len;
        p
    } else if let Some(before) = q.before.filter(|b| *b > 0) {
        let end = (before as u64).min(len);
        page_before(&mut file, end, JSONL_LIMIT).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
    } else {
        let after = q.after.unwrap_or(-1);
        let start = if after < 0 { len } else { after as u64 };
        if start >= len {
            JsonlPage {
                start: len,
                after: len,
                events: vec![],
            }
        } else {
            let rows = read_rows(&mut file, start, len).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
            page_from_rows(rows, false, 250)
        }
    };
    Ok(Json(serde_json::json!({
        "start": page.start,
        "after": page.after,
        "events": page.events,
    })))
}

async fn pairing_qr(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> Result<Json<serde_json::Value>, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    Ok(Json(pairing_payload(app.as_ref())))
}

async fn pairing_approve(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
) -> Result<StatusCode, StatusCode> {
    require_auth(State(app.clone()), headers).await?;
    Ok(StatusCode::NO_CONTENT)
}

#[tokio::main]
async fn main() {
    let args = Args::parse();
    let cfg_path = discover_config(&args);
    let file = cfg_path
        .as_ref()
        .map(|p| load_file_config(p))
        .unwrap_or_default();
    let settings = merge_settings(args, file);
    let grok = grok_home(settings.grok_home.as_ref());
    let token = load_or_create_token(settings.token.as_deref(), &grok);
    let agent_secret = settings.agent_secret.clone().unwrap_or_default();
    let pair_ws = settings
        .pair_ws
        .clone()
        .unwrap_or_else(|| settings.agent_ws.clone());
    let pair_bridge = settings
        .pair_bridge
        .clone()
        .unwrap_or_else(|| format!("http://{}", settings.bind));
    let artifacts = artifacts_root(settings.artifacts_root.as_ref());
    ensure_domain_dirs(&artifacts);
    let whisper_bin = speech::resolve_bin(settings.whisper_bin.clone());
    let whisper_model = speech::resolve_model(settings.whisper_model.clone(), &grok);
    let piper_bin = speech::resolve_piper_bin(settings.piper_bin.clone());
    let piper_dir = speech::resolve_piper_dir(settings.piper_dir.clone(), &grok);
    let app = Arc::new(App {
        token: token.clone(),
        agent_ws: settings.agent_ws.clone(),
        agent_secret,
        grok_home: grok,
        host_name: settings.host_name.clone(),
        pair_ws,
        pair_bridge,
        artifacts_root: artifacts.clone(),
        apk: settings.apk.clone(),
        apk_version_code: settings.apk_version_code,
        apk_version_name: settings.apk_version_name.clone(),
        whisper_bin,
        whisper_model,
        piper_bin,
        piper_dir,
    });

    let router = Router::new()
        .route("/v1/health", get(health))
        .route("/v1/sessions", get(list_sessions).post(new_session))
        .route("/v1/sessions/{id}", get(get_session))
        .route("/v1/sessions/{id}/attach", post(attach))
        .route("/v1/sessions/{id}/updates", get(tail_updates))
        .route("/v1/sessions/{id}/plan", get(session_plan))
        .route("/v1/workstreams", get(workstreams::list).post(workstreams::create))
        .route("/v1/bots", get(workstreams::list_bots).post(workstreams::create_bot))
        .route(
            "/v1/workstreams/home/bootstrap",
            post(workstreams::bootstrap_home),
        )
        .route("/v1/workstreams/home", get(workstreams::get_home))
        .route(
            "/v1/workstreams/{id}/parallel",
            post(workstreams::parallel),
        )
        .route("/v1/workstreams/{id}/attach", post(workstreams::attach))
        .route("/v1/workstreams/{id}/archive", post(workstreams::archive))
        .route("/v1/workstreams/{id}/activate", post(workstreams::activate))
        .route(
            "/v1/workstreams/{id}/routines",
            get(workstreams::list_routines).post(workstreams::create_routine),
        )
        .route("/v1/routines/due", get(workstreams::due_routines))
        .route("/v1/routines/{rid}/claim", post(workstreams::claim_routine))
        .route(
            "/v1/routines/{rid}/complete",
            post(workstreams::complete_routine),
        )
        .route("/v1/routines/{rid}/pause", post(workstreams::pause_routine))
        .route(
            "/v1/workstreams/{id}/heartbeat",
            post(workstreams::heartbeat),
        )
        .route("/v1/workstreams/{id}/updates", get(workstreams::updates))
        .route(
            "/v1/workstreams/{id}",
            patch(workstreams::patch).get(workstreams::get_one),
        )
        .route("/v1/archives", get(workstreams::archives))
        .route("/v1/knowledge/search", get(knowledge::search_http))
        .route("/v1/knowledge/topics", get(knowledge::topics_http))
        .route("/v1/knowledge/window", get(knowledge::window_http))
        .route("/v1/mcp", get(list_mcp))
        .route(
            "/v1/uploads",
            post(upload).layer(DefaultBodyLimit::max(64 * 1024 * 1024)),
        )
        .route("/v1/artifacts", get(list_artifacts))
        .route("/v1/artifacts/index", get(artifacts_index))
        .route("/v1/artifacts/{id}", get(get_artifact))
        .route("/v1/pairing/qr", get(pairing_qr))
        .route("/v1/pairing/approve", post(pairing_approve))
        .route("/v1/app/latest", get(app_latest))
        .route("/v1/app/apk", get(app_apk))
        .route(
            "/v1/speech/transcribe",
            post(speech::transcribe).layer(DefaultBodyLimit::max(8 * 1024 * 1024)),
        )
        .route(
            "/v1/speech/speak",
            post(speech::speak).layer(DefaultBodyLimit::max(32 * 1024)),
        )
        .with_state(app.clone());

    let listener = tokio::net::TcpListener::bind(settings.bind)
        .await
        .expect("bind");
    if let Some(p) = cfg_path {
        eprintln!("config: {}", p.display());
    }
    eprintln!("grokback-bridge http://{}/v1/health", settings.bind);
    eprintln!("artifacts: {}", artifacts.display());
    match inspect_apk(app.as_ref()) {
        Some(info) => eprintln!(
            "apk: {}  {} ({})  {} bytes",
            info.path.display(),
            info.version_name,
            info.version_code,
            info.size
        ),
        None => eprintln!("apk: (none · pass --apk to enable phone self-update)"),
    }
    if speech::available(app.as_ref()) {
        eprintln!(
            "whisper: {}  {}",
            app.whisper_bin.display(),
            app.whisper_model.display()
        );
    } else {
        eprintln!(
            "whisper: (none · set GROKBACK_WHISPER_BIN + ggml model under ~/.grok/whisper)"
        );
    }
    if speech::piper_available(app.as_ref()) {
        eprintln!(
            "piper: {}  {}",
            app.piper_bin.display(),
            app.piper_dir.display()
        );
    } else {
        eprintln!("piper: (none · set GROKBACK_PIPER_BIN + voices under ~/.grok/piper)");
    }
    print_pairing_qr(app.as_ref());
    let ticker_app = app.clone();
    tokio::spawn(async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_secs(30)).await;
            workstreams::tick(ticker_app.clone()).await;
        }
    });
    axum::serve(listener, router).await.expect("serve");
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn file_config_parses_snake_keys() {
        let c: FileConfig = toml::from_str(
            r#"
bind = "0.0.0.0:7429"
host_name = "ai"
pair_ws = "wss://example.ts.net:8443/ws"
agent_secret = "devsecret"
apk = "/tmp/app-debug.apk"
"#,
        )
        .unwrap();
        assert_eq!(c.host_name.as_deref(), Some("ai"));
        assert_eq!(c.bind.as_deref(), Some("0.0.0.0:7429"));
        assert_eq!(c.apk.as_deref().map(|p| p.to_str().unwrap()), Some("/tmp/app-debug.apk"));
    }

    #[test]
    fn merge_cli_overrides_file() {
        let file = FileConfig {
            host_name: Some("from-file".into()),
            bind: Some("0.0.0.0:7429".into()),
            ..FileConfig::default()
        };
        let args = Args {
            config: None,
            config_positional: None,
            bind: None,
            token: None,
            agent_ws: None,
            agent_secret: None,
            grok_home: None,
            host_name: Some("from-cli".into()),
            pair_ws: None,
            pair_bridge: None,
            artifacts_root: None,
            apk: None,
            apk_version_code: None,
            apk_version_name: None,
            whisper_bin: None,
            whisper_model: None,
            piper_bin: None,
            piper_dir: None,
        };
        let s = merge_settings(args, file);
        assert_eq!(s.host_name, "from-cli");
        assert_eq!(s.bind, "0.0.0.0:7429".parse().unwrap());
    }

    #[test]
    fn kind_is_first_path_segment() {
        assert_eq!(kind_of("kicad/usb/sch.html"), "kicad");
        assert_eq!(kind_of("plots/foo.png"), "plots");
        assert_eq!(kind_of("readme.md"), "readme.md");
    }

    #[test]
    fn mime_covers_console_types() {
        assert_eq!(mime_of(FsPath::new("a.html")), "text/html");
        assert_eq!(mime_of(FsPath::new("a.svg")), "image/svg+xml");
        assert_eq!(mime_of(FsPath::new("a.md")), "text/markdown");
        assert_eq!(mime_of(FsPath::new("a.pdf")), "application/pdf");
        assert_eq!(mime_of(FsPath::new("a.bin")), "application/octet-stream");
    }

    #[test]
    fn content_disposition_is_quoted_ascii() {
        assert_eq!(
            content_disposition(FsPath::new("docs/Tim_Koval_Geotab_Cover.pdf")),
            "attachment; filename=\"Tim_Koval_Geotab_Cover.pdf\""
        );
        assert_eq!(
            content_disposition(FsPath::new("a/resume v2.pdf")),
            "attachment; filename=\"resume_v2.pdf\""
        );
    }

    #[test]
    fn list_previewable_indexes_builds_not_skipped() {
        let root = std::env::temp_dir().join(format!(
            "grokback-art-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(root.join("builds")).unwrap();
        std::fs::create_dir_all(root.join("kicad").join("board")).unwrap();
        std::fs::write(root.join("builds").join("note.md"), "ok").unwrap();
        std::fs::write(root.join("kicad").join("board").join("sch.html"), "<p>").unwrap();
        std::fs::write(root.join("kicad").join("board").join("skip.bin"), [0u8]).unwrap();
        let files = list_previewable(&root);
        std::fs::remove_dir_all(&root).ok();
        let rels: Vec<_> = files.iter().map(|f| f.relative.as_str()).collect();
        assert!(rels.contains(&"builds/note.md"));
        assert!(rels.contains(&"kicad/board/sch.html"));
        assert!(!rels.iter().any(|r| r.ends_with("skip.bin")));
        assert_eq!(
            files.iter().find(|f| f.relative == "builds/note.md").unwrap().kind,
            "builds"
        );
    }

    #[test]
    fn parse_gradle_metadata_reads_version() {
        let json = r#"{
          "elements": [
            {"versionCode": 2, "versionName": "0.2.0", "outputFile": "app-debug.apk"}
          ]
        }"#;
        let (code, name) = parse_gradle_output_metadata(json);
        assert_eq!(code, Some(2));
        assert_eq!(name.as_deref(), Some("0.2.0"));
    }

    fn update_line(tag: &str) -> String {
        format!(
            r#"{{"method":"session/update","params":{{"sessionId":"s","update":{{"sessionUpdate":"user_message_chunk","content":{{"type":"text","text":"{tag}"}}}}}}}}"#
        )
    }

    fn write_jsonl(lines: &[String]) -> (std::fs::File, Vec<u64>) {
        let path = std::env::temp_dir().join(format!(
            "grokback-jsonl-{}-{}.jsonl",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let mut f = std::fs::File::create(&path).unwrap();
        let mut offsets = vec![0u64];
        for line in lines {
            writeln!(f, "{line}").unwrap();
            offsets.push(f.metadata().unwrap().len());
        }
        f.flush().unwrap();
        let file = std::fs::File::open(&path).unwrap();
        let _ = std::fs::remove_file(&path);
        (file, offsets)
    }

    fn event_text(page: &JsonlPage) -> Vec<String> {
        page.events
            .iter()
            .filter_map(|p| {
                p.pointer("/update/content/text")
                    .and_then(|t| t.as_str())
                    .map(|s| s.to_string())
            })
            .collect()
    }

    #[test]
    fn page_before_skips_giant_line() {
        let small_a = update_line("a");
        let giant = update_line(&"x".repeat(500 * 1024));
        let small_b = update_line("b");
        let (mut file, offsets) = write_jsonl(&[small_a, giant, small_b]);
        let before_b = offsets[2];
        let page = page_before(&mut file, before_b, 40).unwrap();
        assert!(
            !page.events.is_empty(),
            "older page must not go empty across a giant jsonl line"
        );
        assert!(page.start < before_b);
    }

    #[test]
    fn follow_from_line_boundary_keeps_next_user() {
        let a = update_line("hist");
        let b = update_line("live-user");
        let c = update_line("live-grok");
        let (mut file, offsets) = write_jsonl(&[a, b, c]);
        // offsets[1] is the byte after `hist` — live follow cursor after attach.
        let rows = read_rows(&mut file, offsets[1], offsets[3]).unwrap();
        let page = page_from_rows(rows, false, 250);
        assert_eq!(event_text(&page), vec!["live-user", "live-grok"]);
    }

    #[test]
    fn mid_line_cursor_still_skips_torn_record() {
        let a = update_line("keep");
        let b = update_line("drop-partial");
        let c = update_line("next");
        let (mut file, offsets) = write_jsonl(&[a, b, c]);
        let mid = offsets[1] + 8; // inside the second line
        let rows = read_rows(&mut file, mid, offsets[3]).unwrap();
        let page = page_from_rows(rows, false, 250);
        assert_eq!(event_text(&page), vec!["next"]);
    }

    #[test]
    fn upload_filename_strips_paths() {
        assert_eq!(safe_filename("../../etc/passwd"), "passwd");
        assert_eq!(safe_filename("my photo!.jpg"), "my_photo_.jpg");
        assert_eq!(safe_filename(""), "file");
    }

    #[test]
    fn bridge_token_persists_on_disk() {
        let dir = std::env::temp_dir().join(format!("gb-token-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let a = load_or_create_token(None, &dir);
        let b = load_or_create_token(None, &dir);
        assert_eq!(a, b);
        assert_eq!(load_or_create_token(Some("fixed"), &dir), "fixed");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn parse_mcp_servers_from_grok_toml() {
        let toml = r#"
[mcp_servers.playwright]
command = "npx"
enabled = false
[mcp_servers.browser]
command = "npx"
[mcp_servers.remote]
url = "https://example/mcp"
"#;
        let rows = parse_mcp_servers(toml);
        assert_eq!(rows.len(), 3);
        assert_eq!(rows[0]["name"], "browser");
        assert_eq!(rows[0]["enabled"], true);
        assert_eq!(rows[1]["name"], "playwright");
        assert_eq!(rows[1]["enabled"], false);
        assert_eq!(rows[2]["url"], "https://example/mcp");
    }
}


