# Red Team Board Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the standalone KaeruRedTeam app with a target board + per-target stepper inside RyuHeart's Red Teamer role, reusing RyuHeart's tool catalog, chroots and terminal.

**Architecture:** Pure-Kotlin logic (target detection, scope, nmap/host-list parsing, persistence JSON, command building, report) lives in a new package `org.froggerpro.ryuheart.red` and is unit-tested with RyuHeart's existing instrumentation suite. A `RedController` owned by `AppModel` holds engagement state and calls the existing `AppModel.run()` / `launchGui()` / `Root.run()`. Compose screens in `red/RedBoard.kt` replace the `Role.RED -> {}` fall-through in `Quick.kt`. A launcher `activity-alias` replaces the old app.

**Tech Stack:** Kotlin, Jetpack Compose (Material 3), Soong (`Android.bp`), AndroidX test runner (instrumentation, on the phone), `org.json`, `XmlPullParser`.

**Spec:** `docs/superpowers/specs/2026-11-30-redteam-board-design.md` (same repo, `device/nothing/FroggerPro`). Read it before starting any task.

## Global Constraints

- All app paths below are relative to `device/nothing/FroggerPro/apps/RyuHeart/`. New source files go in `src/org/froggerpro/ryuheart/red/`, package `org.froggerpro.ryuheart.red`.
- No new `<uses-permission>` in RyuHeart's manifest. A `<provider>` (FileProvider) and an `<activity-alias>` are allowed.
- Every user-supplied value placed in a shell command goes through `Root.q()`.
- UI text goes in `res/values/strings.xml` (`StringResourcesTest` already guards resources); use `stringResource(R.string.…)`.
- No-Trace (`AppModel.isNoTraceActive`): no engagement data written to SharedPreferences; runs not added to the timeline; outputs go to the ephemeral path.
- Burn (`wipeRyuHeartTraces`) deletes all engagement records and all engagement folders.
- Must work with Kali, BlackArch and Alpine, with root and without root (PRoot, including the `RyuHeartStandalone` APK).
- Theme: existing RyuHeart Material 3 dark scheme; out-of-scope uses `MaterialTheme.colorScheme.error`.
- Git: work on branch `ryukaeru-0.1` in `device/nothing/FroggerPro`. If `user.email` is unset, commit with `git -c user.name=dellis495-oss -c user.email=dellis495@gmail.com commit …`. End messages with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Commit only the files the task names.

### Build and test commands (used by every task)

```bash
# Build env (once per shell). `grep` is wrapped in the Claude shell; unset it.
cd /var/mnt/frogger/FroggerPro && unset -f grep && source build/envsetup.sh && breakfast FroggerPro user
# Build app + tests
m RyuHeart RyuHeartTests
# Install the new app as an update over the system copy, then the tests (phone on adb)
adb install -r $OUT/system_ext/app/RyuHeart/RyuHeart.apk
adb install -r -t $OUT/testcases/RyuHeartTests/arm64/RyuHeartTests.apk
# Run one test class
adb shell am instrument -w -e class org.froggerpro.ryuheart.red.<Class> \
  org.froggerpro.ryuheart.tests/androidx.test.runner.AndroidJUnitRunner
```
Pass = output ends with `OK (N tests)`. If `testcases/…` is under a different arch folder, use `find $OUT/testcases/RyuHeartTests -name '*.apk'`. After the work is done, restore the ROM copy with `adb shell pm uninstall-system-updates org.froggerpro.ryuheart` only if the user asks.

R8 runs on RyuHeart: Task 1 adds `-keep class org.froggerpro.ryuheart.red.** { *; }` to `proguard.flags` so tests can call these classes.

## Review Focus

1. **Shell metacharacters in a target** (`10.0.0.1; rm -rf /`, `` `id` ``, `$(id)`): `detect()` rejects them, and even a value that passes is quoted so it can't break out. Tests: Task 1 `rejectsShellMetacharacters`, Task 4 `targetStaysQuoted`.
2. **Engagement or target names with `/`, `..`, spaces, unicode** become folder names: `safeName()` must yield a single safe path segment. Test: Task 4 `safeNameIsOneSegment`.
3. **Interrupted nmap** (Ctrl-C leaves truncated XML): the parser returns the services read so far and never throws. Test: Task 2 `truncatedXmlKeepsPartialResults`.
4. **The same host added twice** (typed twice, or suggested by both nmap and httpx): no duplicate targets; case and trailing dot ignored for domains. Test: Task 3 `addTargetDeduplicates`.
5. **Partial CIDR overlap** (scope `192.168.1.0/25`, target `192.168.1.0/24`) and look-alike domains (`evilexample.com` vs scope `example.com`) are out of scope. Test: Task 1 `partialOverlapIsOutOfScope`, `lookalikeDomainIsOutOfScope`.

---

### Task 1: Target model, type detection, scope

**Files:**
- Create: `src/org/froggerpro/ryuheart/red/Model.kt`
- Create: `src/org/froggerpro/ryuheart/red/Scope.kt`
- Modify: `proguard.flags` (append keep rule)
- Test: `tests/src/org/froggerpro/ryuheart/red/ScopeTest.kt`

