# 360 Viewer for IVICAR

360 Viewer is an independent desktop app for inspecting IVICAR vehicle models. It opens BIN files, IVICAR TAR.GZ packages and OBJ meshes. Inspect doors, lights, wheels and materials, or preview a vehicle against a local four-camera recording. The interface supports English and Russian.

[Quick start](docs/quick-start.md) · [Four-camera setup](docs/cameras.md)

## Download

**[Download the universal JAR](https://github.com/KostyaSha/ivicar-360-viewer/releases/latest/download/360-Viewer.jar)** if you have a desktop installation of Java 21. Run the following command in the download folder.

```sh
java -jar 360-Viewer.jar
```

The same file includes graphics libraries for Windows x64, macOS (Intel and Apple Silicon) and Linux (x64 and ARM64, X11). To open a model directly, use `java -jar 360-Viewer.jar --model=/path/to/vehicle.bin`.

The [native packages](https://github.com/KostyaSha/ivicar-360-viewer/releases/latest) include their own Java runtime. All downloads start with an empty model library.

| Platform | Installation |
| --- | --- |
| Windows x64 | Run the MSI installer, or extract the entire portable ZIP and open `360 Viewer.exe` inside the folder. |
| Mac with Apple Silicon | Open the `macos-arm64.dmg` image and drag **360 Viewer** to **Applications**. |
| Mac with Intel | Open the `macos-x64.dmg` image and drag **360 Viewer** to **Applications**. |

These builds have no publisher certificate or Apple notarization. Windows or macOS may display a security warning. Each release includes `SHA256SUMS.txt` for verifying downloads.

## Run from source

Install a JDK 21 distribution and run the Gradle wrapper from the project root. The first build downloads Gradle and the project dependencies.

```sh
./gradlew :desktopApp:run
```

On Windows, open PowerShell in the folder containing `gradlew.bat` and run

```powershell
.\gradlew.bat :desktopApp:run
```

The renderer uses Metal on macOS and OpenGL on Windows and Linux/X11. The desktop interface and GPU rendering have been tested on Apple Silicon. Rendering on Windows and Linux still needs verification on a desktop with OpenGL support.

The first launch starts with an empty library. Choose **Open file…** to load a local file, or **Models → Add folder…** to scan a folder for BIN and OBJ files. You can also pass an absolute path on startup.

```sh
./gradlew :desktopApp:run --args="--model=/path/to/vehicle.bin"
```

The studio renderer uses built-in shaders. The repository contains no vehicle models, camera frames or firmware libraries.

## Inspect a vehicle

- Drag to rotate and scroll to zoom. Use **Front**, **Side**, **Rear**, **Top** or **3D** to reset the view.
- Use **Parts** to move supported panels, steer the wheels and switch lights. The available controls depend on the selected model.
- **Interior** and **Engine bay** use approximate views based on the model bounds. These views require geometry in the source file.
- **EN / RU** switches languages immediately and remembers your choice. Search, camera position, panel states and calibration points stay in place.

OBJ import assumes Y-up coordinates, triangulates faces and recognizes groups such as `door_front_left`, `hood` and `trunk`. It currently uses one material and ignores MTL files. For BIN files, keep companion textures with the model.

## Optional public catalog

Choose **Catalog → Refresh** to fetch the list from IVICAR and the supplemental Altair571 index. Click a model to download its archive. Network access is optional after building. Local files work offline.

The command-line helper uses the same catalog and library. List published IDs first, then request the IDs you want. The example uses one catalog entry.

```sh
./tools/download-models.sh --list
./tools/download-models.sh 160100
./gradlew :desktopApp:run --args="--model=160100"
```

Use `--refresh` to replace the cached list. The equivalent Gradle task is `./gradlew :desktopApp:downloadModels --args="--list"`. The helper checks IDs against the catalog and validates downloaded packages before caching them. Existing archives are reused.

The catalog, language setting and downloaded archives live under `~/Library/Application Support/360 Viewer/` on macOS and `~/.viewer360/` elsewhere. Archives go into the `models/` subfolder. Third-party providers control availability and usage terms. Keep downloaded content outside the repository.

## Export BIN

**Export BIN… → Current model…** writes a new folder containing the BIN and available textures. For a separate trunk lid with a missing hinge, the viewer estimates its axis and attachments. Inspect the result with **Open BIN**. **Entire library…** processes local files and cached archives and writes a localized `report.tsv`. Preview paint, lights and camera settings are temporary. OBJ export is unsupported.

## Optional four-camera view

See [local camera assets](docs/cameras.md) to enable **360° view**, seam profiles, exposure balancing and calibration. This mode uses recorded NV21 frames.

## Build and test

```sh
./gradlew :shared:jvmTest :renderer-bgfx-jvm:test :desktopApp:test
./gradlew :desktopApp:universalJar
./gradlew :desktopApp:createDistributable
```

The standalone JAR goes into `desktopApp/build/libs/360-Viewer.jar`.

The desktop application goes into `desktopApp/build/compose/binaries/main/app/`. Add `-Pgpu=true` to the test command on a desktop with GPU access. Tests generate their own small geometry. Camera tests use a configured local pack. The separate `-Plive=true` option requests a real catalog refresh and one temporary model download.

The `shared` module reads and writes the binary format. `renderer-bgfx-jvm` handles GPU rendering via LWJGL and bgfx. `desktopApp` contains the Compose UI, file import, catalog and export.

## Publish a release

Push a new tag in the form `v1.2.3` to run the [release workflow](.github/workflows/release.yml). It uses the tag as the package version and publishes the universal JAR, installers, portable archive and checksums after all three builds pass. A manual run on a branch builds test packages without publishing a release.
