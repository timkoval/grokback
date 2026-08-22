package dev.grokback.app.data

data class Host(
    val id: String,
    val name: String,
    val wsBaseUrl: String,
    val createdAt: Long,
)

enum class SessionStatus {
    Idle,
    Running,
    AwaitingPermission,
    Ended,
    Unknown,
}

data class SessionRef(
    val id: String,
    val hostId: String,
    val title: String,
    val cwd: String,
    val status: SessionStatus,
    val updatedAt: Long,
    val pendingPerm: Boolean,
    val model: String? = null,
    val kind: String? = null,
)

enum class TranscriptKind {
    User,
    Assistant,
    Thought,
    Tool,
    Permission,
    System,
}

enum class ToolStatus {
    Pending,
    Running,
    Completed,
    Failed,
    Unknown,
}

sealed class TranscriptPayload {
    data class Text(val text: String) : TranscriptPayload()

    data class Tool(
        val toolCallId: String,
        val title: String,
        val status: ToolStatus,
        val rawInputSummary: String,
        val output: String,
        val expanded: Boolean = false,
        val imageSrcs: List<String> = emptyList(),
    ) : TranscriptPayload()

    data class Permission(
        val requestId: String,
        val toolName: String,
        val summary: String,
        val rawJson: String,
        val options: List<PermissionChoice>,
    ) : TranscriptPayload()
}

data class PermissionChoice(
    val optionId: String,
    val name: String,
    val kind: String,
)

data class TranscriptItem(
    val id: String,
    val sessionId: String,
    val kind: TranscriptKind,
    val createdAt: Long,
    val payload: TranscriptPayload,
) {
    fun visibleInGrokback(): Boolean = when (kind) {
        TranscriptKind.User -> {
            val t = (payload as? TranscriptPayload.Text)?.text.orEmpty()
            !hiddenUserEcho(t)
        }
        TranscriptKind.Assistant, TranscriptKind.System -> true
        else -> false
    }
}

/** Same gates as grok-pager `user_message_hidden_from_scrollback`. */
fun hiddenUserEcho(text: String): Boolean {
    val t = text.trimStart()
    return t.startsWith("<system-reminder>") ||
        t.startsWith("<system_reminder>") ||
        t.startsWith("<monitor-event") ||
        t.trim() == "---"
}

data class PendingPermission(
    val requestId: String,
    val toolName: String,
    val summary: String,
    val rawJson: String,
    val options: List<PermissionChoice>,
    val expanded: Boolean = false,
)

data class Artifact(
    val id: String,
    val sessionId: String,
    val path: String,
    val mime: String,
    val title: String,
    val html: String? = null,
)

data class SlashCommand(
    val name: String,
    val source: String,
    val description: String,
)

enum class SessionTab {
    Transcript,
    Artifacts,
    Plan,
    Info,
}

enum class Filter {
    All,
    Active,
    Recent,
}
