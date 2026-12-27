package io.github.adyan5786.phantompad.core.layout

/**
 * Loads and caches the eight read-only built-in layout presets from bundled JSON resources.
 */
object LayoutPresets {
    const val SWITCH_ID: String = "switch"
    const val XBOX_ID: String = "xbox"
    const val DUALSENSE_ID: String = "dualsense"
    const val GAMECUBE_ID: String = "gamecube"
    const val FPS_ID: String = "fps"
    const val RACING_ID: String = "racing"
    const val MINIMAL_ID: String = "minimal"
    const val MEDIA_MOUSE_ID: String = "media_mouse"

    const val DEFAULT_ID: String = SWITCH_ID

    val PRESET_IDS: List<String> = listOf(
        XBOX_ID,
        SWITCH_ID,
        DUALSENSE_ID,
        GAMECUBE_ID,
        FPS_ID,
        RACING_ID,
        MINIMAL_ID,
        MEDIA_MOUSE_ID,
    )

    private val PRESET_ID_SET: Set<String> = PRESET_IDS.toSet()

    private val codec = LayoutCodec()

    val SWITCH: LayoutDocument by lazy { loadRequired(SWITCH_ID) }
    val XBOX: LayoutDocument by lazy { loadRequired(XBOX_ID) }
    val DUALSENSE: LayoutDocument by lazy { loadRequired(DUALSENSE_ID) }
    val GAMECUBE: LayoutDocument by lazy { loadRequired(GAMECUBE_ID) }
    val FPS: LayoutDocument by lazy { loadRequired(FPS_ID) }
    val RACING: LayoutDocument by lazy { loadRequired(RACING_ID) }
    val MINIMAL: LayoutDocument by lazy { loadRequired(MINIMAL_ID) }
    val MEDIA_MOUSE: LayoutDocument by lazy { loadRequired(MEDIA_MOUSE_ID) }

    val ALL: List<LayoutDocument> by lazy {
        listOf(XBOX, SWITCH, DUALSENSE, GAMECUBE, FPS, RACING, MINIMAL, MEDIA_MOUSE)
    }

    val DEFAULT: LayoutDocument get() = SWITCH

    fun isReadOnly(id: String): Boolean = id in PRESET_ID_SET

    fun byId(id: String): LayoutDocument? = when (id) {
        SWITCH_ID -> SWITCH
        XBOX_ID -> XBOX
        DUALSENSE_ID -> DUALSENSE
        GAMECUBE_ID -> GAMECUBE
        FPS_ID -> FPS
        RACING_ID -> RACING
        MINIMAL_ID -> MINIMAL
        MEDIA_MOUSE_ID -> MEDIA_MOUSE
        else -> null
    }

    fun loadJson(id: String): String? {
        if (id !in PRESET_ID_SET) return null
        val path = "/layouts/$id.json"
        val stream = LayoutPresets::class.java.getResourceAsStream(path) ?: return null
        return stream.use { it.readBytes().decodeToString() }
    }

    fun load(id: String): LayoutDecodeResult {
        val raw = loadJson(id)
            ?: return LayoutDecodeResult.Failure("Built-in preset '$id' resource not found.")
        return codec.decode(raw)
    }

    private fun loadRequired(id: String): LayoutDocument {
        return when (val result = load(id)) {
            is LayoutDecodeResult.Success -> result.document
            is LayoutDecodeResult.Failure -> error("Invalid built-in preset '$id': ${result.message}")
        }
    }
}
