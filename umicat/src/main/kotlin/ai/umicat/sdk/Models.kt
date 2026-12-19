package ai.umicat.sdk

/** One line of dialogue or an event, in order. `from` is "player", "npc" or "event". */
data class UmicatMessage(val from: String, val text: String)

/** An action the game offers the character. `args` maps an arg name to its type
 *  ("string", "number", "integer", "boolean").
 *
 *  `argLimits` adds limits to an arg ([UmicatArgSpec]); the service tells the model
 *  and also checks the reply — a call that breaks one comes back in
 *  [ActResponse.rejected], not [ActResponse.actions]. `required = true` asks for the
 *  action on every turn; a turn without it lists the name in [ActResponse.missing]. */
data class UmicatActionDef(
    val name: String,
    val description: String? = null,
    val args: Map<String, String>? = null,
    val required: Boolean = false,
    val argLimits: Map<String, UmicatArgSpec>? = null,
)

/** Limits on one arg. `type` may be left out when `oneOf` or a range says it, or
 *  when the arg's type is in [UmicatActionDef.args]. */
data class UmicatArgSpec(
    val type: String? = null,
    /** The allowed values (sent as `enum`). */
    val oneOf: List<Any>? = null,
    val min: Double? = null,
    val max: Double? = null,
)

/** A call that broke a declared limit. Not carried out; [reason] is for a developer to read. */
data class UmicatRejectedCall(val name: String, val args: Map<String, Any?>?, val reason: String)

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
    /** Calls that broke a limit in [UmicatActionDef.argLimits]. Empty when none. */
    val rejected: List<UmicatRejectedCall> = emptyList(),
    /** Actions marked `required` with no accepted call this turn. Your game decides what that means. Empty when none. */
    val missing: List<String> = emptyList(),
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
