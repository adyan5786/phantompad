# PhantomPad Layout Format (v1)

Normative specification for PhantomPad JSON controller layout files (`schemaVersion = 1`).
Implementation lives in `android/core/src/main/java/io/github/adyan5786/phantompad/core/layout/`.

## 1. File Limits & Encoding

- **Encoding**: UTF-8 JSON. An optional leading UTF-8 byte order mark (`0xEF 0xBB 0xBF` / `U+FEFF`) is accepted and stripped before parsing.
- **Max file size**: `262144` bytes (256 KiB). Implementations MUST check the byte length before parsing and reject oversized inputs without allocating a full DOM.
- **Unknown fields**: Unknown JSON keys MUST be ignored when decoding (`ignoreUnknownKeys = true`).
- **Schema versioning**:
  - `schemaVersion == 1` is the current version.
  - `schemaVersion < 1` is invalid and rejected.
  - `schemaVersion > 1` is rejected with a clear message indicating the file was created for a newer version of PhantomPad.
  - Prior to decoding a `schemaVersion < CURRENT_SCHEMA_VERSION` document (when future versions exist), the migration pipeline transforms the raw `JsonObject` step-by-step from `schemaVersion` to `CURRENT_SCHEMA_VERSION`. For v1, the migration list is empty.
- **Export filename convention**: `suggestedExportFilename` runs `sanitizeFilenameBase` on `name` (lowercased ASCII `[a-z0-9]`, contiguous non-alphanumeric chars collapsed to `_`, leading/trailing `_` trimmed, max `48` chars), falling back to sanitized `id` and then `"layout"`, and appends `.phantomlayout` (exports write `.phantomlayout`; the importer accepts both `.phantomlayout` and `.phantomlayout.json`). The JSON `id` and `name` fields inside the file are unchanged.

## 2. Top-Level Object (`LayoutDocument`)

| Field | Type | Required | Default | Constraints |
| --- | --- | --- | --- | --- |
| `schemaVersion` | integer | yes | `1` | Must equal `1` after migration (`>= 1`, `<= 1`). |
| `id` | string | yes | — | `1..64` chars from `a-z`, `0-9`, `.`, `-`, `_`. |
| `name` | string | yes | — | Non-blank, `1..64` chars after trimming; rejects `Character.isISOControl` and `Character.FORMAT` (zero-width/bidi) characters. |
| `description` | string | no | `""` | `0..200` chars. |
| `author` | string | no | `""` | `0..64` chars. |
| `orientation` | enum string | no | `"LANDSCAPE"` | `"LANDSCAPE"`, `"PORTRAIT"`, or `"AUTO"`. Portrait DSU motion is deferred to v1.5.0 (per D-047); active DSU locks landscape at runtime (including for `AUTO` layouts). |
| `widgets` | array | yes | `[]` | `0..80` items. Primary widget list (and the portrait variant when `orientation == "AUTO"`). |
| `landscapeVariant` | object? | no | `null` | Optional `{ widgets: [...], menuPosition?: { x, y } }` used when `orientation == "AUTO"`. Obeys the same `0..80` widget cap and full validation rules as `widgets`. |
| `controlScale` | float | no | `1.0` | Finite float in `[0.75, 1.25]`. Applied proportionally around each widget's center in `LayoutTransform`, clamped strictly inside `[0.0, 1.0]` normalized canvas bounds with minimum widget size `0.02` (preserving D-051 Play/Test/Editor hitbox parity). |
| `menuPosition` | object? | no | `null` | Optional normalized `{ x: Float, y: Float }` (`0.0..1.0`). Default `null` places the menu pill at bottom-centre (`safeBounds.centerX`). Stored outside the 80-widget cap and clamped inside `safeBounds` at render time. |
| `background` | object? | no | `null` | Optional `{ assetId: String, dimAlpha: Float }` referencing an external background asset (outside the 256 KiB JSON). `assetId` MUST match `^[a-z0-9_-]{1,64}$`; `dimAlpha` finite in `[0.0, 0.9]` (default `0.55`). |
| `macros` | array | no | `[]` | `0..32` items. |
| `motion` | object | no | default `LayoutMotionConfig` | Layout-level motion configuration (Section 6). |
| `hardwareBindings` | array | no | `[]` | `0..16` items (Section 7). |

