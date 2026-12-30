#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Read-only checks for literal Soong inputs and Kaeru package isolation. No build tools."""
import json
import re
from pathlib import Path
import xml.etree.ElementTree as ET

APPS = Path(__file__).resolve().parents[1] / "apps"
ANDROID = "{http://schemas.android.com/apk/res/android}"
names = {}
dependencies = set()
paths = 0
xml_count = 0
errors = []


def check(ok, path, message):
    if not ok:
        errors.append(f"{path.relative_to(APPS)}: {message}")


def standalone_text(bp, text):
    # Model only the substitutions in the suite's manifest rules. Never execute shell input.
    command = bp.split("cmd:", 1)[1].split("$(in)", 1)[0]
    parts = re.findall(r'"(?:[^"\\]|\\.)*"', command)
    for expr in re.findall(r"-e '([^']+)'", "".join(json.loads(x) for x in parts)):
        if expr.startswith("/"):
            first, last = expr[1:-2].split("/,/")
            text = re.sub(r"(?m)^[^\n]*" + re.escape(first)
                          + r"[\s\S]*?" + re.escape(last) + r"[^\n]*$", "", text)
        else:
            once = expr.startswith("0,/<application/")
            pattern, replacement, flags = expr.split("|")[1:]
            text = re.sub(pattern, lambda _: replacement, text, count=1 if once else 0)
    return text


bps = sorted(APPS.rglob("Android.bp"))
for bp in bps:
    text = re.sub(r"^\s*//.*", "", bp.read_text(), flags=re.M)
    for name in re.findall(r'^    name: "([^"]+)"', text, re.M):
        check(name not in names, bp, f"duplicate module {name}")
        names[name] = bp
    inputs = (r"srcs|src|device_common_srcs|manifest|additional_manifests|asset_dirs|resource_dirs|"
              r"proguard_flags_files|jars|baseline_filename|local_include_dirs")
    modules = (r"static_libs|libs|jni_libs|defaults|plugins|required|tools|uses_libs|"
               r"optional_uses_libs|header_libs|instrumentation_for|flags_packages")
    for value in re.findall(r'\b(?:' + modules + r'):\s*(\[[^\]]*\]|"[^"]*")', text):
        dependencies.update(re.findall(r'"([^"]+)"', value))
    for value in re.findall(r'\b(?:' + inputs + r'):\s*(\[[^\]]*\]|"[^"]*")', text):
        for item in re.findall(r'"([^"]+)"', value):
            if item.startswith(":"):
                dependencies.add(item[1:])
                continue
            paths += 1
            check(any(p.exists() for p in bp.parent.glob(item)), bp, f"missing {item}")

# Prior product metadata is optional. Never generate or refresh it here.
root = APPS.parents[3]
info = root / "out/target/product/FroggerPro/module-info.json"
if info.exists():
    with info.open() as stream:
        known = {line.split('"')[1] for line in stream if line.startswith('  "') and line.endswith(': {\n')}
    # Filegroups, namespaced libraries and generated flags can be absent from module-info.
    source_paths = {
        "protolog-impl": "frameworks/base/core/java",
        "com_android_launcher3_flags": "packages/apps/Launcher3/aconfig",
        "mediaprovider_flags": "packages/providers/MediaProvider",
        "uilatencystats_flags": "frameworks/base/services/core/java/com/android/server/uilatencystats",
    }
    for dep in sorted(dependencies - names.keys() - known):
        folder, name = (dep[2:].split(":", 1) if dep.startswith("//")
                        else (source_paths.get(dep), dep))
        if folder and any(re.search(r'\bname:\s*"' + re.escape(name) + '"', bp.read_text())
                          for bp in (root / folder).rglob("Android.bp")):
            continue
        flags = root / "out/soong/.intermediates/frameworks/base" / dep / "aconfig-cache.pb.rsp"
        if flags.is_file():
            files = re.findall(r"--declarations (\S+)", flags.read_text())
            if files and all((root / path).is_file() for path in files):
                continue
        errors.append(f"Review dependency absent from cached module index and fallbacks: {dep}")
    print(f"Checked {len(dependencies)} dependency names against source and cached module index")
else:
    print("SKIP dependency index (no prior FroggerPro module-info.json)")

for f in APPS.rglob("*.xml"):
    if "res" in f.parts or f.name.startswith("AndroidManifest"):
        ET.parse(f)
        xml_count += 1

authorities = set()
variants = 0
for bp in APPS.glob("*/Android.bp"):
    source = bp.read_text()
    if "standalone_manifest" not in source:
        continue
    folder = bp.parent
    original = (folder / "AndroidManifest.xml").read_text()
    for variant, raw in [("rom", original), ("standalone", standalone_text(source, original))]:
        variants += 1
        doc = ET.fromstring(raw)
        pkg = doc.get("package")
        if variant == "standalone":
            pkg = re.search(r'package_name: "([^"]+)"', source)[1]
        bridge = {n.get(ANDROID + "name") for n in doc.findall("uses-permission")
                  if n.get(ANDROID + "name", "").endswith(".KAERU_BRIDGE")}
        want = "org.froggerpro." + ("ryuheart.standalone" if variant == "standalone" else "permission") + ".KAERU_BRIDGE"
        check(bridge <= {want}, bp, f"{pkg} asks for the other flavour's bridge permission")
        app = doc.find("application")
        check(app.get(ANDROID + "allowBackup") == "false", bp, f"{pkg} backup enabled")
        check(app.get(ANDROID + "debuggable") != "true", bp, f"{pkg} debuggable")
        for node in app:
            if node.find("intent-filter") is not None:
                check(ANDROID + "exported" in node.attrib, bp, f"{pkg} missing exported")
        for provider in app.findall("provider"):
            auth = provider.get(ANDROID + "authorities")
            if auth == "@string/authority":
                res = ET.parse(folder / "res/values/dictionary-pack.xml")
                auth = res.find("string[@name='authority']").text
            check(auth.startswith(pkg + "."), bp, f"{pkg} unexpected authority {auth}")
            check(auth not in authorities, bp, f"duplicate authority {auth}")
            authorities.add(auth)
            if provider.get(ANDROID + "exported") == "true":
                check(provider.get(ANDROID + "permission"), bp, f"unguarded provider {auth}")
        if folder.name == "KaeruKeyboard":
            path = f"variants/{variant}/KeyboardVariant.java"
            check(path in source, bp, f"missing {path}")
            check(f'PACKAGE = "{pkg}"' in (folder / path).read_text(), bp, f"{variant} namespace")
            check(pkg + ".dictionarypack" in authorities, bp, f"{variant} dictionary")
            check(any(p.get(ANDROID + "name") == pkg + ".HIDE_SOFT_INPUT" and
                      p.get(ANDROID + "protectionLevel") == "signature"
                      for p in doc.findall("permission")), bp, f"{variant} IME permission")
        if folder.name == "RyuHeart":
            for component in app.iter():
                xml = component.get(ANDROID + "resource", "")
                if xml.startswith("@xml/"):
                    check((folder / "res" / (xml[1:] + ".xml")).is_file(), bp, xml)
launcher = ET.parse(APPS / "KaeruLauncher/standalone/AndroidManifest.xml")
check(any(n.get(ANDROID + "name") == "org.froggerpro.ryuheart.standalone.KAERU_BRIDGE"
          for n in launcher.findall("uses-permission")), APPS / "KaeruLauncher/Android.bp", "standalone launcher bridge")
if errors:
    raise SystemExit("\n".join(errors))
print(f"PASS {len(bps)} Blueprint files, {paths} literal inputs, {xml_count} XML files, {variants} app variants")