**Interfaces:**
- Produces (Model.kt):
  - `enum class TargetType { IP, CIDR, URL, DOMAIN }`
  - `enum class Step { RECON, DISCOVER, SCAN, WEB, ACCESS, CRACK }`
  - `enum class Severity { INFO, LOW, MEDIUM, HIGH, CRITICAL }`
  - `data class Service(val host: String, val port: Int, val proto: String, val name: String, val product: String, val version: String)`
  - `data class Finding(val id: String, val targetId: String, val severity: Severity, val title: String, val note: String, val evidence: String?, val at: Long)`
  - `data class RunRecord(val targetId: String, val step: Step, val tool: String, val command: String, val outputPath: String, val at: Long)`
  - `data class Target(val id: String, val value: String, val type: TargetType, val completed: Set<Step> = emptySet(), val services: List<Service> = emptyList(), val suggested: List<String> = emptyList(), val parsedFiles: Set<String> = emptySet(), val parentId: String? = null)`
  - `data class Engagement(val id: String, val name: String, val scope: List<String>, val roe: String, val createdAt: Long, val targets: List<Target> = emptyList(), val findings: List<Finding> = emptyList(), val runs: List<RunRecord> = emptyList())`
- Produces (Scope.kt):
  - `object TargetParse { fun detect(input: String): TargetType?; fun normalize(input: String, type: TargetType): String }` (normalize: trim; domains lowercased without trailing dot; URLs keep scheme/host/port/path, host lowercased)
  - `object Scope { fun inScope(value: String, type: TargetType, scope: List<String>): Boolean; fun hostOf(value: String, type: TargetType): String }`

- [ ] **Step 1: Write the failing tests** (`@RunWith(AndroidJUnit4::class) class ScopeTest`)

```kotlin
@Test fun detectsTypes() {
    assertEquals(TargetType.IP, TargetParse.detect("192.168.1.20"))
    assertEquals(TargetType.IP, TargetParse.detect("fe80::1"))
    assertEquals(TargetType.CIDR, TargetParse.detect("192.168.1.0/24"))
    assertEquals(TargetType.URL, TargetParse.detect("http://192.168.1.20:8080/app"))
    assertEquals(TargetType.DOMAIN, TargetParse.detect("Lab.Example.com."))
    assertNull(TargetParse.detect(""))
    assertNull(TargetParse.detect("300.1.1.1"))
    assertNull(TargetParse.detect("10.0.0.0/33"))
}
@Test fun rejectsShellMetacharacters() {
    for (s in listOf("10.0.0.1; rm -rf /", "`id`", "\$(id)", "a.com|nc x 1", "http://a.com/\$(id)", "a b.com"))
        assertNull(s, TargetParse.detect(s))
}
@Test fun normalizesDomains() = assertEquals("lab.example.com", TargetParse.normalize("Lab.Example.com.", TargetType.DOMAIN))
@Test fun ipInsideCidrIsInScope() = assertTrue(Scope.inScope("192.168.1.20", TargetType.IP, listOf("192.168.1.0/24")))
@Test fun partialOverlapIsOutOfScope() = assertFalse(Scope.inScope("192.168.1.0/24", TargetType.CIDR, listOf("192.168.1.0/25")))
@Test fun subdomainIsInScope() = assertTrue(Scope.inScope("api.example.com", TargetType.DOMAIN, listOf("example.com")))
@Test fun lookalikeDomainIsOutOfScope() = assertFalse(Scope.inScope("evilexample.com", TargetType.DOMAIN, listOf("example.com")))
@Test fun urlUsesItsHost() {
    assertTrue(Scope.inScope("https://api.example.com/x", TargetType.URL, listOf("example.com")))
    assertTrue(Scope.inScope("http://192.168.1.20:8080", TargetType.URL, listOf("192.168.1.0/24")))
}
@Test fun emptyScopeIsOutOfScope() = assertFalse(Scope.inScope("10.0.0.1", TargetType.IP, emptyList()))
```

- [ ] **Step 2: Run to verify failure.** Build fails with unresolved `TargetParse` / `Scope` (that counts as the failing state for Soong).

- [ ] **Step 3: Implement `Model.kt` and `Scope.kt`** as in Interfaces. Allowed characters before any parsing: `[A-Za-z0-9.:/_\-\[\]%?=&#~+]`. Anything else → `null`. IPv4 via octet check; IPv6 via `InetAddress` only after a hex/colon regex (never DNS). CIDR containment compares network prefixes (target CIDR must be fully inside a scope CIDR). Domain match is equality or ends with `"." + scope`. Scope entries are typed with `detect()` too; invalid entries are ignored.
  Append to `proguard.flags`:
  ```
  # Red Team board pure logic, exercised by RyuHeartTests.
  -keep class org.froggerpro.ryuheart.red.** { *; }
  ```

- [ ] **Step 4: Build, install, run `ScopeTest`.** Expected `OK (9 tests)`.

- [ ] **Step 5: Commit** `Model.kt Scope.kt ScopeTest.kt proguard.flags` — "RyuHeart red: target model, type detection and scope check".

---

### Task 2: nmap XML and host-list parsing

**Files:**
- Create: `src/org/froggerpro/ryuheart/red/Parsers.kt`
- Test: `tests/src/org/froggerpro/ryuheart/red/ParsersTest.kt`

