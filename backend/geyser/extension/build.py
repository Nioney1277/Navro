from pathlib import Path
import argparse
import hashlib
import json
import shutil
import subprocess
import zipfile

root = Path(__file__).resolve().parent
parser = argparse.ArgumentParser(description="Build NavroBridge for Geyser 2.12.1 build 1305 with Java 21")
parser.add_argument("--geyser-jar", required=True, type=Path)
args = parser.parse_args()
backend = args.geyser_jar.resolve()
if not backend.is_file():
    parser.error("Geyser JAR not found: " + str(backend))
build = root / "build"
classes = build / "classes"
shutil.rmtree(classes, ignore_errors=True)
classes.mkdir(parents=True)
sources = sorted((root / "src/main/java").rglob("*.java"))
subprocess.run(["javac", "-J-XX:ActiveProcessorCount=2", "--release", "21", "-proc:none", "-cp", str(backend), "-d", str(classes), *map(str, sources)], check=True)
jar = build / "NavroGeyserBridge.jar"
with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as archive:
    for base in [classes, root / "src/main/resources"]:
        for path in sorted(base.rglob("*")):
            if path.is_file():
                archive.write(path, path.relative_to(base))
with zipfile.ZipFile(jar) as archive:
    assert "extension.yml" in archive.namelist()
    assert "ac/navro/bridge/geyser/NavroBridgeExtension.class" in archive.namelist()
    assert not any(name.startswith(("org/", "io/")) for name in archive.namelist())
result = {"jar": str(jar), "sha256": hashlib.sha256(jar.read_bytes()).hexdigest(), "geyserSha256": hashlib.sha256(backend.read_bytes()).hexdigest()}
(build / "validation.json").write_text(json.dumps(result, indent=2) + "\n")
print(json.dumps(result, indent=2))
