Build a native Android battery health & telemetry app in Kotlin + Jetpack Compose specifically calibrated for my Realme GT 7T (RMX5085, realme UI / Android 17 / API 37), while staying cleanly compatible with any Android device (`minSdk = 28`, `targetSdk = 36`, `compileSdk { version = release(37) { minorApiLevel = 1 } }`).

### Non-Negotiable Quality & Workflow Rules
- Do NOT take ponytail-style shortcuts on sensor unit normalization, foreground-service lifecycle safety, error handling, or statistical math. Unit-test every calculation and normalization branch.
- Single `:app` module with a manual DI container (`AppContainer` wired from `Application`). Do NOT use Hilt or multi-module splits.
- Pin verified stable dependencies (do NOT mix alpha APIs or `androidx.room3` with `androidx.room`):
  - Compose BOM: `androidx.compose:compose-bom:2026.12.00`
  - Jetpack Glance: `1.2.0` (`androidx.glance:glance-appwidget-testing:1.2.0` for unit tests)
  - Room: `2.8.5` (with KSP)
  - Vico Compose M3 Charts: `com.patrykandpatrick.vico:compose-m3:3.4.0` (note v3.4.0 `chartAreaHeight` API; verify signatures via Context7 MCP before writing chart code)
  - Kotlin Coroutines/Flow, DataStore Preferences, Navigation Compose.
- Use Context7 MCP for current Glance 1.2.0, Compose Material 3, Room 2.8.5, and Vico 3.4.0 docs before implementing.
- After building (`.\gradlew.bat assembleDebug`), if a real device is connected via ADB / Mobile MCP, install the APK, open key screens, inspect screenshots for notification truncation / widget scaling / layout polish, and check logs via `mobile_get_device_logs` and/or `adb logcat -d -s SVC_FOREGROUND`.
- Include NO charge alarm and NO Shizuku integration in v1. However, isolate all hardware reads behind a `BatteryDataSource` interface so a future Shizuku/sysfs adapter can plug in cleanly later.

### Confirmed Hardware Quirks to Defend Against (From Real GT 7T ADB Dump)
Real telemetry captured from this Realme GT 7T while USB charging (`status: 2`):
- `Battery current: -661` / sysfs `current_now: -707` -> **milliamperes (mA), NOT µA (1,000× off Android contract), AND inverted sign (negative = charging)**.
- `dumpsys battery` reported `voltage: 3` (truncated integer volts!) while sysfs `voltage_now` was `3753` (mV, single-cell).
- `battery_now_voltage_type`, an undocumented OPLUS extra in the `ACTION_BATTERY_CHANGED` broadcast, is the only source of precise millivolts for an app. It changes only every 91 s (charging) to 196 s (discharging) in the median. Without it, fall back to whole volts and store `isTruncatedVoltage = true` on the sample.
- `current_now` has a magnitude shortfall: its magnitude is 28–43 mA **pack current** (56–86 mA 1S-eq) below what `CHARGE_COUNTER` implies, charging and discharging alike. `CHARGE_COUNTER` itself is on the 1S-eq basis. Show both, never blend them.
- Dual-cell BLPC47 pack: 7,000 mAh / 26.81 Wh typical (design default), 6,850 mAh / 26.24 Wh rated minimum (reference only), 7.66 V nominal — reported as single-cell voltage (~3.75 V), causing naive `V * I` power math to under-report by 2×.
- `Charge counter: 1352000` µAh at `level: 23%` (`capacity: 24%`) -> scales linearly to ~5,633–5,878 mAh despite `cycle_count: 22` and `charge_full: 7000000`. Treat `CHARGE_COUNTER` strictly as a **raw BMS readout** and NEVER blend it into headline SoH%.