## 3. Coordinates & Visibility

All widget geometry is expressed in **normalized coordinates `[0.0, 1.0]`** relative to the usable canvas area (after display cutout / gesture-nav safe insets):
- `(x, y)` is the top-left corner of the widget's visual bounding box (`0.0 <= x < 1.0`, `0.0 <= y < 1.0`).
- `(w, h)` are width and height (`0.02 <= w <= 1.0`, `0.02 <= h <= 1.0`), and `x + w <= 1.0`, `y + h <= 1.0`.
- `hitPadding` (optional float, default `0.0`): extra normalized hit-test padding around the widget (`0.0 <= hitPadding <= 0.15`).
- **Circular widgets** (`STICK`, `DPAD`, and round `BUTTON`s): draw a circle with diameter equal to the smaller dimension (`min(w, h)`) centred within their bounding rectangle.

### `visibleWhen` (`WidgetVisibilitySpec`, optional)

Controls conditional visibility based on the active `MotionConfig`:
- `motionOutput`: optional `"STICK"` or `"DSU"`.
- `gyroModes`: optional array of `"OFF"`, `"TOGGLE"`, `"HOLD"`, `"ALWAYS"` (must be non-empty if present).
- `motionActive`: optional boolean; `true` matches when `gyroMode != "OFF"` or (`tiltEnabled == true` and `motionOutput == "STICK"`), the same rule as `MotionConfig.needsMotion()`. `false` matches the inverse.
- `tiltEnabled`: optional boolean; matches when `motionOutput == "STICK"` and `config.tiltEnabled == tiltEnabled` (reflecting that tilt steering only runs in `STICK` mode).

## 4. Widgets (`widgets[]`)

Common fields on every widget:
- `id`: string, required, non-blank, `1..64` chars, unique across all widgets in the layout.
- `type`: `"STICK"` | `"TRIGGER"` | `"BUTTON"` | `"DPAD"` | `"TOUCHPAD"`.
- `x`, `y`, `w`, `h`: finite floats in normalized `[0.0, 1.0]` space.
- `label`: string, optional (default `""`, max `32` chars).
- `iconId`: string?, optional (max `64` chars if non-null). Defined IDs in `ControllerIcons.kt`:
  - Shapes: `"shape_cross"`, `"shape_circle"`, `"shape_square"`, `"shape_triangle"`.
  - Arrows: `"arrow_up"`, `"arrow_down"`, `"arrow_left"`, `"arrow_right"`.
  - Media/volume: `"media_prev"`, `"media_play_pause"`, `"media_next"`, `"vol_down"`, `"vol_mute"`, `"vol_up"`.
  - Letters (rendered as text): `"letter_a"`, `"letter_b"`, `"letter_x"`, `"letter_y"`.
  - Unknown values render with the default (text label / no icon) and are never errors.
  - A `BUTTON` is rendered as circular (`isCircularButton`) when `iconId` is `"circle"` or `"round"`, starts with `"shape_"` or `"letter_"`, or `colorToken` starts with `"abxy_"`.
- `iconAssetId`: string?, optional (default `null`). External asset ID for a custom button icon (`BUTTON` widgets only; rejected on all other widget types). MUST match `^[a-z0-9_-]{1,64}$`; never a file path or URI.
- `opacity`: float, optional (default `1.0`, range `[0.0, 1.0]`).
- `colorToken`: string?, optional (max `64` chars if non-null). Color tokens currently used by the app (`WidgetColorRole`): `"neutral"`, `"accent"`, `"abxy_a"`, `"abxy_b"`, `"abxy_x"`, `"abxy_y"`, `"magenta"`, `"indigo"`. Unknown values render with the default color and are never errors.
- `hitPadding`: float, optional (default `0.0`, range `[0.0, 0.15]`).
- `visibleWhen`: `WidgetVisibilitySpec?`, optional.
- `action`: `LayoutAction?`, optional. Required actions by widget type:
  - `TRIGGER`: **must** have a `Trigger` action (validation error otherwise).
  - `BUTTON`: missing action emits a validation warning.
  - `STICK`: uses `stickOptions.target`; no `action` required.
  - `DPAD`: must have `action == null`.
  - `TOUCHPAD`: must have `action == null`.

