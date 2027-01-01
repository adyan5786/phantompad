package io.github.adyan5786.phantompad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.ButtonInputMode
import io.github.adyan5786.phantompad.core.layout.ButtonOptions
import io.github.adyan5786.phantompad.core.layout.DpadOptions
import io.github.adyan5786.phantompad.core.layout.DraftAutosaver
import io.github.adyan5786.phantompad.core.layout.FileLayoutStore
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding
import io.github.adyan5786.phantompad.core.layout.ILayoutStore
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutErrorMessages
import io.github.adyan5786.phantompad.core.layout.LayoutMotionConfig
import io.github.adyan5786.phantompad.core.layout.LayoutSaveResult
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.TouchpadOptions
import io.github.adyan5786.phantompad.core.layout.TriggerOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.WidgetVisibilitySpec
import io.github.adyan5786.phantompad.core.layout.editor.EditorCommand
import io.github.adyan5786.phantompad.core.layout.editor.EditorResult
import io.github.adyan5786.phantompad.core.layout.editor.EditorState
import io.github.adyan5786.phantompad.core.layout.editor.LayoutEditor
import io.github.adyan5786.phantompad.core.layout.editor.WidgetDefaults
import io.github.adyan5786.phantompad.core.layout.editor.rect
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.motion.LayoutMotionStore

enum class ButtonPaletteChoice(
    val displayLabel: String,
    val idPrefix: String,
    val action: LayoutAction,
    val colorToken: String? = null,
    val buttonOptions: ButtonOptions = ButtonOptions(mode = ButtonInputMode.HOLD),
    val visibleWhen: WidgetVisibilitySpec? = null,
) {
    A("A", "btn_a", LayoutAction.GamepadButton(GamepadButtonId.A), colorToken = "abxy_a"),
    B("B", "btn_b", LayoutAction.GamepadButton(GamepadButtonId.B), colorToken = "abxy_b"),
    X("X", "btn_x", LayoutAction.GamepadButton(GamepadButtonId.X), colorToken = "abxy_x"),
    Y("Y", "btn_y", LayoutAction.GamepadButton(GamepadButtonId.Y), colorToken = "abxy_y"),
    LB("LB", "btn_lb", LayoutAction.GamepadButton(GamepadButtonId.LB)),
    RB("RB", "btn_rb", LayoutAction.GamepadButton(GamepadButtonId.RB)),
    LS("LS", "btn_ls", LayoutAction.GamepadButton(GamepadButtonId.L_STICK)),
    RS("RS", "btn_rs", LayoutAction.GamepadButton(GamepadButtonId.R_STICK)),
    START("Start", "btn_start", LayoutAction.GamepadButton(GamepadButtonId.START)),
    BACK("Back", "btn_back", LayoutAction.GamepadButton(GamepadButtonId.BACK)),
    HOME("Home", "btn_home", LayoutAction.GamepadButton(GamepadButtonId.GUIDE)),
    GYRO("Gyro", "btn_gyro", LayoutAction.MotionSwitch, buttonOptions = ButtonOptions(mode = ButtonInputMode.TOGGLE)),
    TILT(
        "Tilt",
        "btn_tilt",
        LayoutAction.TiltSwitch,
        buttonOptions = ButtonOptions(mode = ButtonInputMode.TOGGLE),
        visibleWhen = WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, tiltEnabled = true),
    ),
    RECENTER("Recenter", "btn_recenter", LayoutAction.Recenter),
}