**Interfaces:**
- Consumes: `Service`, `TargetParse` (Task 1)
- Produces: `object NmapXml { fun parse(xml: String): List<Service> }` (open ports only; host = first `address` with `addrtype` ipv4/ipv6, else hostname) and `object HostList { const val MAX = 500; fun parse(text: String): List<String> }` (one host or URL per line, validated with `TargetParse.detect`, normalized, de-duplicated, order kept, capped at `MAX`)

- [ ] **Step 1: Write the failing tests.** Put a small nmap XML sample in the test as a raw string: one host `192.168.1.20` with ports 22/tcp open ssh OpenSSH 9.6, 80/tcp open http nginx 1.24, 443/tcp closed.

```kotlin
@Test fun parsesOpenPortsOnly() {
    val s = NmapXml.parse(SAMPLE)
    assertEquals(listOf(22, 80), s.map { it.port })
    assertEquals("ssh", s[0].name); assertEquals("OpenSSH", s[0].product); assertEquals("9.6", s[0].version)
    assertEquals("192.168.1.20", s[1].host)
}
@Test fun truncatedXmlKeepsPartialResults() =
    assertEquals(listOf(22), NmapXml.parse(SAMPLE.substring(0, SAMPLE.indexOf("<port protocol=\"tcp\" portid=\"80\""))).map { it.port })
@Test fun garbageGivesEmpty() = assertTrue(NmapXml.parse("not xml <<<").isEmpty())
@Test fun hostListValidatesAndDedups() =
    assertEquals(listOf("a.example.com", "http://b.example.com"),
        HostList.parse("a.example.com\nA.example.com.\n\n; rm -rf /\nhttp://b.example.com\n"))
@Test fun hostListIsCapped() = assertEquals(HostList.MAX, HostList.parse((1..900).joinToString("\n") { "h$it.example.com" }).size)
```

- [ ] **Step 2: Build → fails (unresolved `NmapXml`).**
- [ ] **Step 3: Implement `Parsers.kt`** with `android.util.Xml.newPullParser()`; catch `XmlPullParserException`/`IOException` and return what was collected.
- [ ] **Step 4: Run `ParsersTest`.** Expected `OK (5 tests)`.
- [ ] **Step 5: Commit** — "RyuHeart red: nmap XML and host list parsers".

---

### Task 3: Engagement operations and persistence

**Files:**
- Create: `src/org/froggerpro/ryuheart/red/EngagementStore.kt`
- Test: `tests/src/org/froggerpro/ryuheart/red/EngagementStoreTest.kt`

