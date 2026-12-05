"""Provision the same verified Gradle version as the Cozy production client."""
import hashlib
import os
from pathlib import Path
import subprocess
import zipfile

def main():
    temp = Path(os.environ["RUNNER_TEMP"])
    install = temp / "sol-client-gradle"
    binary = install / "gradle-8.12.1" / "bin" / "gradle.bat"
    if not binary.is_file():
        download = temp / "sol-client-gradle-8.12.1.zip"
        subprocess.run(["curl.exe", "--fail", "--location", "--retry", "3", "--silent", "--show-error",
                        "https://services.gradle.org/distributions/gradle-8.12.1-bin.zip",
                        "--output", str(download)], check=True, timeout=120)
        with download.open("rb") as archive:
            actual = hashlib.file_digest(archive, "sha256").hexdigest()
        if actual != "8d97a97984f6cbd2b85fe4c60a743440a347544bf18818048e611f5288d46c94":
            raise RuntimeError("Production client Gradle archive checksum mismatch")
        with zipfile.ZipFile(download) as archive:
            archive.extractall(install)
        download.unlink()
    if not binary.is_file():
        raise RuntimeError("Production client Gradle executable is missing")
    with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as env:
        env.write("SOL_PROD_GRADLE=" + str(binary) + "\n")

if __name__ == "__main__":
    main()
