use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;

use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Value};
use tokio::sync::{mpsc, oneshot, Mutex};
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::MaybeTlsStream;

use crate::{CLIENT_NAME, VERSION};

pub type WsStream = tokio_tungstenite::WebSocketStream<MaybeTlsStream<tokio::net::TcpStream>>;

#[derive(Debug, Clone)]
pub enum AcpEvent {
    Update {
        session_id: String,
        update: Value,
    },
    Permission {
        request_id: Value,
        session_id: String,
        options: Vec<PermOpt>,
        tool_call: Value,
    },
    PlanApproval {
        request_id: Value,
        session_id: String,
        plan_content: Option<String>,
    },
    UserQuestion {
        request_id: Value,
        session_id: String,
        questions: Vec<Value>,
    },
    PromptFinished {
        session_id: String,
        stop_reason: String,
    },
    Disconnected {
        reason: String,
    },
}

#[derive(Debug, Clone)]
pub struct PermOpt {
    pub option_id: String,
    pub name: String,
    pub kind: String,
}

#[derive(Debug, thiserror::Error)]
pub enum AcpError {
    #[error("{0}")]
    Msg(String),
    #[error("rpc {code}: {message}{}", .data.as_deref().map(|d| format!(" · {d}")).unwrap_or_default())]
    Rpc {
        code: i64,
        message: String,
        data: Option<String>,
    },
}

impl AcpError {
    pub fn unknown_session(&self) -> bool {
        let s = self.to_string();
        s.to_ascii_lowercase().contains("unknown session")
    }
}

pub struct AcpClient {
    tx: mpsc::UnboundedSender<Message>,
    pending: Arc<Mutex<HashMap<u64, oneshot::Sender<Result<Value, AcpError>>>>>,
    next_id: AtomicU64,
    pub events: mpsc::UnboundedReceiver<AcpEvent>,
}

impl AcpClient {
    pub async fn connect(ws_url: &str, secret: &str) -> Result<Self, AcpError> {
        let mut req = ws_url
            .into_client_request()
            .map_err(|e| AcpError::Msg(e.to_string()))?;
        let auth = format!("Bearer {secret}");
        req.headers_mut().insert(
            "Authorization",
            auth.parse()
                .map_err(|e: tokio_tungstenite::tungstenite::http::header::InvalidHeaderValue| {
                    AcpError::Msg(e.to_string())
                })?,
        );
        let (ws, _) = tokio_tungstenite::connect_async(req)
            .await
            .map_err(|e| AcpError::Msg(e.to_string()))?;
        let (mut sink, mut stream) = ws.split();
        let (out_tx, mut out_rx) = mpsc::unbounded_channel::<Message>();
        let (ev_tx, ev_rx) = mpsc::unbounded_channel();
        let pending: Arc<Mutex<HashMap<u64, oneshot::Sender<Result<Value, AcpError>>>>> =
            Arc::new(Mutex::new(HashMap::new()));
        let pending_w = pending.clone();
        tokio::spawn(async move {
            while let Some(msg) = out_rx.recv().await {
                if sink.send(msg).await.is_err() {
                    break;
                }
            }
        });
        let pending_r = pending.clone();
        let ev_tx2 = ev_tx.clone();
        let reject_tx = out_tx.clone();
        tokio::spawn(async move {
            while let Some(frame) = stream.next().await {
                match frame {
                    Ok(Message::Text(t)) => {
                        handle_frame(&t, &pending_r, &ev_tx2, &reject_tx).await;
                    }
                    Ok(Message::Close(c)) => {
                        let reason = c
                            .map(|f| f.reason.to_string())
                            .unwrap_or_else(|| "closed".into());
                        let _ = ev_tx2.send(AcpEvent::Disconnected { reason });
                        break;
                    }
                    Err(e) => {
                        let _ = ev_tx2.send(AcpEvent::Disconnected {
                            reason: e.to_string(),
                        });
                        break;
                    }
                    _ => {}
                }
            }
        });
        Ok(Self {
            tx: out_tx,
            pending: pending_w,
            next_id: AtomicU64::new(1),
            events: ev_rx,
        })
    }

    async fn request(&self, method: &str, params: Value) -> Result<Value, AcpError> {
        let id = self.next_id.fetch_add(1, Ordering::Relaxed);
        let (tx, rx) = oneshot::channel();
        self.pending.lock().await.insert(id, tx);
        let body = json!({
            "jsonrpc": "2.0",
            "id": id,
            "method": method,
            "params": params,
        });
        self.tx
            .send(Message::Text(body.to_string().into()))
            .map_err(|_| AcpError::Msg("websocket send failed".into()))?;
        rx.await.map_err(|_| AcpError::Msg("rpc cancelled".into()))?
    }

