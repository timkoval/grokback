use reqwest::Client;
use serde_json::{json, Value};

const SURFACE: &str = "desktop";

#[derive(Debug, thiserror::Error)]
pub enum BridgeError {
    #[error("http {0}")]
    Http(#[from] reqwest::Error),
    #[error("{0}")]
    Msg(String),
}

#[derive(Clone)]
pub struct BridgeClient {
    http: Client,
    base: String,
    token: String,
}

impl BridgeClient {
    pub fn new(base: &str, token: &str) -> Self {
        Self {
            http: Client::builder()
                .timeout(std::time::Duration::from_secs(45))
                .build()
                .expect("reqwest"),
            base: base.trim_end_matches('/').to_string(),
            token: token.to_string(),
        }
    }

    pub fn configured(&self) -> bool {
        !self.base.is_empty() && !self.token.is_empty()
    }

    fn url(&self, path: &str) -> String {
        format!("{}{path}", self.base)
    }

    async fn send(&self, req: reqwest::RequestBuilder) -> Result<reqwest::Response, BridgeError> {
        Ok(req
            .header("Authorization", format!("Bearer {}", self.token))
            .header("X-Grokback-Surface", SURFACE)
            .send()
            .await?)
    }

    pub async fn health(&self) -> Result<Value, BridgeError> {
        let r = self.http.get(self.url("/v1/health")).send().await?;
        let ok = r.status().is_success();
        Ok(r.json().await.unwrap_or(json!({ "ok": ok })))
    }

    pub fn health_flags(v: &Value) -> (bool, bool, bool) {
        let ok = v.get("ok").and_then(|x| x.as_bool()).unwrap_or(true);
        let whisper = v.get("whisper").and_then(|x| x.as_bool()).unwrap_or(false);
        let piper = v.get("piper").and_then(|x| x.as_bool()).unwrap_or(false);
        (ok, whisper, piper)
    }

    pub async fn workstreams(&self) -> Result<Vec<Value>, BridgeError> {
        let r = self
            .send(self.http.get(self.url("/v1/workstreams")))
            .await?;
        if !r.status().is_success() {
            return Err(BridgeError::Msg(format!("workstreams {}", r.status())));
        }
        Ok(r.json().await.unwrap_or_default())
    }

    pub async fn bootstrap_home(&self, cwd: Option<&str>) -> Result<Value, BridgeError> {
        let body = match cwd {
            Some(c) if !c.is_empty() => json!({ "cwd": c }),
            _ => json!({}),
        };
        self.json("POST", "/v1/workstreams/home/bootstrap", body)
            .await
    }

    pub async fn patch_workstream(&self, id: &str, body: Value) -> Result<Value, BridgeError> {
        self.json("PATCH", &format!("/v1/workstreams/{id}"), body)
            .await
    }

    pub async fn archive_workstream(&self, id: &str) -> Result<Value, BridgeError> {
        self.json("POST", &format!("/v1/workstreams/{id}/archive"), json!({}))
            .await
    }

    pub async fn activate_workstream(&self, id: &str) -> Result<Value, BridgeError> {
        self.json("POST", &format!("/v1/workstreams/{id}/activate"), json!({}))
            .await
    }

    pub async fn create_routine(
        &self,
        ws_id: &str,
        interval: &str,
        prompt: &str,
    ) -> Result<Value, BridgeError> {
        self.json(
            "POST",
            &format!("/v1/workstreams/{ws_id}/routines"),
            json!({ "interval": interval, "prompt": prompt }),
        )
        .await
    }

    pub async fn due_routines(&self) -> Result<Vec<Value>, BridgeError> {
        let r = self.send(self.http.get(self.url("/v1/routines/due"))).await?;
        let v: Value = r.json().await.unwrap_or(json!([]));
        Ok(v.as_array().cloned().unwrap_or_default())
    }

    pub async fn claim_routine(&self, id: &str) -> Result<Value, BridgeError> {
        self.json("POST", &format!("/v1/routines/{id}/claim"), json!({}))
            .await
    }

    pub async fn complete_routine(&self, id: &str, status: &str) -> Result<Value, BridgeError> {
        self.json(
            "POST",
            &format!("/v1/routines/{id}/complete"),
            json!({ "status": status }),
        )
        .await
    }

    pub async fn parallel(&self, parent: &str, name: Option<&str>) -> Result<Value, BridgeError> {
        let body = match name {
            Some(n) if !n.is_empty() => json!({ "name": n }),
            _ => json!({}),
        };
        self.json("POST", &format!("/v1/workstreams/{parent}/parallel"), body)
            .await
    }

    pub async fn heartbeat(&self, id: &str, status: &str) -> Result<(), BridgeError> {
        let _ = self
            .json(
                "POST",
                &format!("/v1/workstreams/{id}/heartbeat"),
                json!({ "status": status }),
            )
            .await;
        Ok(())
    }

    pub async fn archives(&self, q: &str) -> Result<Vec<Value>, BridgeError> {
        let url = format!(
            "{}{}",
            self.url("/v1/archives"),
            if q.is_empty() {
                String::new()
            } else {
                format!("?q={}", urlencoding_lite(q))
            }
        );
        let r = self.send(self.http.get(url)).await?;
        let v: Value = r.json().await.unwrap_or(json!({}));
        Ok(v.get("results")
            .and_then(|x| x.as_array())
            .cloned()
            .unwrap_or_default())
    }