**Interfaces:**
- Consumes: Task 1 types, `TargetParse`, `NmapXml`/`HostList` results (Task 2)
- Produces:
  - `object EngagementOps` (pure, return new copies):
    `fun create(name: String, scope: List<String>, roe: String, now: Long): Engagement`;
    `fun addTarget(e: Engagement, input: String, parentId: String? = null): Pair<Engagement, String?>` (second = error message or null; dedups on normalized value);
    `fun removeTarget(e: Engagement, targetId: String): Engagement` (also drops its findings/runs);
    `fun mergeServices(e: Engagement, targetId: String, file: String, services: List<Service>): Engagement` (no-op if `file` in `parsedFiles`; unions by host+port+proto);
    `fun addSuggestions(e: Engagement, targetId: String, file: String, hosts: List<String>): Engagement` (skip ones already targets);
    `fun markStep(e: Engagement, targetId: String, step: Step, done: Boolean): Engagement`;
    `fun addRun(e: Engagement, run: RunRecord): Engagement`;
    `fun addFinding(e: Engagement, f: Finding): Engagement`;
    `fun webTargetsFor(t: Target): List<String>` (`http://host:port` for 80/8080/8000 or name `http*` without ssl; `https://host:port` for 443/8443 or `ssl/http`/`https`).
  - `object EngagementJson { fun toJson(list: List<Engagement>): String; fun fromJson(s: String?): List<Engagement> }` (unknown/bad entries skipped, never throws)
  - `object EngagementStore { const val PREFS = "redteam"; fun load(ctx: Context): Pair<List<Engagement>, String?> /* engagements, activeId */; fun save(ctx: Context, list: List<Engagement>, activeId: String?, noTrace: Boolean); fun wipe(ctx: Context) }` (`save` with `noTrace = true` writes nothing)

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun addTargetDeduplicates() {
    var e = EngagementOps.create("Lab", listOf("example.com"), "", 0)
    e = EngagementOps.addTarget(e, "Lab.Example.com.").first
    val (e2, err) = EngagementOps.addTarget(e, "lab.example.com")
    assertEquals(1, e2.targets.size); assertNotNull(err)
}
@Test fun addTargetRejectsInvalid() = assertNotNull(EngagementOps.addTarget(EngagementOps.create("L", emptyList(), "", 0), "a;b").second)
@Test fun mergeServicesIsIdempotentPerFile() { /* merge same file twice → services counted once; second file with one new port → union */ }
@Test fun webTargetsFromServices() { /* services 80 http + 443 https on 10.0.0.5 → ["http://10.0.0.5:80","https://10.0.0.5:443"] */ }
@Test fun removeTargetDropsItsFindings() { /* add target + finding, remove → findings empty */ }
@Test fun jsonRoundTrip() { /* engagement with target, service, finding, run, completed step → fromJson(toJson(x)) == x */ }
@Test fun badJsonGivesEmpty() = assertTrue(EngagementJson.fromJson("{oops").isEmpty())
@Test fun noTraceSaveWritesNothing() {
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    EngagementStore.wipe(ctx)
    EngagementStore.save(ctx, listOf(EngagementOps.create("X", emptyList(), "", 0)), null, noTrace = true)
    assertTrue(EngagementStore.load(ctx).first.isEmpty())
}
```
(Bodies in comments are the exact assertions to write; ids come from `java.util.UUID`.)

- [ ] **Step 2: Build → fails.**
- [ ] **Step 3: Implement `EngagementStore.kt`.** Persist with `commit()` (Burn relies on it being on disk), key `"engagements"` and `"active"`, `MODE_PRIVATE`.
- [ ] **Step 4: Run `EngagementStoreTest`.** Expected `OK (8 tests)`.
- [ ] **Step 5: Commit** — "RyuHeart red: engagement operations and storage".

---

### Task 4: Paths and command building (and share the install check)

**Files:**
- Create: `src/org/froggerpro/ryuheart/red/RedCommand.kt`
- Modify: `src/org/froggerpro/ryuheart/Roles.kt` — extract the install-if-missing prefix from `osintWrapped()` into `internal fun installCheck(c: Chroot, t: Blue.Tool): String` and use it there; change BUGBOUNTY "Subdomains" / "Live hosts" / "Nuclei" commands from `/root/subs.txt` and `/root/live.txt` to `"\${WORKSPACE:-/root}/subs.txt"` and `"\${WORKSPACE:-/root}/live.txt"`.
- Test: `tests/src/org/froggerpro/ryuheart/red/RedCommandTest.kt`

**Interfaces:**
- Consumes: `Target`, `TargetType`, `Step` (Task 1); `Blue.Tool`, `Chroot`, `Root.q`, `installCheck` (existing / this task)
- Produces:
  - `object RedPaths { fun safeName(s: String): String; const val ROOT_HOST = "/data/media/0/Download/RyuHeart/engagements"; const val ROOT_CHROOT = "/mnt/sdcard/Download/RyuHeart/engagements"; const val PROOT_CHROOT = "/root/engagements"; const val EPHEMERAL_CHROOT = "/tmp/kaeru-red"; fun forEngagement(e: Engagement, root: Boolean, noTrace: Boolean, prootRootfs: String): EngPaths }`
  - `data class EngPaths(val chrootDir: String, val hostDir: String?, val viaRoot: Boolean)` — `hostDir` is where RyuHeart reads results: root → `ROOT_HOST/<safe>` (read via `Root.run`); no root → `<prootRootfs>/root/engagements/<safe>` (plain `File`); No-Trace → `chrootDir = EPHEMERAL_CHROOT/<safe>`, `hostDir = null` (results are not read back in No-Trace; the Found card says so — planner's call).
  - `object RedCommand { fun build(c: Chroot, tool: Blue.Tool, target: Target, paths: EngPaths, ts: String): Built }` with `data class Built(val command: String, val outputPath: String /* in-chroot */, val nmapXml: String? /* in-chroot */)`.
    Command shape: `installCheck(c, tool)` + `export TARGET=… URL=… DOMAIN=… WORKSPACE=…;` (each `Root.q`’d; URL/DOMAIN derived from the target type, TARGET = host) + `mkdir -p "$WORKSPACE"; ` + `( <tool.cmd>[ -oX <xml>] ) 2>&1 | tee <txt>`. `WORKSPACE = <chrootDir>/<safe target>`. File names `<exe>-<ts>.txt`, `nmap-<ts>.xml`. `-oX` only when `tool.exe == "nmap"`.

- [ ] **Step 1: Write the failing tests**

```kotlin
private val t = Target("t1", "192.168.1.20", TargetType.IP)
private val p = EngPaths("/mnt/sdcard/Download/RyuHeart/engagements/Lab", "/data/media/0/Download/RyuHeart/engagements/Lab", true)
private val nmap = Role.NETWORK.tools.first { it.exe == "nmap" }
@Test fun safeNameIsOneSegment() {
    for (s in listOf("../../etc", "a/b", "  Home Lab ", "ラボ", "", "."))
        RedPaths.safeName(s).let { assertFalse(it, it.contains('/') || it == "." || it == ".." || it.isEmpty()) }
}
@Test fun nmapGetsXmlOutput() {
    val b = RedCommand.build(Chroot.KALI, nmap, t, p, "20261130-010203")
    assertTrue(b.command.contains("-oX"))
    assertEquals("/mnt/sdcard/Download/RyuHeart/engagements/Lab/192.168.1.20/nmap-20261130-010203.xml", b.nmapXml)
}
@Test fun outputIsTeed() = assertTrue(RedCommand.build(Chroot.KALI, nmap, t, p, "x").command.contains("| tee "))
@Test fun targetStaysQuoted() {
    val evil = Target("t2", "a.com'\$(id)", TargetType.DOMAIN) // bypasses detect on purpose
    assertTrue(RedCommand.build(Chroot.KALI, nmap, evil, p, "x").command.contains(Root.q("a.com'\$(id)")))
}
@Test fun commandIsValidShell() {
    for (c in Chroot.values()) {
        val cmd = RedCommand.build(c, nmap, t, p, "x").command
        assertEquals(0, ProcessBuilder("/system/bin/sh", "-n", "-c", cmd).start().waitFor())
    }
}
@Test fun noTracePathsAreEphemeral() {
    val e = EngagementOps.create("Lab", emptyList(), "", 0)
    val ep = RedPaths.forEngagement(e, root = true, noTrace = true, prootRootfs = "/x")
    assertTrue(ep.chrootDir.startsWith(RedPaths.EPHEMERAL_CHROOT)); assertNull(ep.hostDir)
}
@Test fun prootPathsAreReadableWithoutRoot() {
    val ep = RedPaths.forEngagement(EngagementOps.create("Lab", emptyList(), "", 0), root = false, noTrace = false, prootRootfs = "/data/user/0/x/files/proot/kali")
    assertEquals("/root/engagements/Lab", ep.chrootDir); assertEquals("/data/user/0/x/files/proot/kali/root/engagements/Lab", ep.hostDir); assertFalse(ep.viaRoot)
}
```

- [ ] **Step 2: Build → fails.**
- [ ] **Step 3: Implement `RedCommand.kt`; refactor `osintWrapped` to call `installCheck`; update the three BUGBOUNTY commands.** `safeName`: keep `[A-Za-z0-9._-]`, map others to `_`, collapse repeats, strip leading dots, fall back to `"engagement"` when empty, max 64 chars.
- [ ] **Step 4: Run `RedCommandTest`, then the existing `RootTest` and `StringResourcesTest`.** Expected all `OK`.
- [ ] **Step 5: Commit** — "RyuHeart red: engagement paths and tool command builder".

---

### Task 5: Steps catalog and report

**Files:**
- Create: `src/org/froggerpro/ryuheart/red/RedSteps.kt`
- Create: `src/org/froggerpro/ryuheart/red/RedReport.kt`
- Test: `tests/src/org/froggerpro/ryuheart/red/StepsReportTest.kt`

**Interfaces:**
- Consumes: Task 1 types; `Role` tool lists (`NETWORK`, `WEB`, `CRACKER`, `BUGBOUNTY`, `OSINT`) in `Roles.kt`
- Produces:
  - `object RedSteps { fun steps(type: TargetType): List<Step>; fun tools(type: TargetType, step: Step): List<Blue.Tool>; val EXTRA: List<Blue.Tool> }`
    Steps (from spec): IP → `RECON, SCAN, ACCESS, CRACK`; CIDR → `DISCOVER, SCAN`; URL → `RECON, WEB, ACCESS`; DOMAIN → `RECON`.
    `EXTRA` holds only tools no role list has; at minimum `Blue.Tool("Host discovery", "nmap ping sweep of \$TARGET", "nmap", "nmap", "nmap", "nmap -sn \"\${TARGET:?set TARGET}\"")` and `Blue.Tool("Top ports", "nmap top 1000 ports + versions on \$TARGET", "nmap", "nmap", "nmap", "nmap -sV -T4 \"\${TARGET:?set TARGET}\"")`. Other tool picks per step are the implementer's (spec leaves them to the builder), drawn from the role lists by reference.
  - `object RedReport { fun render(e: Engagement, now: Long): String }` — Markdown: `# <name>` with date; `## Scope` (entries + RoE); per target `## <value>` with type, in/out of scope, a services table `| Port | Proto | Service | Version |`, findings ordered CRITICAL→INFO as `- **HIGH** title — note (evidence: file)`; `## Timeline` with runs by time. Empty sections say `None.`

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun everyStepHasATool() {
    for (type in TargetType.values()) for (s in RedSteps.steps(type)) assertTrue("$type/$s", RedSteps.tools(type, s).isNotEmpty())
}
@Test fun toolsComeFromRolesOrExtra() {
    val known = (Role.values().flatMap { it.tools } + RedSteps.EXTRA).toSet()
    for (type in TargetType.values()) for (s in RedSteps.steps(type)) assertTrue(known.containsAll(RedSteps.tools(type, s)))
}
@Test fun stepsMatchSpec() {
    assertEquals(listOf(Step.RECON, Step.SCAN, Step.ACCESS, Step.CRACK), RedSteps.steps(TargetType.IP))
    assertEquals(listOf(Step.DISCOVER, Step.SCAN), RedSteps.steps(TargetType.CIDR))
    assertEquals(listOf(Step.RECON, Step.WEB, Step.ACCESS), RedSteps.steps(TargetType.URL))
    assertEquals(listOf(Step.RECON), RedSteps.steps(TargetType.DOMAIN))
}
@Test fun reportOrdersFindingsBySeverity() { /* LOW then CRITICAL added → CRITICAL line appears before LOW in render() */ }
@Test fun reportHasSectionsAndServices() { /* contains "## Scope", "## Timeline", "| 22 | tcp | ssh | OpenSSH 9.6 |" */ }
@Test fun emptyEngagementSaysNone() = assertTrue(RedReport.render(EngagementOps.create("E", emptyList(), "", 0), 0).contains("None."))
```

- [ ] **Step 2: Build → fails.**
- [ ] **Step 3: Implement both files.**
- [ ] **Step 4: Run `StepsReportTest`.** Expected `OK (6 tests)`.
- [ ] **Step 5: Commit** — "RyuHeart red: per-type steps and Markdown report".

---

### Task 6: RedController and AppModel wiring (run, read results, wipe)

**Files:**
- Create: `src/org/froggerpro/ryuheart/red/RedController.kt`
- Modify: `src/org/froggerpro/ryuheart/AppModel.kt` — add `val red = RedController(this)`; expose `internal val noTraceNow get() = isNoTraceActive`; in `wipeRyuHeartTraces` call `RedController.wipeAll(ctx)` before `Store.wipeTraces(ctx)`.
- Test: `tests/src/org/froggerpro/ryuheart/red/RedWipeTest.kt`

**Interfaces:**
- Consumes: everything above; `AppModel.run(c, title, cmd)`, `AppModel.launchGui(c, title, cmd)`, `AppModel.rootOk`, `Root.run(cmd)`, `Root.q`, `ProotRuntime.rootfsDir(ctx, c)`
- Produces (all state as Compose `mutableStateOf` / `mutableStateListOf`):
  - `class RedController(private val model: AppModel)` with `val engagements`, `val activeId: MutableState<String?>`, `val openTargetId: MutableState<String?>`, `val chroot: MutableState<Chroot>`;
    `fun active(): Engagement?`; `fun load()`; `fun createEngagement(name: String, scope: List<String>, roe: String)`; `fun editEngagement(id: String, scope: List<String>, roe: String)`; `fun select(id: String)`; `fun addTarget(input: String, parentId: String? = null): String?` (error or null); `fun removeTarget(id: String)`; `fun runTool(target: Target, step: Step, tool: Blue.Tool)`; `fun refreshResults(target: Target)` (suspend-launching); `fun markStep(targetId: String, step: Step, done: Boolean)`; `fun addFinding(targetId: String, severity: Severity, title: String, note: String, evidence: String?)`; `fun outputsFor(target: Target): List<String>`; `fun writeReport(onReady: (shareUri: android.net.Uri?, path: String) -> Unit)`
  - `companion object { fun wipeAll(ctx: Context) }` — `EngagementStore.wipe(ctx)`; for every `Chroot`: delete `<rootfsDir>/root/engagements`; with root also `Root.run("rm -rf " + Root.q(RedPaths.ROOT_HOST))` (best effort, blocking via `runBlocking(Dispatchers.IO)` with 30 s timeout since Burn is synchronous).
  - Behaviour: `runTool` checks `Scope.inScope`; if out of scope it sets `pendingOutOfScope: MutableState<Triple<Target, Step, Blue.Tool>?>` for the UI to confirm, and `confirmRun()` proceeds. Running builds with `RedCommand.build`, calls `model.launchGui` for `tool.gui` else `model.run`, adds a `RunRecord` (skipped under No-Trace) and marks the step done. Every mutation calls `EngagementStore.save(ctx, list, activeId, model.noTraceNow)`.
  - `refreshResults`: list `nmap-*.xml` and `subs.txt` / `live.txt` in the target's host dir (root: `Root.run("ls … ; cat …")`; no root: `File`), parse files not in `parsedFiles` with `NmapXml` / `HostList`, then `mergeServices` / `addSuggestions`. Call it when the target screen opens and when `model.tab` returns to `Tab.QUICK`.
  - `writeReport`: render, write `report-<ts>.md` to the engagement host dir (root: `Root.run` with a here-doc `cat > file <<'EOF'`; no root: `File.writeText`), and for no root return a FileProvider URI (Task 8 adds the provider; until then pass `null`).

- [ ] **Step 1: Write the failing test** (no root needed)

```kotlin
@Test fun wipeAllRemovesProotFoldersAndRecords() {
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    val dir = File(ProotRuntime.rootfsDir(ctx, Chroot.ALPINE), "root/engagements/Lab").apply { mkdirs() }
    File(dir, "x.txt").writeText("x")
    EngagementStore.save(ctx, listOf(EngagementOps.create("Lab", emptyList(), "", 0)), null, noTrace = false)
    RedController.wipeAll(ctx)
    assertFalse(dir.exists()); assertTrue(EngagementStore.load(ctx).first.isEmpty())
}
```

- [ ] **Step 2: Build → fails.**
- [ ] **Step 3: Implement `RedController.kt` and the `AppModel.kt` changes.**
- [ ] **Step 4: Run `RedWipeTest` and the whole suite** (`am instrument -w org.froggerpro.ryuheart.tests/androidx.test.runner.AndroidJUnitRunner`). Expected all `OK`.
- [ ] **Step 5: Commit** — "RyuHeart red: controller, tool runs, result reading and Burn wipe".

---

### Task 7: Board and target screens

**Files:**
- Create: `src/org/froggerpro/ryuheart/red/RedBoard.kt`
- Modify: `src/org/froggerpro/ryuheart/Quick.kt:89` — `Role.RED -> { RedBoard(model) }` and wrap the existing favorites/GUI/recent/variables block that follows in a collapsible "Workspace" section (expanded state in `rememberSaveable`, default collapsed when an engagement exists).
- Modify: `res/values/strings.xml` (all new UI text)

**Interfaces:**
- Consumes: `model.red` (Task 6), `RedSteps` (Task 5), `RoleChrootRow`, `RoleToolCard` (`Roles.kt`)
- Produces: `@Composable fun RedBoard(model: AppModel)` — shows the board, or `TargetScreen` when `model.red.openTargetId` is set (system back closes it via `BackHandler`).

Screens (spec "Board" and "Target screen" sections; mockup C in `frogger-build/.superpowers/brainstorm/redteam-layout.html`):
- **No engagement:** card with name + scope (one entry per line) + RoE fields and "Create engagement".
- **Board:** header (engagement name → menu: switch / new / edit scope), scope summary, `+ Target` (text field + inline error from `addTarget`), `Report` (calls `writeReport`, then Share sheet via `Intent.ACTION_SEND` with the URI or path text); target cards with type icon, monospace value, scope tag (`error` colour when out of scope), summary (`"22 ssh · 80 http · 2 findings"` / `"Not scanned yet"`); tap opens, long-press asks to delete.
- **Target screen:** back row, value + tag, `RoleChrootRow` bound to `model.red.chroot`, step chips with check marks (tap selects, long-press toggles done), `RoleToolCard` list for `RedSteps.tools(type, step)` → `runTool`; "Found" card (services; `webTargetsFor` + `suggested` as "Add as target" chips; No-Trace notice when `hostDir == null`); "Findings" card with add dialog (severity chips, title, note, evidence picked from `outputsFor`).
- Out-of-scope confirm dialog bound to `pendingOutOfScope`.

- [ ] **Step 1: Implement `RedBoard.kt`, the `Quick.kt` change and strings.**
- [ ] **Step 2: Build and run `StringResourcesTest`.** Expected `OK`.
- [ ] **Step 3: Verify on the phone** (FLAG_SECURE blocks screenshots; use the UI tree): install the app, open RyuHeart → Quick → role Red Teamer. Then
  `adb shell uiautomator dump /sdcard/ui.xml && adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"'`
  Expected, in order: "Create engagement" → after creating `Lab` with scope `192.168.1.0/24` and adding `192.168.1.1`: a card showing `192.168.1.1` and the in-scope tag; opening it shows step chips `Recon Scan Access Crack`; tapping a Scan tool opens the Term tab running nmap; returning to Quick shows services in "Found". Adding `10.9.9.9` shows the out-of-scope tag and running a tool on it shows the confirm dialog.
