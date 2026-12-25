"""Inspect generated Android CI artifacts without installing an APK."""
import json
import os
from pathlib import Path
import subprocess
from xml.etree import ElementTree as ET
from zipfile import ZipFile

APK = Path("app/build/outputs/apk")
A = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "local.z30.assistant"
REPORT = Path("app/build/reports/z30")
PERMISSIONS = {
    "INTERNET", "ACCESS_NETWORK_STATE", "CHANGE_NETWORK_STATE",
    "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_CONNECTED_DEVICE",
    "POST_NOTIFICATIONS", "RECORD_AUDIO",
}
FORBIDDEN = {
    "CAMERA", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE",
    "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION",
    "SCHEDULE_EXACT_ALARM", "USE_EXACT_ALARM",
}


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def verify_apk(flavor):
    files = list((APK / flavor / "debug").glob("*.apk"))
    require(len(files) == 1, f"{flavor}: expected one debug APK, found {files}")
    apk = files[0]
    analyzer = Path(os.environ["ANDROID_HOME"]) / "cmdline-tools/latest/bin/apkanalyzer"
    manifest = subprocess.check_output([str(analyzer), "manifest", "print", str(apk)])
    REPORT.mkdir(parents=True, exist_ok=True)
    (REPORT / f"{flavor}-manifest.xml").write_bytes(manifest)
    root = ET.fromstring(manifest)
    real = flavor == "real"
    expected = PACKAGE if real else PACKAGE + ".mock"
    require(root.get("package") == expected, f"{flavor}: incorrect application ID")
    permissions = {node.get(A+"name", "").removeprefix("android.permission.")
                   for node in root if node.tag.startswith("uses-permission")}
    require(not permissions & FORBIDDEN, f"{flavor}: unexpected permissions {permissions & FORBIDDEN}")
    require(permissions & PERMISSIONS == (PERMISSIONS if real else set()),
            f"{flavor}: incorrect permission separation {permissions}")
    for tag, name in (("service", "TransferService"), ("receiver", "TransferAction")):
        components = [node for node in root.findall("application/"+tag)
                      if node.get(A+"name", "").endswith(".transfer."+name)]
        require(len(components) == int(real), f"{flavor}: unexpected {name} registration")
        if real:
            require(components[0].get(A+"exported") == "false", f"{name} must be private")
    if real:
        optional = {node.get(A+"name") for node in root.findall("uses-feature")
                    if node.get(A+"required") == "false"}
        require({"android.hardware.usb.host", "android.hardware.microphone"} <= optional,
                "USB host and microphone must remain optional")
    with ZipFile(apk) as archive:
        for license_name in ("Apache-2.0.txt", "GPUImage.txt"):
            entry = "assets/licenses/" + license_name
            require(archive.read(entry) == (Path("app/src/main") / entry).read_bytes(),
                    f"{flavor}: missing or changed license {entry}")


def verify_evidence():
    for flavor in ("Mock", "Real"):
        root = Path(f"app/build/test-results/test{flavor}DebugUnitTest")
        cases = [case for report in root.glob("TEST-*.xml") for case in ET.parse(report).iter("testcase")]
        require(not any(c.find("failure") is not None or c.find("error") is not None for c in cases),
                f"{flavor}: JVM failures")
        passed = {c.get("classname", "").split(".")[-1] for c in cases if c.find("skipped") is None}
        required = {"FrameVectorTest", "TransferRecoveryTest", "ColorMathTest", "ProgramTest",
                    "PairResolverTest", "QueuePolicyTest", "ExportQueueTest",
                    "RemoteWorkflowTest" if flavor == "Mock" else "RealBindingsTest"}
        if flavor == "Mock":
            required.add("QueueRunnerTest")
        require(required <= passed, f"{flavor}: missing passing JVM classes {required - passed}")
    schemas = list(Path("app/schemas").rglob("local.z30.assistant.data.AppDb/1.json"))
    require(schemas, "Room AppDb v1 schema missing")
    for schema in schemas:
        db = json.loads(schema.read_text())["database"]
        tables = {entry["tableName"] for entry in db["entities"]}
        require(db["version"] == 1 and tables == {"ratings", "media", "tasks"}, f"Invalid schema {schema}")
    require(any((APK / "androidTest/mock/debug").glob("*.apk")), "Missing mock instrumentation APK")


if __name__ == "__main__":
    import sys
    if sys.argv[1:] == ["apk"]:
        for variant in ("mock", "real"):
            verify_apk(variant)
    elif sys.argv[1:] == ["evidence"]:
        verify_evidence()
    else:
        raise SystemExit("Expected apk or evidence")
