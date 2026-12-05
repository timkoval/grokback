use ratatui::layout::{Constraint, Direction, Layout, Rect};
use ratatui::style::{Modifier, Style};
use ratatui::text::{Line, Span};
use ratatui::widgets::{Block, Borders, Clear, List, ListItem, Paragraph, Wrap};
use ratatui::Frame;

use crate::state::{AppState, Focus, Screen, Tab};
use crate::theme;
use crate::transcript::Kind;

pub fn draw(f: &mut Frame, s: &AppState) {
    f.render_widget(
        Block::default().style(Style::default().bg(theme::BG).fg(theme::FG)),
        f.area(),
    );
    match s.screen {
        Screen::Pairing => draw_pairing(f, s),
        Screen::Home => draw_home(f, s),
        Screen::Settings => draw_settings(f, s),
        Screen::Archives => draw_list(
            f,
            s,
            "ARCHIVES",
            &s.archives
                .iter()
                .map(|v| {
                    format!(
                        "{}  {}",
                        v.get("summary").and_then(|x| x.as_str()).unwrap_or("—"),
                        v.get("cwd").and_then(|x| x.as_str()).unwrap_or("")
                    )
                })
                .collect::<Vec<_>>(),
        ),
        Screen::Bots => draw_list(
            f,
            s,
            "BOTS",
            &s.bots
                .iter()
                .map(|v| {
                    format!(
                        "{}  {}",
                        v.get("name").and_then(|x| x.as_str()).unwrap_or("bot"),
                        v.get("cwd").and_then(|x| x.as_str()).unwrap_or("")
                    )
                })
                .collect::<Vec<_>>(),
        ),
        Screen::Knowledge => draw_list(
            f,
            s,
            "KNOWLEDGE",
            &s.knowledge
                .iter()
                .map(|v| {
                    format!(
                        "{}  {}",
                        v.get("title").and_then(|x| x.as_str()).unwrap_or("hit"),
                        v.get("snippet").and_then(|x| x.as_str()).unwrap_or("")
                    )
                })
                .collect::<Vec<_>>(),
        ),
        Screen::Session => draw_session(f, s),
    }
    if s.help || s.focus == Focus::Help {
        draw_help(f);
    }
}

fn draw_pairing(f: &mut Frame, s: &AppState) {
    let area = centered(f.area(), 70, 16);
    let fields = [
        ("ws", s.pairing_ws.as_str()),
        ("secret", if s.pairing_secret.is_empty() { "" } else { "********" }),
        ("bridge", s.pairing_bridge.as_str()),
        ("token", if s.pairing_token.is_empty() { "" } else { "********" }),
    ];
    let mut lines = vec![Line::from(Span::styled("GROKBACK", theme::green().add_modifier(Modifier::BOLD)))];
    lines.push(Line::from("enter connects · auto-pair from ~/.grok when local"));
    for (i, (k, v)) in fields.iter().enumerate() {
        let mark = if i == s.pairing_field { ">" } else { " " };
        lines.push(Line::from(format!("{mark} {k:8} {v}")));
    }
    if let Some(e) = &s.error {
        lines.push(Line::from(Span::styled(e.clone(), theme::red())));
    }
    f.render_widget(
        Paragraph::new(lines).block(Block::default().borders(Borders::ALL).border_style(theme::dim())),
        area,
    );
}

fn draw_home(f: &mut Frame, s: &AppState) {
    let body = format!(
        "HOME  /new /project\n\ncwd  {}\n\nenter switch-project (archives live chips, bootstrap home)\nesc back",
        s.cwd_draft
    );
    f.render_widget(
        Paragraph::new(body)
            .style(theme::fg())
            .block(Block::default().borders(Borders::ALL).border_style(theme::green())),
        centered(f.area(), 72, 10),
    );
}

