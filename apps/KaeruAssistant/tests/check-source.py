#!/usr/bin/env python3
"""Non-building release checks for the Assistant package and optional services."""
from pathlib import Path
from xml.etree import ElementTree as ET
import re

app = Path(__file__).resolve().parents[1]
android = "{http://schemas.android.com/apk/res/android}"
manifest = ET.parse(app / "AndroidManifest.xml")
application = manifest.find("application")
assert application.get(android + "allowBackup") == "false"
assert application.get(android + "networkSecurityConfig") == "@xml/network_security_config"
assert (app / "res/xml/network_security_config.xml").is_file()
assert 'cleartextTrafficPermitted="false"' in (app / "res/xml/network_security_config.xml").read_text()
assert any(p.get(android + "name") == "android.permission.INTERNET"
           for p in manifest.findall("uses-permission"))
sources = "\n".join(f.read_text() for f in (app / "src").rglob("*.kt"))
for component in application:
    name = component.get(android + "name").lstrip(".")
    if name == "org.froggerpro.common.KaeruAccessProvider":
        assert component.get(android + "permission") == "android.permission.INTERACT_ACROSS_USERS_FULL"
        continue
    assert re.search(r"\bclass\s+" + re.escape(name) + r"\b", sources), name
    if component.get(android + "exported") == "true":
        assert name in ("MainActivity", "AssistantTile"), name
        if name == "AssistantTile":
            assert component.get(android + "permission") == "android.permission.BIND_QUICK_SETTINGS_TILE"
strings = {s.get("name") for s in ET.parse(app / "res/values/strings.xml").findall("string")}
assert set(re.findall(r"\bR\.string\.(\w+)", sources)) <= strings
for f in (app / "res").rglob("*.xml"):
    ET.parse(f)
offline = next((app / "src").rglob("OfflineModel.kt")).read_text()
assert "KaeruRoot" not in offline and "ProcessBuilder" in offline and "http" not in offline
assert "org.lineageos." not in sources
assert "BIOMETRIC_STRONG" in sources and "BIOMETRIC_WEAK" not in sources
manifest_text = (app / "AndroidManifest.xml").read_text()
assert "android.permission.SYSTEM_ALERT_WINDOW" not in manifest_text
assert "android.permission.QUERY_ALL_PACKAGES" not in manifest_text
assert "preferredDisplayModeId" not in sources and "peak_refresh_rate" not in sources
library = next((app / "src").rglob("ModelLibrary.kt")).read_text()
assert re.findall(r"https?://[^/\"]+", library) == ["https://huggingface.co"] * 2 and "/resolve/main/" not in library
assert "claude.ai" not in sources and "anthropic.com" not in sources
print("PASS Assistant component, resource and isolation declarations")
assert '@mipmap/ic_kaeru_assistant' in manifest_text
assert (app / 'res/mipmap-anydpi-v26/ic_kaeru_assistant.xml').is_file()
assert (app / 'res/drawable/assistant_mark.xml').is_file()
assert all(f'MAGIC_V{i} -> "KAU{i}"' in sources for i in range(1, 4))
assert 'OfflineModel.requestBytes(prompt)' in sources
assert 'request(question).toByteArray().size' in offline
assert 'check(erase || !stale())' in sources
assert 'drafts[mode] = draft to file' in sources
assert 'require(size == model.length && sha.digest()' in sources
print("PASS Assistant static backup, history, model and composer checks")
