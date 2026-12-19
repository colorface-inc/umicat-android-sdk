package ai.umicat.sdk

/** One line of dialogue or an event, in order. `from` is "player", "npc" or "event". */
data class UmicatMessage(val from: String, val text: String)

/** An action the game offers the character. `args` maps an arg name to its type
 *  ("string", "number", "integer", "boolean"). */
data class UmicatActionDef(
    val name: String,
    val description: String? = null,
    val args: Map<String, String>? = null,
)

data class UmicatOptions(
    val model: String? = null,
    /** Caps the reply. Leave it null and the reply may be as long as the model allows. */
    val maxTokens: Int? = null,
    val temperature: Double? = null,
    /** "simple" (the default) or "complex": which of the models set in your AI
     *  service's Routing answers. The game never names a model. */
    val depth: String? = null,
)

data class ActRequest(
    val playbook: String,
    /** Any JSON: maps, lists and scalars. */
    val observation: Map<String, Any?>? = null,
    val history: List<UmicatMessage>? = null,
    val actions: List<UmicatActionDef>? = null,
    val options: UmicatOptions? = null,
)

/** An action the character chose. Your game validates it, then carries it out —
 *  the AI proposes, the game decides. */
data class UmicatActionCall(val name: String, val args: Map<String, Any?>?)

data class ActResponse(
    val ok: Boolean,
    val say: String?,
    val actions: List<UmicatActionCall>,
    val model: String?,
    /** True when the reply stopped at maxTokens: the line may be cut off or missing (and was still charged). Raise maxTokens, or leave it unset. */
    val truncated: Boolean = false,
)

data class CompleteRequest(
    val prompt: String,
    val system: String? = null,
    val maxTokens: Int? = null,
    /** "simple" (the default) or "complex" — see [UmicatOptions.depth]. */
    val depth: String? = null,
)

data class CompleteResponse(
    val ok: Boolean,
    val text: String?,
    val model: String?,
    /** True when the reply stopped at maxTokens: the line may be cut off or missing (and was still charged). Raise maxTokens, or leave it unset. */
    val truncated: Boolean = false,
)
