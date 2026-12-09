# KaeruLauncher Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace Trebuchet with `KaeruLauncher`: a Launcher3 (Quickstep) fork with a one-page Nova-style home, an all-apps drawer on swipe right, a Kaeru panel (status, suite, roles, shortcuts, hold-only Burn) on swipe left, and a T-UI-style terminal on swipe up.

**Architecture:** Copy `packages/apps/Launcher3` into `apps/KaeruLauncher/launcher3/` and touch it only at a few `// KAERU:` hooks. New behaviour lives in Kaeru modules (`kaeru-*`) that talk to the fork only through `kaeru-api` interfaces with Launcher3 adapters. All decision logic (swipe routing, hold-to-fire, command parsing, fuzzy matching, bridge parsing, status rows) is Android-free Kotlin, host-tested with the tree's `kotlinc` like KaeruKeyboard. RyuHeart's bridge moves to a shared `kaeru-bridge-core` library and gains `tool:`, `fav:`, `burn` and a read-only status provider.

**Tech Stack:** Soong `android_app`/`android_library`/`java_library`, forked Launcher3 (Java/Kotlin, `platform_apis`), Kotlin + Compose for new UI (`kaeru-common`), host tests with `external/kotlinc` + JDK 21, RyuHeart instrumentation tests (`RyuHeartTests`).

**Spec:** `docs/superpowers/specs/2026-12-09-kaerulauncher-design.md`

## Global Constraints

- Owner builds. Never run `m`, `mm`, `brunch`, or `gradle`. Host unit tests (`kotlinc` + `java`) and static check scripts are fine.
- Paths are relative to `device/nothing/FroggerPro/` unless they start with `packages/`, `frameworks/`, `vendor/` or `external/`.
- App package `org.froggerpro.launcher`, set with Soong `package_name` (keeps the R class and Java packages `com.android.launcher3.*` / `com.android.quickstep.*`).
- `overrides: ["Launcher3QuickStep", "Launcher3QuickStepGo", "Launcher3Overlay", "Home", "Launcher2", "Launcher3", "QuickSearchBox"]`; `platform_apis: true`, `privileged: true`, `system_ext_specific: true`, default (release) certificate. Never `certificate: "shared"` or `"platform"`.
- No `android.permission.INTERNET` in KaeruLauncher.
- Bridge permission `org.froggerpro.permission.KAERU_BRIDGE` (signature, already defined by RyuHeart).
- Kaeru modules (`apps/KaeruLauncher/kaeru-*`, `core`) never import `com.android.launcher3` or `com.android.quickstep`; only `launcher3/src_kaeru/` adapters may.
- Every edit inside forked files is marked with a `// KAERU:` comment on the changed line or block.
- Burn hold: exactly `1500` ms; haptic at start and on fire; no dialog, no countdown.
- Kaeru panel status refresh: every `3000` ms while the panel is open, never while closed.
- Terminal log and history: memory only; cleared on `ACTION_SCREEN_OFF` and after Burn.
- Colours from `apps/KaeruCommon/.../KaeruTheme.kt` only; dark only; no Monet/wallpaper colour extraction.
- License headers: forked files keep Apache-2.0; new files use `SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>` / `SPDX-License-Identifier: GPL-3.0-only`.
- Commits only when the owner asks; **Commit** steps mean "stage and leave for the owner" unless told otherwise.

## Review Focus

1. Burn hold interrupted (finger lifts at 1499 ms, `ACTION_CANCEL`, second finger down, panel closes, screen off mid-hold) must **not** fire → `HoldToFireTest.cancelPaths` (Task 4).
2. A drag that starts on an icon, a short flick under the slop, or a near-diagonal swipe must not open a panel; a clearly horizontal swipe must → `SwipeRouterTest.ambiguousAndIconDrags` (Task 4).
3. Terminal: typed `burn`, an alias that expands to `burn`, and alias cycles (`a=b`, `b=a`) must never burn or loop → `CommandParserTest.aliasCannotBurn`, `CommandParserTest.aliasCycleStops` (Task 5).
4. Fuzzy launch with no apps, tied scores, and non-ASCII labels (`Ryū`, `日本語`) is deterministic and never throws → `FuzzyMatcherTest.edgeCases` (Task 5).
5. RyuHeart unreachable/root missing: status rows empty or malformed → panel shows `unknown`, no crash → `StatusSnapshotTest.parsesMissingAndGarbage` (Task 1).

---

### Task 1: Shared bridge core (`kaeru-bridge-core`)

