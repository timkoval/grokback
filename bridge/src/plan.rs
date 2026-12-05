//! Session todos (`plan.json` / ACP `plan` updates) and plan-mode `plan.md`.

use serde::Serialize;
use serde_json::Value;
use std::fs;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

const JSONL_SCAN: u64 = 16 * 1024 * 1024;
const LINE_CAP: usize = 256 * 1024;
const PLAN_MD_CAP: usize = 256 * 1024;

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PlanTodo {
    pub content: String,
    pub status: String,
    pub priority: String,
}

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PlanSnapshot {
    pub todos: Vec<PlanTodo>,
    pub todos_source: String,
    pub plan_md: String,
    pub plan_mode: String,
}

pub fn snapshot(session_dir: &Path) -> PlanSnapshot {
    let from_file = todos_from_plan_json_path(&session_dir.join("plan.json"));
    let from_jsonl = last_plan_from_jsonl(&session_dir.join("updates.jsonl"));
    let (todos, todos_source) = if !from_file.is_empty() {
        (from_file, "plan.json".to_string())
    } else if !from_jsonl.is_empty() {
        (from_jsonl, "jsonl".to_string())
    } else {
        (Vec::new(), String::new())
    };
    PlanSnapshot {
        todos,
        todos_source,
        plan_md: read_plan_md(&session_dir.join("plan.md")),
        plan_mode: plan_mode_label(&session_dir.join("plan_mode.json")),
    }
}

fn read_plan_md(path: &Path) -> String {
    let Ok(bytes) = fs::read(path) else {
        return String::new();
    };
    let cut = bytes.len().min(PLAN_MD_CAP);
    String::from_utf8_lossy(&bytes[..cut]).into_owned()
}

fn plan_mode_label(path: &Path) -> String {
    let Ok(text) = fs::read_to_string(path) else {
        return String::new();
    };
    serde_json::from_str::<Value>(&text)
        .ok()
        .and_then(|v| v.get("state")?.as_str().map(|s| s.to_ascii_lowercase()))
        .unwrap_or_default()
}

fn todos_from_plan_json_path(path: &Path) -> Vec<PlanTodo> {
    let Ok(text) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let Ok(v) = serde_json::from_str::<Value>(&text) else {
        return Vec::new();
    };
    todos_from_plan_json(&v)
}

pub fn todos_from_plan_json(v: &Value) -> Vec<PlanTodo> {
    let Some(todos) = v.get("todos") else {
        return Vec::new();
    };
    if let Some(arr) = todos.as_array() {
        return arr.iter().filter_map(todo_from_value).collect();
    }
    if let Some(obj) = todos.as_object() {
        return obj.values().filter_map(todo_from_value).collect();
    }
    Vec::new()
}