Per-type option blocks (only the matching option block for `type` should be set):

1. **`STICK` (`stickOptions`)**:
   - `target`: `"LEFT"` | `"RIGHT"` (required for `STICK`; at most one `STICK` widget may use each target).
   - `originMode`: `"FIXED"` (default) | `"RELATIVE"` | `"FLOATING"`.
   - `touchZone`: optional `NormalizedRect { x, y, w, h }` independent of the visual base (`0 <= x, y`, `w, h >= 0.02`, `x + w <= 1.0`, `y + h <= 1.0`). When `null`:
     - `FIXED` uses `StickSpec.fixedHitZone` (centered square with half-side `baseRadius * FIXED_STICK_HIT_SCALE`, where `FIXED_STICK_HIT_SCALE = 1.40`, clamped to `safeBounds`).
     - `RELATIVE` / `FLOATING` uses `StickSpec.defaultTouchZone` (`DEFAULT_ZONE_SCALE = 2.0`, i.e., `4 * baseRadius` square side, unclamped).
   - `travelRadius`: float, default `0.08`, range `(0.0, 0.5]`.
   - `deadzone`: float, default `0.10`, range `[0.0, 0.99)`.
   - `deadzoneShape`: `"RADIAL"` (default) | `"AXIAL"`.
   - `outerDeadzone`: float, default `0.0`, range `[0.0, 0.5]` (validator enforces `deadzone + outerDeadzone < 0.99`). Saturates to 100% deflection at `1.0 - outerDeadzone` of travel radius.
   - `curve`: `ResponseCurveSpec { type: "LINEAR" | "EXPO", param: Float }`, default `LINEAR (1.0)`, `param` in `[0.05, 10.0]`.
   - `outerClamp`: float, default `1.0`, range `(0.0, 1.0]`.

2. **`TRIGGER` (`triggerOptions`)**:
   - `mode`: `"BUTTON"` (default) | `"SLIDER"`.
   - `axis`: `"VERTICAL_DOWN"` (default) | `"VERTICAL_UP"` | `"HORIZONTAL_RIGHT"` | `"HORIZONTAL_LEFT"`.
   - `deadzone`: float, default `0.0`, range `[0.0, 0.99)`.
   - `sticky`: boolean, default `false`. In `BUTTON` mode, each press toggles latched `255 <-> 0`. In `SLIDER` mode, finger-up locks the last non-zero value; tapping or dragging back into the deadzone clears lock to `0`.
   - `hairTriggerThreshold`: float, default `1.0`, range `(0.0, 1.0]` (validator enforces `hairTriggerThreshold > deadzone`). In `SLIDER` mode, rescales `[deadzone, hairTriggerThreshold]` to `[0..255]`.

3. **`BUTTON` (`buttonOptions`)**:
   - `mode`: `"HOLD"` (default) | `"TOGGLE"`.

4. **`DPAD` (`dpadOptions`)**:
   - `deadzoneRatio`: float, default `0.20`, range `[0.0, 0.9]`.
   - `angularHysteresisDeg`: float, default `6.0`, range `[0.0, 22.0]`.
   - `radialHysteresisRatio`: float, default `0.15`, range `[0.0, 0.9]`.

