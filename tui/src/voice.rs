//! Host Whisper / Piper via the bridge, plus a SpeakLine port of the phone.

use std::path::PathBuf;
use std::time::Duration;

use tokio::process::Command;

pub const MAX_MS: u64 = 30_000;
pub const LISTEN_MS: u64 = 10_000;

pub fn for_turn(assistant: &str) -> String {
    let raw = assistant.trim();
    if raw.is_empty() || raw.starts_with('<') {
        return "done".into();
    }
    let t = for_read_aloud(assistant);
    if t.is_empty() {
        return "done".into();
    }
    if t.len() <= 280 {
        t
    } else {
        lead(&t, 280).unwrap_or_else(|| "done".into())
    }
}

pub fn for_read_aloud(source: &str) -> String {
    let mut t = strip_hidden(source);
    while let Some(i) = t.find("```") {
        let rest = &t[i + 3..];
        let end = rest.find("```").map(|e| i + 3 + e + 3).unwrap_or(t.len());
        t.replace_range(i..end, " code. ");
    }
    t.split_whitespace().collect::<Vec<_>>().join(" ")
}

pub fn lead(text: &str, max: usize) -> Option<String> {
    let t = text.trim();
    if t.chars().count() <= max {
        return Some(t.to_string());
    }
    let window: String = t.chars().take(max).collect();
    for needle in [". ", "! ", "? "] {
        if let Some(i) = window.rfind(needle) {
            if i >= 24 {
                return Some(window[..=i].trim().to_string());
            }
        }
    }
    window
        .rfind(' ')
        .filter(|&i| i >= 24)
        .map(|i| window[..i].trim().to_string())
}

pub fn for_permission(tool: &str) -> String {
    let name = tool.trim().replace(['_', '-'], " ");
    let name = if name.is_empty() {
        "a tool".to_string()
    } else {
        name
    };
    format!("needs approval. {name}")
}

pub fn for_routine() -> &'static str {
    "routine done"
}

pub fn lang_of(text: &str) -> &'static str {
    let letters: Vec<char> = text.chars().filter(|c| c.is_alphabetic()).collect();
    if letters.is_empty() {
        return "en";
    }
    let cyr = letters
        .iter()
        .filter(|c| ('\u{0400}'..='\u{04FF}').contains(*c))
        .count();
    if cyr * 2 >= letters.len() {
        "ru"
    } else {
        "en"
    }
}

pub fn length_scale(rate: f32) -> f32 {
    if rate < 0.9 {
        1.2
    } else if rate < 1.02 {
        1.0
    } else {
        0.85
    }
}

pub fn next_rate(rate: f32) -> f32 {
    if rate < 0.9 {
        0.95
    } else if rate < 1.02 {
        1.10
    } else {
        0.85
    }
}

pub fn rate_label(rate: f32) -> &'static str {
    if rate < 0.9 {
        "slow"
    } else if rate < 1.02 {
        "normal"
    } else {
        "fast"
    }
}

pub fn strip_hidden(source: &str) -> String {
    let mut t = source.to_string();
    for tag in ["system-reminder", "system_reminder", "grokback-knowledge"] {
        loop {
            let lower = t.to_ascii_lowercase();
            let open = format!("<{tag}");
            let Some(i) = lower.find(&open) else { break };
            let close = format!("</{tag}>");
            let end = lower[i..]
                .find(&close)
                .map(|e| i + e + close.len())
                .unwrap_or(t.len());
            t.replace_range(i..end, " ");
        }
    }
    t
}

pub fn wav_too_quiet(wav: &[u8]) -> bool {
    wav.len() <= 44
}

pub fn tmp_wav() -> PathBuf {
    std::env::temp_dir().join(format!(
        "grokback-mic-{}.wav",
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap_or_default()
            .as_millis()
    ))
}

pub async fn start_record(path: &std::path::Path) -> std::io::Result<tokio::process::Child> {
    let mut cmd = Command::new("arecord");
    cmd.args([
        "-q", "-f", "S16_LE", "-r", "16000", "-c", "1", "-t", "wav", "-d", "30",
    ])
    .arg(path)
    .kill_on_drop(true)
    .stdin(std::process::Stdio::null())
    .stdout(std::process::Stdio::null())
    .stderr(std::process::Stdio::null());
    cmd.spawn()
}

pub async fn stop_record(mut child: tokio::process::Child) {
    if let Some(pid) = child.id() {
        let _ = Command::new("kill")
            .args(["-INT", &pid.to_string()])
            .status()
            .await;
    }
    let _ = tokio::time::timeout(Duration::from_secs(2), child.wait()).await;
    let _ = child.kill().await;
}

pub async fn play_wav(bytes: &[u8]) -> std::io::Result<()> {
    let path = std::env::temp_dir().join("grokback-speak.wav");
    tokio::fs::write(&path, bytes).await?;
    let mut cmd = Command::new("aplay");
    cmd.arg("-q")
        .arg(&path)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null());
    let status = cmd.status().await;
    let _ = tokio::fs::remove_file(&path).await;
    status?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn turn_lead() {
        assert_eq!(for_turn(""), "done");
        assert_eq!(for_turn("Hello there."), "Hello there.");
        assert_eq!(lang_of("Привет мир"), "ru");
        assert_eq!(lang_of("hello"), "en");
        assert_eq!(for_permission("run_cmd"), "needs approval. run cmd");
    }

    #[test]
    fn hidden_stripped() {
        let t = for_read_aloud("<system-reminder>no</system-reminder> hi there");
        assert!(t.contains("hi there"), "{t}");
        assert!(!t.contains("no"));
    }
}
