use serde_json::Value;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    User,
    Assistant,
    System,
}

#[derive(Debug, Clone)]
pub struct Item {
    pub id: String,
    pub session_id: String,
    pub kind: Kind,
    pub text: String,
}

pub fn hidden_user_echo(text: &str) -> bool {
    let t = text.trim_start();
    t.starts_with("<system-reminder>")
        || t.contains("<grokback-knowledge>")
        || t.contains("<monitor-event")
        || t.starts_with("---")
}

pub fn chunk_text(update: &Value) -> Option<String> {
    if let Some(c) = update.get("content") {
        if let Some(s) = c.as_str() {
            return Some(s.to_string());
        }
        if let Some(t) = c.get("text").and_then(|v| v.as_str()) {
            return Some(t.to_string());
        }
    }
    update.get("text").and_then(|v| v.as_str()).map(|s| s.to_string())
}

pub fn session_update_kind(update: &Value) -> Option<&str> {
    update.get("sessionUpdate").and_then(|v| v.as_str())
}

/// Apply a focused-session update. Returns extra commands if any.
pub fn apply_update(
    items: &mut Vec<Item>,
    pending_assistant: &mut String,
    session_id: &str,
    update: &Value,
) -> Apply {
    let Some(kind) = session_update_kind(update) else {
        return Apply::None;
    };
    match kind {
        "agent_message_chunk" => {
            if let Some(t) = chunk_text(update) {
                pending_assistant.push_str(&t);
            }
            Apply::Dirty
        }
        "user_message_chunk" => {
            flush_assistant(items, pending_assistant, session_id);
            let Some(t) = chunk_text(update) else {
                return Apply::None;
            };
            if t.trim().is_empty() || hidden_user_echo(&t) {
                return Apply::None;
            }
            if let Some(last) = items.last() {
                if last.kind == Kind::User && last.text == t {
                    return Apply::None;
                }
            }
            items.push(Item {
                id: format!("u{}", items.len()),
                session_id: session_id.into(),
                kind: Kind::User,
                text: t,
            });
            Apply::Dirty
        }
        "available_commands_update" => {
            let cmds = update
                .get("availableCommands")
                .or_else(|| update.get("commands"))
                .and_then(|v| v.as_array())
                .cloned()
                .unwrap_or_default();
            Apply::Commands(cmds)
        }
        "plan" => Apply::Plan(update.clone()),
        "turn_completed" => {
            flush_assistant(items, pending_assistant, session_id);
            Apply::TurnDone
        }
        "tool_call" | "tool_call_update" | "agent_thought_chunk" => Apply::Activity(kind.into()),
        _ => Apply::None,
    }
}

pub fn flush_assistant(items: &mut Vec<Item>, pending: &mut String, session_id: &str) {
    if pending.is_empty() {
        return;
    }
    let text = std::mem::take(pending);
    if let Some(last) = items.last_mut() {
        if last.kind == Kind::Assistant {
            last.text.push_str(&text);
            return;
        }
    }
    items.push(Item {
        id: format!("a{}", items.len()),
        session_id: session_id.into(),
        kind: Kind::Assistant,
        text,
    });
}

#[derive(Debug)]
pub enum Apply {
    None,
    Dirty,
    Commands(Vec<Value>),
    Plan(Value),
    TurnDone,
    Activity(String),
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn assistant_chunks_merge() {
        let mut items = vec![];
        let mut pending = String::new();
        apply_update(
            &mut items,
            &mut pending,
            "s1",
            &json!({"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"hel"}}),
        );
        apply_update(
            &mut items,
            &mut pending,
            "s1",
            &json!({"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"lo"}}),
        );
        flush_assistant(&mut items, &mut pending, "s1");
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].text, "hello");
    }

    #[test]
    fn hides_system_reminder() {
        assert!(hidden_user_echo("<system-reminder>x"));
        assert!(!hidden_user_echo("hello"));
    }
}