**Files:**
- Create: `apps/KaeruCommon/bridge-core/src/org/froggerpro/common/bridge/BridgeAction.kt` (moved from `apps/KaeruKeyboard/core/src/org/froggerpro/keyboard/core/BridgeAction.kt`, which is deleted)
- Create: `apps/KaeruCommon/bridge-core/src/org/froggerpro/common/bridge/StatusSnapshot.kt`
- Create: `apps/KaeruCommon/bridge-core/test/BridgeActionTest.kt` (moved + extended), `.../test/StatusSnapshotTest.kt`
- Create: `apps/KaeruCommon/tests/run-host-tests.sh` (same shape as `apps/KaeruKeyboard/tests/run-host-tests.sh`, package `org.froggerpro.common.bridge`)
- Modify: `apps/KaeruCommon/Android.bp` (add `java_library { name: "kaeru-bridge-core", srcs: ["bridge-core/src/**/*.kt"], sdk_version: "core_current" }`)
- Modify: `apps/RyuHeart/Android.bp` (`kaeru-keyboard-core` → `kaeru-bridge-core`), `apps/RyuHeart/src/.../KeyboardBridge.kt` import

**Interfaces:**
- Produces:
  - `sealed class BridgeAction { object Shell; data class Role(name: String); data class OsMode(id: String); data class Tool(name: String); data class Fav(id: String); object Burn; data class ShellIn(chroot: String); object Parser { fun parse(s: String?, roles: Set<String>, osModes: Set<String>, chroots: Set<String> = emptySet()): BridgeAction? } }`
  - `shell:<id>` → `ShellIn(id)` only if `id in chroots` (RyuHeart passes `Chroot.values().map { it.id }`); plain `shell` stays `Shell` for KaeruKeyboard.
  - `Tool` name must match `^[a-z0-9][a-z0-9._+-]{0,63}$`; `Fav` id must match `^[A-Za-z0-9_-]{1,64}$`; `burn` exact, case-sensitive.
  - `data class StatusSnapshot(val chroots: Map<String, String>, val posture: String, val tor: Boolean?)` with `fun toRows(): List<Pair<String, String>>` and `companion fun fromRows(rows: List<Pair<String, String>>): StatusSnapshot`. Row keys: `chroot.<id>` → `up|idle|missing`, `posture` → OsMode id, `tor` → `on|off`. Unknown keys ignored; missing posture → `"unknown"`, missing/invalid tor → `null`.

- [ ] **Step 1: Move and extend tests.** Keep the four existing `BridgeActionTest` cases (package changed). Add:
  - `parsesNew`: `"tool:nmap"` → `Tool("nmap")`; `"fav:a1_b"` → `Fav("a1_b")`; `"burn"` → `Burn`; `parse("shell:kali", roles, modes, setOf("kali"))` → `ShellIn("kali")`
  - `rejectsNewGarbage`: `"tool:"`, `"tool:../x"`, `"tool:Nmap"`, `"tool:a b"`, `"fav:"`, `"fav:x/y"`, `"burn "`, `" burn"`, `"BURN"`, `"burn;ls"`, `"shell:"`, `"shell:root"` (not in chroots) → `null`
  - `StatusSnapshotTest.roundTrip`: `StatusSnapshot(mapOf("kali" to "up","blackarch" to "idle"), "hardened", false)` → rows → back, equal
  - `StatusSnapshotTest.parsesMissingAndGarbage`: `fromRows(emptyList())` == `StatusSnapshot(emptyMap(), "unknown", null)`; rows `("tor","maybe")`, `("chroot.","up")`, `("zzz","1")` → `tor == null`, `chroots` empty
- [ ] **Step 2: Run** `bash apps/KaeruCommon/tests/run-host-tests.sh` → FAIL (unresolved `Tool`, `StatusSnapshot`).
- [ ] **Step 3: Implement** both files; update RyuHeart import to `org.froggerpro.common.bridge.BridgeAction`; delete the keyboard copy and its test; drop `kaeru-keyboard-core` from RyuHeart's `static_libs` if nothing else in RyuHeart imports `org.froggerpro.keyboard.core` (grep).
- [ ] **Step 4: Run** host tests for KaeruCommon and `bash apps/KaeruKeyboard/tests/run-host-tests.sh` → all PASS.
- [ ] **Step 5: Commit** `kaeru-bridge-core: shared bridge actions + status snapshot`.

### Task 2: RyuHeart bridge for the launcher

