//! Same pairing JSON / URI the phone QR encodes.

use serde_json::Value;

use crate::ws_url;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Pairing {
    pub host_name: Option<String>,
    pub ws_url: String,
    pub secret: String,
    pub bridge_url: Option<String>,
    pub bridge_token: Option<String>,
}

pub fn parse(raw: &str) -> Option<Pairing> {
    let t = raw.trim();
    if t.is_empty() {
        return None;
    }
    if t.starts_with('{') {
        return parse_json(t);
    }
    if t.starts_with("grokback:") || t.starts_with("scrollback:") {
        return parse_uri(t);
    }
    parse_json(t)
}

fn parse_json(t: &str) -> Option<Pairing> {
    let obj: Value = serde_json::from_str(t).ok()?;
    let ws = str_field(&obj, "ws")
        .or_else(|| str_field(&obj, "wsUrl"))
        .or_else(|| str_field(&obj, "url"))?;
    let secret = str_field(&obj, "secret").or_else(|| str_field(&obj, "sec"))?;
    Some(Pairing {
        host_name: str_field(&obj, "name").or_else(|| str_field(&obj, "hostName")),
        ws_url: ws_url::normalize(&ws),
        secret,
        bridge_url: str_field(&obj, "bridge").or_else(|| str_field(&obj, "bridgeUrl")),
        bridge_token: str_field(&obj, "bridgeToken")
            .or_else(|| str_field(&obj, "bt"))
            .or_else(|| str_field(&obj, "token")),
    })
}

fn parse_uri(t: &str) -> Option<Pairing> {
    let url = url::Url::parse(t).ok()?;
    let q = |k: &str| url.query_pairs().find(|(a, _)| a == k).map(|(_, v)| v.into_owned());
    let ws = q("ws").or_else(|| q("url"))?;
    let secret = q("secret").or_else(|| q("sec"))?;
    Some(Pairing {
        host_name: q("name"),
        ws_url: ws_url::normalize(&ws),
        secret,
        bridge_url: q("bridge"),
        bridge_token: q("bridgeToken").or_else(|| q("token")),
    })
}

fn str_field(v: &Value, k: &str) -> Option<String> {
    v.get(k)
        .and_then(|x| x.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn json_pair() {
        let p = parse(r#"{"ws":"127.0.0.1:2419","secret":"s","bridge":"http://127.0.0.1:7429","token":"t","name":"desk"}"#)
            .unwrap();
        assert_eq!(p.ws_url, "ws://127.0.0.1:2419/ws");
        assert_eq!(p.secret, "s");
        assert_eq!(p.bridge_token.as_deref(), Some("t"));
        assert_eq!(p.host_name.as_deref(), Some("desk"));
    }
}