fn todo_from_value(v: &Value) -> Option<PlanTodo> {
    let content = v
        .get("content")
        .and_then(|c| c.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    if content.is_empty() {
        return None;
    }
    Some(PlanTodo {
        status: v
            .get("status")
            .and_then(|s| s.as_str())
            .unwrap_or("pending")
            .to_string(),
        priority: v
            .get("priority")
            .and_then(|s| s.as_str())
            .unwrap_or("")
            .to_string(),
        content,
    })
}

pub fn todos_from_acp_plan(update: &Value) -> Vec<PlanTodo> {
    let Some(entries) = update.get("entries").and_then(|e| e.as_array()) else {
        return Vec::new();
    };
    entries.iter().filter_map(todo_from_value).collect()
}

pub fn last_plan_from_jsonl(path: &Path) -> Vec<PlanTodo> {
    let Ok(mut file) = fs::File::open(path) else {
        return Vec::new();
    };
    let Ok(meta) = file.metadata() else {
        return Vec::new();
    };
    let size = meta.len();
    if size == 0 {
        return Vec::new();
    }
    let guessed = size.saturating_sub(JSONL_SCAN);
    let start = skip_to_line(&mut file, guessed).unwrap_or(guessed);
    if file.seek(SeekFrom::Start(start)).is_err() {
        return Vec::new();
    }
    let mut buf = Vec::new();
    if file.read_to_end(&mut buf).is_err() {
        return Vec::new();
    }
    let text = String::from_utf8_lossy(&buf);
    let mut last = Vec::new();
    for line in text.lines() {
        if line.len() > LINE_CAP {
            continue;
        }
        let Ok(v) = serde_json::from_str::<Value>(line) else {
            continue;
        };
        let method = v.get("method").and_then(|m| m.as_str()).unwrap_or("");
        if method != "session/update" && method != "_x.ai/session/update" {
            continue;
        }
        let Some(update) = v.pointer("/params/update") else {
            continue;
        };
        if update.get("sessionUpdate").and_then(|k| k.as_str()) != Some("plan") {
            continue;
        }
        last = todos_from_acp_plan(update);
    }
    last
}

fn skip_to_line(file: &mut fs::File, guessed: u64) -> std::io::Result<u64> {
    if guessed == 0 {
        file.seek(SeekFrom::Start(0))?;
        return Ok(0);
    }
    file.seek(SeekFrom::Start(guessed.saturating_sub(1)))?;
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

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn plan_json_object_todos() {
        let v = serde_json::json!({
            "todos": {
                "a": {"content": "one", "status": "completed", "priority": "high"},
                "b": {"content": "two", "status": "pending", "priority": "medium"}
            }
        });
        let todos = todos_from_plan_json(&v);
        assert_eq!(todos.len(), 2);
        assert_eq!(todos[0].content, "one");
        assert_eq!(todos[1].status, "pending");
    }

    #[test]
    fn empty_plan_json_is_empty() {
        let v = serde_json::json!({"todos": {}});
        assert!(todos_from_plan_json(&v).is_empty());
    }

    #[test]
    fn snapshot_prefers_plan_json_then_jsonl_and_reads_plan_md() {
        let dir = std::env::temp_dir().join(format!("grokback-plan-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        fs::write(dir.join("plan.json"), r#"{"todos":{}}"#).unwrap();
        fs::write(dir.join("plan.md"), "# ship it\n\n- do the thing\n").unwrap();
        fs::write(
            dir.join("plan_mode.json"),
            r#"{"state":"Inactive","was_previously_active":true,"reminder_count":0,"pending_exit_reminder":false}"#,
        )
        .unwrap();
        let mut jsonl = fs::File::create(dir.join("updates.jsonl")).unwrap();
        writeln!(
            jsonl,
            r#"{{"method":"session/update","params":{{"sessionId":"s","update":{{"sessionUpdate":"agent_message_chunk","content":{{"type":"text","text":"hi"}}}}}}}}"#
        )
        .unwrap();
        writeln!(
            jsonl,
            r#"{{"method":"session/update","params":{{"sessionId":"s","update":{{"sessionUpdate":"plan","entries":[{{"content":"Explore SPEC","priority":"medium","status":"in_progress"}},{{"content":"Write doc","priority":"medium","status":"pending"}}]}}}}}}"#
        )
        .unwrap();
        drop(jsonl);

        let snap = snapshot(&dir);
        assert_eq!(snap.todos_source, "jsonl");
        assert_eq!(snap.todos.len(), 2);
        assert_eq!(snap.todos[0].content, "Explore SPEC");
        assert_eq!(snap.todos[0].status, "in_progress");
        assert!(snap.plan_md.starts_with("# ship it"));
        assert_eq!(snap.plan_mode, "inactive");

        fs::write(
            dir.join("plan.json"),
            r#"{"todos":{"x":{"content":"live item","status":"pending","priority":"low"}}}"#,
        )
        .unwrap();
        let live = snapshot(&dir);
        assert_eq!(live.todos_source, "plan.json");
        assert_eq!(live.todos[0].content, "live item");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn last_plan_in_jsonl_wins() {
        let dir = std::env::temp_dir().join(format!("grokback-plan-last-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let mut jsonl = fs::File::create(dir.join("updates.jsonl")).unwrap();
        writeln!(
            jsonl,
            r#"{{"method":"session/update","params":{{"update":{{"sessionUpdate":"plan","entries":[{{"content":"old","status":"pending"}}]}}}}}}"#
        )
        .unwrap();
        writeln!(
            jsonl,
            r#"{{"method":"session/update","params":{{"update":{{"sessionUpdate":"plan","entries":[{{"content":"new","status":"completed"}}]}}}}}}"#
        )
        .unwrap();
        drop(jsonl);
        let todos = last_plan_from_jsonl(&dir.join("updates.jsonl"));
        assert_eq!(todos.len(), 1);
        assert_eq!(todos[0].content, "new");
        assert_eq!(todos[0].status, "completed");
        let _ = fs::remove_dir_all(&dir);
    }
}