5. **`TOUCHPAD` (`touchpadOptions`)**:
   - `sensitivity`: float, default `1.0`, range `(0.0, 10.0]`.
   - `tapToClick`: boolean, default `true`.
   - `twoFingerScroll`: boolean, default `true`.
   - `invertScroll`: boolean, default `false`.
   - `scrollStrip`: boolean, default `true`.
   - `clickZones`: boolean, default `false`.
   - `inertia`: boolean, default `true`.
   - `acceleration`: boolean, default `true`.
   - `pinchZoom`: boolean, default `true`.
   - `gestures`: boolean, default `true`.
   - All additive booleans are optional so v1.2/v1.3 layouts decode identically with defaults.

## 5. Actions & Macros

### `LayoutAction` (polymorphic `"kind"` discriminator)

Supported in v1:
- `GamepadButton`: `{ "kind": "GamepadButton", "button": "<A|B|X|Y|LB|RB|BACK|START|L_STICK|R_STICK|D_UP|D_DOWN|D_LEFT|D_RIGHT|GUIDE>" }` (also supports optional `chord: ["..."]` for multi-button chords).
- `GamepadAxis`: `{ "kind": "GamepadAxis", "axis": "<LEFT_X|LEFT_Y|RIGHT_X|RIGHT_Y>", "value": -1.0..1.0 }`
- `Trigger`: `{ "kind": "Trigger", "target": "<LEFT|RIGHT>" }`
- `Macro`: `{ "kind": "Macro", "macroId": "<id>" }` (must reference an existing macro in `macros[]`).
- `MotionSwitch`: `{ "kind": "MotionSwitch" }` (the `GYRO` or `MOTION` widget; its behaviour comes from `motion.gyroMode`).
- `TiltSwitch`: `{ "kind": "TiltSwitch" }` (the `TILT` widget; valid on `BUTTON` widgets only, governed by `buttonOptions.mode`: `TOGGLE` starts active on connect/reset and toggles tilt steering on/off on tap; `HOLD` activates tilt steering only while held).
- `Recenter`: `{ "kind": "Recenter" }` (recenters gyro/tilt reference).

- `Key`: `{ "kind": "Key", "keyCode": <string>, "modifiers": [<string>] }` (active allowlisted `PcKeyCode` name; optional `KEY_` prefix accepted; modifiers: `CTRL`, `SHIFT`, `ALT`, `WIN`; unknown names emit a non-fatal warning).
- `MouseButton`: `{ "kind": "MouseButton", "button": <string> }` (active allowlisted `LEFT`, `RIGHT`, `MIDDLE`, `BACK`, `FORWARD`; unknown names emit a non-fatal warning).
- `MouseMove`: `{ "kind": "MouseMove", "dx": <float>, "dy": <float> }` (active relative mouse delta emitted while pressed; values must be finite).

### `macros[]` (`MacroDefinition`)

Stored and validated in v1; execution is deferred to phase F9.
- `id`: string, non-blank, `1..64` chars, unique within `macros[]`.
- `name`: string, non-blank, `1..64` chars.
- `mode`: `"ONCE"` (default) | `"HOLD_REPEAT"` | `"TOGGLE"`.
- `repeatRateHz`: float, default `10.0`, range `(0.0, 20.0]`.
- `steps`: array of `MacroStep` (`1..32` steps):
  - `type`: `"PRESS"` | `"RELEASE"` | `"WAIT"`.
  - `button`: optional button name (required for `PRESS`/`RELEASE`).
  - `durationMs`: integer (`0..5000` ms; required `> 0` for `WAIT`).
- **Hard limits**:
  - At most `32` macros per layout.
  - At most `32` steps per macro.
  - Sum of `durationMs` across a macro's steps `<= 10000` ms (10 s).
  - `repeatRateHz` in `(0.0, 20.0]`.

## 6. Layout-Level Motion Config (`motion`)

Serializes **only** the 17 user-facing `MotionConfig` fields. Derived filter fields (`filterParams`, `tiltFilterParams`) MUST NEVER be serialized.

