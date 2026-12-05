use std::io::stdout;
use std::path::PathBuf;
use std::time::{Duration, Instant};

use crossterm::event::{Event, EventStream, KeyCode, KeyEvent, KeyModifiers};
use crossterm::terminal::{disable_raw_mode, enable_raw_mode, EnterAlternateScreen, LeaveAlternateScreen};
use crossterm::ExecutableCommand;
use futures_util::StreamExt;
use ratatui::backend::CrosstermBackend;
use ratatui::Terminal;
use serde_json::{json, Value};

use crate::acp::{AcpClient, AcpEvent};
use crate::bridge::BridgeClient;
use crate::config::TuiConfig;
use crate::pairing;
use crate::state::{
    AppState, Focus, PendingPerm, PendingPlan, PendingQ, Screen, Status, Tab, Workstream, LIVE_CAP,
};
use crate::transcript::{self, Apply, Kind};
use crate::voice;

type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync + 'static>>;

pub struct App {
    pub state: AppState,
    acp: Option<AcpClient>,
    bridge: Option<BridgeClient>,
    listen: Option<tokio::process::Child>,
    listen_path: Option<PathBuf>,
    listen_started: Option<Instant>,
    listen_cap: Duration,
}

impl App {
    pub fn new(cfg: TuiConfig) -> Self {
        let bridge = if !cfg.bridge_url.is_empty() && !cfg.bridge_token.is_empty() {
            Some(BridgeClient::new(&cfg.bridge_url, &cfg.bridge_token))
        } else {
            None
        };
        Self {
            state: AppState::new(cfg),
            acp: None,
            bridge,
            listen: None,
            listen_path: None,
            listen_started: None,
            listen_cap: Duration::from_millis(voice::MAX_MS),
        }
    }

    pub async fn smoke(&mut self) -> Result<String> {
        self.connect().await?;
        let acp = self.acp.as_ref().ok_or("not connected")?;
        let init = acp.initialize().await?;
        Ok(AcpClient::agent_name(&init))
    }

    pub async fn run(&mut self) -> Result<()> {
        enable_raw_mode()?;
        stdout().execute(EnterAlternateScreen)?;
        let mut term = Terminal::new(CrosstermBackend::new(stdout()))?;
        let mut keys = EventStream::new();
        let mut hb = tokio::time::interval(Duration::from_secs(5));
        if self.state.cfg.has_host() {
            if let Err(e) = self.bootstrap().await {
                self.sys(&e.to_string());
            }
        }
        loop {
            term.draw(|f| crate::ui::draw(f, &self.state))?;
            tokio::select! {
                Some(ev) = async {
                    match &mut self.acp {
                        Some(c) => c.events.recv().await,
                        None => None,
                    }
                } => {
                    self.on_acp(ev).await;
                }
                maybe = keys.next() => {
                    let Some(Ok(Event::Key(k))) = maybe else { continue };
                    if self.on_key(k).await? {
                        break;
                    }
                }
                _ = hb.tick() => {
                    self.heartbeat().await;
                }
            }
        }
        disable_raw_mode()?;
        stdout().execute(LeaveAlternateScreen)?;
        Ok(())
    }

    async fn connect(&mut self) -> Result<()> {
        let acp = AcpClient::connect(&self.state.cfg.ws_url, &self.state.cfg.secret).await?;
        self.acp = Some(acp);
        Ok(())
    }

    async fn bootstrap(&mut self) -> Result<()> {
        self.connect().await?;
        let init = {
            let acp = self.acp.as_ref().ok_or("no acp")?;
            acp.initialize().await?
        };
        self.state.model = AcpClient::agent_name(&init);
        if let Some(b) = &self.bridge {
            if let Ok(h) = b.health().await {
                let (_ok, w, p) = BridgeClient::health_flags(&h);
                self.state.whisper_ok = w;
                self.state.piper_ok = p;
            }
        }
        let boot = if let Some(b) = &self.bridge {
            Some(b.bootstrap_home(Some(&self.state.cfg.cwd)).await)
        } else {
            None
        };
        if let Some(Ok(h)) = boot {
            let id = h.get("id").and_then(|v| v.as_str()).unwrap_or("home").to_string();
            let cwd = h
                .get("cwd")
                .and_then(|v| v.as_str())
                .unwrap_or(&self.state.cfg.cwd)
                .to_string();
            let acp_id = h
                .get("acpSessionId")
                .and_then(|v| v.as_str())
                .map(|s| s.to_string());
            self.state.cfg.cwd = cwd.clone();
            self.state.focused_ws = Some(id.clone());
            if let Some(sid) = acp_id {
                self.attach(&id, &sid, &cwd).await?;
            } else {
                self.new_on_ws(&id, &cwd).await?;
            }
        }
        if self.bridge.is_some() {
            self.refresh_workstreams().await;
            if let Some(b) = &self.bridge {
                if let Ok(m) = b.mcp().await {
                    self.state.mcp = m;
                }
            }
        }
        if self.bridge.is_none() {
            let cwd = self.state.cfg.cwd.clone();
            self.new_on_ws("home", &cwd).await?;
        }
        Ok(())
    }

    async fn attach(&mut self, ws_id: &str, acp_id: &str, cwd: &str) -> Result<()> {
        self.state.session_id = Some(acp_id.to_string());
        self.state.focused_ws = Some(ws_id.to_string());
        self.state.cfg.cwd = cwd.to_string();
        self.state.items.clear();
        self.state.pending_assistant.clear();
        if let Some(b) = &self.bridge {
            if let Ok(evs) = b.tail_updates(acp_id).await {
                for ev in evs {
                    let sid = ev
                        .get("sessionId")
                        .and_then(|v| v.as_str())
                        .unwrap_or(acp_id);
                    if let Some(update) = ev.get("update") {
                        self.apply(sid, update);
                    } else {
                        self.apply(sid, &ev);
                    }
                }
            }
        }
        let resume = {
            let acp = self.acp.as_ref().ok_or("no acp")?;
            acp.resume_session(acp_id, cwd).await
        };
        if let Err(e) = resume {
            self.sys(&format!("resume: {e}"));
            if let Some(acp) = self.acp.as_ref() {
                let _ = acp.load_session(acp_id, cwd).await;
            }
        }
        self.state.status = Status::Idle;
        self.state.activity = "idle".into();
        self.state.screen = Screen::Session;
        Ok(())
    }

    async fn new_on_ws(&mut self, ws_id: &str, cwd: &str) -> Result<()> {
        let acp = self.acp.as_ref().ok_or("no acp")?;
        let life = cwd.ends_with("/life") || cwd.ends_with("/life/");
        let sid = acp
            .new_session(cwd, self.state.cfg.always_approve, if life { Some("life") } else { None })
            .await?;
        if let Some(b) = &self.bridge {
            let _ = b
                .patch_workstream(ws_id, json!({ "acpSessionId": sid }))
                .await;
        }
        self.state.session_id = Some(sid);
        self.state.focused_ws = Some(ws_id.to_string());
        self.state.cfg.cwd = cwd.to_string();
        self.state.status = Status::Idle;
        self.state.screen = Screen::Session;
        Ok(())
    }

