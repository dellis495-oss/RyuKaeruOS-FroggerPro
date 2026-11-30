# Red Team board in RyuHeart — design

Date: 2026-11-30. Status: approved in conversation, pending written approval.

## Intent

The standalone `KaeruRedTeam` mode app (apps/KaeruRedTeam, ~185 lines) is a launcher plus a scope
text box and a notes log. It cannot run anything. The user found it incomplete and unfinished-looking
and wants red-team work on the phone to be **easier**, built on **RyuHeart's existing engine**
(tool catalog, chroots, terminal, variables), not a second copy of it.

Success: from one launcher icon the user can set up an engagement, add targets, run the right tools
for each target in one tap, see what scans found without reading raw output, record findings, and
export a report.

## Goals

- A **target board** as the Red Teamer role's home in RyuHeart's Quick tab.
- Opening a target shows a **per-target stepper** whose steps depend on the target type.
- Tools run through RyuHeart's existing `AppModel.run()` / `launchGui()` in the chosen chroot.
- One **engagement folder** per job; tool output is saved there automatically.
- **Scope check** before a tool runs against a target.
- nmap results are **parsed back** into the target ("Found" card) and suggest follow-up targets.
- **Findings** with severity, note, and evidence file.
- **Markdown report** export.
- A **"Red Team" launcher icon** that opens RyuHeart directly on the board.

## Non-goals

- Copying RyuHeart's terminal/root/chroot engine into another app (approach C, rejected).
- Parsing output of tools other than nmap (first version), apart from reading one-host-per-line
  lists from subdomain/live-host tools. Other tools only save output files.
- Blocking out-of-scope runs (warn and confirm only).
- Network access from new code beyond what the launched tools do themselves.
- Keeping the old KaeruRedTeam app's stored scope/targets/log (test data only).
- Redesigning the other mode apps (Blue, DarkTor, Lab, RF) in this work. **User decision
  (2026-11-30): they get the same treatment afterwards**, each as its own follow-up design
  (folded into RyuHeart's matching role, with the shared engagement scope below).

## Anti-goals (a failure even if it works)

- Anything that makes RyuHeart's existing Red Teamer workspace (favorites, GUI tools, recent
  commands, variables) disappear or harder to reach.
- A launcher icon or external intent that can **run commands** without the user's action
  (RyuHeart only runs commands from intents carrying its per-install token; keep it that way).
- Breaking No-Trace mode: when No-Trace is active, nothing new may persist history (see
  `AppModel.isNoTraceActive`).

## Approaches considered

| | Approach | Trade-off | Outcome |
|---|---|---|---|
| A | Red Team stays its own app; hands commands to RyuHeart through a new signature-protected "run tool" intent | Two apps to switch between; results land in RyuHeart, not back in Red Team | Not chosen |
| B | Red Team icon opens RyuHeart's Red Teamer role; all the work goes into that role | RyuHeart grows; Red Team stops being separate code | **Chosen**: one screen, no IPC, improvements help RyuHeart too |
| C | Copy the engine (catalog, chroot runner, terminal) into Red Team via the shared library | Second root-holding app with its own terminal; most work; duplicates capability | Rejected |

Layout options shown as mockups (`frogger-build/.superpowers/brainstorm/redteam-layout.html`):
A engagement hub (single target + stepper), B target board, **C hybrid (board home, per-target
stepper) — chosen**.

## How it works today (relevant code)

All paths under `apps/RyuHeart/src/org/froggerpro/ryuheart/`.

- `Quick.kt` `QuickScreen`: shows `OsPostureCard`, `RolePicker`, then per role. `Role.RED` falls
  through to the favorites / GUI / recent / variables workspace.
- `Roles.kt`: `enum Role` with curated `Blue.Tool(title, desc, exe, kaliPkg, archPkg, cmd, gui)`
  lists per role (NETWORK, WEB, CRACKER, BUGBOUNTY, OSINT, …) and role variables. Shared
  composables: `RoleVarsCard`, `RoleChrootRow`, `RoleToolCard`, `SettingSwitchRow`.
  `osintWrapped()` shows the established pattern for "install if missing" + "tee output to
  `$WORKSPACE`".
- `AppModel.kt`: `run(chroot, title, cmd)` opens a terminal tab with saved variables exported,
  adds to Recent unless No-Trace; `launchGui(...)`; `setVar()`; `setRole()`; `handleIntent()`
  (token-checked `ACTION_ROLE`, `ACTION_SHELL`, etc.).
- `Store.kt`: SharedPreferences-backed state; `Vars.DEFAULTS` includes `TARGET`, `URL`, `DOMAIN`,
  `WORKSPACE` (default `/mnt/sdcard/Download/kaeru`), `WORDLIST`, `LHOST`, `LPORT`.