- [ ] **Step 4: Commit** `RedBoard.kt Quick.kt strings.xml` — "RyuHeart red: target board and per-target stepper UI".

---

### Task 8: Launcher icon, FileProvider, standalone manifest, remove KaeruRedTeam

**Files:**
- Modify: `AndroidManifest.xml` — inside `<application>`, between `<!-- red-team-alias:begin -->` and `<!-- red-team-alias:end -->`: `<activity-alias android:name=".RedTeamLauncher" android:exported="true" android:label="@string/red_team_launcher" android:icon="@mipmap/ic_red_team" android:targetActivity=".MainActivity">` with `MAIN`/`LAUNCHER`. Add `<provider android:name="androidx.core.content.FileProvider" android:authorities="org.froggerpro.ryuheart.files" android:exported="false" android:grantUriPermissions="true">` with `meta-data android.support.FILE_PROVIDER_PATHS` → `@xml/red_files` (`<files-path name="proot" path="proot/" />`).
- Create: `res/xml/red_files.xml`; `res/mipmap-anydpi-v26/ic_red_team.xml` + `res/drawable/ic_red_team_foreground.xml` (copy `apps/KaeruRedTeam/res/drawable/ic_launcher_foreground.xml`).
- Modify: `Android.bp` — add `androidx.core_core` to RyuHeart's `static_libs` if not present; in genrule `ryuheart_standalone_manifest` add sed `-e '/red-team-alias:begin/,/red-team-alias:end/d'` and `-e 's/org\.froggerpro\.ryuheart\.files/org.froggerpro.ryuheart.standalone.files/'`.
- Modify: `src/org/froggerpro/ryuheart/MainActivity.kt` (or `AppModel.handleIntent`) — if `intent.component?.className?.endsWith(".RedTeamLauncher") == true`: `model.role.value = Role.RED; model.tab.value = Tab.QUICK` (no `Store.setLastRole`, no OS-mode change). Handle in both `onCreate` and `onNewIntent` (activity is `singleTask`).
- Modify: `red/RedController.kt` — `writeReport` returns `FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)` for no-root reports.
- Modify: `device/nothing/FroggerPro/device.mk:133` — drop `KaeruRedTeam`.
- Delete: `device/nothing/FroggerPro/apps/KaeruRedTeam/` (untracked; `rm -rf` after confirming nothing else references `org.froggerpro.redteam`: `grep -rn "org.froggerpro.redteam\|KaeruRedTeam" device/nothing/FroggerPro --include=*.mk --include=*.bp --include=*.xml --include=*.list`).