    async fn refresh_workstreams(&mut self) {
        let Some(b) = &self.bridge else { return };
        if let Ok(list) = b.workstreams().await {
            self.state.workstreams = list
                .into_iter()
                .filter_map(|v| {
                    Some(Workstream {
                        id: v.get("id")?.as_str()?.to_string(),
                        name: v
                            .get("name")
                            .and_then(|x| x.as_str())
                            .unwrap_or("ws")
                            .to_string(),
                        cwd: v.get("cwd").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                        acp_session_id: v
                            .get("acpSessionId")
                            .and_then(|x| x.as_str())
                            .filter(|s| !s.is_empty())
                            .map(|s| s.to_string()),
                        status: v
                            .get("status")
                            .and_then(|x| x.as_str())
                            .unwrap_or("idle")
                            .to_string(),
                        pending_perm: v
                            .get("hasPendingPermission")
                            .and_then(|x| x.as_bool())
                            .unwrap_or(false),
                    })
                })
                .collect();
        }
    }

    async fn heartbeat(&mut self) {
        let Some(id) = self.state.focused_ws.clone() else { return };
        let st = match self.state.status {
            Status::Running => "running",
            _ => "idle",
        };
        if let Some(b) = &self.bridge {
            let _ = b.heartbeat(&id, st).await;
        }
        if self.state.listening {
            if let Some(t0) = self.listen_started {
                if t0.elapsed() >= self.listen_cap {
                    self.stop_listen(true).await;
                }
            }
        }
        self.poll_routines().await;
    }

    fn apply(&mut self, session_id: &str, update: &Value) {
        let focused = self.state.session_id.as_deref() == Some(session_id);
        if !focused {
            return;
        }
        match transcript::apply_update(
            &mut self.state.items,
            &mut self.state.pending_assistant,
            session_id,
            update,
        ) {
            Apply::Commands(cmds) => {
                let extra: Vec<_> = cmds
                    .iter()
                    .filter_map(|c| {
                        Some(crate::state::SlashCmd {
                            name: c.get("name")?.as_str()?.trim_start_matches('/').to_string(),
                            source: "agent".into(),
                            description: c.get("description").and_then(|v| v.as_str()).unwrap_or("").into(),
                        })
                    })
                    .collect();
                let mut all = crate::commands::client_commands();
                all.extend(extra);
                self.state.commands = all;
            }
            Apply::Plan(p) => {
                self.state.plan_md = p.to_string();
            }
            Apply::TurnDone => {
                self.state.status = Status::Idle;
                self.state.activity = "idle".into();
            }
            Apply::Activity(k) => {
                if k.contains("thought") {
                    self.state.activity = "thinking".into();
                } else {
                    self.state.activity = "running".into();
                    self.state.status = Status::Running;
                }
            }
            Apply::Dirty => {}
            Apply::None => {}
        }
    }

    async fn on_acp(&mut self, ev: AcpEvent) {
        match ev {
            AcpEvent::Update { session_id, update } => self.apply(&session_id, &update),
            AcpEvent::Permission {
                request_id,
                session_id,
                options,
                tool_call,
            } => {
                if self.state.session_id.as_deref() != Some(session_id.as_str()) && !session_id.is_empty()
                {
                    return;
                }
                let tool = tool_call
                    .get("title")
                    .and_then(|v| v.as_str())
                    .unwrap_or("tool")
                    .to_string();
                let summary = tool_call
                    .get("rawInput")
                    .map(|v| v.to_string())
                    .unwrap_or_default();
                self.state.pending = Some(PendingPerm {
                    request_id,
                    session_id,
                    tool: tool.clone(),
                    summary,
                    options,
                });
                self.state.status = Status::AwaitingPermission;
                self.speak_now(&voice::for_permission(&tool), self.state.cfg.listen_after_speak)
                    .await;
            }
            AcpEvent::PlanApproval {
                request_id,
                session_id,
                plan_content,
            } => {
                let preview = plan_content
                    .unwrap_or_default()
                    .lines()
                    .take(12)
                    .collect::<Vec<_>>()
                    .join("\n");
                self.state.pending_plan = Some(PendingPlan {
                    request_id,
                    session_id,
                    preview,
                });
            }
            AcpEvent::UserQuestion {
                request_id,
                session_id,
                questions,
            } => {
                self.state.pending_q = Some(PendingQ {
                    request_id,
                    session_id,
                    questions,
                    index: 0,
                });
            }
            AcpEvent::PromptFinished { .. } => {
                transcript::flush_assistant(
                    &mut self.state.items,
                    &mut self.state.pending_assistant,
                    self.state.session_id.as_deref().unwrap_or(""),
                );
                if self.state.pending.is_none() {
                    self.state.status = Status::Idle;
                    self.state.activity = "idle".into();
                }
                let was_routine = self.state.pending_routine.take();
                if let Some(rid) = was_routine.clone() {
                    if let Some(b) = &self.bridge {
                        let _ = b.complete_routine(&rid, "ok").await;
                    }
                }
                let last = self
                    .state
                    .items
                    .iter()
                    .rev()
                    .find(|i| i.kind == Kind::Assistant)
                    .map(|i| i.text.clone())
                    .unwrap_or_default();
                let line = if was_routine.is_some() {
                    voice::for_routine().to_string()
                } else {
                    voice::for_turn(&last)
                };
                let arm = self.state.listen_after_turn;
                self.state.listen_after_turn = false;
                self.speak_now(&line, arm).await;
            }
            AcpEvent::Disconnected { reason } => {
                self.sys(&format!("disconnected: {reason}"));
                self.state.status = Status::Unknown;
            }
        }
    }

    fn sys(&mut self, msg: &str) {
        self.state.items.push(crate::transcript::Item {
            id: format!("s{}", self.state.items.len()),
            session_id: self.state.session_id.clone().unwrap_or_default(),
            kind: Kind::System,
            text: msg.to_string(),
        });
        self.state.error = Some(msg.to_string());
    }

    async fn on_key(&mut self, k: KeyEvent) -> Result<bool> {
        if self.state.help && k.code != KeyCode::Char('?') && k.code != KeyCode::Esc {
            self.state.help = false;
            return Ok(false);
        }
        if k.code == KeyCode::Char('c') && k.modifiers.contains(KeyModifiers::CONTROL) {
            if let Some(sid) = &self.state.session_id {
                if let Some(acp) = &self.acp {
                    acp.cancel(sid);
                }
            }
            return Ok(false);
        }
        match self.state.focus {
            Focus::Insert => self.key_insert(k).await,
            Focus::Palette => self.key_palette(k).await,
            Focus::Mcp => self.key_mcp(k).await,
            Focus::Help => {
                self.state.focus = Focus::Normal;
                self.state.help = false;
                Ok(false)
            }
            Focus::Normal => self.key_normal(k).await,
        }
    }

