//! Host Whisper STT (`whisper.cpp` CLI). Phone posts a 16 kHz mono WAV.

use axum::body::Bytes;
use axum::extract::{Query, State};
use axum::http::{HeaderMap, StatusCode};
use axum::Json;
use serde::Deserialize;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Duration;
use tokio::process::Command;
use tokio::time::timeout;
use std::io::Write;
use std::process::Stdio;

use crate::App;

#[derive(Deserialize, Default)]
pub struct TranscribeQuery {
    pub lang: Option<String>,
}

pub fn available(app: &App) -> bool {
    app.whisper_bin.is_file() && app.whisper_model.is_file()
}

pub fn model_label(app: &App) -> String {
    app.whisper_model
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("none")
        .to_string()
}

pub fn resolve_bin(configured: Option<PathBuf>) -> PathBuf {
    if let Some(p) = configured.filter(|p| p.is_file()) {
        return p;
    }
    if let Ok(p) = std::env::var("GROKBACK_WHISPER_BIN") {
        let p = PathBuf::from(p.trim());
        if p.is_file() {
            return p;
        }
    }
    let home = crate::dirs_home();
    for p in [
        home.join(".local/bin/whisper-cli"),
        PathBuf::from("/run/current-system/sw/bin/whisper-cli"),
    ] {
        if p.is_file() {
            return p;
        }
    }
    PathBuf::from("whisper-cli")
}

pub fn resolve_model(configured: Option<PathBuf>, grok_home: &Path) -> PathBuf {
    if let Some(p) = configured.filter(|p| p.is_file()) {
        return p;
    }
    if let Ok(p) = std::env::var("GROKBACK_WHISPER_MODEL") {
        let p = PathBuf::from(p.trim());
        if p.is_file() {
            return p;
        }
    }
    for name in ["ggml-base.bin", "ggml-small.bin", "ggml-tiny.bin"] {
        let p = grok_home.join("whisper").join(name);
        if p.is_file() {
            return p;
        }
    }
    grok_home.join("whisper").join("ggml-base.bin")
}

pub fn piper_available(app: &App) -> bool {
    app.piper_bin.is_file() && voice_for("en", &app.piper_dir).is_file()
}

pub fn piper_label(app: &App) -> String {
    let en_path = voice_for("en", &app.piper_dir);
    let en = en_path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("none")
        .to_string();
    let ru = voice_for("ru", &app.piper_dir);
    if ru.is_file() {
        format!(
            "{en}+{}",
            ru.file_stem().and_then(|s| s.to_str()).unwrap_or("ru")
        )
    } else {
        en
    }
}

pub fn resolve_piper_bin(configured: Option<PathBuf>) -> PathBuf {
    if let Some(p) = configured.filter(|p| p.is_file()) {
        return p;
    }
    if let Ok(p) = std::env::var("GROKBACK_PIPER_BIN") {
        let p = PathBuf::from(p.trim());
        if p.is_file() {
            return p;
        }
    }
    let home = crate::dirs_home();
    for p in [
        home.join(".local/bin/piper"),
        PathBuf::from("/run/current-system/sw/bin/piper"),
    ] {
        if p.is_file() {
            return p;
        }
    }
    PathBuf::from("piper")
}

pub fn resolve_piper_dir(configured: Option<PathBuf>, grok_home: &Path) -> PathBuf {
    if let Some(p) = configured.filter(|p| p.is_dir()) {
        return p;
    }
    if let Ok(p) = std::env::var("GROKBACK_PIPER_DIR") {
        let p = PathBuf::from(p.trim());
        if p.is_dir() {
            return p;
        }
    }
    grok_home.join("piper")
}

fn voice_for(lang: &str, dir: &Path) -> PathBuf {
    if lang == "ru" {
        for name in ["ru_RU-ruslan-medium.onnx", "ru_RU-dmitri-medium.onnx"] {
            let p = dir.join(name);
            if p.is_file() {
                return p;
            }
        }
    }
    for name in ["en_US-amy-medium.onnx", "en_US-lessac-medium.onnx"] {
        let p = dir.join(name);
        if p.is_file() {
            return p;
        }
    }
    dir.join("en_US-amy-medium.onnx")
}

pub async fn transcribe(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<TranscribeQuery>,
    body: Bytes,
) -> Result<Json<serde_json::Value>, StatusCode> {
    crate::require_auth(State(app.clone()), headers).await?;
    if !available(app.as_ref()) {
        return Err(StatusCode::SERVICE_UNAVAILABLE);
    }
    const MAX: usize = 8 * 1024 * 1024;
    if body.len() > MAX {
        return Err(StatusCode::PAYLOAD_TOO_LARGE);
    }
    if body.len() < 64 {
        return Err(StatusCode::BAD_REQUEST);
    }
    let lang = normalize_lang(q.lang.as_deref());
    let dir = std::env::temp_dir().join("grokback-whisper");
    std::fs::create_dir_all(&dir).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    let id = uuid::Uuid::new_v4().to_string();
    let wav = dir.join(format!("{id}.wav"));
    let out_prefix = dir.join(&id);
    std::fs::write(&wav, &body).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    let run = Command::new(&app.whisper_bin)
        .arg("-m")
        .arg(&app.whisper_model)
        .arg("-f")
        .arg(&wav)
        .arg("-l")
        .arg(&lang)
        .arg("-np")
        .arg("-nt")
        .arg("-sns")
        .arg("-t")
        .arg("4")
        .arg("-otxt")
        .arg("-of")
        .arg(&out_prefix)
        .output();
    let out = match timeout(Duration::from_secs(90), run).await {
        Ok(Ok(o)) => o,
        Ok(Err(_)) => {
            let _ = std::fs::remove_file(&wav);
            return Err(StatusCode::INTERNAL_SERVER_ERROR);
        }
        Err(_) => {
            let _ = std::fs::remove_file(&wav);
            return Err(StatusCode::GATEWAY_TIMEOUT);
        }
    };
    let txt_path = out_prefix.with_extension("txt");
    let file_txt = std::fs::read_to_string(&txt_path).unwrap_or_default();
    let stdout = String::from_utf8_lossy(&out.stdout);
    let text = clean_transcript(if file_txt.trim().is_empty() {
        stdout.as_ref()
    } else {
        &file_txt
    });
    let _ = std::fs::remove_file(&wav);
    let _ = std::fs::remove_file(&txt_path);
    if !out.status.success() && text.is_empty() {
        return Err(StatusCode::BAD_GATEWAY);
    }
    Ok(Json(serde_json::json!({
        "text": text,
        "lang": lang,
        "model": model_label(app.as_ref()),
    })))
}