**Files:**
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/KeyboardBridge.kt` → rename to `KaeruBridge.kt`, class `KaeruBridgeActivity`
- Create: `apps/RyuHeart/src/org/froggerpro/ryuheart/StatusProvider.kt`
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/Launch.kt` (add `ACTION_TOOL`, `toolIntent`, make `favoriteIntent` internal)
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/MainActivity.kt` / `AppModel.handleIntent` (handle `ACTION_TOOL`)
- Modify: `apps/RyuHeart/AndroidManifest.xml`
- Test: `apps/RyuHeart/tests/src/.../KaeruBridgeTest.kt`

**Interfaces:**
- Consumes: Task 1 `BridgeAction`, `StatusSnapshot`.
- Produces:
  - Activity `org.froggerpro.ryuheart/.KaeruBridgeActivity` (`permission=KAERU_BRIDGE`, `Theme.NoDisplay`), extra `"action"`; `activity-alias` `.KeyboardBridgeActivity` → it.
  - Provider authority `org.froggerpro.ryuheart.status`, `readPermission=KAERU_BRIDGE`, path `/status`, columns `key, value` (= `StatusSnapshot.toRows()`), result cached 5 s; reads `KaeruMode.readStatus()` and `Chroots.status(c)` for every `Chroot` with a 4 s total timeout, `missing` for chroots that don't exist, `idle` when not mounted.
  - `Launch.toolIntent(ctx, name: String): Intent` with `ACTION_TOOL = "org.froggerpro.ryuheart.action.TOOL"`, `EXTRA_ID = name`, plus the token; RyuHeart opens the tool browser with the search set to `name`.
  - `ShellIn(id)` → `Launch.shellIntent(ctx, Chroot.values().first { it.id == id })`; `Fav(id)` → `favoriteIntent` for the matching `Store.favorites` entry, else `finish()`.
  - `Burn`: refused (just `finish()`) when `KeyguardManager.isKeyguardLocked`; otherwise `wipeRyuHeartTraces(ctx)` then `KaeruMode.burn()` on a background scope that outlives the activity (`goAsync`-style: a `CoroutineScope(SupervisorJob() + Dispatchers.IO)` in the Application or a short foreground service), and a toast with the result text.

- [ ] **Step 1: Write instrumentation tests** `KaeruBridgeTest`:
  - `toolIntentCarriesNameAndToken`: `Launch.toolIntent(ctx, "nmap")` has action `ACTION_TOOL`, `EXTRA_ID == "nmap"`, non-empty `EXTRA_TOKEN`
  - `statusRowsFromSnapshot`: build the provider's cursor through a test seam `StatusProvider.cursorFor(StatusSnapshot(...))` → rows match `toRows()` in order
  - `burnRefusedWhileLocked`: `KaeruBridge.shouldRun(BridgeAction.Burn, locked = true) == false`, `(Burn, false) == true`, `(Shell, true) == true`
- [ ] **Step 2: Run** `atest RyuHeartTests:KaeruBridgeTest` → this needs a build; mark as owner-run. Locally: `grep` that the test file compiles against names in the Interfaces block.
- [ ] **Step 3: Implement** per Interfaces. `KaeruBridge.shouldRun(action, locked)` is the pure gate used by the activity.
- [ ] **Step 4: Static check**: manifest has `KaeruBridgeActivity` with `KAERU_BRIDGE`, the alias, and the status provider with `readPermission` and `exported="true"`; no write methods in `StatusProvider` (insert/update/delete throw `UnsupportedOperationException`).
- [ ] **Step 5: Commit** `RyuHeart: launcher bridge (tool, fav, burn) and status provider`.

### Task 3: Fork Launcher3 into apps/KaeruLauncher and remove Trebuchet

**Files:**
- Create: `apps/KaeruLauncher/launcher3/` (copy of `packages/apps/Launcher3`, minus `tests/`, `go/`, `tools/`, `checks/`, `PREUPLOAD.cfg`, `OWNERS`)
- Create: `apps/KaeruLauncher/Android.bp` (the app), `apps/KaeruLauncher/launcher3/Android.bp` (renamed libraries)
- Create: `apps/KaeruLauncher/privapp_whitelist_org.froggerpro.launcher.xml` (+ `-extra`)
- Create: `apps/KaeruLauncher/tests/check-package.sh`
- Modify: `device.mk` (add `KaeruLauncher`; remove `FroggerLauncherOverlay`)
- Delete: `overlay/FroggerLauncherOverlay/`
- Modify: `overlay/FroggerFrameworkOverlay/res/values/config.xml`, `overlay/FroggerSystemUIOverlay/res/values/config.xml`

**Interfaces:**
- Produces: Soong `android_app` `KaeruLauncher` (from the QuickStep variant), libraries prefixed `kaeru-launcher3-*` / `KaeruLauncher3*`; components `org.froggerpro.launcher/com.android.quickstep.RecentsActivity`, `.../com.android.quickstep.TouchInteractionService`; empty source dir `launcher3/src_kaeru/` added to the app's `srcs` for Task 6 adapters.

- [ ] **Step 1: Write `check-package.sh`** (fails on first miss):
  - `Android.bp` has `name: "KaeruLauncher"`, `package_name: "org.froggerpro.launcher"`, every override from Global Constraints, no `"shared"`/`"platform"` certificate.
  - No module `name:` in `apps/KaeruLauncher/**/Android.bp` equals any `name:` in `packages/apps/Launcher3/**/Android.bp`.
  - Merged manifests contain no `android.permission.INTERNET`.
  - `device.mk` lists `KaeruLauncher`, not `FroggerLauncherOverlay`; `overlay/FroggerLauncherOverlay` absent.
  - Framework overlay: `config_recentsComponentName` = `org.froggerpro.launcher/com.android.quickstep.RecentsActivity`, `config_secondaryHomePackage` = `org.froggerpro.launcher`; SystemUI overlay `launcher_overlayable_package` = `org.froggerpro.launcher`.
  - `config_desktopHomePackageFreeformActivities` overridden to `com.android.launcher3.settings.SettingsActivity` (class name unchanged; package rename only).
- [ ] **Step 2: Run** `bash apps/KaeruLauncher/tests/check-package.sh` → FAIL.
- [ ] **Step 3: Copy, rename modules, write the app module and overlays.** Provider authorities and the `.permission.*` names declared in the forked manifests: replace the `com.android.launcher3` prefix with `org.froggerpro.launcher` and update the matching string constants in code (grep each). App label `Kaeru Launcher`; drop Lineage/Trebuchet strings and icons. If `vendor/lineage` still pulls in `Launcher3QuickStep` despite `overrides`, add the removal in `device.mk` with a comment.
- [ ] **Step 4: Run check** → PASS.
- [ ] **Step 5: Commit** `KaeruLauncher: fork Launcher3, replace Trebuchet`.

### Task 4: Launcher core: swipe routing and hold-to-fire

**Files:**
- Create: `apps/KaeruLauncher/core/src/org/froggerpro/launcher/core/SwipeRouter.kt`, `HoldToFire.kt`
- Create: `apps/KaeruLauncher/core/test/SwipeRouterTest.kt`, `HoldToFireTest.kt`
- Create: `apps/KaeruLauncher/tests/run-host-tests.sh` (KaeruKeyboard's script, package `org.froggerpro.launcher.core`)
- Modify: `apps/KaeruLauncher/Android.bp` (`java_library { name: "kaeru-launcher-core", srcs: ["core/src/**/*.kt"], sdk_version: "core_current" }`)

**Interfaces:**
- Produces:
  - `enum class HomePanel { NONE, DRAWER_LEFT, KAERU_RIGHT, TERMINAL_BOTTOM, NOTIFICATIONS }`
  - `class SwipeRouter(touchSlopPx: Float, minFlingPx: Float) { fun route(dx: Float, dy: Float, startedOnItem: Boolean, panelOpen: Boolean): HomePanel }` — `dx > 0` right, `dy < 0` up. Horizontal wins only if `|dx| >= 2 * |dy|`; vertical only if `|dy| >= 2 * |dx|`; distance below `minFlingPx` → `NONE`; `startedOnItem` or `panelOpen` → `NONE`. Right → `DRAWER_LEFT`, left → `KAERU_RIGHT`, up → `TERMINAL_BOTTOM`, down → `NOTIFICATIONS`.
  - `class HoldToFire(holdMs: Long = 1500) { fun down(nowMs: Long); fun tick(nowMs: Long): Float /* progress 0..1 */; fun up(nowMs: Long): Boolean /* fired */; fun cancel(); val fired: Boolean }` — fires once at `>= holdMs` (detected by `tick` or `up`); any `cancel()` or `up` before `holdMs` resets; after firing, further events do nothing until the next `down`.

- [ ] **Step 1: Write tests.**
  - `SwipeRouterTest.directions`: (200,0)→`DRAWER_LEFT`, (-200,0)→`KAERU_RIGHT`, (0,-200)→`TERMINAL_BOTTOM`, (0,200)→`NOTIFICATIONS` with `minFlingPx=100`
  - `SwipeRouterTest.ambiguousAndIconDrags`: (150,100)→`NONE`; (50,0)→`NONE`; (200,0, startedOnItem=true)→`NONE`; (200,0, panelOpen=true)→`NONE`
  - `HoldToFireTest.firesAtThreshold`: down(0), tick(1499) progress < 1 and not fired, tick(1500) fired, `up(1600)` returns `true`
  - `HoldToFireTest.cancelPaths`: down(0), up(1499) → `false`; down(0), cancel(), tick(2000) → not fired; down(0), tick(1500) fires, then down(3000)/up(3100) → `false`
- [ ] **Step 2: Run** `bash apps/KaeruLauncher/tests/run-host-tests.sh` → FAIL.
- [ ] **Step 3: Implement** both classes.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `KaeruLauncher core: swipe routing, hold-to-fire`.

### Task 5: Launcher core: terminal commands, aliases, fuzzy matching

**Files:**
- Create: `apps/KaeruLauncher/core/src/org/froggerpro/launcher/core/FuzzyMatcher.kt`, `Command.kt`, `CommandParser.kt`
- Create: `apps/KaeruLauncher/core/test/FuzzyMatcherTest.kt`, `CommandParserTest.kt`

**Interfaces:**
- Produces:
  - `data class AppEntry(val label: String, val key: String /* component flattened */)`
  - `object FuzzyMatcher { fun rank(query: String, apps: List<AppEntry>, limit: Int = 4): List<AppEntry> }` — case- and accent-insensitive (`java.text.Normalizer` NFD, strip marks); prefix > word-start > subsequence; ties broken by label then key. Empty query or empty list → empty.
  - `sealed class Command { data class Launch(app: AppEntry); data class Bridge(action: String /* BridgeAction string */); object ShowBurnButton; data class AliasSet(name: String, target: String); data class AliasRemove(name: String); object AliasList; data class Settings(panel: String /* "settings"|"wifi"|"bt" */); object Torch; object Clear; object Help; object Status; data class Unknown(text: String) }`
  - `class CommandParser(val aliases: Map<String, String>) { fun parse(line: String, apps: List<AppEntry>): Command }`:
    - `ryu shell` → `Bridge("shell")`; `ryu shell <kali|blackarch|alpine|parrot>` → `Bridge("shell:<id>")`; other chroot → `Unknown`
    - `ryu role <ROLE>` → `Bridge("role:<ROLE>")`, `ryu mode <id>` → `Bridge("osmode:<id>")`, `ryu tool <name>` → `Bridge("tool:<name>")`, `ryu fav <id>` → `Bridge("fav:<id>")`, `ryu status` → `Status`
    - `burn` → `ShowBurnButton` (never `Bridge("burn")`; `Bridge("burn")` is never produced by the parser)
    - `alias n=t`, `unalias n`, `aliases`, `settings`, `wifi`, `bt`, `torch`, `clear`, `help`
    - Anything else: alias expansion (max depth 5, then `Unknown`), then `FuzzyMatcher.rank` top hit → `Launch`, else `Unknown`.
    - `alias` names must match `^[a-z0-9_-]{1,32}$`; a target that equals or expands to `burn` is stored but parses to `ShowBurnButton`.

- [ ] **Step 1: Write tests.**
  - `FuzzyMatcherTest.ranking`: apps `Signal, Settings, Firefox, Files`; `"fi"` → `[Files, Firefox]` (prefix, then label order); `"sg"` → `[Signal, Settings]`
  - `FuzzyMatcherTest.edgeCases`: `rank("x", emptyList())` empty; `rank("", apps)` empty; `rank("ryu", [AppEntry("Ryū Heart","a")])` matches; `rank("日本", [AppEntry("日本語","b")])` matches; two identical labels ordered by key
  - `CommandParserTest.ryuCommands`: each `ryu …` line → the `Bridge` string above; `ryu role ../x` → `Unknown`
  - `CommandParserTest.aliasCannotBurn`: `parse("burn")`, `parse("BURN")` (→ `Unknown` or launch, never burn), aliases `{x=burn}` `parse("x")` → `ShowBurnButton`; no input yields `Bridge("burn")` (loop over all test inputs)
  - `CommandParserTest.aliasCycleStops`: `{a=b, b=a}` `parse("a")` → `Unknown("a")`
- [ ] **Step 2: Run** host tests → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `KaeruLauncher core: terminal commands and fuzzy launch`.

### Task 6: `kaeru-api` and Launcher3 adapters

**Files:**
- Create: `apps/KaeruLauncher/kaeru-api/src/org/froggerpro/launcher/api/{AppCatalog,HomeLayoutStore,IconProvider,PanelHost,KaeruLauncherHost}.kt`
- Create: `apps/KaeruLauncher/launcher3/src_kaeru/org/froggerpro/launcher/adapters/{L3AppCatalog,L3HomeLayoutStore,L3IconProvider}.kt`
- Create: `apps/KaeruLauncher/tests/check-imports.sh`
- Modify: `apps/KaeruLauncher/Android.bp` (`kaeru-launcher-api` library; app `srcs` include `launcher3/src_kaeru/**`)

**Interfaces:**
- Consumes: `AppEntry` (Task 5).
- Produces:
  - `interface AppCatalog { fun apps(): List<AppEntry>; fun launch(key: String): Boolean; fun icon(key: String): android.graphics.drawable.Drawable?; fun addListener(l: () -> Unit); fun removeListener(l: () -> Unit) }`
  - `interface HomeLayoutStore { fun pinToHome(key: String); fun pinToDock(key: String) }` (rest stays in Launcher3 until roadmap step 2)
  - `interface IconProvider { fun setIconPack(pkg: String?); fun setShape(shape: String /* "circle"|"squircle"|"square"|"teardrop" */) }`
  - `interface PanelHost { fun open(panel: HomePanel); fun close(); val current: HomePanel; val onScreenOff: MutableList<() -> Unit> }`
  - `object KaeruLauncherHost { lateinit var apps: AppCatalog; lateinit var layout: HomeLayoutStore; lateinit var icons: IconProvider; lateinit var panels: PanelHost }` — set once from `Launcher.onCreate` (`// KAERU:` hook).
  - Adapters wrap `LauncherAppState.getInstance(ctx).model` all-apps list, `IconCache`, and `ModelWriter`.