    async fn key_insert(&mut self, k: KeyEvent) -> Result<bool> {
        match k.code {
            KeyCode::Esc => self.state.focus = Focus::Normal,
            KeyCode::Enter => self.send().await,
            KeyCode::Backspace => {
                self.state.composer.pop();
            }
            KeyCode::Char(c) => {
                if c == '/' && self.state.composer.is_empty() {
                    self.state.focus = Focus::Palette;
                    self.state.palette_filter.clear();
                } else {
                    self.state.composer.push(c);
                    let last = self.state.composer.rsplit(' ').next().unwrap_or("");
                    if last.starts_with('@') {
                        self.state.focus = Focus::Mcp;
                        self.state.mcp_filter = last.trim_start_matches('@').to_string();
                        self.refresh_mcp().await;
                    }
                }
            }
            _ => {}
        }
        Ok(false)
    }

    async fn key_palette(&mut self, k: KeyEvent) -> Result<bool> {
        match k.code {
            KeyCode::Esc => {
                self.state.focus = Focus::Normal;
                self.state.palette_filter.clear();
            }
            KeyCode::Backspace => {
                self.state.palette_filter.pop();
            }
            KeyCode::Enter => {
                let hits = crate::commands::filter(&self.state.commands, &self.state.palette_filter);
                if let Some(cmd) = hits.first() {
                    let name = cmd.name.clone();
                    let source = cmd.source.clone();
                    self.state.focus = Focus::Normal;
                    self.state.palette_filter.clear();
                    self.run_slash(&name, &source).await;
                }
            }
            KeyCode::Char(c) => self.state.palette_filter.push(c),
            _ => {}
        }
        Ok(false)
    }

    async fn key_mcp(&mut self, k: KeyEvent) -> Result<bool> {
        match k.code {
            KeyCode::Esc => {
                self.state.focus = Focus::Insert;
                self.state.mcp_filter.clear();
            }
            KeyCode::Backspace => {
                self.state.mcp_filter.pop();
                self.state.composer.pop();
            }
            KeyCode::Enter => {
                let name = self
                    .state
                    .mcp
                    .iter()
                    .filter_map(|v| v.get("name").and_then(|x| x.as_str()))
                    .find(|n| {
                        self.state.mcp_filter.is_empty()
                            || n.to_ascii_lowercase()
                                .starts_with(&self.state.mcp_filter.to_ascii_lowercase())
                    })
                    .unwrap_or("")
                    .to_string();
                if !name.is_empty() {
                    self.pin_mcp(&name);
                }
                self.state.focus = Focus::Insert;
            }
            KeyCode::Char(c) if c.is_ascii_digit() && c != '0' => {
                let i = (c as u8 - b'1') as usize;
                if let Some(n) = self
                    .state
                    .mcp
                    .get(i)
                    .and_then(|v| v.get("name"))
                    .and_then(|x| x.as_str())
                {
                    let name = n.to_string();
                    self.pin_mcp(&name);
                    self.state.focus = Focus::Insert;
                }
            }
            KeyCode::Char(c) => {
                self.state.mcp_filter.push(c);
                self.state.composer.push(c);
            }
            _ => {}
        }
        Ok(false)
    }

    async fn key_normal(&mut self, k: KeyEvent) -> Result<bool> {
        if self.state.screen == Screen::Pairing {
            return self.key_pairing(k).await;
        }
        if self.state.screen != Screen::Session {
            return self.key_overlay(k).await;
        }
        if let Some(plan) = self.state.pending_plan.clone() {
            match k.code {
                KeyCode::Char('y') => {
                    if let Some(acp) = &self.acp {
                        acp.respond(plan.request_id, json!({"outcome":"approved"}));
                    }
                    self.state.pending_plan = None;
                }
                KeyCode::Char('c') => {
                    if let Some(acp) = &self.acp {
                        acp.respond(
                            plan.request_id,
                            json!({"outcome":"cancelled","feedback": self.state.composer}),
                        );
                    }
                    self.state.pending_plan = None;
                }
                KeyCode::Char('A') => {
                    if let Some(acp) = &self.acp {
                        acp.respond(plan.request_id, json!({"outcome":"abandoned"}));
                    }
                    self.state.pending_plan = None;
                }
                _ => {}
            }
            return Ok(false);
        }
        if let Some(q) = self.state.pending_q.clone() {
            match k.code {
                KeyCode::Char('n') | KeyCode::Esc => {
                    if let Some(acp) = &self.acp {
                        acp.respond(q.request_id, json!({"outcome":"cancelled"}));
                    }
                    self.state.pending_q = None;
                }
                KeyCode::Char(c) if c.is_ascii_digit() && c != '0' => {
                    let i = (c as u8 - b'1') as usize;
                    if let Some(cur) = q.questions.get(q.index) {
                        if let Some(opt) = cur.get("options").and_then(|v| v.as_array()).and_then(|a| a.get(i))
                        {
                            let label = opt.get("label").and_then(|v| v.as_str()).unwrap_or("");
                            let question = cur.get("question").and_then(|v| v.as_str()).unwrap_or("");
                            if let Some(acp) = &self.acp {
                                acp.respond(
                                    q.request_id,
                                    json!({"outcome":"accepted","answers":{question:[label]}}),
                                );
                            }
                            self.state.pending_q = None;
                        }
                    }
                }
                _ => {}
            }
            return Ok(false);
        }
        if let Some(p) = self.state.pending.clone() {
            match k.code {
                KeyCode::Char('y') => {
                    let id = p
                        .options
                        .iter()
                        .find(|o| o.kind.contains("allow_once") || o.option_id == "allow-once")
                        .map(|o| o.option_id.as_str());
                    if let Some(acp) = &self.acp {
                        acp.respond_permission(p.request_id, id);
                    }
                    self.state.pending = None;
                    self.state.status = Status::Running;
                }
                KeyCode::Char('n') => {
                    if let Some(acp) = &self.acp {
                        acp.respond_permission(p.request_id, None);
                    }
                    self.state.pending = None;
                    self.state.status = Status::Idle;
                }
                KeyCode::Char('A') => {
                    let id = p
                        .options
                        .iter()
                        .find(|o| o.kind.contains("allow_always") || o.option_id.contains("always"))
                        .map(|o| o.option_id.as_str());
                    if let Some(acp) = &self.acp {
                        acp.respond_permission(p.request_id, id);
                    }
                    self.state.pending = None;
                }
                _ => {}
            }
            return Ok(false);
        }
        match k.code {
            KeyCode::Char('q') => {
                if self.state.quit_armed {
                    return Ok(true);
                }
                self.state.quit_armed = true;
                self.sys("q again to quit");
            }
            KeyCode::Char('i') => self.state.focus = Focus::Insert,
            KeyCode::Char('-') => self.state.bump_font(-1),
            KeyCode::Char('+') | KeyCode::Char('=') => self.state.bump_font(1),
            KeyCode::Char('v') => self.toggle_listen().await,
            KeyCode::Char('V') => self.speak_last().await,
            KeyCode::Char('w') if self.state.tab == Tab::Artifacts => self.save_artifact().await,
            KeyCode::Char('j') if self.state.tab == Tab::Artifacts => {
                if self.state.artifact_sel + 1 < self.state.artifacts.len() {
                    self.state.artifact_sel += 1;
                }
            }
            KeyCode::Char('k') if self.state.tab == Tab::Artifacts => {
                self.state.artifact_sel = self.state.artifact_sel.saturating_sub(1);
            }
            KeyCode::Char('/') => {
                self.state.focus = Focus::Palette;
                self.state.palette_filter.clear();
            }
            KeyCode::Char('?') => {
                self.state.help = !self.state.help;
                self.state.focus = if self.state.help { Focus::Help } else { Focus::Normal };
            }
            KeyCode::Char('a') => {
                self.state.tab = if self.state.tab == Tab::Artifacts {
                    Tab::Transcript
                } else {
                    Tab::Artifacts
                };
                if self.state.tab == Tab::Artifacts {
                    self.refresh_artifacts().await;
                }
            }
            KeyCode::Char('s') => self.state.screen = Screen::Settings,
            KeyCode::Char('l') => {
                self.state.screen = Screen::Archives;
                self.refresh_archives().await;
            }
            KeyCode::Char('t') => self.state.tab = Tab::Transcript,
            KeyCode::Char('P') => {
                self.state.tab = Tab::Plan;
                self.refresh_plan().await;
            }
            KeyCode::Char('I') => self.state.tab = Tab::Info,
            KeyCode::Char('p') => self.parallel().await,
            KeyCode::Char('b') => {
                self.state.composer = "/bot ".into();
                self.state.focus = Focus::Insert;
            }
            KeyCode::Char('B') => {
                self.state.screen = Screen::Bots;
                self.refresh_bots().await;
            }
            KeyCode::Char(']') => self.cycle_ws(1).await,
            KeyCode::Char('[') => self.cycle_ws(-1).await,
            KeyCode::Char(c) if c.is_ascii_digit() && c != '0' => {
                let i = (c as u8 - b'1') as usize;
                if let Some(ws) = self.state.workstreams.get(i).cloned() {
                    self.focus_ws(&ws).await;
                }
            }
            KeyCode::Enter => {
                if self.state.tab == Tab::Artifacts {
                    self.open_artifact().await;
                } else {
                    self.state.focus = Focus::Insert;
                }
            }
            KeyCode::Esc => {
                if self.state.tab == Tab::Artifacts {
                    self.state.tab = Tab::Transcript;
                }
            }
            KeyCode::Up => self.state.scroll = self.state.scroll.saturating_add(1),
            KeyCode::Down => self.state.scroll = self.state.scroll.saturating_sub(1),
            _ => {
                self.state.quit_armed = false;
            }
        }
        Ok(false)
    }

