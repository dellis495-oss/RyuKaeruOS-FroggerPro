# KaeruKeyboard Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace stock LatinIME with `KaeruKeyboard`: LatinIME's typing engine plus an automatic terminal mode, a Kaeru toolbar/panel, and a signature-guarded RyuHeart bridge.

**Architecture:** Copy `packages/inputmethods/LatinIME/java` into `apps/KaeruKeyboard` and patch it in a few hook points. All new decision logic lives in a small Android-free Kotlin package (`org.froggerpro.keyboard.core`) that is host-tested with the tree's `kotlinc`; thin Android glue (`org.froggerpro.keyboard.ui`) wires it into LatinIME. RyuHeart gains a permission-guarded bridge activity and read-only favorites provider.

**Tech Stack:** Soong `android_app`, Java (forked LatinIME), Kotlin (new code), `libjni_latinime` (unforked), host tests with `external/kotlinc` + JDK 21.

**Spec:** `docs/superpowers/specs/2026-12-06-kaeru-keyboard-design.md`

## Global Constraints

- Owner builds. Never run `m`, `mm`, `brunch`, or `gradle`. Host unit tests (`kotlinc` + `java`) and static checks are fine.
- Paths below are relative to `device/nothing/FroggerPro/` unless they start with `packages/` or `external/`.
- applicationId `org.froggerpro.keyboard`; Java package of forked code stays `com.android.inputmethod.*`.
- No `android.permission.INTERNET`; also drop `ACCESS_NETWORK_STATE`, `DOWNLOAD_WITHOUT_NOTIFICATION`, `GET_ACCOUNTS`, `USE_CREDENTIALS`, `READ_SYNC_SETTINGS`, `READ_SYNC_STATS`, `WRITE_SYNC_SETTINGS`, `WRITE_EXTERNAL_STORAGE`. Keep `READ_CONTACTS`, `READ_PROFILE`, `READ_USER_DICTIONARY`, `WRITE_USER_DICTIONARY`, `VIBRATE`, `RECEIVE_BOOT_COMPLETED`.
- Bridge permission name: `org.froggerpro.permission.KAERU_BRIDGE`, `protectionLevel="signature"`.
- Signing: default certificate (release key), same as RyuHeart. Do **not** use `certificate: "shared"`.
- Forked files keep Apache-2.0 headers; new files use the repo SPDX header (`SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>`, `SPDX-License-Identifier: GPL-3.0-only`).
- Terminal row (exact order): `Ctrl Alt Esc Tab ← ↓ ↑ → | ~ / -`. Long-press: `←`Home `→`End `↑`PgUp `↓`PgDn `-`→`_` `/`→`\` `|`→`&` `~`→`` ` ``.
- Built-in terminal packages: `org.froggerpro.ryuheart`, `com.termux`, `org.connectbot`, `com.sonelli.juicessh`.
- Clipboard history: max 20, memory only, wiped on `ACTION_SCREEN_OFF`.
- Commits only when the owner asks; steps marked **Commit** mean "stage and leave for the owner" unless told otherwise.

## Review Focus

1. Real password field (`TYPE_TEXT_VARIATION_PASSWORD`) in a terminal package (e.g. sudo prompt UI in an SSH app) must **not** switch to terminal mode and must record nothing → `TerminalDetectorTest.passwordInTerminalAppStaysPassword` (Task 2).
2. Ctrl held while tapping a non-letter (digit, symbol) must not emit a bogus control char; it sends the key with `META_CTRL_ON` → `KeyEncoderTest.ctrlDigitUsesMetaState` (Task 3).
3. Locked modifier survives several keys; one-shot clears after exactly one key, including arrow keys from the terminal row → `ModifierStateTest.oneShotClearsAfterArrow` (Task 3).
4. Clip copied while the screen is locked / clip marked sensitive must not enter history → `ClipHistoryTest.sensitiveAndLockedIgnored` (Task 4).
5. Bridge gets `role:../../x`, `osmode:`, unknown role, or extra whitespace → rejected, nothing launched → `BridgeActionTest.rejectsGarbage` (Task 5).

---

### Task 1: Fork LatinIME into apps/KaeruKeyboard and replace it in the ROM