- [ ] **Step 1: Make the changes above.**
- [ ] **Step 2: Build both APKs:** `m RyuHeart RyuHeartStandalone RyuHeartTests`. Expected success.
- [ ] **Step 3: Check manifests:**
  `aapt2 dump xmltree $OUT/system_ext/app/RyuHeart/RyuHeart.apk --file AndroidManifest.xml | grep -c RedTeamLauncher` → `1`;
  same on the standalone APK (find it with `find $OUT -name RyuHeartStandalone.apk`) → `0`, and its provider authority is `org.froggerpro.ryuheart.standalone.files`.
- [ ] **Step 4: Verify on the phone:** install; the launcher shows a "Red Team" icon; `adb shell am start -n org.froggerpro.ryuheart/.RedTeamLauncher` then UI dump shows the board; force-stop and launch `org.froggerpro.ryuheart/.MainActivity` → it opens the previously chosen role, not Red Teamer (set another role first).
- [ ] **Step 5: Run the whole test suite.** Expected all `OK`.
- [ ] **Step 6: Commit** RyuHeart files + `device.mk` (the KaeruRedTeam dir was never tracked) — "RyuHeart: Red Team launcher icon, report sharing; drop KaeruRedTeam".

---

### Task 9: Shared scope guard for every role and mode