    async fn key_pairing(&mut self, k: KeyEvent) -> Result<bool> {
        match k.code {
            KeyCode::Esc | KeyCode::Char('q') => return Ok(true),
            KeyCode::Tab | KeyCode::Down => {
                self.state.pairing_field = (self.state.pairing_field + 1) % 4;
            }
            KeyCode::Up => {
                self.state.pairing_field = (self.state.pairing_field + 3) % 4;
            }
            KeyCode::Enter => {
                let blob = self.state.pairing_ws.trim();
                if blob.starts_with('{') || blob.starts_with("grokback:") || blob.starts_with("scrollback:")
                {
                    if let Some(p) = pairing::parse(blob) {
                        self.apply_pair(p);
                    } else {
                        self.state.error = Some("QR is not a grokback pairing payload".into());
                        return Ok(false);
                    }
                } else {
                    self.state.cfg.ws_url = crate::ws_url::normalize(&self.state.pairing_ws);
                    self.state.cfg.secret = self.state.pairing_secret.clone();
                    self.state.cfg.bridge_url = self.state.pairing_bridge.clone();
                    self.state.cfg.bridge_token = self.state.pairing_token.clone();
                }
                let _ = self.state.cfg.save();
                self.bridge = Some(BridgeClient::new(
                    &self.state.cfg.bridge_url,
                    &self.state.cfg.bridge_token,
                ));
                if let Err(e) = self.bootstrap().await {
                    self.state.error = Some(e.to_string());
                }
            }
            KeyCode::Char(c) => match self.state.pairing_field {
                0 => self.state.pairing_ws.push(c),
                1 => self.state.pairing_secret.push(c),
                2 => self.state.pairing_bridge.push(c),
                3 => self.state.pairing_token.push(c),
                _ => {}
            },
            KeyCode::Backspace => match self.state.pairing_field {
                0 => {
                    self.state.pairing_ws.pop();
                }
                1 => {
                    self.state.pairing_secret.pop();
                }
                2 => {
                    self.state.pairing_bridge.pop();
                }
                3 => {
                    self.state.pairing_token.pop();
                }
                _ => {}
            },
            _ => {}
        }
        Ok(false)
    }

    async fn send(&mut self) {
        let text = self.state.composer.trim().to_string();
        if text.is_empty() {
            return;
        }
        if text.starts_with('/') {
            let name = text
                .trim_start_matches('/')
                .split_whitespace()
                .next()
                .unwrap_or("")
                .to_string();
            if self.run_client_command(&text).await {
                self.state.composer.clear();
                return;
            }
            let src = self
                .state
                .commands
                .iter()
                .find(|c| c.name == name)
                .map(|c| c.source.clone());
            if src.as_deref() == Some("client") {
                self.state.composer.clear();
                self.run_slash(&name, "client").await;
                return;
            }
        }
        let Some(sid) = self.state.session_id.clone() else {
            self.sys("no session");
            return;
        };
        let pins = self.state.pinned_mcp.clone();
        let label = {
            let mut s = String::new();
            for p in &pins {
                s.push('@');
                s.push_str(p);
                s.push(' ');
            }
            s.push_str(&text);
            s
        };
        self.state.items.push(crate::transcript::Item {
            id: format!("u{}", self.state.items.len()),
            session_id: sid.clone(),
            kind: Kind::User,
            text: label,
        });
        self.state.composer.clear();
        self.state.pinned_mcp.clear();
        self.state.listen_after_turn = self.state.voice_touched && self.state.cfg.listen_after_speak;
        self.state.voice_touched = false;
        self.state.status = Status::Running;
        self.state.activity = "running".into();
        let hint = if pins.is_empty() {
            String::new()
        } else {
            format!(
                "[Grokback] Prefer MCP server(s): {}. Use those tools if they help this turn. If a named server is disabled on the host, say so instead of inventing tools.",
                pins.join(", ")
            )
        };
        let acp = match &self.acp {
            Some(a) => a,
            None => return,
        };
        let blocks: Vec<&str> = [hint.as_str(), text.as_str()]
            .into_iter()
            .filter(|t| !t.is_empty())
            .collect();
        match acp.prompt_blocks(&sid, &blocks).await {
            Ok(_) => {
                transcript::flush_assistant(
                    &mut self.state.items,
                    &mut self.state.pending_assistant,
                    &sid,
                );
            }
            Err(e) if e.unknown_session() => {
                let cwd = self.state.cfg.cwd.clone();
                if acp.resume_session(&sid, &cwd).await.is_ok() {
                    if let Err(e2) = acp.prompt_blocks(&sid, &blocks).await {
                        self.sys(&e2.to_string());
                    }
                } else {
                    self.sys(&e.to_string());
                }
            }
            Err(e) => self.sys(&e.to_string()),
        }
    }