Implement an automatic `SensorNormalizer` with a hidden diagnostic override + persistence:
1. **Voltage normalization:** If `EXTRA_VOLTAGE` is in `(0, 100)`, treat it as truncated integer **volts** and flag it as `VOLTAGE_TRUNCATED_BUG` low-precision (do not crash on unprivileged sysfs `SecurityException`; handle safely, display a warning, or allow diagnostic note). If in `[2500, 5000]`, single-cell **mV**. If in `[5500, 10000]`, pack-level **mV** (disable 2× voltage multiplier automatically to prevent double-multiplying!). If `> 100000`, divide by 1000 (µV → mV).
2. **Current normalization (scale):** Maintain rolling median of `|BATTERY_PROPERTY_CURRENT_NOW|`. If the median of 15 raw values is `>= 30000`, treat as µA (`÷ 1000` → mA), otherwise as already **mA**. Check the raw value, before the 2× dual-cell multiplier. Do not store a calibration from medians of 5000–30000, which are ambiguous. Confirm during onboarding probe.
3. **Current polarity (sign):** Compare sign during known charging (`status == CHARGING`) vs discharging (`status == DISCHARGING`). If charging reads negative, invert globally so **positive = charging, negative = discharging** everywhere in the app, notification, and widget. Store calibrated polarity & scale in DataStore; expose manual override in Diagnostics.
4. **Dual-cell multiplier:** When `isDualCell == true` AND voltage is single-cell range (`2.5–5.0 V`), calculate pack power as `P_W = 2.0 * V_cell * I_pack_A`, and scale integrated charge `Q_mah_equiv = 2.0 * integral(I_pack_mA dt)` (unless user switches topology override to "already scaled"). Display energy in Wh (`integral(P_W dt)`), which is invariant to cell wiring!
5. **Android 14+ Cycle Count:** Read `BatteryManager.EXTRA_CYCLE_COUNT` when available (`API 34+`, value `>= 0`); label as `REPORTED` (hide gracefully if unavailable). Never attempt root/Shizuku shell commands.

### Core Battery Health Math Engine (`domain/health`)
Use strict data-provenance badges (`REPORTED`, `CALCULATED`, `ESTIMATED`) across all UI.
1. **Primary SoH (`CALCULATED`) — Weighted Coulomb Counting:**
   - Sample every 2–5 s while charging (and every 15 s / screen-state broadcasts while discharging; coalesce safely during Doze).
   - Integrate charge `Q_in_mAh` and energy `E_in_Wh` using the trapezoidal rule across valid segments where charging state is continuous and `dt` has no large dropout gap (`dt <= 30 s`; mark gap flags otherwise).
   - For each charge session `j` with `deltaSoC >= 25%` (ignore micro top-ups for SoH calculation):
     - `Q_est_j = Q_in_mAh / (deltaSoC / 100.0)`
     - Weight `w_j = (deltaSoC / 100.0)^2` (so 60–80% sessions dominate over 25% sessions), reducing weight if sensor gap > 5% of session duration or charging sat at 100% CV saturation unverified.
   - Reject outliers via Median Absolute Deviation (MAD) filter (`|x - median| > 3 * 1.4826 * MAD`) once `>= 5` sessions exist.
   - Show `E_in_Wh` only as "Energy supplied". Never turn it into a health percentage: charging voltage is above nominal and a partial charge covers only part of the voltage curve, so it reads too high.
   - Show the session's `CHARGE_COUNTER` change (mAh and mAh/%) next to the integrated charge as a `REPORTED` (BMS counter) cross-check.
   - Compute weighted mean `SoH_C = (weightedMean(Q_est) / Q_design) * 100%`, the only headline health figure, alongside weighted standard error (`± X.X%` uncertainty band).
   - Never clamp silently at 100% in raw stats; show e.g. `101.2%` in raw session view if measured above nominal, and explain nominal vs. typical manufacturing variance.
2. **Confidence Gate (Mandatory Low-Data Warning):**
   - If qualifying charge sessions `< 5` OR cumulative Equivalent Full Cycles (`EFC = sum(|Q_in|) / Q_design`) `< 3.0`:
     - Show a prominent banner on the Health screen: `"Low accuracy — X more qualifying charges needed (minimum 5 sessions >= 25% SoC and 3.0 EFC)."`
     - Display current numbers visually muted / labeled `ESTIMATED` and **freeze trend-slope extrapolation**.
