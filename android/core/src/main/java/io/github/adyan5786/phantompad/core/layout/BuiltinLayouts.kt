package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.pad.LayoutId

object BuiltinLayouts {
    const val SWITCH_ID: String = LayoutPresets.SWITCH_ID
    const val XBOX_ID: String = LayoutPresets.XBOX_ID
    const val DUALSENSE_ID: String = LayoutPresets.DUALSENSE_ID
    const val GAMECUBE_ID: String = LayoutPresets.GAMECUBE_ID
    const val FPS_ID: String = LayoutPresets.FPS_ID
    const val RACING_ID: String = LayoutPresets.RACING_ID
    const val MINIMAL_ID: String = LayoutPresets.MINIMAL_ID
    const val MEDIA_MOUSE_ID: String = LayoutPresets.MEDIA_MOUSE_ID

    const val DEFAULT_ID: String = LayoutPresets.DEFAULT_ID

    val SWITCH: LayoutDocument get() = LayoutPresets.SWITCH
    val XBOX: LayoutDocument get() = LayoutPresets.XBOX
    val DUALSENSE: LayoutDocument get() = LayoutPresets.DUALSENSE
    val GAMECUBE: LayoutDocument get() = LayoutPresets.GAMECUBE
    val FPS: LayoutDocument get() = LayoutPresets.FPS
    val RACING: LayoutDocument get() = LayoutPresets.RACING
    val MINIMAL: LayoutDocument get() = LayoutPresets.MINIMAL
    val MEDIA_MOUSE: LayoutDocument get() = LayoutPresets.MEDIA_MOUSE

    val ALL: List<LayoutDocument> get() = LayoutPresets.ALL

    fun byId(id: String): LayoutDocument = LayoutPresets.byId(id) ?: SWITCH

    fun isPreset(id: String): Boolean = LayoutPresets.isReadOnly(id)

    fun forLayoutId(layoutId: LayoutId): LayoutDocument = when (layoutId) {
        LayoutId.WIDE -> SWITCH
        LayoutId.XBOX -> XBOX
    }

    fun layoutIdFor(doc: LayoutDocument): LayoutId =
        if (doc.id == XBOX_ID) LayoutId.XBOX else LayoutId.WIDE
}
