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

data class PendingPlanApproval(
    val requestId: String,
    val sessionId: String,
    val toolCallId: String,
    val preview: String,
)

data class PendingUserQuestion(
    val requestId: String,
    val sessionId: String,
    val questions: List<dev.grokback.app.acp.AskUserQ>,
    val index: Int = 0,
    val answers: Map<String, List<String>> = emptyMap(),
) {
    val current: dev.grokback.app.acp.AskUserQ?
        get() = questions.getOrNull(index)
}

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
        t.startsWith("<grokback-knowledge>") ||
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
    val kind: String = "other",
    val relative: String = "",
    val html: String? = null,
)

data class SlashCommand(
    val name: String,
    val source: String,
    val description: String,
)

/** Phone live-chip cap. Must match bridge `DEFAULT_CAP`. */
object WorkstreamCap {
    const val LIVE = 8
}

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

enum class WorkstreamKind {
    Home,
    Parallel,
    Resumed,
    Bot,
}

data class RoutineRef(
    val id: String,
    val workstreamId: String,
    val name: String,
    val prompt: String,
    val interval: String,
    val nextFireAt: String,
    val active: Boolean,
    val pendingClaim: Boolean,
    val running: Boolean,
    val lastStatus: String?,
    val lastExcerpt: String?,
)

data class KnowledgeHit(
    val path: String,
    val title: String,
    val snippet: String,
    val score: Double = 0.0,
)

data class ArchiveHit(
    val sessionId: String,
    val cwd: String,
    val summary: String,
    val updatedAt: String,
    val workstreamId: String? = null,
)

data class McpRef(
    val name: String,
    val enabled: Boolean,
    val command: String? = null,
    val url: String? = null,
)

data class PromptAttachment(
    val id: String,
    val name: String,
    val mime: String,
    val bytes: ByteArray? = null,
    val hostPath: String? = null,
) {
    val isImage: Boolean
        get() = mime.startsWith("image/") && mime != "image/svg+xml"
}

data class WorkstreamRef(
    val id: String,
    val name: String,
    val kind: WorkstreamKind,
    val cwd: String,
    val acpSessionId: String?,
    val status: SessionStatus,
    val topicLabel: String?,
    val pendingPerm: Boolean,
    val pendingSummary: String?,
    val model: String?,
    val parentId: String?,
    val live: Boolean = true,
    val description: String? = null,
    val agentProfile: String? = null,
    val topicId: String? = null,
)