**Files:**
- Create: `apps/KaeruKeyboard/` (copy of `packages/inputmethods/LatinIME/java/{src,res,AndroidManifest.xml,proguard.flags,NOTICE}` and `packages/inputmethods/LatinIME/common/src` → `apps/KaeruKeyboard/common/src`)
- Create: `apps/KaeruKeyboard/Android.bp`
- Create: `apps/KaeruKeyboard/tests/check-package.sh`
- Modify: `apps/KaeruKeyboard/AndroidManifest.xml` (package, permissions, labels)
- Modify: `device.mk` (`PRODUCT_PACKAGES += KaeruKeyboard`, default IME)
- Delete from the copy: `src/com/android/inputmethod/latin/network/`, and any code only reachable from it (dictionary download over network)

**Interfaces:**
- Produces: Soong module `KaeruKeyboard`; static lib `kaeru-keyboard-core` (empty srcs placeholder filled in Task 2); IME service component `org.froggerpro.keyboard/com.android.inputmethod.latin.LatinIME`.

- [ ] **Step 1: Write the static check** `tests/check-package.sh` (bash, exits non-zero on first failure):
  - `AndroidManifest.xml` has `package="org.froggerpro.keyboard"`.
  - No `android.permission.INTERNET` or any dropped permission from Global Constraints.
  - `Android.bp` contains `overrides: ["LatinIME"]`, `jni_libs: ["libjni_latinime"]`, no `"shared"` certificate.
  - `grep -r "BlockingHttpClient\|HttpUrlConnectionBuilder" src` finds nothing.
  - `../../device.mk` lists `KaeruKeyboard`.
- [ ] **Step 2: Run it**: `bash apps/KaeruKeyboard/tests/check-package.sh` → FAIL (directory missing).
- [ ] **Step 3: Copy and patch.** `Android.bp`: `android_app { name: "KaeruKeyboard", srcs: ["src/**/*.java", "common/src/**/*.java"], static_libs: <LatinIME's list minus latinime-common> + ["kaeru-keyboard-core"], jni_libs: ["libjni_latinime"], aaptflags: ["-0 .dict"], aapt_include_all_resources: true, sdk_version: "35", min_sdk_version: "30", target_sdk_version: "34", system_ext_specific: true, overrides: ["LatinIME"], optimize: { proguard_flags_files: ["proguard.flags"] } }` and `java_library { name: "kaeru-keyboard-core", srcs: ["core/src/**/*.kt"], sdk_version: "core_current" }`. Remove `network/` and fix the compile references (replace downloads with "not available" paths). Default IME: mirror how the tree currently sets LatinIME default (search `vendor/lineage` and `device/` for `default_input_method` / `def_input_method`); if nothing sets it, add a `SettingsProvider` overlay `def_input_method = org.froggerpro.keyboard/com.android.inputmethod.latin.LatinIME` in this device's overlay dir. App label `Kaeru Keyboard`.
- [ ] **Step 4: Run check** → PASS. Also `grep -rn "com.android.inputmethod.latin\"" AndroidManifest.xml` shows only authority/action strings that must stay unique: rename provider authorities to `org.froggerpro.keyboard.*` so it can coexist with a stock LatinIME install.
- [ ] **Step 5: Commit** `KaeruKeyboard: fork LatinIME, override it in the ROM`.

### Task 2: Terminal detection (core, host-tested) + host test harness

**Files:**
- Create: `apps/KaeruKeyboard/core/src/org/froggerpro/keyboard/core/TerminalDetector.kt`
- Create: `apps/KaeruKeyboard/core/test/TerminalDetectorTest.kt`
- Create: `apps/KaeruKeyboard/tests/run-host-tests.sh`

**Interfaces:**
- Produces:
  - `enum class TerminalOverride { AUTO, FORCE_ON, FORCE_OFF }`
  - `object TerminalDetector { val TERMINAL_PACKAGES: Set<String>; fun isTerminal(inputType: Int, packageName: String?, override: TerminalOverride): Boolean }`
  - Input-type constants are plain ints copied from `android.text.InputType` (core has no Android dependency).
