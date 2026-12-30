"""Exercise the published launchers from a separate working directory."""
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
from zipfile import ZipFile


def check_layout(archive):
    with ZipFile(archive) as package:
        entries = {item.filename for item in package.infolist() if not item.is_dir()}
        with ZipFile(io.BytesIO(package.read("360-Viewer/360-Viewer.jar"))) as launcher:
            manifest = launcher.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
        classpath = next(line for line in manifest.splitlines() if line.startswith("Class-Path: "))
        libraries = classpath.split()[1:]
        assert libraries and all(p.startswith("lib/") and p.endswith(".jar") for p in libraries)
        expected = ["360-Viewer.sh", "360-Viewer.bat", "README.txt", "360-Viewer.jar", *libraries]
        assert entries == {"360-Viewer/" + name for name in expected}
        assert package.getinfo("360-Viewer/360-Viewer.sh").external_attr >> 16 & 0o111
        for platform in ("windows", "linux", "linux-arm64", "macos", "macos-arm64"):
            for name in ("lwjgl", "lwjgl-glfw", "lwjgl-bgfx"):
                assert any(p.startswith(f"lib/{name}-") and p.endswith(f"-natives-{platform}.jar")
                           and p.removeprefix(f"lib/{name}-")[0].isdigit() for p in libraries)
        with ZipFile(io.BytesIO(package.read(next(p for p in entries if "/skiko-awt-runtime-macos-" in p)))) as skiko:
            for arch in ("x64", "arm64"):
                assert f"libskiko-macos-{arch}.dylib" in skiko.namelist()


def launch(archive, work):
    app = work / "360-Viewer"
    # This file is created outside the package. Its relative path and the
    # installation path both contain spaces, exercising argument forwarding.
    (work / "sample car.obj").write_text("v 0 0 0\nv 1 0 0\nv 0 1 0\ng body\nf 1 2 3\n")
    if os.name == "nt":
        with ZipFile(archive) as package:
            package.extractall(work)
        command = r'cmd.exe /d /s /c ""360-Viewer\360-Viewer.bat" "--model=sample car.obj""'
    else:
        subprocess.run(["unzip", "-q", archive, "-d", work], check=True)
        command = [app / "360-Viewer.sh", "--model=sample car.obj"]

    env = dict(os.environ, CI="true", VIEWER360_ASSETS=str(work / "empty"),
               JAVA_TOOL_OPTIONS="-Dviewer360.storage=test-library -Xlog:class+load=info:file=loaded.log")
    process = subprocess.Popen(command, cwd=work, env=env)
    try:
        # The OBJ reader creates parts only after the UI opens the specified file.
        log = work / "loaded.log"
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError(f"Viewer exited with code {process.returncode}")
            if log.is_file() and b"io.viewer360.desktop.ObjMeshPart source:" in log.read_bytes():
                print("Launcher opened the test model.")
                return
            time.sleep(0.5)
        raise TimeoutError("The viewer did not open the test model")
    finally:
        if process.poll() is None:
            if os.name == "nt":
                subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], check=True)
            else:
                process.terminate()
            process.wait(timeout=15)


if __name__ == "__main__":
    archive = Path(sys.argv[1]).resolve()
    check_layout(archive)
    with tempfile.TemporaryDirectory(prefix="viewer test ") as directory:
        launch(archive, Path(directory))