| Field | Type | Default | Constraints |
| --- | --- | --- | --- |
| `gyroMode` | `"OFF" \| "TOGGLE" \| "HOLD" \| "ALWAYS"` | `"OFF"` | — |
| `sensitivityX` | float | `1.0` | finite, `>= 0.0` |
| `sensitivityY` | float | `1.0` | finite, `>= 0.0` |
| `deadzone` | float | `0.02` | finite, `>= 0.0` |
| `smoothing` | float | `0.25` | finite, `[0.0, 1.0]` |
| `yawSpace` | `"GRAVITY" \| "LOCAL"` | `"GRAVITY"` | — |
| `tiltEnabled` | boolean | `false` | — |
| `tiltRangeDegrees` | float | `45.0` | finite, `> 0.0` (clamped `[20.0, 90.0]` at runtime) |
| `tiltAxis` | `"ROLL" \| "PITCH"` | `"ROLL"` | — |
| `tiltTargetAxis` | `"LEFT_X" \| "LEFT_Y" \| "RIGHT_X" \| "RIGHT_Y"` | `"LEFT_X"` | — |
| `tiltCenterDegrees` | float | `0.0` | finite, `[-180.0, 180.0]` |
| `tiltDeadzone` | float | `0.0` | finite, `[0.0, 1.0)` |
| `accelerationCurve` | `ResponseCurveSpec` | `LINEAR (1.0)` | `param` in `[0.05, 10.0]` |
| `tiltCurve` | `ResponseCurveSpec?` | `null` | `param` in `[0.05, 10.0]` if non-null |
| `tiltSmoothing` | float? | `null` | finite, `[0.0, 1.0]` if non-null |
| `fullScaleRadPerSec` | float | `2.5` | finite, `> 0.0` |
| `motionOutput` | `"STICK" \| "DSU"` | `"STICK"` | — |

## 7. Hardware Button Bindings (`hardwareBindings[]`)

Optional array mapping physical Android `KeyEvent.keyCode` integers to controller or PC actions. Missing field defaults to `[]` (backward compatible with `schemaVersion = 1`).

| Field | Type | Required | Constraints |
| --- | --- | --- | --- |
| `keyCode` | integer | yes | Must be in `HardwareKeyAllowlist` (safe physical buttons; never Power/Home/Back/AppSwitch/system keys). Unique within `hardwareBindings[]`. |
| `label` | string | yes | Non-blank, `1..32` chars. |
| `action` | `LayoutAction` | yes | `GamepadButton`, `Trigger`, `Key`, or `MouseButton` only. |

- **Hard limit**: at most `16` bindings per layout.
- **Runtime behavior**: bound keys execute the layout's configured action while unbound keys pass through normally to Android.

## 8. External Assets & `.phantompack` ZIP Archive

External image assets (layout background and custom `BUTTON` icons) are referenced **only** by opaque `assetId` strings inside `layout.json` and live outside the 256 KiB JSON file.

- **`assetId` rule**: MUST match `^[a-z0-9_-]{1,64}$`. File paths, directory separators (`/` or `\`), `..`, and URIs (`file://`, `content://`, `https://`, etc.) are strictly forbidden in JSON and MUST be rejected by validation.
- **`.phantompack` archive structure**:
  - Standard ZIP file containing `layout.json` at the archive root.
  - Optional asset entries at `assets/<assetId>.<ext>` where `<ext>` is one of `png`, `webp`, or `jpg`.
  - Every `background.assetId` and widget `iconAssetId` referenced in `layout.json` should resolve to a matching entry in `assets/`.
- **Security & size limits**:
  - `layout.json` uncompressed size: `<= 262144` bytes (256 KiB).
  - Total `.phantompack` archive compressed size: `<= 8388608` bytes (8 MiB).
  - Total decompressed size across all entries: `<= 12582912` bytes (12 MiB).
  - Total ZIP entry count: `<= 40` entries.
  - Source image dimensions: `<= 4096 x 4096` pixels.
  - **Zip-slip & symlink rejection**: Reject any entry with absolute paths, backslashes, `..` path segments, duplicate normalized paths, or POSIX symlink file mode bits. Reject unexpected entries outside `layout.json` and `assets/<assetId>.(png|webp|jpg)`.