- Harness contract: each test file is a Kotlin `object XxxTest` with `fun main()` running `@`-free methods; failures throw `AssertionError`; script prints `PASS <name>`/`FAIL <name>`.

- [ ] **Step 1: Write `run-host-tests.sh`**: compiles `core/src/**/*.kt` + one test file with `external/kotlinc/bin/kotlinc -d $OUT`, runs `java -cp $OUT:external/kotlinc/lib/kotlin-stdlib.jar <TestKt>`, for every file in `core/test/`; exit 1 if any fail.
- [ ] **Step 2: Write tests** (`TerminalDetectorTest`):
  - `nullTypeIsTerminal`: `isTerminal(0, "com.example", AUTO) == true`
  - `termuxStyleVisiblePasswordNoSuggestions`: `isTerminal(0x91 or 0x80000 /*TEXT|VISIBLE_PASSWORD|NO_SUGGESTIONS*/, "x", AUTO) == true`
  - `visiblePasswordWithoutNoSuggestionsIsNot`: `isTerminal(0x91, "x", AUTO) == false`
  - `knownPackagePlainText`: `isTerminal(0x1, "org.connectbot", AUTO) == true`
  - `passwordInTerminalAppStaysPassword`: `isTerminal(0x81 /*TEXT|PASSWORD*/, "com.termux", AUTO) == false`; same for web (`0xE1`) and number password (`0x12`), also with `FORCE_ON` → `false`
  - `overrides`: `isTerminal(0x1, "x", FORCE_ON) == true`; `isTerminal(0, "com.termux", FORCE_OFF) == false`
- [ ] **Step 3: Run** `bash apps/KaeruKeyboard/tests/run-host-tests.sh` → FAIL (unresolved `TerminalDetector`).
- [ ] **Step 4: Implement** `TerminalDetector` (real password variations always win, then override, then type/package rules).
- [ ] **Step 5: Run** → all PASS. **Commit** `KaeruKeyboard: terminal detection`.

### Task 3: Modifier state and key encoding (core)

**Files:**
- Create: `core/src/org/froggerpro/keyboard/core/ModifierState.kt`, `core/src/org/froggerpro/keyboard/core/TerminalKeys.kt`, `core/src/org/froggerpro/keyboard/core/KeyEncoder.kt`
- Create: `core/test/ModifierStateTest.kt`, `core/test/KeyEncoderTest.kt`

**Interfaces:**
- Produces:
  - `enum class ModLevel { OFF, ONE_SHOT, LOCKED }`
  - `class ModifierState { var ctrl: ModLevel; var alt: ModLevel; fun tap(mod: Mod, doubleTap: Boolean); fun consume(); fun metaState(): Int }` with `enum class Mod { CTRL, ALT }`; `metaState()` returns `META_CTRL_ON (0x1000)` / `META_ALT_ON (0x02)` bits.
  - `enum class TermKey(val label: String, val longLabel: String?)` in the exact Global Constraints order: `CTRL, ALT, ESC, TAB, LEFT, DOWN, UP, RIGHT, PIPE, TILDE, SLASH, DASH`.
  - `sealed class Output { data class Text(val s: String); data class Key(val keyCode: Int, val meta: Int) }`
  - `object KeyEncoder { fun encode(key: TermKey, longPress: Boolean, mods: ModifierState): Output?; fun encodeChar(c: Char, mods: ModifierState): Output }` (`encode` returns `null` for CTRL/ALT, which only change state). Android KeyEvent keycodes copied as ints: ESC 111, TAB 61, DPAD L/D/U/R 21/20/19/22, MOVE_HOME 122, MOVE_END 123, PAGE_UP 92, PAGE_DOWN 93.