    async fn run_slash(&mut self, name: &str, source: &str) {
        if source == "client" {
            match name {
                "loop" | "bot" | "topic" => {
                    self.state.composer = format!("/{name} ");
                    self.state.focus = Focus::Insert;
                }
                _ => {
                    let _ = self.run_client_command(&format!("/{name}")).await;
                }
            }
            return;
        }
        if source == "agent" {
            self.state.composer = format!("/{name} ");
            self.state.focus = Focus::Insert;
            return;
        }
        self.sys(&format!("/{name}"));
    }

    async fn run_client_command(&mut self, raw: &str) -> bool {
        let name = raw
            .trim()
            .trim_start_matches('/')
            .split_whitespace()
            .next()
            .unwrap_or("")
            .to_ascii_lowercase();
        match name.as_str() {
            "cancel" | "stop" => {
                if let (Some(sid), Some(acp)) = (&self.state.session_id, &self.acp) {
                    acp.cancel(sid);
                }
                self.state.status = Status::Idle;
                self.sys("cancel sent");
                true
            }
            "new" | "project" => {
                self.state.cwd_draft = self.state.cfg.cwd.clone();
                self.state.screen = Screen::Home;
                true
            }
            "parallel" => {
                self.parallel().await;
                true
            }
            "sessions" | "archives" => {
                self.state.screen = Screen::Archives;
                self.state.list_sel = 0;
                self.refresh_archives().await;
                true
            }
            "knowledge" => {
                self.state.screen = Screen::Knowledge;
                self.state.list_sel = 0;
                self.refresh_knowledge().await;
                true
            }
            "topic" => {
                let rest = raw.trim().trim_start_matches('/').replacen("topic", "", 1);
                let rest = rest.trim();
                if rest.is_empty() {
                    self.state.screen = Screen::Knowledge;
                    self.refresh_knowledge().await;
                } else {
                    let slug = rest.split_whitespace().next().unwrap_or("");
                    let label = rest.split_once(' ').map(|(_, l)| l.trim()).filter(|s| !s.is_empty());
                    self.set_topic(slug, label).await;
                }
                true
            }
            "life" => {
                if let Some(h) = dirs::home_dir() {
                    let cwd = h.join("life").to_string_lossy().into_owned();
                    self.switch_project(&cwd).await;
                }
                true
            }
            "bot" => {
                self.start_bot(raw).await;
                true
            }
            "bots" => {
                self.state.screen = Screen::Bots;
                self.state.list_sel = 0;
                self.refresh_bots().await;
                true
            }
            "mcp" => {
                self.refresh_mcp().await;
                self.state.focus = Focus::Mcp;
                self.state.mcp_filter.clear();
                true
            }
            "settings" => {
                self.state.screen = Screen::Settings;
                true
            }
            "loop" => {
                let rest = raw.trim().trim_start_matches('/').replacen("loop", "", 1);
                let rest = rest.trim();
                let interval = rest.split_whitespace().next().unwrap_or("");
                let prompt = rest.split_once(' ').map(|(_, p)| p.trim()).unwrap_or("");
                if prompt.is_empty() {
                    self.sys("usage: /loop 1d prompt");
                } else {
                    self.create_routine(interval, prompt).await;
                }
                true
            }
            "help" => {
                self.state.help = true;
                self.state.focus = Focus::Help;
                true
            }
            "compact" => false,
            _ => false,
        }
    }

    async fn parallel(&mut self) {
        if self.state.workstreams.len() >= LIVE_CAP {
            self.sys("live cap 16");
            return;
        }
        let parent = self
            .state
            .focused_ws
            .clone()
            .or_else(|| self.state.workstreams.first().map(|w| w.id.clone()));
        let Some(parent) = parent else { return };
        let Some(b) = &self.bridge else {
            self.sys("no bridge");
            return;
        };
        match b.parallel(&parent, None).await {
            Ok(v) => {
                let id = v.get("id").and_then(|x| x.as_str()).unwrap_or("").to_string();
                let cwd = v
                    .get("cwd")
                    .and_then(|x| x.as_str())
                    .unwrap_or(&self.state.cfg.cwd)
                    .to_string();
                if !id.is_empty() {
                    if let Err(e) = self.new_on_ws(&id, &cwd).await {
                        self.sys(&e.to_string());
                    }
                }
                self.refresh_workstreams().await;
            }
            Err(e) => self.sys(&e.to_string()),
        }
    }

    async fn cycle_ws(&mut self, delta: i32) {
        let n = self.state.workstreams.len() as i32;
        if n == 0 {
            return;
        }
        let cur = self
            .state
            .workstreams
            .iter()
            .position(|w| Some(w.id.as_str()) == self.state.focused_ws.as_deref())
            .unwrap_or(0) as i32;
        let i = ((cur + delta).rem_euclid(n)) as usize;
        let ws = self.state.workstreams[i].clone();
        self.focus_ws(&ws).await;
    }

    async fn focus_ws(&mut self, ws: &Workstream) {
        if let Some(sid) = &ws.acp_session_id {
            if let Err(e) = self.attach(&ws.id, sid, &ws.cwd).await {
                self.sys(&e.to_string());
            }
        } else if let Err(e) = self.new_on_ws(&ws.id, &ws.cwd).await {
            self.sys(&e.to_string());
        }
    }