**Files:**
- Modify: `src/org/froggerpro/ryuheart/red/Scope.kt` — add `fun varsOutOfScope(cmd: String, vars: Map<String, String>, scope: List<String>): List<String>`
- Modify: `src/org/froggerpro/ryuheart/AppModel.kt` — `run(c, title, cmd, scopeChecked: Boolean = false)` and `launchGui(…, scopeChecked: Boolean = false)`: when `!scopeChecked && red.active() != null` and `Scope.varsOutOfScope(cmd, vars, active.scope)` is non-empty, store the call in `pendingScopeRun: MutableState<PendingRun?>` (`data class PendingRun(val c: Chroot, val title: String, val cmd: String, val gui: Boolean, val vars: List<String>)`) instead of running; `confirmScopeRun()` runs it with `scopeChecked = true`; `cancelScopeRun()` clears it. `RedController.runTool` passes `scopeChecked = true` (it has its own confirm).
- Modify: `src/org/froggerpro/ryuheart/MainActivity.kt` (or wherever app-level dialogs live, e.g. next to the existing `pendingShell` dialog) — one confirm dialog for `pendingScopeRun`, text: "<VAR>=<value> is not in the scope of <engagement>. Run anyway?" (strings in `strings.xml`).
- Test: `tests/src/org/froggerpro/ryuheart/red/ScopeTest.kt` (add cases)

