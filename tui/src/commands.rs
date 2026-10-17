use crate::state::SlashCmd;

pub fn client_commands() -> Vec<SlashCmd> {
    [
        ("cancel", "stop current turn"),
        ("new", "switch project (new home cwd)"),
        ("parallel", "new live chip, same cwd"),
        ("project", "archive live chips, bootstrap new home cwd"),
        ("sessions", "archives"),
        ("archives", "search host sessions"),
        ("knowledge", "topics + inbox"),
        ("topic", "pin retrieval topic"),
        ("life", "switch-project to ~/life"),
        ("bot", "named persistent bot"),
        ("bots", "bot roster"),
        ("mcp", "pin host MCP"),
        ("loop", "durable host routine"),
        ("settings", "open settings"),
        ("help", "keybindings"),
    ]
    .into_iter()
    .map(|(name, description)| SlashCmd {
        name: name.into(),
        source: "client".into(),
        description: description.into(),
    })
    .collect()
}

pub fn filter<'a>(cmds: &'a [SlashCmd], q: &str) -> Vec<&'a SlashCmd> {
    let q = q.trim().trim_start_matches('/').to_ascii_lowercase();
    cmds.iter()
        .filter(|c| q.is_empty() || c.name.to_ascii_lowercase().starts_with(&q) || c.name.contains(&q))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filters_prefix() {
        let cmds = client_commands();
        let hit = filter(&cmds, "par");
        assert_eq!(hit[0].name, "parallel");
        assert!(cmds.iter().any(|c| c.name == "loop"));
        assert!(cmds.iter().any(|c| c.name == "topic"));
        assert!(cmds.iter().any(|c| c.name == "project"));
    }
}
