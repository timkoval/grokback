use std::fs;
use std::io;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::ws_url;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct TuiConfig {
    pub host_name: String,
    pub ws_url: String,
    pub secret: String,
    pub bridge_url: String,
    pub bridge_token: String,
    pub cwd: String,
    #[serde(default = "default_true")]
    pub auto_scroll: bool,
    pub always_approve: bool,
    pub listen_after_speak: bool,
    #[serde(default = "default_true")]
    pub host_stt: bool,
    #[serde(default = "default_true")]
    pub host_piper: bool,
    #[serde(default = "default_true")]
    pub tts_enabled: bool,
    pub tts_rate: f32,
    pub font_sp: u8,
    #[serde(default = "default_true")]
    pub workstreams_home: bool,
}

fn default_true() -> bool {
    true
}

impl TuiConfig {
    pub fn config_path() -> PathBuf {
        dirs::config_dir()
            .unwrap_or_else(|| PathBuf::from("."))
            .join("grokback")
            .join("tui.toml")
    }

    pub fn load_file(path: &Path) -> io::Result<Self> {
        let raw = fs::read_to_string(path)?;
        let mut cfg: Self = toml::from_str(&raw).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
        cfg.normalize();
        Ok(cfg)
    }

    pub fn save(&self) -> io::Result<()> {
        let path = Self::config_path();
        if let Some(dir) = path.parent() {
            fs::create_dir_all(dir)?;
        }
        let body = toml::to_string_pretty(self).map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
        fs::write(&path, body)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&path, fs::Permissions::from_mode(0o600));
        }
        Ok(())
    }

    pub fn normalize(&mut self) {
        if !self.ws_url.is_empty() {
            self.ws_url = ws_url::normalize(&self.ws_url);
        }
        if self.host_name.is_empty() {
            self.host_name = "desk".into();
        }
        if self.cwd.is_empty() {
            if let Some(h) = dirs::home_dir() {
                self.cwd = h.to_string_lossy().into_owned();
            }
        }
        if self.tts_rate <= 0.0 {
            self.tts_rate = 1.0;
        }
        if !(13..=22).contains(&self.font_sp) {
            self.font_sp = 16;
        }
    }

    pub fn has_host(&self) -> bool {
        !self.secret.is_empty() && !self.ws_url.is_empty()
    }

    /// Loopback pair from `~/.grok/bridge.token` + agent secret. Never logs secrets.
    pub fn auto_pair() -> Self {
        let mut cfg = Self {
            host_name: "desk".into(),
            ws_url: ws_url::normalize("ws://127.0.0.1:2419"),
            secret: read_agent_secret(),
            bridge_url: "http://127.0.0.1:7429".into(),
            bridge_token: read_bridge_token(),
            cwd: dirs::home_dir()
                .map(|p| p.to_string_lossy().into_owned())
                .unwrap_or_default(),
            auto_scroll: true,
            always_approve: false,
            listen_after_speak: false,
            host_stt: true,
            host_piper: true,
            tts_enabled: true,
            tts_rate: 1.0,
            font_sp: 16,
            workstreams_home: true,
        };
        if let Ok(disk) = Self::load_file(&Self::config_path()) {
            if !disk.ws_url.is_empty() {
                cfg.ws_url = disk.ws_url;
            }
            if !disk.secret.is_empty() {
                cfg.secret = disk.secret;
            }
            if !disk.bridge_url.is_empty() {
                cfg.bridge_url = disk.bridge_url;
            }
            if !disk.bridge_token.is_empty() {
                cfg.bridge_token = disk.bridge_token;
            }
            if !disk.host_name.is_empty() {
                cfg.host_name = disk.host_name;
            }
            if !disk.cwd.is_empty() {
                cfg.cwd = disk.cwd;
            }
            cfg.auto_scroll = disk.auto_scroll;
            cfg.always_approve = disk.always_approve;
            cfg.listen_after_speak = disk.listen_after_speak;
            cfg.host_stt = disk.host_stt;
            cfg.host_piper = disk.host_piper;
            cfg.tts_enabled = disk.tts_enabled;
            if disk.tts_rate > 0.0 {
                cfg.tts_rate = disk.tts_rate;
            }
            if disk.font_sp >= 13 {
                cfg.font_sp = disk.font_sp;
            }
            cfg.workstreams_home = disk.workstreams_home;
        }
        cfg.normalize();
        cfg
    }

    pub fn apply_cli(
        &mut self,
        ws: Option<&str>,
        secret: Option<&str>,
        bridge: Option<&str>,
        token: Option<&str>,
        cwd: Option<&str>,
    ) {
        if let Some(v) = ws {
            self.ws_url = ws_url::normalize(v);
        }
        if let Some(v) = secret {
            self.secret = v.to_string();
        }
        if let Some(v) = bridge {
            self.bridge_url = v.trim_end_matches('/').to_string();
        }
        if let Some(v) = token {
            self.bridge_token = v.to_string();
        }
        if let Some(v) = cwd {
            self.cwd = v.to_string();
        }
    }
}

fn grok_home() -> PathBuf {
    std::env::var("GROK_HOME")
        .map(PathBuf::from)
        .unwrap_or_else(|_| dirs::home_dir().unwrap_or_default().join(".grok"))
}

fn read_bridge_token() -> String {
    if let Ok(t) = std::env::var("GROKBACK_BRIDGE_TOKEN") {
        return t.trim().to_string();
    }
    let p = grok_home().join("bridge.token");
    fs::read_to_string(p)
        .map(|s| s.trim().to_string())
        .unwrap_or_default()
}

fn read_agent_secret() -> String {
    if let Ok(s) = std::env::var("GROK_AGENT_SECRET") {
        if !s.is_empty() {
            return s;
        }
    }
    for candidate in [
        PathBuf::from("grokback-bridge.toml"),
        PathBuf::from("bridge/grokback-bridge.toml"),
        grok_home().join("grokback-bridge.toml"),
    ] {
        if let Ok(raw) = fs::read_to_string(&candidate) {
            if let Ok(v) = raw.parse::<toml::Value>() {
                if let Some(s) = v.get("agent_secret").and_then(|x| x.as_str()) {
                    if !s.is_empty() {
                        return s.to_string();
                    }
                }
            }
        }
    }
    let env_file = dirs::config_dir()
        .unwrap_or_default()
        .join("grokback")
        .join("env");
    if let Ok(raw) = fs::read_to_string(env_file) {
        for line in raw.lines() {
            let line = line.trim();
            if let Some(rest) = line.strip_prefix("GROK_AGENT_SECRET=") {
                return rest.trim().trim_matches('"').to_string();
            }
        }
    }
    String::new()
}