- [ ] **Step 1: Write tests.** `ModifierStateTest`: `tapOnceIsOneShot`, `doubleTapLocks`, `tapLockedTurnsOff`, `oneShotClearsAfterArrow` (ctrl ONE_SHOT → `encode(LEFT,false,m)` → `Key(21, 0x1000)` and ctrl now OFF), `lockedSurvivesThreeKeys`. `KeyEncoderTest`: `ctrlLetter` (`encodeChar('c', ctrl one-shot) == Text("\u0003")`), `ctrlUpperSameAsLower`, `altLetterEscPrefix` (`Text("\u001bx")`), `ctrlDigitUsesMetaState` (`encodeChar('1', ctrl) == Key(8 /*KEYCODE_1*/, 0x1000)`), `longPressMap` (all eight long-press values from Global Constraints), `plainCharNoMods == Text`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** Ctrl+letter → control char (`c.lowercaseChar().code - 96`); Ctrl+`[ \ ] ^ _ space` → standard control chars; other Ctrl combos → `Key` with meta; Alt → `"\u001b" + char`; `consume()` called by encoder after every non-modifier output.
- [ ] **Step 4: Run** → PASS. **Commit** `KaeruKeyboard: sticky modifiers and key encoding`.

### Task 4: Clipboard history (core)

**Files:**
- Create: `core/src/org/froggerpro/keyboard/core/ClipHistory.kt`, `core/test/ClipHistoryTest.kt`

**Interfaces:**
- Produces: `class ClipHistory(val max: Int = 20) { fun offer(text: String, sensitive: Boolean, locked: Boolean, passwordField: Boolean); fun items(): List<String>; fun clear() }` (newest first; duplicates move to top; blank ignored).

- [ ] **Step 1: Tests**: `keepsNewestFirst`, `dedupesMovesToTop`, `capsAt20` (offer 25 → 20, oldest dropped), `sensitiveAndLockedIgnored` (each flag alone rejects), `blankIgnored`, `clearEmpties`.
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS. **Commit** `KaeruKeyboard: in-memory clipboard history`.

### Task 5: RyuHeart bridge

**Files:**
- Create: `apps/KaeruKeyboard/core/src/org/froggerpro/keyboard/core/BridgeAction.kt`, `core/test/BridgeActionTest.kt`
- Create: `apps/RyuHeart/src/org/froggerpro/ryuheart/KeyboardBridge.kt` (activity + provider)
- Modify: `apps/RyuHeart/AndroidManifest.xml` (permission, activity, provider)
- Modify: `apps/RyuHeart/Android.bp` (static_libs += `kaeru-keyboard-core` for the shared parser)

**Interfaces:**
- Consumes: `Launch.shellIntent(ctx, Chroot)`, `Launch.roleIntent(ctx, Role)`, `Launch.osModeIntent(ctx, OsMode)`, `Store.lastChroot(ctx)`, `Store.favorites(ctx): List<Fav>` (`Fav(id, chroot, title, command, gui)`).
- Produces:
  - `sealed class BridgeAction { object Shell; data class Role(val name: String); data class OsMode(val id: String) }`, `object BridgeAction.Parser { fun parse(s: String?, roles: Set<String>, osModes: Set<String>): BridgeAction? }` — accepts exactly `shell`, `role:<NAME>`, `osmode:<id>` with values in the given sets.
  - Bridge activity: `org.froggerpro.ryuheart/.KeyboardBridgeActivity`, extra `action` (String). Theme `@android:style/Theme.NoDisplay`, `exported=true`, `android:permission="org.froggerpro.permission.KAERU_BRIDGE"`.
  - Provider authority `org.froggerpro.ryuheart.favorites`, `readPermission` same permission, `exported=true`, no write permission granted; columns `id, title, command, chroot` (chroot = `Chroot.id`). Path `/favorites`.
- [ ] **Step 1: Tests** `BridgeActionTest`: `parsesShell`, `parsesRole` (`"role:BLUE"` with roles `{BLUE,OSINT,MOBILE,DARK,WIRELESS}`), `parsesOsMode` (`"osmode:hardened"` with `{ops,dark,hardened,lab,rf}`), `rejectsGarbage` (`null`, `""`, `"role:"`, `"role:blue"`, `"role:../../x"`, `" shell"`, `"osmode:root"`, `"shell;rm"` → all `null`).
- [ ] **Step 2: Run** → FAIL. **Step 3: Implement parser**, then `KeyboardBridgeActivity` (parse → if keyguard locked use `KeyguardManager.requestDismissKeyguard` before starting; start the `Launch.*` intent; `finish()`), and `FavoritesProvider` (`query` only; `insert/update/delete` throw `UnsupportedOperationException`). Declare the `<permission>` in RyuHeart's manifest.
- [ ] **Step 4: Run** → PASS; static check: `grep -n "KAERU_BRIDGE" apps/RyuHeart/AndroidManifest.xml` shows `<permission … protectionLevel="signature"`, the activity and provider both guarded. **Commit** `RyuHeart: signature-guarded keyboard bridge`.