    pub async fn bots(&self) -> Result<Vec<Value>, BridgeError> {
        let r = self.send(self.http.get(self.url("/v1/bots"))).await?;
        Ok(r.json().await.unwrap_or_default())
    }

    pub async fn create_bot(&self, name: &str, description: Option<&str>) -> Result<Value, BridgeError> {
        let mut body = json!({ "name": name });
        if let Some(d) = description {
            body["description"] = json!(d);
        }
        self.json("POST", "/v1/bots", body).await
    }

    pub async fn knowledge_search(&self, q: &str) -> Result<Vec<Value>, BridgeError> {
        let url = format!("{}?q={}", self.url("/v1/knowledge/search"), urlencoding_lite(q));
        let r = self.send(self.http.get(url)).await?;
        let v: Value = r.json().await.unwrap_or(json!({}));
        Ok(v.get("hits")
            .and_then(|x| x.as_array())
            .cloned()
            .unwrap_or_default())
    }

    pub async fn mcp(&self) -> Result<Vec<Value>, BridgeError> {
        let r = self.send(self.http.get(self.url("/v1/mcp"))).await?;
        Ok(r.json().await.unwrap_or_default())
    }

    pub async fn artifacts(&self) -> Result<Vec<Value>, BridgeError> {
        let r = self.send(self.http.get(self.url("/v1/artifacts"))).await?;
        Ok(r.json().await.unwrap_or_default())
    }

    pub async fn transcribe(&self, wav: &[u8], lang: &str) -> Result<String, BridgeError> {
        let url = format!(
            "{}?lang={}",
            self.url("/v1/speech/transcribe"),
            urlencoding_lite(if lang.is_empty() { "auto" } else { lang })
        );
        let r = self
            .http
            .post(url)
            .header("Authorization", format!("Bearer {}", self.token))
            .header("X-Grokback-Surface", SURFACE)
            .header("Content-Type", "audio/wav")
            .timeout(std::time::Duration::from_secs(120))
            .body(wav.to_vec())
            .send()
            .await?;
        if !r.status().is_success() {
            return Err(BridgeError::Msg(format!("transcribe {}", r.status())));
        }
        let v: Value = r.json().await.unwrap_or(json!({}));
        v.get("text")
            .and_then(|x| x.as_str())
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .ok_or_else(|| BridgeError::Msg("empty transcript".into()))
    }

    pub async fn speak(
        &self,
        text: &str,
        lang: &str,
        length_scale: f32,
    ) -> Result<Vec<u8>, BridgeError> {
        let url = format!(
            "{}?lang={}&length_scale={}",
            self.url("/v1/speech/speak"),
            urlencoding_lite(lang),
            length_scale
        );
        let r = self
            .http
            .post(url)
            .header("Authorization", format!("Bearer {}", self.token))
            .header("X-Grokback-Surface", SURFACE)
            .header("Content-Type", "text/plain; charset=utf-8")
            .timeout(std::time::Duration::from_secs(60))
            .body(text.to_string())
            .send()
            .await?;
        if !r.status().is_success() {
            return Err(BridgeError::Msg(format!("speak {}", r.status())));
        }
        let bytes = r.bytes().await?.to_vec();
        if bytes.len() < 44 {
            return Err(BridgeError::Msg("speak wav too short".into()));
        }
        Ok(bytes)
    }

    pub async fn artifact_bytes(&self, path: &str) -> Result<Vec<u8>, BridgeError> {
        let enc = urlencoding_lite(path);
        let r = self
            .send(self.http.get(self.url(&format!("/v1/artifacts/{enc}"))))
            .await?;
        if !r.status().is_success() {
            return Err(BridgeError::Msg(format!("artifact {}", r.status())));
        }
        Ok(r.bytes().await?.to_vec())
    }

    pub async fn session_plan(&self, acp_id: &str) -> Result<Value, BridgeError> {
        let r = self
            .send(self.http.get(self.url(&format!("/v1/sessions/{acp_id}/plan"))))
            .await?;
        Ok(r.json().await.unwrap_or(json!({})))
    }

    pub async fn tail_updates(&self, acp_id: &str) -> Result<Vec<Value>, BridgeError> {
        let r = self
            .send(
                self.http
                    .get(self.url(&format!("/v1/sessions/{acp_id}/updates?tail=40"))),
            )
            .await?;
        let v: Value = r.json().await.unwrap_or(json!({}));
        Ok(v.get("events")
            .and_then(|x| x.as_array())
            .cloned()
            .unwrap_or_default())
    }

    async fn json(&self, method: &str, path: &str, body: Value) -> Result<Value, BridgeError> {
        let builder = match method {
            "POST" => self.http.post(self.url(path)).json(&body),
            "PATCH" => self.http.patch(self.url(path)).json(&body),
            _ => self.http.get(self.url(path)),
        };
        let r = self.send(builder).await?;
        let status = r.status();
        let v: Value = r.json().await.unwrap_or(json!({}));
        if !status.is_success() {
            let detail = v
                .get("message")
                .and_then(|x| x.as_str())
                .or_else(|| v.get("error").and_then(|x| x.as_str()))
                .unwrap_or("");
            return Err(BridgeError::Msg(format!("HTTP {status} {detail}")));
        }
        Ok(v)
    }
}

fn urlencoding_lite(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}