- [ ] **Step 1: Write `check-imports.sh`**: `grep -rEn "import (com\.android\.launcher3|com\.android\.quickstep)" apps/KaeruLauncher/{core,kaeru-*}` must print nothing; `grep -rn "// KAERU:" apps/KaeruLauncher/launcher3/src apps/KaeruLauncher/launcher3/quickstep` lists every forked-file change (printed for review).
- [ ] **Step 2: Run** → PASS trivially now; add a deliberate bad import in a scratch file, run → FAIL, remove it.
- [ ] **Step 3: Implement** interfaces, adapters and the `Launcher.onCreate` hook.
- [ ] **Step 4: Run** `check-imports.sh` and `check-package.sh` → PASS.
- [ ] **Step 5: Commit** `KaeruLauncher: kaeru-api and Launcher3 adapters`.

### Task 7: One-page home, swipe routing and panel host

**Files:**
- Create: `apps/KaeruLauncher/kaeru-home/src/org/froggerpro/launcher/home/{HomeGestureController,PanelHostImpl,PanelContainer}.kt`
- Modify (forked, `// KAERU:` hooks only): `launcher3/src/com/android/launcher3/Launcher.java` (install `PanelHostImpl`, back handling), `Workspace.java` (no extra screens; disable add-page), the home touch controller list in `launcher3/quickstep/src/.../QuickstepLauncher.java` (`createTouchControllers`: put `HomeGestureController` first; remove the home swipe-up-to-all-apps controller), all-apps container (slide from left instead of bottom)