### Task 6: Terminal mode in the keyboard (glue)

**Files:**
- Modify: `apps/KaeruKeyboard/src/com/android/inputmethod/latin/InputAttributes.java` (add `public final boolean mIsTerminal`)
- Modify: `.../latin/settings/SettingsValues.java` (terminal ⇒ suggestions/autocorrect/auto-caps/auto-space/double-space-period/personalized learning all off)
- Modify: `.../latin/LatinIME.java` (`onStartInputViewInternal`, `onCodeInput` route through `KeyEncoder` when terminal)
- Modify: `res/layout/main_keyboard_frame.xml` (add `TerminalRowView` above `keyboard_view`)
- Create: `apps/KaeruKeyboard/src/org/froggerpro/keyboard/ui/TerminalRowView.kt`, `.../ui/TerminalPrefs.kt`
- Modify: `Android.bp` (`srcs` += `src/**/*.kt`)

**Interfaces:**
- Consumes: Task 2 `TerminalDetector.isTerminal`, Task 3 `ModifierState`, `KeyEncoder`, `TermKey`, `Output`.
- Produces: `TerminalPrefs.override(ctx, pkg): TerminalOverride`, `TerminalPrefs.setOverride(ctx, pkg, TerminalOverride)`; `TerminalRowView.bind(mods: ModifierState, send: (Output) -> Unit)`; `LatinIME.sendKaeruOutput(o: Output)` (Text → `RichInputConnection.commitText`, Key → `sendKeyEvent` down/up with meta).
- [ ] **Step 1: Wire `mIsTerminal`** from `TerminalDetector.isTerminal(editorInfo.inputType, editorInfo.packageName, TerminalPrefs.override(...))`; when true, also treat as no-learning (`mNoPersonalizedLearning = true`).
- [ ] **Step 2: Letters in terminal mode** go through `KeyEncoder.encodeChar` when any modifier is not OFF; otherwise LatinIME's normal path (suggestions already off).
- [ ] **Step 3: Row view**: 12 keys in Global Constraints order, modifier keys show OFF/ONE_SHOT/LOCKED (outline/highlight/filled), long-press per map, haptic via LatinIME's `AudioAndHapticFeedbackManager`. Hidden when `!mIsTerminal`.
- [ ] **Step 4: Static check**: `bash tests/check-package.sh` still PASS; `bash tests/run-host-tests.sh` PASS. Owner build + on-device checks are listed in Task 9.
- [ ] **Step 5: Commit** `KaeruKeyboard: terminal mode`.

### Task 7: Kaeru toolbar, panel, commands, clipboard, lock-screen gating

**Files:**
- Create: `apps/KaeruKeyboard/src/org/froggerpro/keyboard/ui/KaeruToolbarView.kt`, `.../ui/KaeruPanelView.kt`, `.../ui/KaeruLauncher.kt`, `.../ui/LockGate.kt`, `.../ui/ClipWatcher.kt`
- Modify: `res/layout/input_view.xml` (add `KaeruPanelView`, `gone` by default, same height as keyboard), `res/layout/main_keyboard_frame.xml` (toolbar row), `LatinIME.java` (create/attach, show/hide)
- Modify: `AndroidManifest.xml` (`<uses-permission org.froggerpro.permission.KAERU_BRIDGE>`, `<queries>` for the `org.froggerpro.*` packages and the favorites provider)

**Interfaces:**
- Consumes: Task 4 `ClipHistory`, Task 5 bridge activity/extra/provider, Task 6 `TerminalPrefs`.
- Produces:
  - `KaeruLauncher.apps(ctx): List<AppEntry>` (`AppEntry(label, pkg)`; installed only, order: RyuHeart, Files, Dolphy, OSINT, PrivacyAudit, Recon, Glyph), `KaeruLauncher.launchApp(ctx, pkg)`, `KaeruLauncher.bridge(ctx, action: String)`, `KaeruLauncher.favorites(ctx): List<FavEntry>` (`FavEntry(title, command)`, empty list on any error).
  - `LockGate.isLocked(ctx): Boolean`; `ClipWatcher` registers `OnPrimaryClipChangedListener` + `ACTION_SCREEN_OFF` receiver → `ClipHistory.offer/clear`.