class LayoutEditorViewModel(
    initialDocument: LayoutDocument,
    private val store: ILayoutStore,
    private val presets: List<LayoutDocument> = BuiltinLayouts.ALL,
    private val motionStore: LayoutMotionStore? = null,
    private val draftAutosaver: DraftAutosaver? = null,
    recoveredDraft: LayoutDocument? = null,
    private val isRecoveredNewLayout: Boolean = false,
    private val onSaved: (LayoutDocument) -> Unit = {},
    private val onExit: () -> Unit = {},
) {
    private val initialSavedDocument: LayoutDocument =
        if (isRecoveredNewLayout && recoveredDraft != null) {
            LayoutDocument(
                id = recoveredDraft.id,
                name = "",
                description = "",
                widgets = emptyList(),
            )
        } else {
            initialDocument
        }

    var state by mutableStateOf(
        LayoutEditor.createInitialState(initialSavedDocument).let { base ->
            if (isRecoveredNewLayout && recoveredDraft != null) {
                base.copy(document = recoveredDraft)
            } else {
                base
            }
        },
    )
        private set

    var showGrid by mutableStateOf(false)
        private set

    var showHitboxes by mutableStateOf(false)
        private set

    var showPropertySheet by mutableStateOf(false)
        private set

    var isTestMode by mutableStateOf(false)
        private set

    var propertyErrorMessage by mutableStateOf<String?>(null)
        private set

    var snackbarMessage by mutableStateOf<String?>(null)
        private set

    var showDirtyExitDialog by mutableStateOf(false)
        private set

    var showAddPalette by mutableStateOf(false)
        private set

    var showDiscardConfirmDialog by mutableStateOf(false)
        private set

    var showDetailsDialog by mutableStateOf(false)
        private set

    var showHardwareBindingsDialog by mutableStateOf(false)
        private set

    var detailsErrorMessage by mutableStateOf<String?>(null)
        private set

    var pendingRecoveryDraft by mutableStateOf<LayoutDocument?>(
        recoveredDraft?.takeIf { isRecoveredNewLayout || it != initialDocument },
    )
        private set

    private var gestureSeq: Long = 0L
    private var activeCoalesceKey: String? = null
    private var lastRejectedCoalesceKey: String? = null
    private var activeWidgetId: String? = null
    private var activeHandle: ResizeHandle? = null
    private var activeStartRect: NormalizedRect? = null

    val document: LayoutDocument get() = state.document
    val selectedWidgetId: String? get() = state.selectedWidgetId
    val isDirty: Boolean get() = state.isDirty
    val canUndo: Boolean get() = state.canUndo
    val canRedo: Boolean get() = state.canRedo
    val gridStepOrNull: Float? get() = if (showGrid) EDITOR_GRID_STEP else null

    val availableStickTargets: List<StickTarget>
        get() {
            val used = HashSet<StickTarget>(2)
            for (w in state.document.widgets) {
                if (w.type == WidgetType.STICK) {
                    w.stickOptions?.target?.let { used.add(it) }
                }
            }
            val result = ArrayList<StickTarget>(2)
            if (StickTarget.LEFT !in used) result.add(StickTarget.LEFT)
            if (StickTarget.RIGHT !in used) result.add(StickTarget.RIGHT)
            return result
        }

    val usedButtonChoices: Set<ButtonPaletteChoice>
        get() {
            val used = HashSet<ButtonPaletteChoice>()
            for (w in state.document.widgets) {
                if (w.type != WidgetType.BUTTON) continue
                val match = ButtonPaletteChoice.entries.firstOrNull { it.action == w.action }
                if (match != null) used.add(match)
            }
            return used
        }

    val usedTriggerTargets: Set<TriggerTarget>
        get() {
            val used = HashSet<TriggerTarget>(2)
            for (w in state.document.widgets) {
                if (w.type == WidgetType.TRIGGER) {
                    val action = w.action as? LayoutAction.Trigger
                    if (action != null) used.add(action.target)
                }
            }
            return used
        }

    val canAddStick: Boolean get() = availableStickTargets.isNotEmpty()
    val stickDisabledReason: String get() = "Both sticks already placed"

    fun selectWidget(widgetId: String?) {
        state = LayoutEditor.selectWidget(state, widgetId)
    }

    fun toggleGrid() {
        showGrid = !showGrid
    }

    fun toggleHitboxes() {
        showHitboxes = !showHitboxes
    }

    fun openPropertySheet() {
        if (isTestMode) return
        propertyErrorMessage = null
        showPropertySheet = true
    }

    fun closePropertySheet() {
        propertyErrorMessage = null
        showPropertySheet = false
    }

    fun clearPropertyError() {
        propertyErrorMessage = null
    }

    fun toggleTestMode() {
        if (isTestMode) {
            exitTestMode()
        } else {
            endGesture()
            showAddPalette = false
            showPropertySheet = false
            propertyErrorMessage = null
            isTestMode = true
        }
    }

    fun exitTestMode() {
        isTestMode = false
    }

    fun nextSliderCoalesceKey(tag: String): String {
        gestureSeq++
        return "slider:$tag:$gestureSeq"
    }

    fun clearSnackbar() {
        snackbarMessage = null
    }

    fun openAddPalette() {
        showAddPalette = true
    }

    fun closeAddPalette() {
        showAddPalette = false
    }

    fun openDetailsDialog() {
        detailsErrorMessage = null
        showDetailsDialog = true
    }

    fun closeDetailsDialog() {
        detailsErrorMessage = null
        showDetailsDialog = false
    }

    fun openHardwareBindingsDialog() {
        if (isTestMode) return
        showHardwareBindingsDialog = true
    }

    fun closeHardwareBindingsDialog() {
        showHardwareBindingsDialog = false
    }

    fun upsertHardwareBinding(binding: HardwareKeyBinding): Boolean {
        endGesture()
        val current = state.document.hardwareBindings
        val idx = current.indexOfFirst { it.keyCode == binding.keyCode }
        val next = if (idx >= 0) {
            current.toMutableList().apply { this[idx] = binding }
        } else {
            current + binding
        }
        return applyCommand(EditorCommand.SetHardwareBindings(next))
    }

    fun removeHardwareBinding(keyCode: Int): Boolean {
        endGesture()
        val current = state.document.hardwareBindings
        val next = current.filterNot { it.keyCode == keyCode }
        if (next.size == current.size) return false
        return applyCommand(EditorCommand.SetHardwareBindings(next))
    }

    fun requestDiscard() {
        if (state.isDirty) {
            showDiscardConfirmDialog = true
        }
    }

    fun cancelDiscardDialog() {
        showDiscardConfirmDialog = false
    }

    fun acceptRecoveredDraft() {
        val draft = pendingRecoveryDraft ?: return
        pendingRecoveryDraft = null
        endGesture()
        state = if (isRecoveredNewLayout) {
            LayoutEditor.createInitialState(state.savedDocument).copy(document = draft)
        } else {
            LayoutEditor.createInitialState(state.savedDocument).copy(
                document = draft,
                undoStack = listOf(state.savedDocument),
            )
        }
        snackbarMessage = "Recovered unsaved draft."
    }

    fun discardRecoveredDraft() {
        if (pendingRecoveryDraft == null) return
        pendingRecoveryDraft = null
        draftAutosaver?.cancelAndClear()
        if (isRecoveredNewLayout) {
            onExit()
        }
    }

    fun flushDraftNow() {
        if (pendingRecoveryDraft == null && state.isDirty) {
            draftAutosaver?.flushNow()
        }
    }

    private fun syncDraft() {
        if (pendingRecoveryDraft != null) return
        if (state.isDirty) {
            draftAutosaver?.schedule(state.document)
        } else {
            draftAutosaver?.cancelAndClear()
        }
    }

    fun discardChanges() {
        showDiscardConfirmDialog = false
        showDirtyExitDialog = false
        pendingRecoveryDraft = null
        endGesture()
        state = LayoutEditor.createInitialState(state.savedDocument)
        draftAutosaver?.cancelAndClear()
    }

    fun requestExit() {
        if (state.isDirty) {
            showDirtyExitDialog = true
        } else {
            onExit()
        }
    }

    fun dismissDirtyExitDialog() {
        showDirtyExitDialog = false
    }

    fun discardAndExit() {
        showDirtyExitDialog = false
        pendingRecoveryDraft = null
        endGesture()
        draftAutosaver?.cancelAndClear()
        onExit()
    }

    fun saveAndExit() {
        showDirtyExitDialog = false
        if (save()) {
            onExit()
        }
    }

    fun undo() {
        if (pendingRecoveryDraft != null) return
        endGesture()
        state = LayoutEditor.undo(state)
        syncDraft()
    }

    fun redo() {
        if (pendingRecoveryDraft != null) return
        endGesture()
        state = LayoutEditor.redo(state)
        syncDraft()
    }

    fun beginMoveGesture(widgetId: String) {
        if (pendingRecoveryDraft != null) return
        val widget = state.document.widgets.firstOrNull { it.id == widgetId } ?: return
        state = LayoutEditor.selectWidget(state, widgetId)
        gestureSeq++
        activeWidgetId = widgetId
        activeHandle = null
        activeStartRect = widget.rect()
        activeCoalesceKey = "move:$widgetId:$gestureSeq"
    }

    fun moveActiveWidget(dxNorm: Float, dyNorm: Float): Boolean {
        val id = activeWidgetId ?: return false
        val start = activeStartRect ?: return false
        val key = activeCoalesceKey ?: return false
        return applyCommand(
            command = EditorCommand.MoveWidget(
                widgetId = id,
                x = start.x + dxNorm,
                y = start.y + dyNorm,
                gridStep = gridStepOrNull,
                clampToBounds = true,
            ),
            coalesceKey = key,
        )
    }

    fun beginResizeGesture(widgetId: String, handle: ResizeHandle) {
        if (pendingRecoveryDraft != null) return
        val widget = state.document.widgets.firstOrNull { it.id == widgetId } ?: return
        state = LayoutEditor.selectWidget(state, widgetId)
        gestureSeq++
        activeWidgetId = widgetId
        activeHandle = handle
        activeStartRect = widget.rect()
        activeCoalesceKey = "resize:$widgetId:${handle.name}:$gestureSeq"
    }

    fun resizeActiveWidget(dxNorm: Float, dyNorm: Float): Boolean {
        val id = activeWidgetId ?: return false
        val handle = activeHandle ?: return false
        val start = activeStartRect ?: return false
        val key = activeCoalesceKey ?: return false
        val resized = computeResizedRect(
            startRect = start,
            handle = handle,
            dxNorm = dxNorm,
            dyNorm = dyNorm,
            gridStep = gridStepOrNull,
        )
        return applyCommand(
            command = EditorCommand.ResizeWidget(
                widgetId = id,
                rect = resized,
                gridStep = null,
                clampToBounds = true,
            ),
            coalesceKey = key,
        )
    }

    fun endGesture() {
        activeCoalesceKey = null
        lastRejectedCoalesceKey = null
        activeWidgetId = null
        activeHandle = null
        activeStartRect = null
    }

    fun beginTouchZoneResizeGesture(widgetId: String, handle: ResizeHandle, startZone: NormalizedRect) {
        if (pendingRecoveryDraft != null) return
        val widget = state.document.widgets.firstOrNull { it.id == widgetId && it.type == WidgetType.STICK } ?: return
        state = LayoutEditor.selectWidget(state, widget.id)
        gestureSeq++
        activeWidgetId = widget.id
        activeHandle = handle
        activeStartRect = startZone
        activeCoalesceKey = "touchZone:${widget.id}:${handle.name}:$gestureSeq"
    }

    fun resizeActiveTouchZone(dxNorm: Float, dyNorm: Float): Boolean {
        val id = activeWidgetId ?: return false
        val handle = activeHandle ?: return false
        val start = activeStartRect ?: return false
        val key = activeCoalesceKey ?: return false
        val resized = computeResizedRect(
            startRect = start,
            handle = handle,
            dxNorm = dxNorm,
            dyNorm = dyNorm,
            gridStep = gridStepOrNull,
        )
        return applyCommand(
            command = EditorCommand.SetProperty.TouchZone(widgetId = id, touchZone = resized),
            coalesceKey = key,
        )
    }

    fun setLabel(widgetId: String, label: String, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetProperty.Label(widgetId, label), coalesceKey)

    fun setOpacity(widgetId: String, opacity: Float, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetProperty.Opacity(widgetId, opacity), coalesceKey)

    fun setHitPadding(widgetId: String, hitPadding: Float, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetProperty.HitPadding(widgetId, hitPadding), coalesceKey)

    fun setColorToken(widgetId: String, colorToken: String?): Boolean =
        applyCommand(EditorCommand.SetProperty.ColorToken(widgetId, colorToken))

    fun setIconId(widgetId: String, iconId: String?): Boolean =
        applyCommand(EditorCommand.SetProperty.IconId(widgetId, iconId))

    fun setAction(widgetId: String, action: LayoutAction?): Boolean {
        val targetWidget = state.document.widgets.firstOrNull { it.id == widgetId }
        if (action == LayoutAction.TiltSwitch &&
            targetWidget != null &&
            targetWidget.type == WidgetType.BUTTON &&
            targetWidget.visibleWhen == null
        ) {
            return applyCommand(
                EditorCommand.Batch(
                    listOf(
                        EditorCommand.SetAction(widgetId, action),
                        EditorCommand.SetVisibleWhen(
                            widgetId,
                            WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, tiltEnabled = true),
                        ),
                    ),
                ),
            )
        }
        return applyCommand(EditorCommand.SetAction(widgetId, action))
    }

    fun setStickOptions(widgetId: String, options: StickOptions, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetStickOptions(widgetId, options), coalesceKey)

    fun resetStickTouchZone(widgetId: String): Boolean =
        applyCommand(EditorCommand.SetProperty.TouchZone(widgetId, touchZone = null))

    fun setTriggerOptions(widgetId: String, options: TriggerOptions, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetTriggerOptions(widgetId, options), coalesceKey)

    fun setButtonOptions(widgetId: String, options: ButtonOptions): Boolean =
        applyCommand(EditorCommand.SetButtonOptions(widgetId, options))

    fun setDpadOptions(widgetId: String, options: DpadOptions, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetDpadOptions(widgetId, options), coalesceKey)

    fun setTouchpadOptions(widgetId: String, options: TouchpadOptions, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetTouchpadOptions(widgetId, options), coalesceKey)

    fun setVisibleWhen(widgetId: String, visibleWhen: WidgetVisibilitySpec?): Boolean =
        applyCommand(EditorCommand.SetVisibleWhen(widgetId, visibleWhen))

    fun setMotionConfig(motion: LayoutMotionConfig, coalesceKey: String? = null): Boolean =
        applyCommand(EditorCommand.SetMotionConfig(motion), coalesceKey)

    fun addWidget(type: WidgetType): Boolean {
        showAddPalette = false
        endGesture()
        val rect = findFreePlacementRect(state.document, type, gridStepOrNull)
        val beforeIds = state.document.widgets.mapTo(HashSet()) { it.id }
        val accepted = applyCommand(EditorCommand.AddWidget(type = type, rect = rect))
        if (accepted) {
            val created = state.document.widgets.firstOrNull { it.id !in beforeIds }
            if (created != null) {
                state = LayoutEditor.selectWidget(state, created.id)
            }
        }
        return accepted
    }

    fun addButton(choice: ButtonPaletteChoice): Boolean {
        showAddPalette = false
        endGesture()
        val rect = findFreePlacementRect(state.document, WidgetType.BUTTON, gridStepOrNull)
        val id = WidgetDefaults.generateUniqueWidgetId(state.document, choice.idPrefix)
        val widget = LayoutWidget(
            id = id,
            type = WidgetType.BUTTON,
            x = rect.x,
            y = rect.y,
            w = rect.w,
            h = rect.h,
            label = choice.displayLabel,
            colorToken = choice.colorToken,
            visibleWhen = choice.visibleWhen,
            action = choice.action,
            buttonOptions = choice.buttonOptions,
        )
        return addExplicitWidget(widget)
    }

    fun addTrigger(target: TriggerTarget): Boolean {
        showAddPalette = false
        endGesture()
        val rect = findFreePlacementRect(state.document, WidgetType.TRIGGER, gridStepOrNull)
        val prefix = if (target == TriggerTarget.LEFT) "trigger_lt" else "trigger_rt"
        val id = WidgetDefaults.generateUniqueWidgetId(state.document, prefix)
        val widget = LayoutWidget(
            id = id,
            type = WidgetType.TRIGGER,
            x = rect.x,
            y = rect.y,
            w = rect.w,
            h = rect.h,
            label = if (target == TriggerTarget.LEFT) "LT" else "RT",
            action = LayoutAction.Trigger(target),
            triggerOptions = TriggerOptions(),
        )
        return addExplicitWidget(widget)
    }

    fun addStick(target: StickTarget): Boolean {
        showAddPalette = false
        endGesture()
        val rect = findFreePlacementRect(state.document, WidgetType.STICK, gridStepOrNull)
        val prefix = if (target == StickTarget.LEFT) "left_stick" else "right_stick"
        val id = WidgetDefaults.generateUniqueWidgetId(state.document, prefix)
        val widget = LayoutWidget(
            id = id,
            type = WidgetType.STICK,
            x = rect.x,
            y = rect.y,
            w = rect.w,
            h = rect.h,
            label = if (target == StickTarget.LEFT) "L" else "R",
            stickOptions = StickOptions(
                target = target,
                originMode = StickOriginMode.FIXED,
            ),
        )
        return addExplicitWidget(widget)
    }

    private fun addExplicitWidget(widget: LayoutWidget): Boolean {
        val beforeIds = state.document.widgets.mapTo(HashSet()) { it.id }
        val accepted = applyCommand(EditorCommand.AddWidget(widget = widget))
        if (accepted) {
            val created = state.document.widgets.firstOrNull { it.id !in beforeIds }
            if (created != null) {
                state = LayoutEditor.selectWidget(state, created.id)
            }
        }
        return accepted
    }

    fun deleteSelected(): Boolean {
        val id = state.selectedWidgetId ?: return false
        endGesture()
        return applyCommand(EditorCommand.DeleteWidget(widgetId = id))
    }

    fun duplicateSelected(): Boolean {
        val id = state.selectedWidgetId ?: return false
        endGesture()
        val beforeIds = state.document.widgets.mapTo(HashSet()) { it.id }
        val accepted = applyCommand(EditorCommand.DuplicateWidget(sourceId = id))
        if (accepted) {
            val created = state.document.widgets.firstOrNull { it.id !in beforeIds }
            if (created != null) {
                state = LayoutEditor.selectWidget(state, created.id)
            }
        }
        return accepted
    }

    fun updateMeta(name: String, description: String): Boolean {
        if (pendingRecoveryDraft != null) return false
        endGesture()
        val trimmedName = name.trim()
        val nameError = validateMetaName(state.document, trimmedName, presets, store.listUserLayouts())
        if (nameError != null) {
            detailsErrorMessage = nameError
            return false
        }
        val cmd = EditorCommand.SetMeta(name = trimmedName, description = description)
        return when (val result = LayoutEditor.apply(state, cmd)) {
            is EditorResult.Accepted -> {
                state = result.state
                detailsErrorMessage = null
                showDetailsDialog = false
                syncDraft()
                true
            }
            is EditorResult.Rejected -> {
                detailsErrorMessage = LayoutErrorMessages.toPlainLanguage(result.reason)
                false
            }
        }
    }

    fun save(): Boolean {
        endGesture()
        val docToSave = state.document.copy(id = state.savedDocument.id)
        if (isRecoveredNewLayout &&
            store.load(docToSave.id) == null &&
            store.listUserLayouts().size >= FileLayoutStore.MAX_USER_LAYOUTS
        ) {
            snackbarMessage = FileLayoutStore.MAX_USER_LAYOUTS_MESSAGE
            return false
        }
        val nameError = validateMetaName(docToSave, docToSave.name.trim(), presets, store.listUserLayouts())
        if (nameError != null) {
            detailsErrorMessage = nameError
            showDetailsDialog = true
            return false
        }
        val validation = LayoutValidator.validate(docToSave)
        if (!validation.isValid) {
            val rawFirst = validation.errors.firstOrNull().orEmpty()
            val msg = LayoutErrorMessages.summarizeValidationErrors(validation.errors)
            if (rawFirst.contains("name", ignoreCase = true) || rawFirst.contains("description", ignoreCase = true)) {
                detailsErrorMessage = msg
                showDetailsDialog = true
            } else {
                snackbarMessage = msg
            }
            return false
        }
        return when (val result = store.save(docToSave)) {
            is LayoutSaveResult.Success -> {
                val motionChanged = state.document.motion != state.savedDocument.motion
                if (motionChanged) {
                    motionStore?.removeOverride(docToSave.id)
                }
                pendingRecoveryDraft = null
                state = LayoutEditor.markSaved(state)
                draftAutosaver?.cancelAndClear()
                detailsErrorMessage = null
                onSaved(result.document)
                snackbarMessage = "Layout saved."
                true
            }
            is LayoutSaveResult.Failure -> {
                val plain = LayoutErrorMessages.toPlainLanguage(result.message)
                if (result.message.contains("name", ignoreCase = true) ||
                    result.message.contains("exists", ignoreCase = true) ||
                    result.message.contains("control", ignoreCase = true) ||
                    result.message.contains("format", ignoreCase = true)
                ) {
                    detailsErrorMessage = plain
                    showDetailsDialog = true
                } else {
                    snackbarMessage = plain
                }
                false
            }
        }
    }

    fun applyCommand(command: EditorCommand, coalesceKey: String? = null): Boolean {
        if (pendingRecoveryDraft != null) return false
        return when (val result = LayoutEditor.apply(state, command, coalesceKey)) {
            is EditorResult.Accepted -> {
                state = result.state
                propertyErrorMessage = null
                if (coalesceKey == null || coalesceKey == lastRejectedCoalesceKey) {
                    lastRejectedCoalesceKey = null
                }
                syncDraft()
                true
            }
            is EditorResult.Rejected -> {
                val plain = LayoutErrorMessages.toPlainLanguage(result.reason)
                val suppressSnackbar = coalesceKey != null && coalesceKey == lastRejectedCoalesceKey
                if (coalesceKey != null) {
                    lastRejectedCoalesceKey = coalesceKey
                }
                if (!suppressSnackbar) {
                    snackbarMessage = plain
                }
                if (showPropertySheet) {
                    propertyErrorMessage = plain
                }
                false
            }
        }
    }
}

internal fun validateMetaName(
    target: LayoutDocument,
    trimmed: String,
    presets: List<LayoutDocument>,
    userLayouts: List<LayoutDocument>,
): String? {
    if (trimmed.isEmpty()) {
        return "Layout name cannot be blank."
    }
    if (trimmed.length > LayoutValidator.MAX_NAME_LENGTH) {
        return "Layout name must be at most ${LayoutValidator.MAX_NAME_LENGTH} characters."
    }
    if (trimmed.any { ch -> Character.isISOControl(ch) || Character.getType(ch) == Character.FORMAT.toInt() }) {
        return "Layout name must not contain control or invisible format characters."
    }
    val candidateLower = trimmed.lowercase()
    val conflict = (presets + userLayouts).any {
        it.id != target.id && it.name.trim().lowercase() == candidateLower
    }
    if (conflict) {
        return "A layout named \"$trimmed\" already exists."
    }
    val validation = LayoutValidator.validate(target.copy(name = trimmed))
    return validation.errors.firstOrNull { it.contains("name", ignoreCase = true) }
}
