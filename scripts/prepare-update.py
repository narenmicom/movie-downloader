"""Prepare signed GitHub Release assets without publishing them."""

import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import zipfile

root = Path(__file__).resolve().parents[1]
config = root / "shared/src/commonMain/resources/family-releases.properties"
settings = dict(line.split("=", 1) for line in config.read_text().splitlines() if "=" in line)
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("installer", type=Path, help="Gradle-built APK or MSI")
args = parser.parse_args()
source = args.installer.resolve()
key = Path(os.environ.get("FAMILY_UPDATE_KEY", "~/.config/family-movies/update-signing.pem")).expanduser()
if not key.is_file():
    parser.error("Set FAMILY_UPDATE_KEY to the private update key.")
public = subprocess.check_output(["openssl", "pkey", "-in", key, "-pubout", "-outform", "DER"])
if base64.b64encode(public).decode() != settings["key"]:
    parser.error("Signing key does not match the public key bundled with the apps.")

ext = source.suffix.lower().lstrip(".")
if ext == "apk":
    platform = "android"
    metadata = json.loads(source.with_name("output-metadata.json").read_text())
    if metadata["applicationId"] != "house.movies" or not any(
        item["outputFile"] == source.name and item["versionName"] == settings["androidVersion"]
        and item["versionCode"] == int(settings["androidCode"]) for item in metadata["elements"]
    ):
        parser.error("APK metadata does not match the configured app version.")
    with zipfile.ZipFile(source) as apk:
        if apk.read(config.name) != config.read_bytes():
            parser.error("Rebuild the APK with the current update configuration.")
elif ext == "msi" and source.name.replace(" ", "") == f"FamilyMovies-{settings['windowsVersion']}.msi":
    platform = "windows"
    with source.open("rb") as msi:
        if msi.read(8) != bytes.fromhex("d0cf11e0a1b11ae1"):
            parser.error("Expected a Windows Installer package.")
else:
    parser.error("Use a Gradle APK or the versioned FamilyMovies MSI from the Windows build.")

version = settings[platform + "Version"]
tag = f"{platform}-v{version}"
out = root / "build/updates" / tag
out.mkdir(parents=True, exist_ok=True)
target = out / f"FamilyMovies-{version}.{ext}"
shutil.copyfile(source, target)
checksum = hashlib.sha256()
with subprocess.Popen(
    ["openssl", "dgst", "-sha256", "-sign", key],
    stdin=subprocess.PIPE, stdout=subprocess.PIPE,
) as signer:
    signer.stdin.write(f"family-movies/{ext}/{version}\n".encode())
    with target.open("rb") as binary:
        for chunk in iter(lambda: binary.read(65536), b""):
            checksum.update(chunk)
            signer.stdin.write(chunk)
    signature, _ = signer.communicate()
    if signer.returncode or not signature:
        raise SystemExit("Update signing failed.")
target.with_suffix(target.suffix + ".sig").write_bytes(base64.b64encode(signature))
(out / "SHA256SUMS.txt").write_text(f"{checksum.hexdigest()}  {target.name}\n")
print(f"Prepared {tag} in {out}")