    fn notify(&self, method: &str, params: Value) {
        let body = json!({
            "jsonrpc": "2.0",
            "method": method,
            "params": params,
        });
        let _ = self.tx.send(Message::Text(body.to_string().into()));
    }

    pub fn respond(&self, request_id: Value, result: Value) {
        let body = json!({
            "jsonrpc": "2.0",
            "id": request_id,
            "result": result,
        });
        let _ = self.tx.send(Message::Text(body.to_string().into()));
    }

    pub async fn initialize(&self) -> Result<Value, AcpError> {
        self.request(
            "initialize",
            json!({
                "protocolVersion": 1,
                "clientCapabilities": {
                    "fs": { "readTextFile": false, "writeTextFile": false },
                    "terminal": false
                },
                "clientInfo": { "name": CLIENT_NAME, "version": VERSION }
            }),
        )
        .await
    }

    pub fn agent_name(init: &Value) -> String {
        init.get("agentInfo")
            .and_then(|v| v.get("name"))
            .or_else(|| init.pointer("/agentInfo/title"))
            .or_else(|| init.get("agentName"))
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .unwrap_or("grok")
            .to_string()
    }

    pub async fn new_session(
        &self,
        cwd: &str,
        yolo: bool,
        agent_profile: Option<&str>,
    ) -> Result<String, AcpError> {
        let mut params = json!({ "cwd": cwd, "mcpServers": [] });
        if yolo || agent_profile.is_some() {
            let mut meta = serde_json::Map::new();
            if yolo {
                meta.insert("yoloMode".into(), json!(true));
            }
            if let Some(p) = agent_profile {
                meta.insert("agentProfile".into(), json!(p));
            }
            params["_meta"] = Value::Object(meta);
        }
        let result = self.request("session/new", params).await?;
        result
            .get("sessionId")
            .and_then(|v| v.as_str())
            .map(|s| s.to_string())
            .ok_or_else(|| AcpError::Msg("session/new missing sessionId".into()))
    }

    pub async fn resume_session(&self, session_id: &str, cwd: &str) -> Result<Value, AcpError> {
        self.request(
            "session/resume",
            json!({ "sessionId": session_id, "cwd": cwd, "mcpServers": [] }),
        )
        .await
    }

    pub async fn load_session(&self, session_id: &str, cwd: &str) -> Result<Value, AcpError> {
        self.request(
            "session/load",
            json!({ "sessionId": session_id, "cwd": cwd, "mcpServers": [] }),
        )
        .await
    }

    pub async fn prompt(&self, session_id: &str, text: &str) -> Result<Value, AcpError> {
        self.prompt_blocks(session_id, &[text]).await
    }

    pub async fn prompt_blocks(&self, session_id: &str, texts: &[&str]) -> Result<Value, AcpError> {
        let prompt: Vec<Value> = texts
            .iter()
            .filter(|t| !t.is_empty())
            .map(|t| json!({ "type": "text", "text": t }))
            .collect();
        let result = self
            .request(
                "session/prompt",
                json!({
                    "sessionId": session_id,
                    "prompt": prompt
                }),
            )
            .await;
        if let Ok(ref r) = result {
            let stop = r
                .get("stopReason")
                .and_then(|v| v.as_str())
                .unwrap_or("end_turn")
                .to_string();
            // PromptFinished is also emitted by the reader if the agent sends it;
            // phone emits locally after the RPC returns.
            let _ = session_id;
            let _ = stop;
        }
        result
    }

    pub fn cancel(&self, session_id: &str) {
        self.notify("session/cancel", json!({ "sessionId": session_id }));
    }

    pub fn respond_permission(&self, request_id: Value, option_id: Option<&str>) {
        let result = match option_id {
            None => json!({ "outcome": { "outcome": "cancelled" } }),
            Some(id) => json!({ "outcome": { "outcome": "selected", "optionId": id } }),
        };
        self.respond(request_id, result);
    }
}

fn bare_method(m: &str) -> &str {
    m.strip_prefix('_').unwrap_or(m)
}