- `Launch.kt`: `trusted(ctx, intent)` compares the per-install token.
- `Pkg.install(chroot, pkg)`, `Root.q()` (shell quoting), `Chroot` enum (KALI, BLACKARCH, ALPINE
  with `usesPacman` / `usesApk`).
- RyuHeart runs as `untrusted_app`; it has no shared-storage permission. Root access is via its
  existing root helpers (`Root.kt`), with a proot fallback when root is unavailable.
- Product: `device.mk:133` `PRODUCT_PACKAGES += KaeruRedTeam KaeruDarkTor KaeruBlueTeam KaeruLab KaeruRF`.

## Design

### Data model (new, e.g. `Engagement.kt`)

- `Engagement(id, name, scope: List<String> /* IPs, CIDRs, domains, URL prefixes */, roe: String,
  createdAt, folder: String)`.
- `Target(id, engagementId, value, type: IP | CIDR | URL | DOMAIN, completedSteps: Set<Step>,
  services: List<Service>, parentId?)`.
- `Service(port, proto, name, product, version)` from nmap.
- `Finding(id, targetId, severity: INFO|LOW|MEDIUM|HIGH|CRITICAL, title, note, evidencePath?, at)`.
- `RunRecord(targetId, step, toolTitle, command, outputPath, at)` — the timeline.
- Persistence: JSON in RyuHeart's private storage (SharedPreferences or a file in `filesDir`),
  matching how `Store.kt` persists favorites. One active engagement at a time; a list to switch.