**Interfaces:**
- Consumes: `SwipeRouter`, `HomePanel` (Task 4); `PanelHost`, `KaeruLauncherHost` (Task 6).
- Produces: `PanelHostImpl : PanelHost` hosting three Compose/View panels: left = Launcher3 all-apps (re-anchored), right = `KaeruPanel` (Task 8), bottom = `TerminalPanel` (Task 9); `NOTIFICATIONS` calls `StatusBarManager.expandNotificationsPanel()`. Registers `ACTION_SCREEN_OFF` → `close()` then runs every callback in `PanelHost.onScreenOff: MutableList<() -> Unit>` (add this property to the Task 6 `PanelHost` interface); Task 9 registers `TerminalSession::clear` there.

- [ ] **Step 1: Write the routing test** `SwipeRouterTest.slopFromViewConfig`: `SwipeRouter(touchSlopPx = 24f, minFlingPx = 96f)` routes (100,0) → `DRAWER_LEFT` and (90,0) → `NONE` (pins the values `HomeGestureController` passes: `minFlingPx = 4 × ViewConfiguration.scaledTouchSlop`).
- [ ] **Step 2: Run** host tests → FAIL until the constant is wired (`HomeGestureController.MIN_FLING_SLOP_MULTIPLIER = 4`, exported from core as `SwipeRouter.DEFAULT_FLING_MULTIPLIER`).
- [ ] **Step 3: Implement** the controller, panel host and hooks. Workspace: force exactly one screen (`Workspace.addExtraEmptyScreens` and page-add paths become no-ops); existing items on other screens are moved to screen 0 or the drawer on first run.
- [ ] **Step 4: Run** host tests, `check-imports.sh` → PASS. Owner-run items are in Task 11.
- [ ] **Step 5: Commit** `KaeruLauncher: one-page home, panel swipes`.

