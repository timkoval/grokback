//! Knowledge plane: inbox writes, topic files, capped retrieval.
//! Design: workstreams-global-knowledge PR6.
//! Does not dump `updates.jsonl` or grok.com export chats into the window.

use crate::workstreams;
use crate::App;
use axum::extract::{Query, State};
use axum::http::{HeaderMap, StatusCode};
use axum::Json;
use chrono::{SecondsFormat, Utc};
use fs2::FileExt;
use serde::Deserialize;
use serde_json::json;
use std::collections::BTreeSet;
use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::path::{Path as FsPath, PathBuf};
use std::sync::Arc;
use std::time::UNIX_EPOCH;

pub const MEMORY_EXCERPT: usize = 2048;
pub const TOPIC_BYTES: usize = 4096;
pub const FTS_K: usize = 5;
pub const FTS_HIT: usize = 512;
pub const TOTAL: usize = 8192;
pub const JACCARD_BEST: f64 = 0.4;
pub const JACCARD_MARGIN: f64 = 0.1;
pub const STALE_SECS: i64 = 15 * 60;
const MARK_START: &str = "<!-- grokback-knowledge:start -->";
const MARK_END: &str = "<!-- grokback-knowledge:end -->";

#[derive(Debug, Clone)]
pub struct TopicDoc {
    pub id: String,
    pub title: String,
    pub aliases: Vec<String>,
    pub path: PathBuf,
    pub body: String,
    pub scope: String,
}

#[derive(Debug, Clone)]
pub struct KnowledgeHit {
    pub path: String,
    pub title: String,
    pub snippet: String,
    pub score: f64,
}

