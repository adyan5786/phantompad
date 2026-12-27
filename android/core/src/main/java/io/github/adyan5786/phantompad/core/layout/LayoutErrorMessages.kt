package io.github.adyan5786.phantompad.core.layout

/**
 * Converts technical codec, validator, store, and editor error strings into
 * plain, jargon-free messages suitable for showing directly to users.
 */
object LayoutErrorMessages {

    fun summarizeValidationErrors(errors: List<String>): String {
        val first = errors.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: return "This layout isn't valid."
        val plain = toPlainLanguage(first)
        return if (errors.size <= 1) {
            plain
        } else {
            val extra = errors.size - 1
            val issueWord = if (extra == 1) "issue" else "issues"
            "$plain ($extra more $issueWord.)"
        }
    }

    fun toPlainLanguage(rawError: String): String {
        val msg = rawError.trim()
        if (msg.isEmpty()) return "That layout couldn't be used."

        val lower = msg.lowercase()
        return when {
            lower.contains("layout file is empty") ->
                "That file is empty."
            lower.contains("invalid utf-8") ->
                "That file isn't readable text. Choose a valid layout file."
            lower.contains("nesting depth exceeds") ->
                "That file is too complex to read safely."
            lower.contains("exceeds maximum of") || lower.contains("exceeds maximum size") ||
                lower.contains("256 kib") ->
                "That layout file is too large (max 256 KB)."
            lower.contains("root must be an object") || lower.contains("malformed layout json") ->
                "That file isn't a valid layout file."
            lower.contains("missing required integer field 'schemaversion'") ||
                lower.contains("field 'schemaversion' must be an integer") ->
                "That file is missing its layout version number."
            lower.contains("unsupported schemaversion") || lower.contains("unsupported schema version") ->
                "That layout was made for a newer or unsupported version of PhantomPad."
            lower.contains("invalid layout structure") ->
                "Some settings in that layout file are damaged or missing."
            lower.contains("cannot overwrite built-in preset") ||
                lower.contains("cannot replace built-in preset") ||
                lower.contains("cannot rename built-in preset") ->
                "Built-in layouts can't be changed. Duplicate it first to edit."
            lower.contains("you can save up to") ->
                msg
            lower.contains("duplicate stick target") ->
                "Only one stick can be assigned to each side."
            lower.contains("stick widget requires stickoptions") ||
                lower.contains("stickoptions.target is required") ->
                "Each stick needs to be assigned to the left or right side."
            lower.contains("trigger widget requires a trigger action") ->
                "Triggers need a trigger action."
            lower.contains("action not allowed for") ->
                "That action can't be used on this control."
            lower.contains("references unknown macroid") ->
                "A button refers to a macro that isn't in this layout."
            lower.contains("bounds exceed normalized") || lower.contains("(x, y) must be in [0, 1]") ->
                "That control would go outside the screen."
            lower.contains("(w, h) must be in") || lower.contains("width and height must be positive") ->
                "That control is too small."
            lower.contains("geometry must be finite") ->
                "A control's position or size is invalid."
            lower.contains("too many widgets") ->
                "This layout has too many controls (max ${LayoutValidator.MAX_WIDGETS})."
            lower.contains("too many macros") ->
                "This layout has too many macros (max ${LayoutValidator.MAX_MACROS})."
            lower.contains("too many hardware bindings") ->
                "This layout has too many physical button bindings (max ${LayoutValidator.MAX_HARDWARE_BINDINGS})."
            lower.contains("duplicate hardware binding") ->
                "That physical button is already bound in this layout."
            lower.contains("is not an allowed physical button") ->
                "That system button can't be bound."
            lower.contains("hardwarebindings[") && lower.contains(".action must be") ->
                "Physical buttons can only be bound to a gamepad button, trigger, key, or mouse button."
            lower.contains("duplicate widget id") || lower.contains("duplicate macro id") ->
                "Another control already uses that ID."
            lower.contains("already exists") -> {
                if (lower.contains("with id")) {
                    "A layout with that ID already exists."
                } else {
                    val namedMatch = Regex("""named\s+["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(msg)
                    val friendlyName = namedMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                    if (friendlyName != null) {
                        "A layout named \"$friendlyName\" already exists."
                    } else {
                        "A layout with that name already exists."
                    }
                }
            }
            lower.contains("layout id must be") || lower.contains("invalid layout id") ->
                "This layout has an invalid internal ID."
            lower.contains("control or invisible format characters") ->
                "Layout name can't contain hidden or control characters."
            lower.contains("layout name cannot be blank") ->
                "Layout name can't be blank."
            lower.contains("layout name must be at most") ->
                "Layout name is too long (max ${LayoutValidator.MAX_NAME_LENGTH} characters)."
            lower.contains("layout name must") || lower.contains("layout description must") ->
                "Please enter a valid layout name and description."
            lower.contains("layout author must") ->
                "Layout author name is too long."
            lower.contains(".label must be") ->
                "A control label is too long (max ${LayoutValidator.MAX_LABEL_LENGTH} characters)."
            lower.contains(".opacity must be") ->
                "Control opacity must be between 0% and 100%."
            lower.contains(".hitpadding must be") ->
                "Control touch padding is out of range."
            lower.contains(".travelradius must be") ->
                "Stick travel radius is out of range."
            lower.contains(".deadzone must be") || lower.contains("deadzoneratio must be") ||
                lower.contains("tiltdeadzone must be") ->
                "A deadzone setting is out of range."
            lower.contains(".outerclamp must be") ->
                "Stick outer clamp must be between 0% and 100%."
            lower.contains("angularhysteresisdeg") || lower.contains("radialhysteresisratio") ->
                "A D-pad setting is out of range."
            lower.contains("repeatratehz") || lower.contains("steps must contain") ||
                lower.contains("total duration") || lower.contains("durationms") ->
                "One of the macros in this layout has invalid timing or steps."
            lower.contains("wait must have durationms > 0") ->
                "A macro wait step must be longer than 0 ms."
            lower.contains("requires a button") ->
                "A macro press or release step is missing its button."
            lower.contains("motion.") || lower.contains("accelerationcurve") || lower.contains("tiltcurve") ->
                "A motion or gyro setting in this layout is out of range."
            lower.contains("gyro modes must not be empty") ||
                lower.contains("gyromodes must not be empty") ->
                "Choose at least one gyro mode for visibility rules."
            lower.contains("value must be in [-1, 1]") ->
                "An axis action value must be between -1 and 1."
            lower.contains("keycode must be non-blank") || lower.contains("button must be non-blank") ->
                "A button action is missing its key or button name."
            lower.contains("mousemove must be finite") ->
                "A mouse movement action has an invalid value."
            lower.contains("failed to save layout") ->
                "Couldn't save the layout. Check available storage and try again."
            lower.contains("failed to encode layout") ->
                "Couldn't prepare this layout for saving."
            lower.contains("unknown widgetid") || lower.contains("unknown source widgetid") ->
                "That control is no longer in this layout."
            lower.contains("not found") ->
                "That layout could not be found."
            lower.contains("param must be in") ->
                "A response curve setting is out of range."
            else -> "That change couldn't be applied."
        }
    }
}
