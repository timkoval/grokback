use clap::Parser;
use grokback_tui::app::App;
use grokback_tui::config::TuiConfig;

#[derive(Parser, Debug)]
#[command(name = "grokback", version, about = "Grokback desktop TUI (ACP + bridge)")]
struct Args {
    /// ACP WebSocket URL (`ws://host:2419/ws`).
    #[arg(long)]
    ws: Option<String>,
    /// `GROK_AGENT_SECRET`.
    #[arg(long, env = "GROK_AGENT_SECRET", hide_env_values = true)]
    secret: Option<String>,
    /// Bridge HTTP base (`http://127.0.0.1:7429`).
    #[arg(long)]
    bridge: Option<String>,
    /// Bridge bearer token.
    #[arg(long, env = "GROKBACK_BRIDGE_TOKEN", hide_env_values = true)]
    token: Option<String>,
    /// Session cwd.
    #[arg(long)]
    cwd: Option<String>,
    /// TOML config (`~/.config/grokback/tui.toml`).
    #[arg(long)]
    config: Option<std::path::PathBuf>,
    /// Connect, `initialize`, print agent name, exit (no UI).
    #[arg(long)]
    smoke: bool,
}

#[tokio::main]
async fn main() {
    let args = Args::parse();
    let mut cfg = if let Some(p) = &args.config {
        TuiConfig::load_file(p).unwrap_or_else(|_| TuiConfig::auto_pair())
    } else {
        TuiConfig::auto_pair()
    };
    cfg.apply_cli(
        args.ws.as_deref(),
        args.secret.as_deref(),
        args.bridge.as_deref(),
        args.token.as_deref(),
        args.cwd.as_deref(),
    );
    let mut app = App::new(cfg);
    if args.smoke {
        match app.smoke().await {
            Ok(name) => {
                println!("agent {name}");
            }
            Err(e) => {
                eprintln!("smoke failed: {e}");
                std::process::exit(1);
            }
        }
        return;
    }
    if let Err(e) = app.run().await {
        eprintln!("{e}");
        std::process::exit(1);
    }
}
