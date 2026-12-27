import hashlib
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from zipfile import ZipFile

apk = Path(sys.argv[1])
info = Path(sys.argv[2]).read_text()
cert = Path(sys.argv[3]).read_text()
expected_version = sys.argv[4]
resources_path = Path(sys.argv[5])
dex_path = Path(sys.argv[6])
android = "{http://schemas.android.com/apk/res/android}"

package, code, name = re.search(
    r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", info
).groups()
assert package == "com.microphone.app", package
assert name == expected_version, (name, expected_version)

manifest_path = Path(sys.argv[2]).with_name("manifest.xml")
manifest = ET.parse(manifest_path).getroot()
sdk = manifest.find("uses-sdk")
assert sdk is not None
for attr, expected in [("minSdkVersion", 26), ("targetSdkVersion", 36)]:
    actual = sdk.attrib[android + attr]
    assert re.fullmatch(str(expected) + r"(?:\.0)?", actual), (attr, actual)

permissions = {
    node.attrib[android + "name"]: node.attrib.get(android + "maxSdkVersion")
    for node in manifest.findall("uses-permission")
}
allowed = {
    "android.permission.RECORD_AUDIO",
    "android.permission.MODIFY_AUDIO_SETTINGS",
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.WAKE_LOCK",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "com.microphone.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
assert set(permissions) <= allowed, sorted(set(permissions) - allowed)
for required in [
    "android.permission.RECORD_AUDIO",
    "android.permission.INTERNET",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.REQUEST_INSTALL_PACKAGES",
]:
    assert required in permissions, required
assert permissions["android.permission.WRITE_EXTERNAL_STORAGE"] == "28"
assert "android.permission.MANAGE_EXTERNAL_STORAGE" not in permissions

application = manifest.find("application")
assert application is not None
assert application.attrib.get(android + "usesCleartextTraffic") == "false"
assert application.attrib.get(android + "allowBackup") == "false"
assert application.attrib.get(android + "networkSecurityConfig") is not None
assert application.attrib.get(android + "name", "").endswith("MicrophoneApp")

services = {
    node.attrib.get(android + "name", "").split(".")[-1]: node
    for node in application.findall("service")
}
for service_name in ["RecordingService", "ExportService", "UpdateDownloadService", "UpdateJobService"]:
    assert service_name in services, service_name
assert services["RecordingService"].attrib[android + "exported"] == "false"
assert services["ExportService"].attrib[android + "exported"] == "false"
assert services["UpdateDownloadService"].attrib[android + "exported"] == "false"
assert services["UpdateJobService"].attrib[android + "permission"] == "android.permission.BIND_JOB_SERVICE"
assert services["UpdateJobService"].attrib[android + "exported"] == "true"

assert any(
    node.attrib.get(android + "name", "").endswith("UpdateInstallReceiver")
    for node in application.findall("receiver")
)

fingerprint = re.search(r"certificate SHA-256 digest: ([a-f0-9]{64})", cert)[1]
expected_fp = Path(".github/signing.sha256").read_text().strip()
assert fingerprint == expected_fp, (fingerprint, expected_fp)
assert Path("app/build/outputs/mapping/release/mapping.txt").stat().st_size > 0

resources = resources_path.read_text(errors="replace")
for locale in ("ru", "tg", "en"):
    assert re.search(r"\(" + locale + r"\)", resources), locale

dex_text = dex_path.read_text(errors="replace")
defined_classes = set()
for line in dex_text.splitlines():
    match = re.match(r"^\s*C\s+\S+\s+\d+\s+\d+\s+\d+\s+(\S+)\s*$", line)
    if match:
        defined_classes.add(match.group(1))

required_classes = [
    "androidx.room.RoomDatabase",
    "com.microphone.app.data.MicDatabase",
    "com.microphone.app.data.MicDatabase_Impl",
    "com.microphone.app.data.ProjectDao",
    "com.microphone.app.data.ProjectDao_Impl",
    "androidx.work.WorkManager",
    "androidx.work.CoroutineWorker",
    "com.microphone.app.updates.UpdateCheckWorker",
    "com.microphone.app.updates.UpdateInfo",
    "com.microphone.app.audio.dsp.EchoReverbEngine",
    "com.microphone.app.audio.dsp.VoiceProcessor",
    "com.microphone.app.audio.dsp.ProceduralAmbient",
]
missing_classes = [name for name in required_classes if name not in defined_classes]
assert not missing_classes, ("missing R8 classes", missing_classes)

with ZipFile(apk) as archive:
    names = archive.namelist()
    assert not any(name.endswith((".p12", ".jks", ".session", ".env")) for name in names)
    assert not any("Full-Source-PRIVATE" in name for name in names)
    raw_audio = [n for n in names if n.startswith("res/raw/")]
    print(f"Bundled raw nature audio files: {len(raw_audio)}")

notes = json.loads(Path("changelog.json").read_text(encoding="utf-8"))
for language in ("ru", "tg", "en"):
    assert notes.get(language, "").strip(), language

update = {
    "packageName": package,
    "versionName": name,
    "versionCode": int(code),
    "minSdk": 26,
    "targetSdk": 36,
    "size": apk.stat().st_size,
    "apkUrl": f"https://github.com/UMEDJON12/microphone-updates/releases/download/v{name}/Microphone-{name}.apk",
    "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
    "certificateSha256": fingerprint,
    "changelog": notes["ru"],
    "changelogs": notes,
}
assert update["versionName"] == expected_version
Path("update.json").write_text(json.dumps(update, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

print(f"Certificate SHA-256: {fingerprint}")
print(f"APK size: {apk.stat().st_size / (1024 * 1024):.2f} MB")
print("Post-R8 verified: ru/tg/en locales, Room, WorkManager, DSP engine, permissions and signature.")