3. **Discharge Cross-Check (Sensor Sanity Card):**
   - Track discharging sessions with trapezoidal `Q_out` and `E_out`.
   - Compute Coulombic sanity ratio `eta = Q_out_total / Q_in_total` over overlapping cycles. Real Li-ion is >99%; if `eta` deviates outside `[0.90, 1.08]`, raise a diagnostic warning indicating likely Doze dropouts, dual-cell misconfiguration, or unit scaling error.
4. **Relative Internal Resistance (`R_int`) Trend:**
   - Capture paired `(V1, I1)` vs `(V2, I2)` transitions with `|I2 - I1| >= 0.5 A` at `20–80%` SoC, within one 5 °C temperature bucket and with voltages at most 5 s old: `R_int = (V2 - V1) / (I2 - I1)` (in mΩ, positive only). In 2S, cell voltage over pack current is one cell's resistance. Plot trend over time without inventing a fake EOL percentage.
   - Show "Unavailable on this device" when the voltage updates slower than every 30 s (median) or is stale on more than 80% of current jumps, as on the GT 7T.
5. **Wear & Stress Tracking (Separate from SoH%):**
   - Track EFC, charging peak temperature exposure (`> 35°C`, `> 40°C` minutes), and high-SoC dwell (`> 80%`) as habit stats. Never blend wear scores into headline SoH%.

### Screens, Navigation & Visual Design
Bottom navigation bar (4 tabs + Settings icon in top bar): `Charging`, `Discharging`, `Health`, `History`. Material 3 dark-first sleek technical aesthetic (respect system theme toggle).