- **No-Trace (user decision):** while No-Trace is active, engagements, targets, findings and
  parsed services created or changed are held **in memory only** and are gone when RyuHeart's
  process ends; nothing is written to SharedPreferences, and runs are not added to the timeline.
  Output files from runs the user starts go to the ephemeral location (in OS Dark mode the RAM
  overlay's `/tmp`), not to the engagement folder.
- **Burn / panic wipe (user decision):** `wipeRyuHeartTraces` / `wipeSessionTraces` also delete
  all engagement records and every engagement folder (shared-storage folder via root, and the
  private no-root folder).

### Target type detection

Parse what the user types: `scheme://…` → URL; IPv4/IPv6 with `/n` → CIDR; IPv4/IPv6 → IP;
otherwise a valid hostname → DOMAIN; reject anything else with an inline message. Unit-tested.

### Scope check

A target is in scope if it equals or falls inside any scope entry: IP inside a CIDR, domain equal
to or a subdomain of a scope domain, URL whose host is in scope. Out-of-scope targets show a red
tag; running a tool against one shows a confirm dialog ("Not in this engagement's scope. Run
anyway?"). Unit-tested.

### Shared scope across all roles and modes (user decision, 2026-11-30)

The active engagement's scope also guards tools started from **every** RyuHeart role and OS mode
(Network, Web, Bug Bounty, OSINT, Dark, Wireless/RF, Lab, favorites, Recent): when an engagement
is active and a command references `$TARGET`, `$URL`, `$DOMAIN` or `$ONION` whose saved value is
set and out of scope, RyuHeart asks before running (same confirm as the board). No active
engagement → no check. Commands typed freely into a terminal are not checked.

### Board (Red Teamer home, replaces the `Role.RED -> {}` fall-through)

- Header row: engagement name (tap to switch / create / edit scope and RoE), scope summary,
  **+ Target**, **Report**.
- Target cards: type icon, value (monospace), in/out-of-scope tag, one-line summary
  (e.g. "22 ssh · 80 http · 2 findings" or "Not scanned yet"). Tap opens the target screen.
  Long-press: delete.
- Below the board, a collapsible **Workspace** section containing the existing favorites / GUI /
  recent / variables content unchanged.
- No engagement yet: an empty state with "Create engagement" (name + scope).

### Target screen

- Back arrow to the board, target value, scope tag, chroot chips (`RoleChrootRow`).
- **Stepper** by type; tapping a step shows its tools; completed steps show a check (a step is
  complete once any of its tools has been run; user can also toggle).
  - IP: Recon → Scan → Access → Crack
  - CIDR: Discover → Scan (discovered hosts can be added as IP targets)
  - URL: Recon → Web → Access
  - DOMAIN: Recon (whois, DNS, subdomains) → hosts found become IP/DOMAIN targets on request
- **Tools per step** are drawn from the existing role lists in `Roles.kt` (NETWORK, WEB, CRACKER,
  BUGBOUNTY, OSINT), referenced, not duplicated. New entries are added to those lists only where a
  step has no suitable tool. Each tool runs with `$TARGET` / `$URL` / `$DOMAIN` set to this
  target's value and `$WORKSPACE` set to the engagement folder, and keeps the existing
  install-if-missing prompt.
- **Found** card: services parsed from nmap; a web port (80/443/8080/8443 or service `http*`)
  shows "Add http(s)://host:port as target".
- **Findings** card: list + "Add finding" (severity, title, note, evidence file picked from this
  target's saved outputs).

### Output capture and parsing

- Engagement folder: `/sdcard/Download/RyuHeart/engagements/<safe-name>/`, which is
  `/mnt/sdcard/Download/RyuHeart/engagements/<safe-name>/` inside the chroots. Subfolders per
  target (`<safe-target>/`).
- Every run tees combined output to `<target>/<tool>-<yyyyMMdd-HHmmss>.txt` (same pattern as
  `osintWrapped`). nmap runs additionally get `-oX <target>/nmap-<ts>.xml`.
- **With root:** RyuHeart reads the XML back **through its root helper** (`cat` via su), since
  the app has no shared-storage permission.
- **Without root (user decision: the board must work in both modes, including the standalone
  APK):** `ProotRuntime` binds no `/mnt/sdcard` and the app can't write shared storage, so the
  engagement folder lives in app-private storage reachable from inside the PRoot rootfs (e.g. a
  directory under the rootfs such as `/root/engagements/<safe-name>/`, or an extra PRoot bind of
  a `filesDir` folder). The app reads it directly with plain file I/O. A small path layer picks
  the folder (host path for reading, in-chroot path for commands) by mode.
- When the terminal tab for that run closes, or when the target screen is opened, parse the newest
  unparsed XML for the target. Parser: Android's `XmlPullParser`, hosts/ports/services only.
  Unit-tested against sample nmap XML.
- **Host lists from other tools (builder-check call):** subdomain/live-host tools (subfinder,
  httpx in BUGBOUNTY) write one host per line to the target's folder instead of their fixed
  `/root/subs.txt` / `/root/live.txt`. RyuHeart reads those line lists and offers each host as
  "Add as target". This is the only other "parser" (split lines, validate with type detection).

### Report

"Report" writes `report-<ts>.md` into the engagement folder (via root, or directly in the
no-root private folder) and offers Share (no-root: through a `FileProvider` content URI, which
needs no new permission). Contents: engagement name, scope, RoE; per target: type, scope status, services table,
findings by severity with notes and evidence file names; timeline of runs (omitted entries under
No-Trace). No network use.

### Red Team launcher icon

- Add an `<activity-alias android:name=".RedTeamLauncher">` targeting `MainActivity` with
  `MAIN`/`LAUNCHER`, label "Red Team", its own icon (reuse KaeruRedTeam's foreground drawable).
- In `MainActivity`/`handleIntent`, if `intent.component?.className` ends with `.RedTeamLauncher`,
  show `Role.RED` on `Tab.QUICK` **for that launch only**: set `role.value` without
  `Store.setLastRole`, so the main RyuHeart icon keeps opening the user's last chosen role
  (builder-check call). This needs no token because it only changes what is shown and never runs
  a command. It does not change the OS security mode.
- **ROM only (builder-check call):** `build-standalone-ryuheart.sh` builds the standalone APK from
  the same manifest; it must drop the alias (e.g. strip it in that script or use a separate
  manifest) so the standalone APK installs one icon.
- Remove `apps/KaeruRedTeam` and drop `KaeruRedTeam` from `device.mk:133`. Check the launcher
  overlay (`FroggerLauncherOverlay` `default_workspace_5x5.xml`) and `apps.list` for references and
  point any to the alias (`org.froggerpro.ryuheart/.RedTeamLauncher`).

### Look

Use RyuHeart's existing Material 3 dark theme and card styles (surfaceContainer cards, outlineVariant
borders, emerald primary, red `error` for out-of-scope). Keep UI text in `res/values/strings.xml`
(the tree recently moved Compose literals there; follow that).

## Constraints

- AOSP/Soong build (`Android.bp`), Kotlin + Compose, no Gradle. Build with the documented
  `brunch FroggerPro` or `m RyuHeart`.
- No new permissions in RyuHeart's manifest.
- Must work with Kali, BlackArch and Alpine chroots (`Pkg.install` handles package managers).
- Shell commands must quote user values with `Root.q()`; target values come from user input.

## Left to the builder

- Exact tool picks per step from the existing role lists, and any small additions.
- File split inside RyuHeart (e.g. `Engagement.kt`, `RedBoard.kt`, `NmapXml.kt`).
- How "run finished" is detected for parsing (terminal session close callback vs. on-open scan).
- Icons for target types and the launcher alias.
- Test layout in `apps/RyuHeart/tests/` for the pure-Kotlin parts (type detection, scope match,
  nmap XML parse, report rendering).