async fn handle_frame(
    text: &str,
    pending: &Mutex<HashMap<u64, oneshot::Sender<Result<Value, AcpError>>>>,
    ev: &mpsc::UnboundedSender<AcpEvent>,
    reject_tx: &mpsc::UnboundedSender<Message>,
) {
    let Ok(obj) = serde_json::from_str::<Value>(text) else {
        return;
    };
    let method = obj.get("method").and_then(|v| v.as_str());
    let id = obj.get("id").cloned();
    if let Some(m) = method {
        let params = obj.get("params").cloned().unwrap_or(json!({}));
        let inner = unwrap_params(&params);
        if m == "session/update" || m == "_x.ai/session/update" {
            let sid = inner
                .get("sessionId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let update = inner.get("update").cloned().unwrap_or(json!({}));
            let _ = ev.send(AcpEvent::Update {
                session_id: sid,
                update,
            });
            return;
        }
        if m == "session/request_permission" {
            if let Some(id) = id {
                let sid = inner
                    .get("sessionId")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                let options = parse_opts(inner.get("options"));
                let tool = inner.get("toolCall").cloned().unwrap_or(json!({}));
                let _ = ev.send(AcpEvent::Permission {
                    request_id: id,
                    session_id: sid,
                    options,
                    tool_call: tool,
                });
            }
            return;
        }
        if matches!(bare_method(m), "x.ai/exit_plan_mode") {
            if let Some(id) = id {
                let sid = str_field(&inner, "sessionId")
                    .or_else(|| str_field(&inner, "session_id"))
                    .unwrap_or_default();
                let plan = str_field(&inner, "planContent").or_else(|| str_field(&inner, "plan_content"));
                let _ = ev.send(AcpEvent::PlanApproval {
                    request_id: id,
                    session_id: sid,
                    plan_content: plan,
                });
            }
            return;
        }
        if matches!(bare_method(m), "x.ai/ask_user_question") {
            if let Some(id) = id {
                let sid = str_field(&inner, "sessionId")
                    .or_else(|| str_field(&inner, "session_id"))
                    .unwrap_or_default();
                let qs = inner
                    .get("questions")
                    .and_then(|v| v.as_array())
                    .cloned()
                    .unwrap_or_default();
                let _ = ev.send(AcpEvent::UserQuestion {
                    request_id: id,
                    session_id: sid,
                    questions: qs,
                });
            }
            return;
        }
        if let Some(id) = id {
            let err = json!({
                "jsonrpc": "2.0",
                "id": id,
                "error": { "code": -32601, "message": format!("Method not found: {m}") }
            });
            let _ = reject_tx.send(Message::Text(err.to_string().into()));
        }
        return;
    }
    if let Some(id) = id.as_ref().and_then(|v| v.as_u64()) {
        let mut map = pending.lock().await;
        if let Some(waiter) = map.remove(&id) {
            if let Some(err) = obj.get("error") {
                let code = err.get("code").and_then(|v| v.as_i64()).unwrap_or(0);
                let message = err
                    .get("message")
                    .and_then(|v| v.as_str())
                    .unwrap_or("rpc error")
                    .to_string();
                let data = err.get("data").and_then(|v| match v {
                    Value::String(s) => Some(s.clone()),
                    Value::Null => None,
                    other => Some(other.to_string()),
                });
                let _ = waiter.send(Err(AcpError::Rpc { code, message, data }));
            } else {
                let _ = waiter.send(Ok(obj.get("result").cloned().unwrap_or(Value::Null)));
            }
        }
    }
}

fn unwrap_params(params: &Value) -> Value {
    if params.get("method").is_some() {
        if let Some(inner) = params.get("params") {
            return inner.clone();
        }
    }
    params.clone()
}

fn str_field(v: &Value, k: &str) -> Option<String> {
    v.get(k)?.as_str().map(|s| s.to_string())
}

fn parse_opts(v: Option<&Value>) -> Vec<PermOpt> {
    let Some(arr) = v.and_then(|x| x.as_array()) else {
        return Vec::new();
    };
    arr.iter()
        .filter_map(|el| {
            Some(PermOpt {
                option_id: el.get("optionId")?.as_str()?.to_string(),
                name: el
                    .get("name")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string(),
                kind: el
                    .get("kind")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string(),
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn agent_name_from_info() {
        let v = json!({"agentInfo":{"name":"Grok"}});
        assert_eq!(AcpClient::agent_name(&v), "Grok");
        assert_eq!(AcpClient::agent_name(&json!({})), "grok");
    }
}
