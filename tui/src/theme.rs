use ratatui::style::{Color, Style};

/// GrokNight — same RGB as Android `Theme.kt` / pager `Theme::groknight()`.
pub const BG: Color = Color::Rgb(0x14, 0x14, 0x14);
pub const CHROME: Color = Color::Rgb(0x0B, 0x0D, 0x10);
pub const RAISED: Color = Color::Rgb(0x1C, 0x1C, 0x1C);
pub const FG: Color = Color::Rgb(0xE1, 0xE1, 0xE1);
pub const DIM: Color = Color::Rgb(0x6C, 0x6C, 0x6C);
pub const GREEN: Color = Color::Rgb(0x9E, 0xCE, 0x6A);
pub const AMBER: Color = Color::Rgb(0xE0, 0xAF, 0x68);
pub const RED: Color = Color::Rgb(0xF7, 0x76, 0x8E);
pub const LINE: Color = Color::Rgb(0x32, 0x32, 0x37);
pub const ACCENT: Color = Color::Rgb(0xBB, 0x9A, 0xF7);

pub fn fg() -> Style {
    Style::default().fg(FG)
}
pub fn dim() -> Style {
    Style::default().fg(DIM)
}
pub fn green() -> Style {
    Style::default().fg(GREEN)
}
pub fn amber() -> Style {
    Style::default().fg(AMBER)
}
pub fn red() -> Style {
    Style::default().fg(RED)
}