### Task 8: Kaeru panel, bridge client and Burn

**Files:**
- Create: `apps/KaeruLauncher/kaeru-bridge/src/org/froggerpro/launcher/bridge/RyuBridge.kt`
- Create: `apps/KaeruLauncher/kaeru-panel/src/org/froggerpro/launcher/panel/{KaeruPanel,StatusCard,SuiteGrid,RoleBoards,Shortcuts,ShortcutStore,BurnTile}.kt`

**Interfaces:**
- Consumes: `BridgeAction`, `StatusSnapshot` (Task 1); `HoldToFire` (Task 4); `AppCatalog`, `PanelHost` (Task 6).
- Produces:
  - `class RyuBridge(ctx: Context) { fun send(action: String): Boolean /* validates with BridgeAction.Parser first; starts org.froggerpro.ryuheart/.KaeruBridgeActivity */; suspend fun status(): StatusSnapshot /* queries content://org.froggerpro.ryuheart.status/status; any exception → StatusSnapshot(emptyMap(), "unknown", null) */; fun favorites(): List<Fav> /* FavoritesProvider */ }`
  - `data class Shortcut(val label: String, val action: String /* bridge string or "app:<key>" */)`; `ShortcutStore` persists `List<Shortcut>` in launcher-private `SharedPreferences` as JSON; defaults `[$ kali → shell:kali, $ blackarch → shell:blackarch, $ alpine → shell:alpine]`.
  - `BurnTile` uses `HoldToFire(1500)`; on fire: `RyuBridge.send("burn")`, `TerminalSession.clear()`, `PanelHost.close()`.
