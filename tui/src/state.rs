use serde_json::Value;

use crate::acp::PermOpt;
use crate::config::TuiConfig;
use crate::transcript::Item;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Screen {
    Pairing,
    Home,
    Session,
    Settings,
    Archives,
    Bots,
    Knowledge,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Tab {
    Transcript,
    Plan,
    Info,
    Artifacts,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Focus {
    Normal,
    Insert,
    Palette,
    Mcp,
    Help,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Status {
    Idle,
    Running,
    AwaitingPermission,
    Unknown,
}

#[derive(Debug, Clone)]
pub struct Workstream {
    pub id: String,
    pub name: String,
    pub cwd: String,
    pub acp_session_id: Option<String>,
    pub status: String,
    pub pending_perm: bool,
}

#[derive(Debug, Clone)]
pub struct SlashCmd {
    pub name: String,
    pub source: String,
    pub description: String,
}

#[derive(Debug, Clone)]
pub struct PendingPerm {
    pub request_id: Value,
    pub session_id: String,
    pub tool: String,
    pub summary: String,
    pub options: Vec<PermOpt>,
}

#[derive(Debug, Clone)]
pub struct PendingPlan {
    pub request_id: Value,
    pub session_id: String,
    pub preview: String,
}

#[derive(Debug, Clone)]
pub struct PendingQ {
    pub request_id: Value,
    pub session_id: String,
    pub questions: Vec<Value>,
    pub index: usize,
}

pub const LIVE_CAP: usize = 16;

pub struct AppState {
    pub screen: Screen,
    pub tab: Tab,
    pub focus: Focus,
    pub cfg: TuiConfig,
    pub status: Status,
    pub activity: String,
    pub error: Option<String>,
    pub items: Vec<Item>,
    pub pending_assistant: String,
    pub composer: String,
    pub palette_filter: String,
    pub commands: Vec<SlashCmd>,
    pub workstreams: Vec<Workstream>,
    pub focused_ws: Option<String>,
    pub session_id: Option<String>,
    pub model: String,
    pub pending: Option<PendingPerm>,
    pub pending_plan: Option<PendingPlan>,
    pub pending_q: Option<PendingQ>,
    pub archives: Vec<Value>,
    pub archive_q: String,
    pub bots: Vec<Value>,
    pub knowledge: Vec<Value>,
    pub knowledge_q: String,
    pub artifacts: Vec<Value>,
    pub artifact_sel: usize,
    pub plan_md: String,
    pub mcp: Vec<Value>,
    pub pinned_mcp: Vec<String>,
    pub mcp_filter: String,
    pub settings_idx: usize,
    pub list_sel: usize,
    pub topic_id: Option<String>,
    pub topic_label: Option<String>,
    pub cwd_draft: String,
    pub listening: bool,
    pub speaking: bool,
    pub whisper_ok: bool,
    pub piper_ok: bool,
    pub next_routine: String,
    pub voice_touched: bool,
    pub listen_after_turn: bool,
    pub pending_routine: Option<String>,
    pub pairing_field: usize,
    pub pairing_ws: String,
    pub pairing_secret: String,
    pub pairing_bridge: String,
    pub pairing_token: String,
    pub help: bool,
    pub scroll: usize,
    pub quit_armed: bool,
}

impl AppState {
    pub fn new(mut cfg: TuiConfig) -> Self {
        cfg.normalize();
        let pairing_ws = cfg.ws_url.clone();
        let pairing_secret = cfg.secret.clone();
        let pairing_bridge = cfg.bridge_url.clone();
        let pairing_token = cfg.bridge_token.clone();
        let cwd_draft = cfg.cwd.clone();
        let screen = if cfg.has_host() {
            Screen::Session
        } else {
            Screen::Pairing
        };
        Self {
            screen,
            tab: Tab::Transcript,
            focus: Focus::Normal,
            cfg,
            status: Status::Unknown,
            activity: "idle".into(),
            error: None,
            items: Vec::new(),
            pending_assistant: String::new(),
            composer: String::new(),
            palette_filter: String::new(),
            commands: crate::commands::client_commands(),
            workstreams: Vec::new(),
            focused_ws: None,
            session_id: None,
            model: String::new(),
            pending: None,
            pending_plan: None,
            pending_q: None,
            archives: Vec::new(),
            archive_q: String::new(),
            bots: Vec::new(),
            knowledge: Vec::new(),
            knowledge_q: String::new(),
            artifacts: Vec::new(),
            artifact_sel: 0,
            plan_md: String::new(),
            mcp: Vec::new(),
            pinned_mcp: Vec::new(),
            mcp_filter: String::new(),
            settings_idx: 0,
            list_sel: 0,
            topic_id: None,
            topic_label: None,
            cwd_draft,
            listening: false,
            speaking: false,
            whisper_ok: false,
            piper_ok: false,
            next_routine: String::new(),
            voice_touched: false,
            listen_after_turn: false,
            pending_routine: None,
            pairing_field: 0,
            pairing_ws,
            pairing_secret,
            pairing_bridge,
            pairing_token,
            help: false,
            scroll: 0,
            quit_armed: false,
        }
    }

    pub fn cwd_base(&self) -> String {
        self.cfg
            .cwd
            .trim_end_matches('/')
            .rsplit('/')
            .next()
            .unwrap_or("")
            .to_string()
    }

    pub fn bump_font(&mut self, delta: i32) {
        let n = (self.cfg.font_sp as i32 + delta).clamp(13, 22) as u8;
        self.cfg.font_sp = n;
        let _ = self.cfg.save();
    }

    pub fn persist(&self) {
        let _ = self.cfg.save();
    }

    pub fn spin(&self) -> (&'static str, ratatui::style::Style) {
        use crate::theme;
        match self.status {
            Status::Running => ("⠋", theme::green()),
            Status::AwaitingPermission => ("!", theme::amber()),
            Status::Idle => ("●", theme::green()),
            Status::Unknown => ("○", theme::dim()),
        }
    }
}