#[derive(Debug, Clone)]
pub struct KnowledgeWindow {
    pub topic_id: Option<String>,
    pub topic_label: Option<String>,
    pub switched: bool,
    pub block: String,
    pub hits: Vec<KnowledgeHit>,
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeQuery {
    pub q: Option<String>,
    pub cwd: Option<String>,
    pub topic_id: Option<String>,
    pub limit: Option<usize>,
}

pub fn artifacts_home() -> PathBuf {
    crate::dirs_home().join("agent-artifacts")
}

fn shared_memory(root: &FsPath) -> PathBuf {
    root.join("shared").join("memory")
}

fn local_memory(root: &FsPath) -> PathBuf {
    root.join("local").join("memory")
}

fn project_dir(root: &FsPath, slug: &str) -> PathBuf {
    local_memory(root).join("workspace").join(slug)
}

pub fn ensure_layout(root: &FsPath, cwd: Option<&str>) {
    let _ = fs::create_dir_all(shared_memory(root).join("topics"));
    let _ = fs::create_dir_all(local_memory(root).join("index"));
    if let Some(c) = cwd {
        let slug = workstreams::project_slug(c);
        let proj = project_dir(root, &slug);
        let _ = fs::create_dir_all(proj.join("topics"));
        let _ = fs::create_dir_all(proj.join("observations").join("_inbox"));
        let cwd_p = FsPath::new(c);
        let _ = fs::create_dir_all(cwd_p.join("topics"));
        let _ = fs::create_dir_all(cwd_p.join("observations").join("_inbox"));
    }
}

fn lock_path(root: &FsPath) -> PathBuf {
    local_memory(root).join("index").join("knowledge.lock")
}

fn manifest_path(root: &FsPath) -> PathBuf {
    local_memory(root).join("index").join("manifest.json")
}

fn newest_inbox_mtime(root: &FsPath, cwd: Option<&str>) -> Option<i64> {
    inbox_dirs(root, cwd)
        .into_iter()
        .filter_map(|d| newest_in_dir(&d))
        .max()
}

fn newest_in_dir(dir: &FsPath) -> Option<i64> {
    let rd = fs::read_dir(dir).ok()?;
    rd.filter_map(|e| e.ok())
        .filter_map(|e| e.metadata().ok()?.modified().ok())
        .filter_map(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs() as i64)
        .max()
}

fn manifest_mtime(root: &FsPath) -> Option<i64> {
    fs::metadata(manifest_path(root))
        .ok()?
        .modified()
        .ok()?
        .duration_since(UNIX_EPOCH)
        .ok()
        .map(|d| d.as_secs() as i64)
}

fn inbox_dirs(root: &FsPath, cwd: Option<&str>) -> Vec<PathBuf> {
    let mut out = Vec::new();
    if let Some(c) = cwd {
        let slug = workstreams::project_slug(c);
        out.push(project_dir(root, &slug).join("observations").join("_inbox"));
        out.push(FsPath::new(c).join("observations").join("_inbox"));
    }
    out
}

fn topic_dirs(root: &FsPath, cwd: Option<&str>) -> Vec<(String, PathBuf)> {
    let mut out = vec![("global".into(), shared_memory(root).join("topics"))];
    if let Some(c) = cwd {
        let slug = workstreams::project_slug(c);
        out.push(("project".into(), project_dir(root, &slug).join("topics")));
        out.push(("cwd".into(), FsPath::new(c).join("topics")));
    }
    out
}

const STOP: &[&str] = &[
    "the", "and", "for", "are", "but", "not", "you", "was", "with", "this", "that", "from",
    "have", "has", "how", "what", "when", "who", "why", "can", "please", "explain",
];

pub fn tokenize(s: &str) -> BTreeSet<String> {
    s.to_lowercase()
        .split(|c: char| !c.is_ascii_alphanumeric())
        .filter(|w| w.len() >= 3 && !STOP.contains(w))
        .map(|w| w.to_string())
        .collect()
}

pub fn jaccard(a: &BTreeSet<String>, b: &BTreeSet<String>) -> f64 {
    if a.is_empty() || b.is_empty() {
        return 0.0;
    }
    let inter = a.intersection(b).count() as f64;
    let union = a.union(b).count() as f64;
    if union == 0.0 {
        0.0
    } else {
        inter / union
    }
}

fn parse_topic_file(path: &FsPath, scope: &str) -> Option<TopicDoc> {
    let text = fs::read_to_string(path).ok()?;
    let stem = path.file_stem()?.to_str()?.to_string();
    let (title, aliases, body) = parse_frontmatter(&text, &stem);
    Some(TopicDoc {
        id: stem,
        title,
        aliases,
        path: path.to_path_buf(),
        body,
        scope: scope.to_string(),
    })
}

fn parse_frontmatter(text: &str, fallback: &str) -> (String, Vec<String>, String) {
    let t = text.trim_start();
    if !t.starts_with("---") {
        let title = t.lines().find(|l| !l.trim().is_empty()).unwrap_or(fallback);
        let title = title.trim_start_matches('#').trim().to_string();
        return (if title.is_empty() { fallback.into() } else { title }, Vec::new(), text.to_string());
    }
    let rest = &t[3..];
    let Some(end) = rest.find("\n---") else {
        return (fallback.into(), Vec::new(), text.to_string());
    };
    let fm = &rest[..end];
    let body = rest[end + 4..].trim_start().to_string();
    let mut title = fallback.to_string();
    let mut aliases = Vec::new();
    for line in fm.lines() {
        let line = line.trim();
        if let Some(v) = line.strip_prefix("title:") {
            let v = v.trim().trim_matches('"').trim_matches('\'').to_string();
            if !v.is_empty() {
                title = v;
            }
        } else if let Some(v) = line.strip_prefix("aliases:") {
            let v = v.trim();
            if v.starts_with('[') {
                aliases.extend(
                    v.trim_matches(|c| c == '[' || c == ']')
                        .split(',')
                        .map(|s| s.trim().trim_matches('"').trim_matches('\'').to_string())
                        .filter(|s| !s.is_empty()),
                );
            }
        }
    }
    (title, aliases, body)
}

pub fn load_topics(root: &FsPath, cwd: Option<&str>) -> Vec<TopicDoc> {
    let mut docs = Vec::new();
    for (scope, dir) in topic_dirs(root, cwd) {
        let Ok(rd) = fs::read_dir(&dir) else { continue };
        for e in rd.filter_map(|e| e.ok()) {
            let p = e.path();
            if p.extension().and_then(|x| x.to_str()) != Some("md") {
                continue;
            }
            if let Some(doc) = parse_topic_file(&p, &scope) {
                docs.push(doc);
            }
        }
    }
    docs
}

pub fn classify(prompt: &str, topics: &[TopicDoc]) -> Option<(String, String, f64)> {
    let q = tokenize(prompt);
    if q.is_empty() || topics.is_empty() {
        return None;
    }
    let mut scored: Vec<(f64, &TopicDoc)> = topics
        .iter()
        .map(|t| {
            let mut bag = tokenize(&t.title);
            bag.extend(tokenize(&t.id));
            for a in &t.aliases {
                bag.extend(tokenize(a));
            }
            (jaccard(&q, &bag), t)
        })
        .collect();
    scored.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
    let best = scored.first()?;
    let second = scored.get(1).map(|s| s.0).unwrap_or(0.0);
    if best.0 >= JACCARD_BEST && best.0 - second >= JACCARD_MARGIN {
        Some((best.1.id.clone(), best.1.title.clone(), best.0))
    } else {
        None
    }
}

fn collect_markdown(root: &FsPath, cwd: Option<&str>) -> Vec<(String, String, String)> {
    let mut files: Vec<PathBuf> = Vec::new();
    files.push(shared_memory(root).join("MEMORY.md"));
    files.push(shared_memory(root).join("identity.md"));
    files.push(local_memory(root).join("profile.md"));
    for (_, d) in topic_dirs(root, cwd) {
        if let Ok(rd) = fs::read_dir(d) {
            files.extend(rd.filter_map(|e| e.ok()).map(|e| e.path()).filter(|p| {
                p.extension().and_then(|x| x.to_str()) == Some("md")
            }));
        }
    }
    if let Some(c) = cwd {
        let slug = workstreams::project_slug(c);
        files.push(project_dir(root, &slug).join("patterns.md"));
        for d in inbox_dirs(root, cwd) {
            if let Ok(rd) = fs::read_dir(d) {
                files.extend(rd.filter_map(|e| e.ok()).map(|e| e.path()).filter(|p| {
                    p.extension().and_then(|x| x.to_str()) == Some("md")
                }));
            }
        }
    }
    let mut out = Vec::new();
    for p in files {
        let Ok(text) = fs::read_to_string(&p) else { continue };
        if text.trim().is_empty() {
            continue;
        }
        let title = p
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or("doc")
            .to_string();
        out.push((p.to_string_lossy().to_string(), title, text));
    }
    out
}

pub fn search(root: &FsPath, cwd: Option<&str>, q: &str, limit: usize) -> Vec<KnowledgeHit> {
    let query = tokenize(q);
    if query.is_empty() {
        return Vec::new();
    }
    let mut scored: Vec<KnowledgeHit> = collect_markdown(root, cwd)
        .into_iter()
        .filter_map(|(path, title, text)| {
            let bag = tokenize(&format!("{title}\n{text}"));
            let score = jaccard(&query, &bag);
            if score <= 0.0 {
                return None;
            }
            let snippet = clip(&plain(&text), FTS_HIT);
            Some(KnowledgeHit {
                path,
                title,
                snippet,
                score,
            })
        })
        .collect();
    scored.sort_by(|a, b| b.score.partial_cmp(&a.score).unwrap_or(std::cmp::Ordering::Equal));
    scored.truncate(limit.min(FTS_K).max(1));
    scored
}

fn plain(s: &str) -> String {
    s.replace(MARK_START, "").replace(MARK_END, "")
}

fn clip(s: &str, n: usize) -> String {
    let t = s.trim();
    if t.len() <= n {
        return t.to_string();
    }
    let mut end = n;
    while end > 0 && !t.is_char_boundary(end) {
        end -= 1;
    }
    format!("{}…", &t[..end])
}

fn take_bytes(s: &str, n: usize) -> String {
    clip(s, n).trim_end_matches('…').to_string()
}

pub fn build_window(
    root: &FsPath,
    cwd: Option<&str>,
    prompt: &str,
    current_topic: Option<&str>,
) -> KnowledgeWindow {
    let topics = load_topics(root, cwd);
    let classified = classify(prompt, &topics);
    let (topic_id, topic_label, switched) = match (&classified, current_topic) {
        (Some((id, label, _)), Some(cur)) => {
            let sw = id != cur;
            (Some(id.clone()), Some(label.clone()), sw)
        }
        (Some((id, label, _)), None) => (Some(id.clone()), Some(label.clone()), true),
        (None, Some(cur)) => {
            let label = topics
                .iter()
                .find(|t| t.id == cur)
                .map(|t| t.title.clone())
                .unwrap_or_else(|| cur.to_string());
            (Some(cur.to_string()), Some(label), false)
        }
        (None, None) => (None, None, false),
    };

    let mut parts: Vec<String> = Vec::new();
    let mut used = 0usize;

    let memory = fs::read_to_string(shared_memory(root).join("MEMORY.md")).unwrap_or_default();
    if !memory.trim().is_empty() {
        let chunk = take_bytes(&plain(&memory), MEMORY_EXCERPT);
        used += chunk.len();
        parts.push(format!("## MEMORY.md\n{chunk}"));
    }

    if let Some(id) = topic_id.as_deref() {
        if let Some(doc) = topics.iter().find(|t| t.id == id) {
            let room = TOTAL.saturating_sub(used).min(TOPIC_BYTES);
            let chunk = take_bytes(&doc.body, room);
            used += chunk.len();
            parts.push(format!("## topic {id}\n{chunk}"));
        }
    }

    let hits = if prompt.trim().is_empty() {
        Vec::new()
    } else {
        search(root, cwd, prompt, FTS_K)
    };
    for h in &hits {
        if used >= TOTAL {
            break;
        }
        let room = TOTAL.saturating_sub(used).min(FTS_HIT);
        let snip = take_bytes(&h.snippet, room);
        used += snip.len();
        parts.push(format!("## hit {}\n{snip}", h.title));
    }

    let mut block = parts.join("\n\n");
    if block.len() > TOTAL {
        block = take_bytes(&block, TOTAL);
    }

    KnowledgeWindow {
        topic_id,
        topic_label,
        switched,
        block,
        hits,
    }
}

pub fn maybe_consolidate(root: &FsPath, cwd: Option<&str>) {
    ensure_layout(root, cwd);
    let _ = fs::create_dir_all(local_memory(root).join("index"));
    let lock_p = lock_path(root);
    let Ok(lock) = OpenOptions::new()
        .create(true)
        .read(true)
        .write(true)
        .open(&lock_p)
    else {
        return;
    };
    if lock.lock_exclusive().is_err() {
        return;
    }
    let inbox_m = newest_inbox_mtime(root, cwd).unwrap_or(0);
    let man_m = manifest_mtime(root).unwrap_or(0);
    if inbox_m == 0 || inbox_m <= man_m + STALE_SECS {
        let _ = lock.unlock();
        return;
    }
    let bullets = collect_inbox_bullets(root, cwd);
    patch_memory_generated(root, &bullets);
    if let Some(c) = cwd {
        let slug = workstreams::project_slug(c);
        patch_project_manifest(&project_dir(root, &slug).join("patterns.md"), &bullets);
    }
    let man = json!({
        "generatedAt": Utc::now().to_rfc3339_opts(SecondsFormat::Secs, true),
        "inboxMtime": inbox_m,
        "bullets": bullets.len(),
    });
    let _ = atomic_write(&manifest_path(root), &format!("{man}\n"));
    let _ = lock.unlock();
}

fn collect_inbox_bullets(root: &FsPath, cwd: Option<&str>) -> Vec<String> {
    let mut bullets = Vec::new();
    for d in inbox_dirs(root, cwd) {
        let Ok(rd) = fs::read_dir(d) else { continue };
        for e in rd.filter_map(|e| e.ok()) {
            let p = e.path();
            if p.extension().and_then(|x| x.to_str()) != Some("md") {
                continue;
            }
            let Ok(text) = fs::read_to_string(&p) else { continue };
            let line = text
                .lines()
                .find(|l| !l.trim().is_empty() && !l.trim().starts_with("---") && !l.contains(':'))
                .or_else(|| text.lines().find(|l| !l.trim().is_empty()))
                .unwrap_or("")
                .trim();
            if line.is_empty() {
                continue;
            }
            bullets.push(format!("- [{}] {}", p.file_stem().and_then(|s| s.to_str()).unwrap_or("obs"), clip(line, 160)));
        }
    }
    bullets
}

fn patch_memory_generated(root: &FsPath, bullets: &[String]) {
    let path = shared_memory(root).join("MEMORY.md");
    let existing = fs::read_to_string(&path).unwrap_or_default();
    let generated = if bullets.is_empty() {
        String::new()
    } else {
        format!(
            "{MARK_START}\n## Inbox (generated, do not hand-edit)\n\n{}\n{MARK_END}\n",
            bullets.join("\n")
        )
    };
    let new = splice_generated(&existing, &generated);
    if new != existing {
        let _ = atomic_write(&path, &new);
    }
}

fn patch_project_manifest(path: &FsPath, bullets: &[String]) {
    let existing = fs::read_to_string(path).unwrap_or_default();
    let generated = if bullets.is_empty() {
        String::new()
    } else {
        format!(
            "{MARK_START}\n## Inbox (generated)\n\n{}\n{MARK_END}\n",
            bullets.join("\n")
        )
    };
    let new = splice_generated(&existing, &generated);
    if new != existing {
        if let Some(parent) = path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        let _ = atomic_write(path, &new);
    }
}

fn splice_generated(existing: &str, generated: &str) -> String {
    if let (Some(a), Some(b)) = (existing.find(MARK_START), existing.find(MARK_END)) {
        let end = b + MARK_END.len();
        let mut out = String::new();
        out.push_str(&existing[..a]);
        out.push_str(generated);
        out.push_str(&existing[end..].trim_start_matches('\n'));
        if !out.ends_with('\n') {
            out.push('\n');
        }
        return out;
    }
    if generated.is_empty() {
        return existing.to_string();
    }
    let mut out = existing.trim_end().to_string();
    if !out.is_empty() {
        out.push_str("\n\n");
    }
    out.push_str(generated);
    if !out.ends_with('\n') {
        out.push('\n');
    }
    out
}

fn atomic_write(path: &FsPath, body: &str) -> std::io::Result<()> {
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let tmp = path.with_extension("tmp");
    {
        let mut f = File::create(&tmp)?;
        f.write_all(body.as_bytes())?;
        f.sync_all()?;
    }
    fs::rename(tmp, path)
}

fn knowledge_root(app: &App) -> PathBuf {
    app.artifacts_root
        .parent()
        .and_then(|p| p.parent()) // local/artifacts → local → agent-artifacts
        .filter(|p| p.join("shared").join("memory").is_dir() || p.join("local").is_dir())
        .map(|p| p.to_path_buf())
        .unwrap_or_else(artifacts_home)
}

pub async fn search_http(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<KnowledgeQuery>,
) -> Result<Json<serde_json::Value>, StatusCode> {
    crate::require_auth(State(app.clone()), headers).await?;
    let root = knowledge_root(&app);
    let cwd = q.cwd.as_deref();
    maybe_consolidate(&root, cwd);
    let limit = q.limit.unwrap_or(FTS_K).min(20);
    let needle = q.q.as_deref().unwrap_or("");
    let hits = search(&root, cwd, needle, limit);
    Ok(Json(json!({
        "hits": hits.iter().map(|h| json!({
            "path": h.path,
            "title": h.title,
            "snippet": h.snippet,
            "score": h.score,
        })).collect::<Vec<_>>(),
    })))
}

pub async fn topics_http(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<KnowledgeQuery>,
) -> Result<Json<serde_json::Value>, StatusCode> {
    crate::require_auth(State(app.clone()), headers).await?;
    let root = knowledge_root(&app);
    let cwd = q.cwd.as_deref();
    ensure_layout(&root, cwd);
    let topics = load_topics(&root, cwd);
    Ok(Json(json!({
        "topics": topics.iter().map(|t| json!({
            "id": t.id,
            "title": t.title,
            "aliases": t.aliases,
            "scope": t.scope,
            "path": t.path.to_string_lossy(),
        })).collect::<Vec<_>>(),
    })))
}

pub async fn window_http(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<KnowledgeQuery>,
) -> Result<Json<serde_json::Value>, StatusCode> {
    crate::require_auth(State(app.clone()), headers).await?;
    let root = knowledge_root(&app);
    let cwd = q.cwd.as_deref();
    maybe_consolidate(&root, cwd);
    let win = build_window(&root, cwd, q.q.as_deref().unwrap_or(""), q.topic_id.as_deref());
    Ok(Json(json!({
        "topicId": win.topic_id,
        "topicLabel": win.topic_label,
        "switched": win.switched,
        "block": win.block,
        "hits": win.hits.iter().map(|h| json!({
            "path": h.path,
            "title": h.title,
            "snippet": h.snippet,
            "score": h.score,
        })).collect::<Vec<_>>(),
    })))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn tmp() -> PathBuf {
        std::env::temp_dir().join(format!(
            "grokback-know-{}-{}",
            std::process::id(),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ))
    }

    fn write(p: &FsPath, s: &str) {
        fs::create_dir_all(p.parent().unwrap()).unwrap();
        fs::write(p, s).unwrap();
    }

    #[test]
    fn jaccard_requires_best_and_margin() {
        let topics = vec![
            TopicDoc {
                id: "bridge-api".into(),
                title: "bridge API".into(),
                aliases: vec!["workstreams".into(), "catalog".into()],
                path: PathBuf::from("bridge-api.md"),
                body: "http catalog".into(),
                scope: "global".into(),
            },
            TopicDoc {
                id: "pairing".into(),
                title: "pairing QR".into(),
                aliases: vec!["qr".into(), "token".into()],
                path: PathBuf::from("pairing.md"),
                body: "scan qr".into(),
                scope: "global".into(),
            },
        ];
        let hit = classify("please explain the workstreams catalog on the bridge", &topics);
        assert!(hit.is_some());
        assert_eq!(hit.unwrap().0, "bridge-api");
        let miss = classify("hello there today", &topics);
        assert!(miss.is_none());
    }

    #[test]
    fn window_respects_total_budget() {
        let root = tmp();
        let cwd = root.join("proj");
        fs::create_dir_all(&cwd).unwrap();
        write(
            &shared_memory(&root).join("MEMORY.md"),
            &"m".repeat(8000),
        );
        write(
            &shared_memory(&root).join("topics").join("bridge-api.md"),
            "---\ntitle: bridge API\naliases: [workstreams, catalog]\n---\n",
        );
        let body = "t".repeat(9000);
        let p = shared_memory(&root).join("topics").join("bridge-api.md");
        let mut t = fs::read_to_string(&p).unwrap();
        t.push_str(&body);
        fs::write(&p, t).unwrap();
        let win = build_window(&root, Some(cwd.to_str().unwrap()), "workstreams catalog bridge", None);
        assert!(win.block.len() <= TOTAL);
        assert_eq!(win.topic_id.as_deref(), Some("bridge-api"));
        assert!(win.switched);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn consolidator_preserves_hand_memory() {
        let root = tmp();
        let cwd = "/tmp";
        write(
            &shared_memory(&root).join("MEMORY.md"),
            "# Agent Memory\n\nKeep this curated line.\n",
        );
        let inbox = project_dir(&root, &workstreams::project_slug(cwd))
            .join("observations")
            .join("_inbox")
            .join("01obs.md");
        write(&inbox, "QR payload includes url and secret.\n");
        // Force stale: backdate manifest absence and pretend inbox is old enough
        // maybe_consolidate requires inbox_m > man_m + 15min. man missing => 0, inbox now >> 15min? 
        // inbox mtime is now, man 0,  now > 15min? now is ~1.7e9, yes.
        maybe_consolidate(&root, Some(cwd));
        let mem = fs::read_to_string(shared_memory(&root).join("MEMORY.md")).unwrap();
        assert!(mem.contains("Keep this curated line."));
        assert!(mem.contains(MARK_START));
        assert!(mem.contains("QR payload"));
        maybe_consolidate(&root, Some(cwd));
        let mem2 = fs::read_to_string(shared_memory(&root).join("MEMORY.md")).unwrap();
        assert_eq!(mem.matches(MARK_START).count(), mem2.matches(MARK_START).count());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn tokenize_drops_short_words() {
        let t = tokenize("I am on the QR pairing token");
        assert!(t.contains("pairing"));
        assert!(t.contains("token"));
        assert!(!t.contains("the"));
        assert!(!t.contains("am"));
    }
}
