//! Grokback desktop TUI library (binary is `grokback`).

pub mod acp;
pub mod app;
pub mod bridge;
pub mod commands;
pub mod config;
pub mod pairing;
pub mod state;
pub mod theme;
pub mod transcript;
pub mod ui;
pub mod voice;
pub mod ws_url;

pub const VERSION: &str = env!("CARGO_PKG_VERSION");
pub const CLIENT_NAME: &str = "grokback-tui";