#[derive(Deserialize, Default)]
pub struct SpeakQuery {
    pub lang: Option<String>,
    pub length_scale: Option<f32>,
}

pub async fn speak(
    State(app): State<Arc<App>>,
    headers: HeaderMap,
    Query(q): Query<SpeakQuery>,
    body: Bytes,
) -> Result<(HeaderMap, Vec<u8>), StatusCode> {
    crate::require_auth(State(app.clone()), headers).await?;
    if !piper_available(app.as_ref()) {
        return Err(StatusCode::SERVICE_UNAVAILABLE);
    }
    let text = String::from_utf8(body.to_vec()).map_err(|_| StatusCode::BAD_REQUEST)?;
    let text = text.trim().to_string();
    if text.is_empty() {
        return Err(StatusCode::BAD_REQUEST);
    }
    if text.len() > 8_000 {
        return Err(StatusCode::PAYLOAD_TOO_LARGE);
    }
    let lang = normalize_lang(q.lang.as_deref());
    let lang = if lang == "auto" { "en".into() } else { lang };
    let scale = q.length_scale.unwrap_or(1.0).clamp(0.7, 1.4);
    let model = voice_for(&lang, &app.piper_dir);
    if !model.is_file() {
        return Err(StatusCode::SERVICE_UNAVAILABLE);
    }
    let dir = std::env::temp_dir().join("grokback-piper");
    std::fs::create_dir_all(&dir).map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    let id = uuid::Uuid::new_v4().to_string();
    let wav = dir.join(format!("{id}.wav"));
    let bin = app.piper_bin.clone();
    let wav_path = wav.clone();
    let run = tokio::task::spawn_blocking(move || {
        let mut child = std::process::Command::new(&bin)
            .arg("-m")
            .arg(&model)
            .arg("-f")
            .arg(&wav_path)
            .arg("--length-scale")
            .arg(format!("{scale:.2}"))
            .stdin(Stdio::piped())
            .stdout(Stdio::null())
            .stderr(Stdio::piped())
            .spawn()?;
        if let Some(mut stdin) = child.stdin.take() {
            stdin.write_all(text.as_bytes())?;
        }
        child.wait_with_output()
    });
    let out = match timeout(Duration::from_secs(45), run).await {
        Ok(Ok(Ok(o))) => o,
        _ => {
            let _ = std::fs::remove_file(&wav);
            return Err(StatusCode::BAD_GATEWAY);
        }
    };
    let bytes = std::fs::read(&wav).unwrap_or_default();
    let _ = std::fs::remove_file(&wav);
    if !out.status.success() || bytes.len() < 44 {
        return Err(StatusCode::BAD_GATEWAY);
    }
    let mut hdr = HeaderMap::new();
    hdr.insert(
        axum::http::header::CONTENT_TYPE,
        "audio/wav".parse().unwrap(),
    );
    Ok((hdr, bytes))
}

fn normalize_lang(raw: Option<&str>) -> String {
    let s = raw.unwrap_or("auto").trim().to_lowercase();
    match s.as_str() {
        "ru" | "ru-ru" | "russian" => "ru".into(),
        "en" | "en-us" | "en-gb" | "english" => "en".into(),
        "" => "auto".into(),
        other if other.len() <= 8 => other.into(),
        _ => "auto".into(),
    }
}

fn clean_transcript(raw: &str) -> String {
    raw.lines()
        .map(|l| strip_ts(l.trim()))
        .filter(|l| !l.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn strip_ts(line: &str) -> &str {
    if let Some(arrow) = line.find("-->") {
        if let Some(end) = line[arrow..].find(']') {
            return line[arrow + end + 1..].trim();
        }
    }
    line
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lang_maps_locale_tags() {
        assert_eq!(normalize_lang(Some("ru-RU")), "ru");
        assert_eq!(normalize_lang(Some("en-US")), "en");
        assert_eq!(normalize_lang(None), "auto");
    }

    #[test]
    fn strips_timestamp_prefix() {
        assert_eq!(
            clean_transcript("[00:00:00.000 --> 00:00:01.000]  hello"),
            "hello"
        );
        assert_eq!(clean_transcript("  hello   world "), "hello world");
    }

    #[test]
    fn ru_voice_falls_back_to_en_file_name() {
        let dir = PathBuf::from("/tmp/no-piper-voices-here");
        assert!(voice_for("en", &dir)
            .file_name()
            .unwrap()
            .to_string_lossy()
            .contains("amy"));
        assert!(voice_for("ru", &dir)
            .file_name()
            .unwrap()
            .to_string_lossy()
            .contains("amy"));
    }
}
