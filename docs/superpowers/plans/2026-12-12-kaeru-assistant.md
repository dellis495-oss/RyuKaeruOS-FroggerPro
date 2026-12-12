# Kaeru Assistant Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A ROM app, Kaeru Assistant. It runs Claude Code inside a chroot at one of four admin
levels per conversation. Levels are enforced by how the engine process is started; approvals and
phone commands are mediated by the app.

**Architecture:**
- **Pure core, host-tested.** An Android-free Kotlin core (`apps/KaeruAssistant/core`, same pattern
  as KaeruCommon's bridge-core) holds the level rules, engine command lines, the stream-json parser,
  the MCP request handler and the log format.
- **Android layer.** The app layer runs the engine through su → `ba-enter.sh` → `kaeru-chroot-exec`
  and serves its MCP tools over loopback HTTP with a per-run token. It renders the chat and approval
  cards.
- **ROM helper.** `kaeru-chroot-exec` gains `-U` to drop to the `kaeru-ai` user.

**Tech Stack:**
- Kotlin and Jetpack Compose (Soong `android_app`, `kaeru-common`).
- androidx.biometric.
- C (bionic) for the helper.
- POSIX sh for the chroot scripts.
- Claude Code CLI (`-p --output-format stream-json`).

**Spec:** `docs/superpowers/specs/2026-12-12-kaeru-assistant-design.md`

## Global Constraints

- Package `org.froggerpro.assistant`, module `KaeruAssistant`, `system_ext_specific: true`,
  `sdk_version: "current"`, `min_sdk_version: "26"`, GPL-3.0-only SPDX headers like the other Kaeru
  apps.
- **Levels, in order:** `OBSERVER`, `OPERATOR`, `CHROOT_ADMIN`, `PHONE_ADMIN`.
  - The default for a new conversation is `OBSERVER`.
  - `PHONE_ADMIN` expires after 15 minutes (setting, default 15), back to `CHROOT_ADMIN`.
- **Chroot user `kaeru-ai`:** uid 2990, gid 2990, supplementary group 3003 (Android `inet`, needed for
  sockets). 2990 sits in Android's OEM-reserved range, so it is no app's uid.
- **Paths inside the engine chroot:**
  - Claude Code binary: `/opt/kaeru-ai/bin/claude`. Root-owned, mode 0755; the directory is not
    writable by 2990.
  - HOMEs: `/var/lib/kaeru-ai/{observer,operator,admin}`.
    - observer and operator: owner 2990, mode 0700.
    - admin: owner root, mode 0700.
  - Working directory: `$HOME/work`.
  - Engine environment: `DISABLE_AUTOUPDATER=1`.
- **Default engine chroot:** `blackarch`.
- **Raising a level** requires BiometricPrompt with `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`. Lowering
  needs none.
- **MCP server:** HTTP on `127.0.0.1`, ephemeral port, path `/mcp`, header
  `Authorization: Bearer <token>`. The token is 32 random bytes in hex, new for every engine run. Any
  other request gets 401.
- **Never pass to the model:** vault passphrases or key material (nothing in the app reads them).

## Review Focus

1. **A misleading approval card.** A prompt injection in a file or page makes the model describe a
   harmful command innocently. The card must quote the exact command and tool input, never the
   model's prose. The test goes in Task 5: `cardShowsToolInputNotModelText`.
2. **Expiry while a card is open.** Phone admin expires while a `phone_shell` card is open. Approving
   it after expiry must deny, not run. The test goes in Task 6: `phoneShellDeniedAfterExpiry`.
3. **Bad MCP requests.** A request with a missing or old token, from any other app on the phone, gets
   401 and runs nothing. The test goes in Task 5: `rejectsWrongToken`.
4. **Engine killed mid-reply.** It is killed while streaming, or an output line is truncated. The
   conversation shows an error and becomes usable again; no hang and no crash. The test goes in
   Task 4: `truncatedLineIsIgnoredAndEndWithoutResultIsError`.
5. **Tools at the wrong level.** Observer tries a Bash tool, or an operator-level run lists
   `phone_shell`. `tools/list` and the command line both exclude it. The tests go in Task 3,
   `observerHasNoBuiltinTools`, and Task 5, `toolsListFollowsLevel`.

---

### Task 1: `kaeru-chroot-exec -U` and ba-enter user/HOME

**Files:**
- Modify: `chroots/kaeru_chroot_exec.c`
- Modify: `chroots/ba-enter.sh`
- Create: `chroots/tests/kaeru-chroot-exec-test.sh` (runs on the phone; cross-compiles with the
  tree's clang and bionic, as in the 2026-12-12 audit)

**Interfaces:**
- Produces: `kaeru-chroot-exec -U UID:GID[:G1,G2...]`. After chroot and the capability drop, it calls
  setgroups(list), setgid, setuid and `PR_SET_NO_NEW_PRIVS`, then clears all capability sets. `-U`
  together with `-P` is a usage error (exit 2).
- Produces: `ba-enter.sh` reads `BA_USER` (passed as `-U`) and `BA_HOME` (replaces `HOME=/root`).
  `ba-common.sh`'s `ba_exec_in` forwards `-U VALUE` like `-u`.

- [ ] **Step 1: Write the failing phone test.**
  `chroots/tests/kaeru-chroot-exec-test.sh` pushes the helper, enters Alpine with `-U 2990:2990:3003`
  and asserts:
  - `id -u` = `2990` and `id -G` contains `3003`.
  - `grep CapEff /proc/self/status` = `0000000000000000`.
  - `grep NoNewPrivs` = `1`.
  - `ping -c1 127.0.0.1` succeeds.
  - Writing `/etc/kaeru-test` fails.
  - `-U 1:1 -P` exits 2.

  It ends with `ba-umount.sh`.
- [ ] **Step 2: Run it.** Run `sh chroots/tests/kaeru-chroot-exec-test.sh`. Expected: FAIL
  ("invalid option -- 'U'").
- [ ] **Step 3: Implement `-U`.** Parse with `strtoul` and reject anything non-numeric (exit 2). Do
  setgroups before setgid before setuid, and die if `getuid()` is not the target afterwards.
- [ ] **Step 4: Add `BA_USER`/`BA_HOME` to `ba-enter.sh`** and `-U` forwarding in `ba_exec_in`
  (both the helper path and the fallback, which must refuse `-U` without the helper). Run
  `shellcheck -s sh -S warning chroots/ba-*.sh`.
- [ ] **Step 5: Rerun the test.** Expected: all assertions PASS. Then commit.

### Task 2: App skeleton and core test harness

**Files:**
- Create: `apps/KaeruAssistant/Android.bp`, with:
  - `java_library kaeru-assistant-core` (`core/src/**/*.kt`, `sdk_version: "core_current"`);
  - `android_app KaeruAssistant`, static_libs as KaeruOSINT plus `kaeru-assistant-core` and
    `androidx.biometric_biometric`.
- Create: `apps/KaeruAssistant/AndroidManifest.xml`. INTERNET only, for loopback MCP; the engine's
  network goes through the chroot.
- Create: `apps/KaeruAssistant/src/org/froggerpro/assistant/MainActivity.kt`, a placeholder screen
  using KaeruCommon's theme and window hardening.
- Create: `apps/KaeruAssistant/core/src/org/froggerpro/assistant/core/Level.kt`.
- Create: `apps/KaeruAssistant/core/test/LevelTest.kt` and
  `apps/KaeruAssistant/tests/run-host-tests.sh`, a copy of KaeruCommon's runner pointed at `core/`.
- Modify: `device.mk` (`PRODUCT_PACKAGES += KaeruAssistant`, with a comment like its neighbours).

**Interfaces:**
- Produces:
  ```kotlin
  enum class Level { OBSERVER, OPERATOR, CHROOT_ADMIN, PHONE_ADMIN;
      val runsAsRoot: Boolean          // CHROOT_ADMIN, PHONE_ADMIN
      val home: String                 // /var/lib/kaeru-ai/observer|operator|admin (both admin levels share admin)
      fun needsAuthToReach(from: Level): Boolean  // true iff this > from
  }
  ```

- [ ] **Step 1: Write `LevelTest`.**
  - `OBSERVER.home == "/var/lib/kaeru-ai/observer"` and `PHONE_ADMIN.home == CHROOT_ADMIN.home`.
  - `OPERATOR.needsAuthToReach(OBSERVER)` is true and `OBSERVER.needsAuthToReach(PHONE_ADMIN)` is
    false.
  - `runsAsRoot` is false for OBSERVER and OPERATOR.
- [ ] **Step 2: Run `apps/KaeruAssistant/tests/run-host-tests.sh`.** Expected: FAIL (unresolved
  `Level`).
- [ ] **Step 3: Implement `Level.kt`,** then the placeholder app files.
- [ ] **Step 4: Run the checks.** Run the host tests (expected `PASS LevelTest`), then
  `m KaeruAssistant` (only when the user asks for builds, per project memory; otherwise
  `frogger-build/typecheck-app.sh KaeruAssistant KaeruAssistant` after the user's next build makes a
  classpath). Then commit.

### Task 3: Engine command line per level

**Files:**
- Create: `core/src/org/froggerpro/assistant/core/EngineCommand.kt`.
- Test: `core/test/EngineCommandTest.kt`.

**Interfaces:**
- Consumes: `Level`.
- Produces:
  ```kotlin
  data class EngineRun(val level: Level, val chroot: String, val prompt: String,
                       val sessionId: String?, val mcpConfigPath: String)
  object EngineCommand {
      const val UID = "2990:2990:3003"
      fun shell(run: EngineRun): String   // full su -c command line, every argument single-quoted
      fun mcpConfigJson(port: Int, token: String, level: Level): String
  }
  ```
  `shell()` returns exactly
  `CHROOT=<id> [BA_USER=2990:2990:3003] BA_HOME=<home> sh /system_ext/bin/ba-enter.sh /usr/bin/env DISABLE_AUTOUPDATER=1 /opt/kaeru-ai/bin/claude -p <prompt> --output-format stream-json --verbose --mcp-config <path> --strict-mcp-config --permission-prompt-tool mcp__kaeru__approve [--resume <id>] <level flags>`.
  - `BA_USER` is present only when `!runsAsRoot`.
  - The prompt follows `--`-safe quoting, so a prompt starting with `-` is still a prompt.
  - Level flags: OBSERVER gets `--tools '' --allowedTools mcp__kaeru__phone_status,mcp__kaeru__read_log,mcp__kaeru__list_download,mcp__kaeru__read_download`;
    the others get none.

- [ ] **Step 1: Write the tests.**
  - `observerHasNoBuiltinTools`: contains `--tools ''` and `BA_USER=2990:2990:3003`.
  - `chrootAdminRunsAsRootWithAdminHome`: no `BA_USER`, has `BA_HOME=/var/lib/kaeru-ai/admin`.
  - `promptIsQuoted`: the prompt `"a'b; rm -rf /"` appears as `'a'\''b; rm -rf /'`.
  - `resumeOnlyWithSession`.
  - `mcpConfigHasTokenHeader`: the JSON contains `"url":"http://127.0.0.1:<port>/mcp"` and
    `"Authorization":"Bearer <token>"`.
- [ ] **Step 2: Run the host tests.** Expected: FAIL.
- [ ] **Step 3: Implement** with one private `q(s)` single-quote helper.
- [ ] **Step 4: Run the host tests.** Expected: PASS. Then commit.

### Task 4: stream-json parser

**Files:**
- Create: `core/src/org/froggerpro/assistant/core/Json.kt`. A minimal parser to
  `Map<String, Any?>`, `List`, `String`, `Double`, `Boolean` and null, plus `Json.quote(s)`; org.json
  is not on the host test classpath.
- Create: `core/src/org/froggerpro/assistant/core/StreamParser.kt`.
- Test: `core/test/JsonTest.kt`, `core/test/StreamParserTest.kt`.

**Interfaces:**
- Produces:
  ```kotlin
  sealed class EngineEvent {
      data class Started(val sessionId: String) : EngineEvent()
      data class Text(val text: String) : EngineEvent()
      data class ToolUse(val id: String, val name: String, val inputJson: String) : EngineEvent()
      data class ToolResult(val id: String, val text: String, val isError: Boolean) : EngineEvent()
      data class Finished(val ok: Boolean, val text: String, val sessionId: String?) : EngineEvent()
  }
  class StreamParser { fun line(l: String): List<EngineEvent>; fun end(): List<EngineEvent> }
  ```
  The mapping from Claude Code's event types:
  - `system`/`init` → `Started(session_id)`.
  - `assistant` `message.content[]` → `Text` or `ToolUse`.
  - `user` `tool_result` → `ToolResult`.
  - `result` → `Finished(subtype == "success", result, session_id)`.
  - Lines that aren't JSON are ignored.
  - `end()` without a prior `Finished` returns `Finished(false, "The assistant stopped unexpectedly.", null)`.

- [ ] **Step 1: Write the tests.** Use one recorded line per event type, as fixtures in the test.
  - `JsonTest`: nested objects, escapes `\" \\ \n é`.
  - `StreamParserTest`: each type maps as above, and
    `truncatedLineIsIgnoredAndEndWithoutResultIsError`.
- [ ] **Step 2: Run the host tests.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the host tests.** Expected: PASS. Then commit.

### Task 5: MCP request handler (protocol, tools per level, approvals)

**Files:**
- Create: `core/src/org/froggerpro/assistant/core/Mcp.kt`.
- Test: `core/test/McpTest.kt`.

**Interfaces:**
- Consumes: `Level`, `Json`.
- Produces:
  ```kotlin
  data class Approval(val tool: String, val exactInput: String, val level: Level)   // what a card shows
  interface McpHost {
      fun level(): Level
      suspend fun approve(a: Approval): Boolean            // shows a card, waits for the user
      suspend fun phoneStatus(): String
      suspend fun readLog(lines: Int): String
      suspend fun listDownload(): String
      suspend fun readDownload(name: String): String       // name must not contain '/' or be ".."
      suspend fun phoneShell(command: String): String      // run via su, 60 s timeout
  }
  class McpHandler(private val token: String, private val host: McpHost) {
      suspend fun handle(authHeader: String?, body: String): Pair<Int, String?>  // HTTP status, JSON body
  }
  ```
  - **Protocol:** JSON-RPC 2.0.
    - `initialize` replies with `protocolVersion` `2025-06-18`, `capabilities.tools` `{}` and
      `serverInfo.name` `kaeru`.
    - `notifications/initialized` returns 202 with no body.
    - `tools/list` and `tools/call` behave as below.
  - **Tools by level:**
    - OBSERVER: the four read tools.
    - OPERATOR and CHROOT_ADMIN: the read tools plus `approve`.
    - PHONE_ADMIN: those plus `phone_shell`.
  - **`approve`:** input `{tool_name, input}`. It builds `Approval(tool_name, input as compact JSON, level)`
    and returns text `{"behavior":"allow","updatedInput":<input>}` or
    `{"behavior":"deny","message":"Denied by the user."}`.
  - **`phone_shell`:** it always asks `approve` first with `Approval("phone_shell", command, level)`.
    It is rejected outright (isError) if `level() != PHONE_ADMIN` at call time.

- [ ] **Step 1: Write the tests** with a fake `McpHost`.
  - `rejectsWrongToken`: a null or wrong header gives 401, and no host method is called.
  - `initializeReply`.
  - `toolsListFollowsLevel`: OPERATOR has no `phone_shell`; PHONE_ADMIN has it.
  - `approveAllowAndDeny`.
  - `cardShowsToolInputNotModelText`: `Approval.exactInput` equals the tool input JSON; the request
    carries an extra `description` field claiming "safe", and it doesn't appear in `exactInput`.
  - `phoneShellNeedsApprovalEachTime`: two calls give two approvals.
  - `readDownloadRejectsTraversal`: `../x` gives isError.
- [ ] **Step 2: Run the host tests.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the host tests.** Expected: PASS. Then commit.

### Task 6: Conversation level state and activity log format

**Files:**
- Create: `core/src/org/froggerpro/assistant/core/LevelState.kt`, `core/src/.../ActivityLog.kt`.
- Test: `core/test/LevelStateTest.kt`, `core/test/ActivityLogTest.kt`.

**Interfaces:**
- Produces:
  ```kotlin
  class LevelState(initial: Level = Level.OBSERVER, private val phoneAdminMinutes: Int = 15,
                   private val now: () -> Long = System::currentTimeMillis) {
      fun current(): Level                       // applies expiry: PHONE_ADMIN past deadline -> CHROOT_ADMIN
      fun raise(to: Level, authenticated: Boolean): Boolean  // false (no change) if to > current && !authenticated
      fun lower(to: Level)
      fun phoneAdminRemainingMs(): Long
  }
  data class LogEntry(val timeMs: Long, val level: Level, val kind: String, val detail: String, val result: String)
  object ActivityLog { fun line(e: LogEntry): String; fun parse(l: String): LogEntry? }  // one JSON object per line
  ```

- [ ] **Step 1: Write the tests.**
  - `raiseNeedsAuth`.
  - `lowerNeedsNone`.
  - `phoneAdminExpiresToChrootAdminAfter15Min`, with an injected clock.
  - `phoneShellDeniedAfterExpiry`: a `McpHandler` with a host whose `level()` reads a `LevelState`
    that expires between the call and approval; approval returns true but the command must not run.
    The rule: `phone_shell` rechecks `level()` after `approve` returns.
  - `logLineRoundTrips`, including a detail containing a newline and quotes.
- [ ] **Step 2: Run the host tests.** Expected: FAIL.
- [ ] **Step 3: Implement.** Add the post-approval recheck to `Mcp.kt`.
- [ ] **Step 4: Run the host tests.** Expected: PASS. Then commit.

### Task 7: Engine setup script

**Files:**
- Create: `apps/KaeruAssistant/assets/kaeru-ai-setup.sh`. It runs inside the chroot as chroot root,
  through ba-enter.
- Create: `apps/KaeruAssistant/tests/setup-test.sh`. It runs the script against Alpine on the phone
  with `KAERU_AI_SKIP_INSTALL=1`.

**Interfaces:**
- Produces: `kaeru-ai-setup.sh [install|check]`.
  - **install:**
    1. Create group and user `kaeru-ai` 2990/2990 with no login shell, and add it to group 3003
       (create `aid_inet` 3003 if missing).
    2. Create the three HOMEs with the owners and modes from Global Constraints, each with `work/`.
    3. Unless `KAERU_AI_SKIP_INSTALL=1`, run Anthropic's installer with `HOME=/opt/kaeru-ai/install`
       and copy the resulting binary to `/opt/kaeru-ai/bin/claude`.
    4. Set `chown -R root:root /opt/kaeru-ai` and `chmod -R go-w`.
  - **check:** prints `user=ok|missing`, `homes=ok|bad:<path>`, `engine=<version>|missing`; exit 0
    only when everything is ok.
  - It works on pacman, apt and apk chroots (useradd or adduser).

- [ ] **Step 1: Write `setup-test.sh`.** After install with skip, assert:
  - `stat -c '%u %a' /var/lib/kaeru-ai/admin` = `0 700`;
  - operator = `2990 700`;
  - `id kaeru-ai` contains `3003`;
  - a second install is a no-op (idempotent);
  - `check` prints `engine=missing`.
- [ ] **Step 2: Run it on the phone.** Expected: FAIL (no script).
- [ ] **Step 3: Implement.** Run `shellcheck -s sh -S warning`.
- [ ] **Step 4: Rerun the test.** Expected: PASS. Then commit.

### Task 8: Android engine runner, MCP HTTP server, log store

**Files:**
- Create: `src/org/froggerpro/assistant/EngineRunner.kt`.
  - `suspend fun run(run: EngineRun, onEvent: (EngineEvent) -> Unit): EngineEvent.Finished`.
  - It starts `su -c <EngineCommand.shell>` in init's mount namespace, as RyuHeart's `Root.kt` does,
    reads stdout lines into a `StreamParser`, and collects stderr for the error text.
  - `cancel()` kills the process tree.
- Create: `src/.../McpHttpServer.kt`.
  - `ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))`, a minimal HTTP/1.1 POST reader
    (Content-Length; anything else gives 400), delegating to `McpHandler`.
  - `start(): Int` (the port) and `stop()`.
  - A new token per engine run (`SecureRandom`, 32 bytes, hex).
- Create: `src/.../LogStore.kt`: `filesDir/logs/<conversationId>.jsonl` via `ActivityLog`, and
  `exportToDownload(id)`.
- Create: `src/.../PhoneHost.kt`: implements `McpHost`.
  - Status uses `dumpsys battery`, `getprop` for the ROM version, and the chroot mount state.
  - Logs come from `logcat -d -t <n>`.
  - Download access is limited to `/storage/emulated/0/Download`.
  - `phoneShell` runs `su -c` with a 60 s timeout.
  - `approve` suspends on a `CompletableDeferred` the UI completes.

**Interfaces:**
- Consumes: Tasks 3–6.
- Produces: the `AssistantModel`-facing functions above, plus `PhoneHost.pending: StateFlow<Approval?>`
  and `PhoneHost.answer(allow: Boolean)`.

- [ ] **Step 1: Typecheck.** Run `typecheck-app.sh KaeruAssistant KaeruAssistant`. Expected: OK.
- [ ] **Step 2: Check the MCP server on the phone (manual).** With the app's debug "Start MCP only"
  action, `curl` from the BlackArch chroot:
  - no token gives `401`;
  - the right token with `tools/list` gives the observer tools.
- [ ] **Step 3: Commit.**

### Task 9: UI: conversations, chat, level chip, cards, log, settings

**Files:**
- Create: `src/.../AssistantModel.kt`: conversations (id, title, `LevelState`, sessionId, messages)
  persisted in `filesDir/conversations.json`, `send(text)`, `setLevel(to)`.
- Create: `src/.../ui/ConversationsScreen.kt`, `ChatScreen.kt`, `ApprovalCard.kt`, `LevelChip.kt`,
  `LogScreen.kt`, `SettingsScreen.kt`.
- Create: `src/.../Elevation.kt`: `suspend fun authenticate(activity: FragmentActivity, to: Level): Boolean`,
  using BiometricPrompt with `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` and the title
  "Raise to <level label>".
- Modify: `res/values/strings.xml`. Level labels: "Observer", "Operator", "Chroot admin",
  "Phone admin".

**What it must do (from the spec):**
- The level chip is always visible at the top of the chat, colour-coded by level, and shows the
  phone admin countdown.
- Approval cards show `Approval.tool`, `Approval.exactInput` in monospace, and the level, with
  Approve and Deny buttons. Nothing runs from model text.
- Tool calls are collapsed with their output.
- Settings:
  - Engine chroot (default blackarch).
  - Install engine: runs `kaeru-ai-setup.sh install` at CHROOT_ADMIN, after a card.
  - Claude sign-in: runs `claude` interactively at OPERATOR in a terminal view, or shows the
    one-line command to run in RyuHeart's terminal.
  - Default level.
  - Phone admin timeout.
  - Before each run, the app copies `.credentials.json` from the operator HOME into the other HOMEs
    (root `cp` with the target owner and mode 0600).
- Empty and error states:
  - Not signed in (`Finished.ok == false` with an auth error) says "Sign in to Claude in Settings".
  - Engine missing says "Install the engine in Settings".
  - No root says "Grant Kaeru Assistant root in KernelSU".

- [ ] **Step 1: Typecheck.** Expected: OK.
- [ ] **Step 2: Walk through it on the phone (manual; the user installs the build).**
  - A new chat shows Observer.
  - Asking "what's my battery" uses `phone_status`.
  - Asking it to run `ls` is refused at Observer.
  - Raise to Operator (lock screen prompt), then `ls ~` runs as kaeru-ai.
  - Raise to Phone admin, then `getprop ro.build.version.release` shows a card, and it runs on
    Approve.
  - After the timeout the chip drops to Chroot admin.
  - The log screen lists every command.
- [ ] **Step 3: Commit.**