- Suite apps (launched by package): `org.froggerpro.ryuheart`, KaeruOSINT, KaeruRecon, KaeruDolphy, KaeruFiles, KaeruPrivacyAudit, KaeruKeyboard settings, RyuHeart `SECURITY_SETTINGS` action. Builder reads each package name from its manifest. Missing apps are hidden.
- Role boards: `Red, Blue, DarkTor, RF, Lab` mapped to RyuHeart `Role` names (builder reads `Roles.kt`).

- [ ] **Step 1: Write host test** `ShortcutCodecTest` for the JSON codec (move the codec into core as `ShortcutCodec`): round trip, defaults on empty/garbage input, unknown fields ignored.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** codec, `RyuBridge`, and panel UI to mockup v3 (`/home/reaper/frogger/.superpowers/brainstorm/86092-1796828511/content/home-layout-v3.html`). Status refresh every 3000 ms while visible only (`LaunchedEffect` keyed on visibility). Burn tile: red container (`tertiaryContainer`/`tertiary`), ring progress from `HoldToFire.tick`, haptic `CONFIRM` at down and `LONG_PRESS` at fire; release early → reset with no haptic. Releasing the finger off the tile or `ACTION_CANCEL` → `cancel()`.
- [ ] **Step 4: Run** host tests + `check-imports.sh` → PASS.
- [ ] **Step 5: Commit** `KaeruLauncher: Kaeru panel, RyuHeart bridge client, Burn`.

### Task 9: Terminal panel

**Files:**
- Create: `apps/KaeruLauncher/kaeru-terminal/src/org/froggerpro/launcher/terminal/{TerminalPanel,TerminalSession,AliasStore,CommandRunner}.kt`

**Interfaces:**
- Consumes: `CommandParser`, `Command`, `FuzzyMatcher` (Task 5); `RyuBridge` (Task 8); `AppCatalog`, `PanelHost` (Task 6); `HoldToFire` via a reused `BurnTile` composable for `ShowBurnButton`.
- Produces:
  - `object TerminalSession { val log: SnapshotStateList<LogLine>; fun append(l: LogLine); fun clear() }` — memory only, max 200 lines.
  - `AliasStore` persists aliases in launcher-private `SharedPreferences`.
  - `CommandRunner.run(cmd: Command)`: `Launch` → `AppCatalog.launch` + close panel; `Bridge` → `RyuBridge.send`; `ShowBurnButton` → appends a log line containing a `BurnTile`; `Settings("wifi")` → `Settings.Panel.ACTION_WIFI`, `"bt"` → `ACTION_BLUETOOTH_SETTINGS`, `"settings"` → `ACTION_SETTINGS`; `Torch` → `CameraManager.setTorchMode` on the first camera with a flash; `Status` → prints `RyuBridge.status()` rows.