fn draw_settings(f: &mut Frame, s: &AppState) {
    let rows = [
        format!("autoscroll           {}", on(s.cfg.auto_scroll)),
        format!("speak                {}", on(s.cfg.tts_enabled)),
        format!("listen after speak   {}", on(s.cfg.listen_after_speak)),
        format!(
            "host whisper         {}{}",
            on(s.cfg.host_stt),
            if s.whisper_ok { "  ready" } else { "" }
        ),
        format!(
            "host piper           {}{}",
            on(s.cfg.host_piper),
            if s.piper_ok { "  ready" } else { "" }
        ),
        format!(
            "speech rate          {}",
            crate::voice::rate_label(s.cfg.tts_rate)
        ),
        "preview speech".to_string(),
    ];
    let mut lines = vec![
        Line::from(Span::styled("SETTINGS", theme::green().add_modifier(Modifier::BOLD))),
        Line::from(""),
        Line::from(format!("workstreams home     {}", on(s.cfg.workstreams_home))),
    ];
    for (i, row) in rows.iter().enumerate() {
        let mark = if i == s.settings_idx { ">" } else { " " };
        let st = if i == s.settings_idx {
            theme::green()
        } else {
            theme::fg()
        };
        lines.push(Line::from(Span::styled(format!("{mark} {row}"), st)));
    }
    lines.push(Line::from(""));
    lines.push(Line::from(format!(
        "always-approve       {}  (pairing)",
        on(s.cfg.always_approve)
    )));
    lines.push(Line::from(format!("density              {} sp  -/+", s.cfg.font_sp)));
    lines.push(Line::from(format!("grokback-tui {}", crate::VERSION)));
    lines.push(Line::from(Span::styled(
        "j/k move  space toggle  q/esc back",
        theme::dim(),
    )));
    f.render_widget(
        Paragraph::new(lines).block(Block::default().borders(Borders::ALL)),
        f.area(),
    );
}

fn on(v: bool) -> &'static str {
    if v { "yes" } else { "no " }
}

fn draw_list(f: &mut Frame, s: &AppState, title: &str, rows: &[String]) {
    let items: Vec<ListItem> = if rows.is_empty() {
        vec![ListItem::new(Span::styled("no hits", theme::dim()))]
    } else {
        rows.iter()
            .enumerate()
            .map(|(i, r)| {
                let mark = if i == s.list_sel { ">" } else { " " };
                ListItem::new(format!("{mark} {r}"))
            })
            .collect()
    };
    let hint = match s.screen {
        Screen::Archives => format!("q {}  j/k enter open  type search", s.archive_q),
        Screen::Knowledge => format!("q {}  j/k enter pin  type search", s.knowledge_q),
        Screen::Bots => "j/k enter activate  esc back".into(),
        _ => "esc back".into(),
    };
    f.render_widget(
        List::new(items).block(
            Block::default()
                .title(format!("{title}  {hint}"))
                .borders(Borders::ALL)
                .border_style(theme::dim()),
        ),
        f.area(),
    );
}