    async fn refresh_archives(&mut self) {
        if let Some(b) = &self.bridge {
            if let Ok(r) = b.archives(&self.state.archive_q).await {
                self.state.archives = r;
            }
        }
    }
    async fn refresh_bots(&mut self) {
        if let Some(b) = &self.bridge {
            if let Ok(r) = b.bots().await {
                self.state.bots = r;
            }
        }
    }
    async fn refresh_knowledge(&mut self) {
        if let Some(b) = &self.bridge {
            if let Ok(r) = b.knowledge_search(&self.state.knowledge_q).await {
                self.state.knowledge = r;
            }
        }
    }
    async fn refresh_mcp(&mut self) {
        if let Some(b) = &self.bridge {
            if let Ok(r) = b.mcp().await {
                let n = r.len();
                self.state.mcp = r;
                self.sys(&format!("{n} mcp"));
            }
        }
    }
    async fn refresh_artifacts(&mut self) {
        if let Some(b) = &self.bridge {
            if let Ok(r) = b.artifacts().await {
                self.state.artifacts = r;
            }
        }
    }
    async fn refresh_plan(&mut self) {
        let Some(sid) = self.state.session_id.clone() else { return };
        if let Some(b) = &self.bridge {
            if let Ok(p) = b.session_plan(&sid).await {
                self.state.plan_md = p
                    .get("planMd")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
            }
        }
    }
    async fn open_artifact(&mut self) {
        let Some(a) = self.state.artifacts.get(self.state.artifact_sel) else {
            return;
        };
        let path = a
            .get("path")
            .or_else(|| a.get("id"))
            .and_then(|v| v.as_str())
            .unwrap_or("");
        let mime = a.get("mime").and_then(|v| v.as_str()).unwrap_or("");
        if mime.starts_with("text/") || mime.contains("json") || mime.contains("markdown") {
            if let Some(b) = &self.bridge {
                if let Ok(bytes) = b.artifact_bytes(path).await {
                    self.state.plan_md = String::from_utf8_lossy(&bytes).into_owned();
                    self.state.tab = Tab::Plan;
                }
            }
        } else {
            let _ = std::process::Command::new("xdg-open").arg(path).spawn();
            self.sys(&format!("xdg-open {path}"));
        }
    }

    fn apply_pair(&mut self, p: pairing::Pairing) {
        self.state.cfg.ws_url = p.ws_url.clone();
        self.state.cfg.secret = p.secret.clone();
        if let Some(b) = p.bridge_url {
            self.state.cfg.bridge_url = b;
        }
        if let Some(t) = p.bridge_token {
            self.state.cfg.bridge_token = t;
        }
        if let Some(n) = p.host_name {
            self.state.cfg.host_name = n;
        }
        self.state.pairing_ws = self.state.cfg.ws_url.clone();
        self.state.pairing_secret = self.state.cfg.secret.clone();
        self.state.pairing_bridge = self.state.cfg.bridge_url.clone();
        self.state.pairing_token = self.state.cfg.bridge_token.clone();
    }

    fn pin_mcp(&mut self, name: &str) {
        if !self.state.pinned_mcp.iter().any(|n| n == name) {
            self.state.pinned_mcp.push(name.to_string());
        }
        let mut c = self.state.composer.clone();
        if let Some(i) = c.rfind('@') {
            c.truncate(i);
        }
        self.state.composer = c.trim_end().to_string();
        if !self.state.composer.is_empty() && !self.state.composer.ends_with(' ') {
            self.state.composer.push(' ');
        }
        self.state.mcp_filter.clear();
    }

    async fn key_overlay(&mut self, k: KeyEvent) -> Result<bool> {
        if k.code == KeyCode::Char('q') && k.modifiers.contains(KeyModifiers::CONTROL) {
            return Ok(true);
        }
        match self.state.screen {
            Screen::Settings => self.key_settings(k).await,
            Screen::Home => self.key_home(k).await,
            Screen::Archives | Screen::Bots | Screen::Knowledge => self.key_list(k).await,
            _ => Ok(false),
        }
    }

    async fn key_settings(&mut self, k: KeyEvent) -> Result<bool> {
        const N: usize = 7;
        match k.code {
            KeyCode::Esc | KeyCode::Char('q') => self.state.screen = Screen::Session,
            KeyCode::Up | KeyCode::Char('k') => {
                self.state.settings_idx = self.state.settings_idx.saturating_sub(1);
            }
            KeyCode::Down | KeyCode::Char('j') => {
                self.state.settings_idx = (self.state.settings_idx + 1).min(N - 1);
            }
            KeyCode::Enter | KeyCode::Char(' ') => self.toggle_setting().await,
            _ => {}
        }
        Ok(false)
    }

    async fn toggle_setting(&mut self) {
        match self.state.settings_idx {
            0 => {
                self.state.cfg.auto_scroll = !self.state.cfg.auto_scroll;
            }
            1 => {
                self.state.cfg.tts_enabled = !self.state.cfg.tts_enabled;
            }
            2 => {
                self.state.cfg.listen_after_speak = !self.state.cfg.listen_after_speak;
            }
            3 => {
                self.state.cfg.host_stt = !self.state.cfg.host_stt;
            }
            4 => {
                self.state.cfg.host_piper = !self.state.cfg.host_piper;
            }
            5 => {
                self.state.cfg.tts_rate = voice::next_rate(self.state.cfg.tts_rate);
            }
            6 => {
                let ru = self.state.items.iter().rev().any(|i| voice::lang_of(&i.text) == "ru");
                self.speak_now(
                    if ru {
                        "Проверка речи."
                    } else {
                        "Grokback. Speech check."
                    },
                    false,
                )
                .await;
            }
            _ => {}
        }
        self.state.persist();
    }

    async fn key_home(&mut self, k: KeyEvent) -> Result<bool> {
        match k.code {
            KeyCode::Esc | KeyCode::Char('q') => self.state.screen = Screen::Session,
            KeyCode::Enter => {
                let cwd = self.state.cwd_draft.trim().to_string();
                if cwd.is_empty() {
                    self.sys("cwd required");
                } else {
                    self.switch_project(&cwd).await;
                }
            }
            KeyCode::Backspace => {
                self.state.cwd_draft.pop();
            }
            KeyCode::Char(c) => self.state.cwd_draft.push(c),
            _ => {}
        }
        Ok(false)
    }

    async fn key_list(&mut self, k: KeyEvent) -> Result<bool> {
        let n = match self.state.screen {
            Screen::Archives => self.state.archives.len(),
            Screen::Bots => self.state.bots.len(),
            Screen::Knowledge => self.state.knowledge.len(),
            _ => 0,
        };
        match k.code {
            KeyCode::Esc => self.state.screen = Screen::Session,
            KeyCode::Char('q') => self.state.screen = Screen::Session,
            KeyCode::Up | KeyCode::Char('k') => {
                self.state.list_sel = self.state.list_sel.saturating_sub(1);
            }
            KeyCode::Down | KeyCode::Char('j') => {
                if n > 0 {
                    self.state.list_sel = (self.state.list_sel + 1).min(n - 1);
                }
            }
            KeyCode::Enter => self.activate_list_sel().await,
            KeyCode::Backspace => match self.state.screen {
                Screen::Archives => {
                    self.state.archive_q.pop();
                    self.refresh_archives().await;
                }
                Screen::Knowledge => {
                    self.state.knowledge_q.pop();
                    self.refresh_knowledge().await;
                }
                _ => {}
            },
            KeyCode::Char(c) => match self.state.screen {
                Screen::Archives => {
                    self.state.archive_q.push(c);
                    self.refresh_archives().await;
                }
                Screen::Knowledge => {
                    self.state.knowledge_q.push(c);
                    self.refresh_knowledge().await;
                }
                _ => {}
            },
            _ => {}
        }
        Ok(false)
    }