- [ ] **Step 1: Toolbar** (`[Kaeru] [Term ⏻] [Clip] [Commands*] … [⚙]`, Commands only in terminal mode); `Term` cycles AUTO→FORCE_ON→FORCE_OFF for the current package and restarts input.
- [ ] **Step 2: Panel** sections exactly as the spec grid: Apps, Roles (`shell` + `role:BLUE|OSINT|MOBILE|DARK|WIRELESS`, labels "Shell, Blue, OSINT, Mobile, Dark, RF"), Postures (`osmode:ops|dark|hardened|lab|rf`), Clipboard (tap = commit text). Commands sheet lists `favorites()`; tap commits `command` with no newline.
- [ ] **Step 3: Lock gate**: on every `onStartInputView` and on `ACTION_SCREEN_OFF`/`ACTION_USER_PRESENT`, if `LockGate.isLocked` hide toolbar Kaeru/Clip/Commands buttons and close the panel; screen off clears `ClipHistory`.
- [ ] **Step 4: Checks**: host tests + `check-package.sh` PASS; `check-package.sh` gains assertions that the manifest declares `uses-permission … KAERU_BRIDGE` and still no INTERNET.
- [ ] **Step 5: Commit** `KaeruKeyboard: Kaeru toolbar and panel`.

### Task 8: Kaeru theme and settings section

**Files:**
- Modify: `res/values/themes-*.xml`, `.../keyboard/KeyboardTheme.java` (add `THEME_ID_KAERU`, make it default)
- Create: `res/xml/prefs_screen_kaeru.xml`, `src/org/froggerpro/keyboard/ui/KaeruSettingsFragment.kt`
- Modify: `res/xml/prefs.xml` (link the Kaeru screen)

**Interfaces:**
- Consumes: colors from `apps/KaeruCommon/src/org/froggerpro/common/KaeruTheme.kt` (copy the hex values; the keyboard does not depend on Compose).
- Produces: pref keys `kaeru_terminal_autodetect` (bool, true), `kaeru_clip_history` (bool, true), `kaeru_terminal_haptics` (bool, true); `TerminalDetector` auto path is skipped when autodetect is false (FORCE_ON overrides still apply); `ClipWatcher` does nothing when clip history is false.
- [ ] **Step 1: Theme**: dark surface/key colors + Kaeru green accent; existing themes remain selectable.
- [ ] **Step 2: Settings screen** with the three switches and a "Per-app terminal mode" list (packages with a non-AUTO override, tap to reset).
- [ ] **Step 3: Checks** PASS. **Commit** `KaeruKeyboard: Kaeru theme and settings`.

### Task 9: Owner build and on-device verification

- [ ] Owner builds the ROM. Expect `KaeruKeyboard` built and `LatinIME` absent from the image.
- [ ] `adb shell settings get secure default_input_method` → `org.froggerpro.keyboard/com.android.inputmethod.latin.LatinIME`.
- [ ] `adb shell dumpsys package org.froggerpro.keyboard | grep -i permission` → no INTERNET.
- [ ] Messages: suggestions and autocorrect work; language switch and emoji work.
- [ ] RyuHeart terminal: terminal row visible, no suggestions; `Ctrl` then `c` interrupts `sleep 100`; arrows recall history; `Tab` completes; `Esc` works in `vi`; long-press `←` = Home.
- [ ] Lock screen PIN entry: no Kaeru/Clip/Commands buttons; after unlock they return; clipboard history empty after screen off.
- [ ] `adb shell am start -n org.froggerpro.ryuheart/.KeyboardBridgeActivity --es action shell` → denied (permission); `adb shell content query --uri content://org.froggerpro.ryuheart.favorites/favorites` → denied.
- [ ] Panel: each app opens; Blue role opens RyuHeart Blue; a posture shows RyuHeart's confirmation, not applied silently.