fn draw_session(f: &mut Frame, s: &AppState) {
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([
            Constraint::Length(1),
            Constraint::Length(1),
            Constraint::Length(1),
            Constraint::Min(4),
            Constraint::Length(if s.pending.is_some() || s.pending_plan.is_some() || s.pending_q.is_some() {
                5
            } else {
                0
            }),
            Constraint::Length(2),
        ])
        .split(f.area());

    let (spin, spin_style) = s.spin();
    let status = Line::from(vec![
        Span::styled(format!("{spin}  "), spin_style),
        Span::styled(
            format!(
                "{}  {}  {}     - + art set list",
                s.cfg.host_name,
                s.cwd_base(),
                if s.listening {
                    "listen"
                } else if s.speaking {
                    "speak"
                } else {
                    s.activity.as_str()
                }
            ),
            spin_style,
        ),
    ]);
    f.render_widget(
        Paragraph::new(status).style(Style::default().bg(theme::CHROME)),
        chunks[0],
    );

    let mut chip_spans = Vec::new();
    for ws in &s.workstreams {
        let focused = s.focused_ws.as_deref() == Some(ws.id.as_str());
        let mark = if ws.pending_perm {
            "!"
        } else if ws.status == "running" {
            "●"
        } else {
            "○"
        };
        let st = if focused { theme::green() } else { theme::dim() };
        chip_spans.push(Span::styled(format!(" {mark} {} ", ws.name), st));
    }
    if s.workstreams.len() < crate::state::LIVE_CAP {
        chip_spans.push(Span::styled(" +p ", theme::amber()));
    }
    chip_spans.push(Span::styled(" +b ", theme::amber()));
    chip_spans.push(Span::styled(" bots", theme::dim()));
    f.render_widget(Paragraph::new(Line::from(chip_spans)), chunks[1]);

    let tabs = ["transcript", "plan", "info"];
    let tab_line = Line::from(
        tabs.iter()
            .map(|t| {
                let on = matches!(
                    (s.tab, *t),
                    (Tab::Transcript, "transcript") | (Tab::Plan, "plan") | (Tab::Info, "info")
                );
                Span::styled(
                    format!(" {t} "),
                    if on { theme::green() } else { theme::dim() },
                )
            })
            .collect::<Vec<_>>(),
    );
    f.render_widget(Paragraph::new(tab_line).style(Style::default().bg(theme::RAISED)), chunks[2]);

    match s.tab {
        Tab::Artifacts => draw_artifacts(f, chunks[3], s),
        Tab::Plan => {
            f.render_widget(
                Paragraph::new(s.plan_md.as_str())
                    .style(theme::fg())
                    .wrap(Wrap { trim: false }),
                chunks[3],
            );
        }
        Tab::Info => {
            let body = format!(
                "id {}\ncwd {}\nmodel {}\nmode {:?}\nask-default  yolo={}\n",
                s.session_id.as_deref().unwrap_or("-"),
                s.cfg.cwd,
                s.model,
                s.status,
                s.cfg.always_approve
            );
            f.render_widget(Paragraph::new(body).style(theme::fg()), chunks[3]);
        }
        Tab::Transcript => draw_transcript(f, chunks[3], s),
    }

    if !chunks[4].is_empty() {
        draw_pending(f, chunks[4], s);
    }

    let mode = match s.focus {
        Focus::Insert => "ins",
        Focus::Palette => "/",
        Focus::Mcp => "@",
        _ => "nor",
    };
    let pins = s
        .pinned_mcp
        .iter()
        .map(|n| format!("@{n}"))
        .collect::<Vec<_>>()
        .join(" ");
    let prompt = if s.focus == Focus::Palette {
        format!("/{}", s.palette_filter)
    } else if pins.is_empty() {
        format!("> {}", s.composer)
    } else {
        format!("> {pins} {}", s.composer)
    };
    f.render_widget(
        Paragraph::new(Line::from(vec![
            Span::styled(format!("[{mode}] "), theme::dim()),
            Span::raw(prompt),
        ]))
        .style(Style::default().bg(theme::RAISED)),
        chunks[5],
    );

    if s.focus == Focus::Palette {
        draw_palette(f, s);
    }
    if s.focus == Focus::Mcp {
        draw_mcp(f, s);
    }
    if let Some(e) = &s.error {
        f.render_widget(
            Paragraph::new(e.as_str()).style(theme::red()),
            Rect {
                x: chunks[3].x,
                y: chunks[3].y,
                width: chunks[3].width,
                height: 1,
            },
        );
    }
}

fn draw_transcript(f: &mut Frame, area: Rect, s: &AppState) {
    let mut lines: Vec<Line> = Vec::new();
    for it in &s.items {
        match it.kind {
            Kind::User => {
                lines.push(Line::from(vec![
                    Span::styled("❯ ", theme::green()),
                    Span::raw(it.text.replace('\n', " ")),
                ]));
            }
            Kind::Assistant => {
                for l in it.text.lines() {
                    lines.push(Line::from(Span::raw(l.to_string())));
                }
            }
            Kind::System => {
                lines.push(Line::from(Span::styled(format!("sys {}", it.text), theme::amber())));
            }
        }
    }
    if !s.pending_assistant.is_empty() {
        for l in s.pending_assistant.lines() {
            lines.push(Line::from(Span::raw(l.to_string())));
        }
    }
    let n = lines.len();
    let h = area.height as usize;
    let start = n.saturating_sub(h + s.scroll);
    let vis = lines.into_iter().skip(start).take(h).collect::<Vec<_>>();
    f.render_widget(Paragraph::new(vis).wrap(Wrap { trim: false }), area);
}

fn draw_artifacts(f: &mut Frame, area: Rect, s: &AppState) {
    let items: Vec<ListItem> = s
        .artifacts
        .iter()
        .enumerate()
        .map(|(i, a)| {
            let title = a
                .get("title")
                .or_else(|| a.get("relative"))
                .and_then(|v| v.as_str())
                .unwrap_or("file");
            let mark = if i == s.artifact_sel { ">" } else { " " };
            ListItem::new(format!("{mark} {title}"))
        })
        .collect();
    f.render_widget(
        List::new(items).block(
            Block::default()
                .title("art  enter open · w save · j/k")
                .borders(Borders::NONE),
        ),
        area,
    );
}