**Interfaces:**
- Consumes: `Scope.inScope`, `TargetParse.detect` (Task 1); `RedController.active()` (Task 6)
- Produces: `Scope.varsOutOfScope` — returns the names (in order `TARGET, URL, DOMAIN, ONION`) that the command references (`$NAME` or `${NAME`) and whose value is non-blank and either fails `detect()` or is out of scope. `ONION` values are checked as DOMAIN.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun varGuardFlagsOutOfScopeReferencedVars() =
    assertEquals(listOf("TARGET"), Scope.varsOutOfScope("nmap \"\${TARGET:?}\"", mapOf("TARGET" to "10.9.9.9", "URL" to "http://evil.com"), listOf("192.168.1.0/24")))
@Test fun varGuardIgnoresUnreferencedAndBlank() =
    assertTrue(Scope.varsOutOfScope("whatweb \"\$URL\"", mapOf("TARGET" to "10.9.9.9", "URL" to ""), listOf("192.168.1.0/24")).isEmpty())
@Test fun varGuardPassesInScope() =
    assertTrue(Scope.varsOutOfScope("curl \"\$URL\"", mapOf("URL" to "https://api.example.com"), listOf("example.com")).isEmpty())
```

- [ ] **Step 2: Build → fails.**
- [ ] **Step 3: Implement `varsOutOfScope`, the `AppModel` gate and the dialog.**
- [ ] **Step 4: Run `ScopeTest` and the whole suite.** Expected all `OK`.
- [ ] **Step 5: Verify on the phone:** with engagement `Lab` (scope `192.168.1.0/24`) active, switch role to Network Analyst, set `$TARGET` to `10.9.9.9`, run "Service scan" → the confirm dialog appears (UI dump shows its text); Cancel → no new terminal tab. Set `$TARGET` to `192.168.1.1` → runs without asking.
- [ ] **Step 6: Commit** — "RyuHeart: engagement scope guards tools from every role".

---

### Task 10: End-to-end check on the phone

- [ ] **Step 1: With root** (ROM phone): create engagement, add the phone's own Wi-Fi gateway as IP target, run "Top ports" in Kali, return to Quick: Found lists services; add a finding with evidence from the nmap `.txt`; tap Report → share sheet opens; file exists: `adb shell su -c 'ls /data/media/0/Download/RyuHeart/engagements/*/'`.
- [ ] **Step 2: No-Trace:** turn No-Trace on, add a target, force-stop RyuHeart, reopen → that target is gone; outputs from that period are under `/tmp/kaeru-red` in the chroot, not in Download.
- [ ] **Step 2b: Shared scope:** from the Web Pentester role, set `$URL` to an out-of-scope site and run Fingerprint → confirm dialog.
- [ ] **Step 3: Burn:** run Burn from RyuHeart's security settings; afterwards the board shows "Create engagement" and the Download engagements folder is gone.
- [ ] **Step 4: Report results to the user** (what passed, anything that didn't), then ask whether to restore the ROM copy (`pm uninstall-system-updates`) or keep the /data update until the next ROM build.