    async fn activate_list_sel(&mut self) {
        let i = self.state.list_sel;
        match self.state.screen {
            Screen::Archives => {
                if let Some(hit) = self.state.archives.get(i).cloned() {
                    self.open_archive(&hit).await;
                }
            }
            Screen::Bots => {
                if let Some(bot) = self.state.bots.get(i).cloned() {
                    self.open_bot(&bot).await;
                }
            }
            Screen::Knowledge => {
                if let Some(hit) = self.state.knowledge.get(i).cloned() {
                    let path = hit
                        .get("path")
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    let id = path
                        .rsplit('/')
                        .next()
                        .unwrap_or("")
                        .rsplit_once('.')
                        .map(|(a, _)| a)
                        .unwrap_or(path);
                    let title = hit.get("title").and_then(|v| v.as_str());
                    if !id.is_empty() {
                        self.set_topic(id, title).await;
                    }
                    self.state.screen = Screen::Session;
                }
            }
            _ => {}
        }
    }

    async fn open_archive(&mut self, hit: &Value) {
        let sid = hit
            .get("sessionId")
            .or_else(|| hit.get("id"))
            .and_then(|v| v.as_str())
            .unwrap_or("");
        let cwd = hit
            .get("cwd")
            .and_then(|v| v.as_str())
            .unwrap_or(&self.state.cfg.cwd)
            .to_string();
        if sid.is_empty() {
            return;
        }
        if let Some(ws) = self
            .state
            .workstreams
            .iter()
            .find(|w| w.acp_session_id.as_deref() == Some(sid))
            .cloned()
        {
            self.state.screen = Screen::Session;
            self.focus_ws(&ws).await;
            return;
        }
        if self.state.workstreams.len() >= LIVE_CAP {
            self.sys("live cap 16");
            return;
        }
        let parent = self
            .state
            .focused_ws
            .clone()
            .unwrap_or_else(|| "home".into());
        let Some(b) = &self.bridge else {
            if let Err(e) = self.attach("home", sid, &cwd).await {
                self.sys(&e.to_string());
            }
            return;
        };
        match b.parallel(&parent, None).await {
            Ok(v) => {
                let id = v.get("id").and_then(|x| x.as_str()).unwrap_or("").to_string();
                if !id.is_empty() {
                    if let Err(e) = b
                        .patch_workstream(&id, json!({ "acpSessionId": sid }))
                        .await
                    {
                        self.sys(&e.to_string());
                    }
                    if let Err(e) = self.attach(&id, sid, &cwd).await {
                        self.sys(&e.to_string());
                    }
                }
                self.refresh_workstreams().await;
                self.state.screen = Screen::Session;
            }
            Err(e) => self.sys(&e.to_string()),
        }
    }

    async fn open_bot(&mut self, bot: &Value) {
        let id = bot.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
        if id.is_empty() {
            return;
        }
        let Some(b) = &self.bridge else {
            self.sys("no bridge");
            return;
        };
        match b.activate_workstream(&id).await {
            Ok(v) => {
                let cwd = v
                    .get("cwd")
                    .or_else(|| bot.get("cwd"))
                    .and_then(|x| x.as_str())
                    .unwrap_or(&self.state.cfg.cwd)
                    .to_string();
                let acp = v
                    .get("acpSessionId")
                    .or_else(|| bot.get("acpSessionId"))
                    .and_then(|x| x.as_str())
                    .map(|s| s.to_string());
                self.refresh_workstreams().await;
                if let Some(sid) = acp {
                    if let Err(e) = self.attach(&id, &sid, &cwd).await {
                        self.sys(&e.to_string());
                    }
                } else if let Err(e) = self.new_on_ws(&id, &cwd).await {
                    self.sys(&e.to_string());
                }
                self.state.screen = Screen::Session;
            }
            Err(e) => self.sys(&e.to_string()),
        }
    }

    async fn switch_project(&mut self, cwd: &str) {
        let ids: Vec<String> = self.state.workstreams.iter().map(|w| w.id.clone()).collect();
        if let Some(b) = &self.bridge {
            for id in ids {
                let _ = b.archive_workstream(&id).await;
            }
        }
        self.state.cfg.cwd = cwd.to_string();
        self.state.persist();
        self.state.items.clear();
        self.state.session_id = None;
        if let Err(e) = self.bootstrap().await {
            self.sys(&e.to_string());
        }
    }

    async fn start_bot(&mut self, raw: &str) {
        let spec = raw.trim().trim_start_matches('/').replacen("bot", "", 1);
        let spec = spec.trim();
        let name = spec.split('|').next().unwrap_or("").trim();
        let desc = spec.split_once('|').map(|(_, d)| d.trim()).filter(|s| !s.is_empty());
        if name.is_empty() {
            self.sys("usage: /bot Name | job");
            return;
        }
        let Some(b) = &self.bridge else {
            self.sys("bridge required for bots");
            return;
        };
        match b.create_bot(name, desc).await {
            Ok(v) => {
                let live = v.get("live").and_then(|x| x.as_bool()).unwrap_or(true);
                let id = v.get("id").and_then(|x| x.as_str()).unwrap_or("").to_string();
                let cwd = v
                    .get("cwd")
                    .and_then(|x| x.as_str())
                    .unwrap_or(&self.state.cfg.cwd)
                    .to_string();
                let profile = v
                    .get("agentProfile")
                    .and_then(|x| x.as_str())
                    .map(|s| s.to_string());
                self.refresh_bots().await;
                if !live {
                    self.sys(&format!("bot {name} parked (live cap). B then enter."));
                    self.state.screen = Screen::Bots;
                    return;
                }
                if id.is_empty() {
                    return;
                }
                let yolo = self.state.cfg.always_approve;
                let created = if let Some(acp) = &self.acp {
                    acp.new_session(&cwd, yolo, profile.as_deref()).await
                } else {
                    Err(crate::acp::AcpError::Msg("no acp".into()))
                };
                match created {
                    Ok(sid) => {
                        if let Some(b) = &self.bridge {
                            let _ = b.patch_workstream(&id, json!({ "acpSessionId": sid })).await;
                        }
                        self.state.session_id = Some(sid);
                        self.state.focused_ws = Some(id);
                        self.state.cfg.cwd = cwd;
                        self.state.screen = Screen::Session;
                        self.refresh_workstreams().await;
                    }
                    Err(e) => self.sys(&e.to_string()),
                }
            }
            Err(e) => self.sys(&e.to_string()),
        }
    }

    async fn set_topic(&mut self, id: &str, label: Option<&str>) {
        let Some(ws) = self.state.focused_ws.clone() else {
            return;
        };
        if let Some(b) = &self.bridge {
            let mut body = json!({ "topicId": id });
            body["topicLabel"] = json!(label.unwrap_or(id));
            let _ = b.patch_workstream(&ws, body).await;
        }
        self.state.topic_id = Some(id.to_string());
        self.state.topic_label = Some(label.unwrap_or(id).to_string());
        self.sys(&format!("topic {id}"));
    }