fn draw_pending(f: &mut Frame, area: Rect, s: &AppState) {
    let text = if let Some(p) = &s.pending_plan {
        format!("plan approval\n{}\n[y] approve  [c] changes  [A] abandon", p.preview.lines().next().unwrap_or(""))
    } else if let Some(q) = &s.pending_q {
        let cur = q.questions.get(q.index);
        let qs = cur
            .and_then(|v| v.get("question"))
            .and_then(|v| v.as_str())
            .unwrap_or("question");
        format!("question  {}/{}\n{qs}\n1..9 pick  n cancel", q.index + 1, q.questions.len())
    } else if let Some(p) = &s.pending {
        format!(
            "permission  {}\n{}\n[y] allow  [n] deny  [A] always",
            p.tool, p.summary
        )
    } else {
        String::new()
    };
    f.render_widget(
        Paragraph::new(text)
            .style(theme::amber())
            .block(Block::default().borders(Borders::ALL).border_style(theme::amber())),
        area,
    );
}

fn draw_palette(f: &mut Frame, s: &AppState) {
    let area = centered(f.area(), 60, 12);
    let hits = crate::commands::filter(&s.commands, &s.palette_filter);
    let items: Vec<ListItem> = hits
        .iter()
        .map(|c| ListItem::new(format!("/{}  ({})  {}", c.name, c.source, c.description)))
        .collect();
    f.render_widget(Clear, area);
    f.render_widget(
        List::new(items).block(Block::default().title("palette").borders(Borders::ALL).border_style(theme::green())),
        area,
    );
}

fn draw_mcp(f: &mut Frame, s: &AppState) {
    let area = centered(f.area(), 50, 10);
    let items: Vec<ListItem> = s
        .mcp
        .iter()
        .enumerate()
        .filter_map(|(i, v)| {
            let n = v.get("name")?.as_str()?;
            if !s.mcp_filter.is_empty()
                && !n
                    .to_ascii_lowercase()
                    .starts_with(&s.mcp_filter.to_ascii_lowercase())
            {
                return None;
            }
            Some(ListItem::new(format!("{}  {n}", i + 1)))
        })
        .collect();
    f.render_widget(Clear, area);
    f.render_widget(
        List::new(items).block(
            Block::default()
                .title("@ mcp  enter pin  1-9  esc")
                .borders(Borders::ALL)
                .border_style(theme::green()),
        ),
        area,
    );
}

fn draw_help(f: &mut Frame) {
    let area = centered(f.area(), 72, 20);
    let body = "\
keys  (normal mode; i insert · esc normal)\n\
  enter send (insert)   ctrl-c cancel turn   q q quit\n\
  1-9 chips  [ ] cycle  p +p  b +b  B bots\n\
  a art  s set  l archives  t/P/I tabs  -/+ density\n\
  v listen  V speak last  w save artifact\n\
  y/n/A permission · plan y/c/A\n\
  / palette  @ mcp  ? help";
    f.render_widget(Clear, area);
    f.render_widget(
        Paragraph::new(body).block(Block::default().title("?").borders(Borders::ALL).border_style(theme::green())),
        area,
    );
}

fn centered(area: Rect, w: u16, h: u16) -> Rect {
    let w = w.min(area.width);
    let h = h.min(area.height);
    Rect {
        x: area.x + (area.width.saturating_sub(w)) / 2,
        y: area.y + (area.height.saturating_sub(h)) / 2,
        width: w,
        height: h,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::TuiConfig;
    use ratatui::backend::TestBackend;
    use ratatui::Terminal;

    #[test]
    fn session_chrome_renders() {
        let mut cfg = TuiConfig::default();
        cfg.host_name = "desk".into();
        cfg.cwd = "/home/tkoval/git-local".into();
        cfg.ws_url = "ws://127.0.0.1:2419/ws".into();
        cfg.secret = "x".into();
        let mut s = AppState::new(cfg);
        s.screen = Screen::Session;
        s.status = crate::state::Status::Idle;
        s.activity = "idle".into();
        s.workstreams.push(crate::state::Workstream {
            id: "home".into(),
            name: "home".into(),
            cwd: "/home/tkoval/git-local".into(),
            acp_session_id: None,
            status: "idle".into(),
            pending_perm: false,
        });
        let backend = TestBackend::new(80, 24);
        let mut term = Terminal::new(backend).unwrap();
        term.draw(|f| draw(f, &s)).unwrap();
        let buf = term.backend().buffer();
        let row0: String = (0..80).map(|x| buf[(x, 0)].symbol().chars().next().unwrap_or(' ')).collect();
        assert!(row0.contains("desk"), "status: {row0}");
        let row1: String = (0..80).map(|x| buf[(x, 1)].symbol().chars().next().unwrap_or(' ')).collect();
        assert!(row1.contains("home"), "chips: {row1}");
    }
}
