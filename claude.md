# BatteryHealth — Project Guardrails

Native Android battery health and telemetry app in Kotlin + Jetpack Compose, calibrated for **Realme GT 7T (RMX5085, realme UI / Android 17 / API 37)** while remaining compatible with any Android device.

## Architecture & Module Rules (Overrides Skill Defaults)
- **Single `:app` module.** Do NOT adopt multi-module feature splits, convention plugins, or Retrofit networking from `claude-android-skill` (it targets Google's NowInAndroid multi-module template).
- Package layout under `:app`: `data/`, `domain/health/`, `di/`, `service/`, `widget/`, `ui/` (screens + components).
- **DI:** Manual DI container (`AppContainer` wired from `Application`). Do NOT add Hilt unless explicitly requested.
- **State & Storage:** MVVM + unidirectional `StateFlow`, offline-first Room + DataStore Preferences, Navigation Compose.
- **Hardware Abstraction:** Route all hardware reads behind a `BatteryDataSource` interface so a future adapter can plug in cleanly.
- **v1 Explicit Exclusions:** NO charge alarm, NO Shizuku integration, NO root shell commands.

## Toolchain & Verified Dependency Pins
- `minSdk = 28`, `targetSdk = 36`
- `compileSdk { version = release(37) { minorApiLevel = 1 } }` (AGP 9+ DSL; required by Compose 1.13.x / BOM `2026.12.00`, separate from `targetSdk`).
- Kotlin `2.2+` (with Compose Compiler plugin), JDK 17 runtime.
- **Compose BOM:** `androidx.compose:compose-bom:2026.12.00`
- **Jetpack Glance:** `1.2.0` (unit tests: `androidx.glance:glance-appwidget-testing:1.2.0`)
- **Room:** `2.8.5` with KSP (latest 2.x maintenance release; do NOT use `androidx.room3` or mix alpha/older Room artifacts).
- **Vico Compose M3:** `com.patrykandpatrick.vico:compose-m3:3.4.0`
- Do NOT introduce alpha/beta/RC libraries unless explicitly approved.

## Mandatory MCP Usage Rules
- **Context7 MCP:** Before writing Jetpack Compose Material 3, Glance `1.2.0`, Room `2.8.5`, or Vico `3.4.0` code (especially `chartAreaHeight` and `SizeMode.Responsive`), call Context7 (`resolve-library-id` -> `query-docs`) and follow the returned API signatures.
- **Mobile MCP (Local USB ADB Only):** Never call remote/cloud device tools. Deploy and inspect only on the locally connected GT 7T. Use `mobile_get_device_logs` (or `adb logcat -d`) to inspect `SVC_FOREGROUND` and sensor logs.

## Confirmed Realme GT 7T (RMX5085) Hardware Quirks
All raw sensor reads must pass through `SensorNormalizer` (with persisted overrides in DataStore and visibility in Diagnostics):
- `BATTERY_PROPERTY_CURRENT_NOW` / sysfs `current_now` report **mA (not µA, 1,000× off Android contract)** and **inverted polarity (negative = charging)**. Normalize globally so **positive = charging, negative = discharging**.
- `EXTRA_VOLTAGE` can return truncated integer volts (e.g., `3`). Values in `(0, 100)` must be flagged `VOLTAGE_TRUNCATED_BUG` (never crash on unprivileged sysfs `SecurityException`; handle safely). `[2500, 5000]` = single-cell mV; `[5500, 10000]` = pack-level mV (disable 2× multiplier); `> 100000` = µV (÷ 1000).
- Dual-cell BLPC47 pack (7,000 mAh typical, 6,850 mAh rated, 7.66 V nominal, 26.24 Wh) reports single-cell voltage (~3.75 V). When `isDualCell == true` and voltage is single-cell range, compute `P_W = 2.0 * V_cell * I_pack_A` and `Q_mah_equiv = 2.0 * integral(I_pack_mA dt)`. Wh (`integral(P_W dt)`) is wiring-invariant.
- `CHARGE_COUNTER` (µAh) diverges from `charge_full`; treat strictly as a raw BMS readout and **never** blend into headline SoH%.
- `EXTRA_CYCLE_COUNT` (API 34+) is optional and labeled `REPORTED` (hide gracefully if unavailable).
- Re-verify all raw values on-device under Android 17 / API 37 in the Diagnostics screen after install.

## Domain Math & Provenance Invariants
- Keep all unit normalization, integration, and statistical math pure Kotlin in `domain/health/` with JUnit unit tests for every branch.
- Badge all metrics strictly: `REPORTED`, `CALCULATED`, or `ESTIMATED`.
- Primary SoH uses trapezoidal Coulomb/energy counting across continuous segments (`dt <= 30 s`), sessions `>= 25% deltaSoC`, weight `(deltaSoC / 100)^2`, MAD outlier rejection once `>= 5` sessions exist, and never silently clamps raw session values at 100%.
- Confidence gate: if qualifying sessions `< 5` OR `EFC < 3.0`, display the low-accuracy banner, label values `ESTIMATED`, and freeze trend extrapolation.
- Discharge sanity check (`eta = Q_out / Q_in`): warn outside `[0.90, 1.08]`.
- Wear/stress metrics (EFC, peak temp dwell, `> 80%` SoC dwell) stay separate from headline SoH%.

## Foreground Service, Notification & Widget Constraints
- `foregroundServiceType="specialUse"` with required `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` manifest property.
- Call `startForeground()` immediately in `onStartCommand()`, catching `SecurityException`, `MissingForegroundServiceTypeException`, and `ForegroundServiceStartNotAllowedException`; persist last 20 lifecycle events (`SVC_FOREGROUND`) in DB ring buffer.
- Notification uses `DecoratedCustomViewStyle` + `RemoteViews` with independent collapsed and expanded builders (expanded max 3 lines excluding bold header) and `Paint.measureText()` truncation checks.
- Glance widgets use **static** segmented horizontal battery bars—do NOT fake continuous 60 fps charging animations in `RemoteViews`.

## Windows Commands & Verification Workflow
- Build: `.\gradlew.bat assembleDebug`
- Unit tests: `.\gradlew.bat testDebugUnitTest`
- Device check: `adb devices`
- Log check: `adb logcat -d -s SVC_FOREGROUND`
- Work milestone by milestone: after each milestone, compile and run `testDebugUnitTest` cleanly before advancing. After UI/service/widget builds with the GT 7T connected, install the debug APK, screenshot key screens/widgets/notifications to check clipping, and verify live sensor values in `logcat`.