    async fn create_routine(&mut self, interval: &str, prompt: &str) {
        let ws = self
            .state
            .focused_ws
            .clone()
            .unwrap_or_else(|| "home".into());
        let Some(b) = &self.bridge else {
            self.sys("bridge required for routines");
            return;
        };
        match b.create_routine(&ws, interval, prompt).await {
            Ok(v) => {
                let id = v.get("id").and_then(|x| x.as_str()).unwrap_or("?");
                self.state.next_routine = format!("every {interval}");
                self.sys(&format!("routine {id} every {interval}"));
            }
            Err(_) => self.sys("routine failed (interval min 60s)"),
        }
    }

    async fn poll_routines(&mut self) {
        if self.state.status == Status::Running {
            return;
        }
        let Some(b) = &self.bridge else { return };
        let Ok(due) = b.due_routines().await else { return };
        let Some(first) = due.first() else { return };
        let rid = first.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
        let prompt = first
            .get("prompt")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let ws_id = first
            .get("workstreamId")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        if rid.is_empty() || prompt.is_empty() {
            return;
        }
        let Ok(claimed) = b.claim_routine(&rid).await else { return };
        let claim_id = claimed
            .get("id")
            .and_then(|v| v.as_str())
            .unwrap_or(&rid)
            .to_string();
        self.state.pending_routine = Some(claim_id);
        if !ws_id.is_empty() {
            if let Some(ws) = self.state.workstreams.iter().find(|w| w.id == ws_id).cloned() {
                if self.state.focused_ws.as_deref() != Some(ws_id.as_str()) {
                    self.focus_ws(&ws).await;
                }
            }
        }
        let Some(sid) = self.state.session_id.clone() else { return };
        self.state.composer = prompt;
        let _ = sid;
        let text = self.state.composer.clone();
        self.state.composer.clear();
        // Re-enter send path without slash handling.
        let Some(acp) = &self.acp else { return };
        self.state.status = Status::Running;
        let _ = acp.prompt(&sid, &text).await;
    }

    async fn save_artifact(&mut self) {
        let Some(a) = self.state.artifacts.get(self.state.artifact_sel).cloned() else {
            return;
        };
        let path = a
            .get("path")
            .or_else(|| a.get("id"))
            .and_then(|v| v.as_str())
            .unwrap_or("");
        let name = a
            .get("title")
            .or_else(|| a.get("relative"))
            .and_then(|v| v.as_str())
            .unwrap_or("artifact")
            .rsplit('/')
            .next()
            .unwrap_or("artifact");
        let Some(b) = &self.bridge else { return };
        match b.artifact_bytes(path).await {
            Ok(bytes) => {
                let dir = dirs::download_dir()
                    .or_else(dirs::home_dir)
                    .unwrap_or_else(|| PathBuf::from("."))
                    .join("Grokback");
                if let Err(e) = std::fs::create_dir_all(&dir) {
                    self.sys(&e.to_string());
                    return;
                }
                let dest = dir.join(name);
                match std::fs::write(&dest, bytes) {
                    Ok(()) => self.sys(&format!("saved  Grokback/{}  ·  enter open", name)),
                    Err(e) => self.sys(&e.to_string()),
                }
            }
            Err(e) => self.sys(&e.to_string()),
        }
    }

    async fn toggle_listen(&mut self) {
        if self.state.listening {
            self.stop_listen(true).await;
        } else {
            self.start_listen(Duration::from_millis(voice::MAX_MS)).await;
        }
    }

    async fn start_listen(&mut self, cap: Duration) {
        if !self.state.cfg.host_stt {
            self.sys("host whisper off");
            return;
        }
        if self.state.listening {
            return;
        }
        let path = voice::tmp_wav();
        match voice::start_record(&path).await {
            Ok(child) => {
                self.listen = Some(child);
                self.listen_path = Some(path);
                self.listen_started = Some(Instant::now());
                self.listen_cap = cap;
                self.state.listening = true;
                self.state.voice_touched = true;
                self.state.activity = "listen".into();
            }
            Err(e) => self.sys(&format!("arecord: {e}")),
        }
    }

    async fn stop_listen(&mut self, transcribe: bool) {
        self.state.listening = false;
        if let Some(child) = self.listen.take() {
            voice::stop_record(child).await;
        }
        let path = self.listen_path.take();
        self.listen_started = None;
        if !transcribe {
            return;
        }
        let Some(path) = path else { return };
        let Ok(wav) = tokio::fs::read(&path).await else {
            self.sys("no wav");
            return;
        };
        let _ = tokio::fs::remove_file(&path).await;
        if voice::wav_too_quiet(&wav) {
            self.sys("quiet");
            return;
        }
        let Some(b) = &self.bridge else {
            self.sys("no bridge");
            return;
        };
        match b.transcribe(&wav, "auto").await {
            Ok(text) => {
                if !self.state.composer.is_empty() && !self.state.composer.ends_with(' ') {
                    self.state.composer.push(' ');
                }
                self.state.composer.push_str(&text);
                self.state.focus = Focus::Insert;
                self.state.activity = "idle".into();
            }
            Err(e) => self.sys(&e.to_string()),
        }
    }

    async fn speak_last(&mut self) {
        let last = self
            .state
            .items
            .iter()
            .rev()
            .find(|i| i.kind == Kind::Assistant)
            .map(|i| i.text.clone())
            .unwrap_or_default();
        let line = voice::for_read_aloud(&last);
        if line.is_empty() {
            return;
        }
        self.speak_now(&line, false).await;
    }

    async fn speak_now(&mut self, text: &str, arm_mic: bool) {
        if text.is_empty() {
            if arm_mic {
                self.start_listen(Duration::from_millis(voice::LISTEN_MS)).await;
            }
            return;
        }
        if !self.state.cfg.tts_enabled {
            if arm_mic {
                self.start_listen(Duration::from_millis(voice::LISTEN_MS)).await;
            }
            return;
        }
        if !self.state.cfg.host_piper || !self.state.piper_ok {
            if arm_mic {
                self.start_listen(Duration::from_millis(voice::LISTEN_MS)).await;
            }
            return;
        }
        let lang = voice::lang_of(text);
        let scale = voice::length_scale(self.state.cfg.tts_rate);
        self.state.speaking = true;
        let wav = if let Some(b) = &self.bridge {
            b.speak(text, lang, scale).await
        } else {
            Err(crate::bridge::BridgeError::Msg("no bridge".into()))
        };
        match wav {
            Ok(wav) => {
                let _ = voice::play_wav(&wav).await;
            }
            Err(e) => self.sys(&e.to_string()),
        }
        self.state.speaking = false;
        if arm_mic {
            self.start_listen(Duration::from_millis(voice::LISTEN_MS)).await;
        }
    }
}
