/// Grok `agent serve` listens on `/ws`, not `/`.
pub fn normalize(raw: &str) -> String {
    let mut s = raw.trim().to_string();
    if s.is_empty() {
        return s;
    }
    s = if let Some(rest) = s.strip_prefix("https://") {
        format!("wss://{rest}")
    } else if let Some(rest) = s.strip_prefix("http://") {
        format!("ws://{rest}")
    } else if s.starts_with("ws://") || s.starts_with("wss://") {
        s
    } else if looks_like_tailscale(&s) {
        format!("wss://{s}")
    } else {
        format!("ws://{s}")
    };
    let no_trailing = s.trim_end_matches('/').to_string();
    if no_trailing.ends_with("/ws") {
        no_trailing
    } else {
        format!("{no_trailing}/ws")
    }
}

fn looks_like_tailscale(host_port: &str) -> bool {
    let host = host_port
        .split('/')
        .next()
        .unwrap_or("")
        .rsplit(']')
        .next()
        .unwrap_or("")
        .split('[')
        .next()
        .unwrap_or("")
        .split(':')
        .next()
        .unwrap_or("")
        .to_ascii_lowercase();
    host.ends_with(".ts.net")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn appends_ws() {
        assert_eq!(normalize("127.0.0.1:2419"), "ws://127.0.0.1:2419/ws");
        assert_eq!(normalize("ws://127.0.0.1:2419/ws"), "ws://127.0.0.1:2419/ws");
        assert_eq!(
            normalize("https://ai.tail6629e.ts.net:8443"),
            "wss://ai.tail6629e.ts.net:8443/ws"
        );
    }
}