- Prompt field: `inputType = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or TYPE_TEXT_FLAG_NO_SUGGESTIONS` (so KaeruKeyboard enters terminal mode), `imeOptions = IME_ACTION_GO`, focus + show keyboard on open. Suggestion chips = `FuzzyMatcher.rank(text)` + matching aliases + command names.

- [ ] **Step 1: Write host test** `CommandParserTest.helpListsEveryCommand`: `Command.Help`'s text (move the help text into core as `CommandParser.HELP_LINES`) mentions every command keyword the parser accepts.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** session, store, runner and UI (status header, log, chips, prompt) in KaeruColors with the monospace font RyuHeart's terminal uses.
- [ ] **Step 4: Run** host tests + `check-imports.sh` → PASS.
- [ ] **Step 5: Commit** `KaeruLauncher: terminal panel`.

### Task 10: Nova-style settings and Kaeru look

**Files:**
- Create: `apps/KaeruLauncher/kaeru-settings/src/org/froggerpro/launcher/settings/{KaeruSettingsActivity,Prefs}.kt`
- Modify (forked, `// KAERU:`): Launcher3 `InvariantDeviceProfile` (grid/dock from `Prefs`), Monet/theme colour code (use KaeruColors), home long-press menu (add "Kaeru Launcher settings"), drawer filtering (hidden apps), icon cache (icon pack + shape via `IconProvider`)

**Interfaces:**
- Consumes: `IconProvider`, `AppCatalog` (Task 6).
- Produces: `object Prefs` keys and defaults: `grid_cols=5`, `grid_rows=5`, `dock_size=5`, `icon_scale=1.0` (0.8–1.2), `show_labels=true`, `icon_pack=null`, `icon_shape="squircle"`, `hidden_apps=emptySet()`, `drawer_sort="az"` (`"az"|"usage"`), `drawer_folders=emptyMap<String, List<String>>()`, `show_clock=true`, `double_tap="lock"` (`"lock"|"terminal"|"none"`).
- Icon packs: query `org.adw.launcher.THEMES` activities; read `appfilter.xml` from the pack's assets/res.

- [ ] **Step 1: Write host test** `PrefsCodecTest` (codec in core as `PrefsCodec`): defaults above on empty input; out-of-range `icon_scale` clamped; unknown `double_tap` → `"lock"`; folder map round trip.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** codec, settings screen (KaeruColors, `kaeru-common` widgets) and hooks. Double-tap `lock`: reuse the fork's existing sleep/lock path if Trebuchet's code has one (grep `goToSleep`, `sleep_gesture`, `LockScreen` in `launcher3/`); if none exists, remove `"lock"` from the choices, default `double_tap` to `"none"`, and say so in the commit message.
- [ ] **Step 4: Run** host tests, `check-imports.sh`, `check-package.sh` → PASS.
- [ ] **Step 5: Commit** `KaeruLauncher: settings, icon packs, Kaeru look`.

### Task 11: Owner build and on-device verification

- [ ] `bash apps/KaeruCommon/tests/run-host-tests.sh && bash apps/KaeruKeyboard/tests/run-host-tests.sh && bash apps/KaeruLauncher/tests/run-host-tests.sh && bash apps/KaeruLauncher/tests/check-package.sh && bash apps/KaeruLauncher/tests/check-imports.sh` → all PASS.
- [ ] Owner: `m KaeruLauncher RyuHeart KaeruKeyboard`, then full `brunch FroggerPro user`.
- [ ] `adb shell pm list packages | grep -iE "launcher|trebuchet"` → only `org.froggerpro.launcher`.
- [ ] `adb shell cmd role get-role-holders android.app.role.HOME` → `org.froggerpro.launcher`.
- [ ] `adb shell dumpsys activity service com.android.systemui | grep -i "launcherproxy\|overviewproxy"` → connected to `org.froggerpro.launcher`.
- [ ] `atest RyuHeartTests:KaeruBridgeTest` → PASS.
- [ ] Manual: gesture nav (home, recents, quick switch, back, split screen) and 3-button recents; app open/close animations.
- [ ] Manual: add a widget to home (long-press → Widgets) and resize it.
- [ ] Manual: four home swipes; Burn fires only after a full 1.5 s hold, not on tap/short hold/finger slide-off; typed `burn` only shows the button; panels unreachable on lock screen; terminal log empty after screen off.
- [ ] From an app signed with another key: `am start -n org.froggerpro.ryuheart/.KaeruBridgeActivity --es action burn` → SecurityException; status provider query → SecurityException.