1. **Onboarding / Setup Screen (First Launch + Accessible from Settings):**
   - **Device Lookup:** Read `Build.MODEL` / `Build.DEVICE` and look up an offline bundled JSON spec database (`assets/device_battery_specs.json`). Pre-seed with Realme GT 7T (`RMX5085`: 7,000 mAh / 26.81 Wh typical, 6,850 mAh / 26.24 Wh rated, dual-cell = true) plus ~15–20 common flagship entries, structured cleanly behind a `DeviceSpecRepository` so an online lookup can swap in later.
   - Ask user to **confirm or manually edit** Design Capacity (mAh) and optional Design Energy (Wh).
   - **Dual-Cell Toggle (Yes / No):** Pre-filled from DB, accompanied by a bold warning card explaining that choosing the wrong setting causes **2× errors** in wattage, mAh used, and calculated health.
   - **30-Second Sensor Probe (NOT a short capacity test):** Live card showing raw vs normalized Voltage, Current, Sign, and Watts; prompts user to plug/unplug once to auto-lock scale and sign. Clearly explain why a short % test cannot measure capacity (±40% error from 1% integer quantization).
   - **Background Survival Checklist (OEM-aware for realme UI / ColorOS):** Actionable toggles/deep-links for: Notification Permission (`POST_NOTIFICATIONS`), Disable Battery Optimization (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`), Lock App in Recents instructions, Allow Auto-launch / Background Activity instructions.

2. **Animated Horizontal Segmented Battery Bar (Core Component):**
   - Horizontal rounded outline battery with right-side terminal nub and 8–10 pill-shaped interior segments.
   - Color dynamically transitions by level: Red (`<= 20%`), Amber/Yellow (`21–50%`), Vibrant Green (`> 50%`), with subtle glow.
   - While **charging**, smoothly animate a slow horizontal fill/pulse wave across the active segments using Jetpack Compose animation (`rememberInfiniteTransition` / `animateFloatAsState`).
   - While **discharging**, show static lit segments with gentle threshold color.
   - Place prominently at the top of **Charging** and **Discharging** tabs, paired with large `%` readout and estimated time remaining (full / empty based on current session & historical rate).

3. **Charging & Discharging Tabs (Inspired by AccuBattery layout):**
   - Horizontal segmented animated battery bar + large `%` + 3 compact estimate chips (Screen On, Screen Off, Combined / Time to Full when charging).
   - Clean metric cards: Battery Current (`W / mA`), Average Usage (`mA`, `%/h`, `mAh`), Voltage (`V`, showing pack vs. cell note if dual-cell), Temperature (`°C`), Screen On vs Off drain breakdown (on Discharging), Charge speed / Peak W / Session timer (on Charging).
   - Label dual-cell current as `1,148 mA (1S eq)` with `574 mA pack · 2S` below it.
   - Time left, screen on: measured mAh per percent divided into the recent average current, both from `current_now`. Screen off: `sum(deltaSoC) / sum(hours)` over uninterrupted screen-off spans of `>= 60 min`; show "Collecting standby data" until they add up to `>= 6 h` and `>= 3%`. Time to full: recent current of the running charge, slowing down above 80%.
   - Live mini sparkline of current/power for the active session.

4. **Health Tab:**
   - Headline `CALCULATED` SoH% ring/badge + uncertainty range (`± X%`), `EFC`, optional `REPORTED` Cycle Count (`EXTRA_CYCLE_COUNT`), and separate `Charge Counter (raw BMS)` card with clear caveat.
   - Mandatory Low-Data Warning banner until threshold met.
   - **Vico 3.4.0 Charts:**
     1. *Battery Health Over Time:* Individual qualifying session dots + weighted moving trend line + shaded uncertainty band (`± SE`).
     2. *Recent Charge Profile:* Dual-series or switchable chart showing `V`, `I / W`, and `°C` vs `% SoC` for recent charging sessions (spot fast-charge taper & thermal throttling).
     3. *Relative Internal Resistance (`R_int`) Trend* + *Charge/Discharge Sanity Ratio* (`eta`) card.

5. **History Tab:**
   - Chronological list of Charge and Discharge sessions (date, SoC range e.g. `23% → 85%`, duration, mAh/Wh, peak temp, avg W, qualifying-for-SoH badge).
   - Tap a session for detailed V/I/temp Vico chart; swipe or button to delete corrupted/outlier sessions (recomputes SoH immediately).

6. **Settings → Notifications (All Notification Controls Centralized Here):**
   - Master **Enable Persistent Notification** switch (starts/stops the foreground service).
   - Use `NotificationCompat.DecoratedCustomViewStyle` with `RemoteViews` so the system preserves app icon, header/expand chevron, and clean dark/light surface styling.
   - **Two completely independent builders:**
     - **Collapsed (Minimized) View:** Customizable bold header text/metric + simple **reorderable checkbox list** (drag handle or up/down arrows) of metrics (`Now mA`, `Power W`, `Est. Time Left`, `Avg mA`, `Avg %/h`, `mAh Used`, `Temp °C`, `Voltage V`, `SoC %`, `Session Timer`, `Screen On/Off`, `Health %`). Enforce a live **truncation check**: render an exact-scale preview simulating Realme UI's narrow collapsed row (subtracting icon + chronometer + system clock width) using `Paint.measureText()`; display an amber warning `"Will crop on minimized bar"` when exceeded, plus an **Auto-compact labels** toggle (e.g. `-125mA · 7h41m`).
     - **Expanded View:** Independent customizable bold header + independent **reorderable checkbox list**, capped at **max 3 diagnostic lines/items** (excluding the bold header), with a live expanded preview card.
   - Also allow choosing notification separator (` • `, ` | `, ` / `) and decimal precision.

7. **Settings → Diagnostics (Debug / Verification Screen):**
   - Live raw vs normalized table: `EXTRA_VOLTAGE` raw (highlight `VOLTAGE_TRUNCATED_BUG` if `< 100`), `CURRENT_NOW` raw vs normalized, detected scale (`mA` / `µA`), polarity inversion active?, dual-cell multiplier active?, `CHARGE_COUNTER` raw, `EXTRA_CYCLE_COUNT`, last 20 foreground service lifecycle logs (`SVC_FOREGROUND ok` / errors), CSV export of raw samples for external verification.

### Foreground Service Reliability (Android 14–17)
- Manifest: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `android:foregroundServiceType="specialUse"` + `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Continuous battery telemetry monitoring, Coulomb-counting session logging, and live user-requested status notification." />`.
- Call `startForeground()` immediately inside `onStartCommand()` (within 5 s limit) wrapped in `try/catch` handling `SecurityException`, `MissingForegroundServiceTypeException`, and `ForegroundServiceStartNotAllowedException`; persist status to an internal ring-buffer log.
- Restart gracefully on boot via `BOOT_COMPLETED` receiver if monitoring was enabled (respecting Android 15–17 FGS launch rules with safe WorkManager fallback/notification prompt if blocked).
- Drive widget updates from the foreground service while screen is ON (user-configurable refresh interval: 5 s / 15 s / 30 s / 60 s; pause rapid pushes when screen is OFF to minimize battery overhead).
- Hold a partial `WAKE_LOCK` only while plugged in, so charge sessions have no sampling gaps. Never hold one on battery.

### Jetpack Glance 1.2.0 Home Screen Widget
- Fully customizable via a `GlanceAppWidget` configuration activity (choose metrics, order, separator, compact labels, theme opacity).
- Use `SizeMode.Responsive` (or `SizeMode.Exact`) to adapt dynamically across sizes:
  - Compact (`2×1`): Static segmented horizontal battery bar + `%` + 2 priority metrics (e.g. `mA`, `Est. time`).
  - Medium (`4×1`): Segmented bar + `%` + bold primary stat + 3–4 metrics.
  - Large (`4×2`): Full dashboard (segmented bar, `%`, `W / mA`, `V`, `°C`, `Avg %/h`, `Screen On/Off`, `Health %` with low-data tag).
- **Important:** Do NOT fake continuous 60fps charging animations inside Glance `RemoteViews`. Use crisp **static segmented horizontal battery bars** tinted red/amber/green that update cleanly on state/interval pushes.

### Database & Architecture
- Clean MVVM + unidirectional `StateFlow` UI state, repository layer, Room `2.8.5` entities:
  - `BatterySampleEntity` (timestamp, level, status, rawVoltage, normalizedVoltageMv, rawCurrent, normalizedCurrentMa, powerW, tempC, screenOn, chargeCounterUah, plugType, isTruncatedVoltage) — apply retention/downsampling for old raw samples (>14 days) to keep DB lean.
  - `BatterySessionEntity` (type CHARGE/DISCHARGE, start/end timestamps & SoC, integrated mAh & Wh, peakW, peakTempC, avgCurrentMa, gapRatio, qualifyingForHealth, estimatedCapacityMah, estimatedEnergyWh, userDeleted).
  - `InternalResistanceSampleEntity` (timestamp, soc, tempC, rIntMohm).
  - `DiagnosticLogEntity` (timestamp, tag, message).
- Keep all UI strings, units, and math pure Kotlin inside testable unit classes. Write JUnit tests covering: GT 7T quirk normalization (`-707` mA, `voltage: 3`, dual-cell 2× power/charge), MAD outlier rejection, confidence gate thresholds, and Coulombic sanity ratio warnings.

### Delivery Plan
Build cleanly in milestones, compiling and running unit tests after each:
1. Project scaffolding, Gradle version catalog (`compileSdk 37.1`, `targetSdk 36`, `minSdk 28`), Room `2.8.5` schema, `BatteryDataSource`, `SensorNormalizer` + unit tests.
2. Health math engine (`domain/health`) + unit tests covering synthetic GT 7T sessions.
3. Foreground service (`specialUse`), notification custom builder (`DecoratedCustomViewStyle`) + `Paint.measureText()` truncation checker + Diagnostics screen.
4. Onboarding/Setup (offline spec DB, dual-cell toggle + warning, 30s sensor probe, realme UI survival checklist) + Compose tabs (with animated horizontal segmented battery bar + Vico `3.4.0` charts).
5. Jetpack Glance `1.2.0` responsive configurable widget + config activity.
6. Build debug APK, install on connected Realme GT 7T (via ADB / Mobile MCP), capture screenshots of collapsed notification, expanded notification, Discharging tab, Health tab, and 2 widget sizes, verify zero clipping and accurate live values, and report results.