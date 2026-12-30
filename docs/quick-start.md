# Open your first IVICAR model in 360 Viewer

Install a desktop JDK 21 and [download the ZIP](../README.md#download). Extract the entire archive and open the `360-Viewer` folder. Keep `lib/` next to `360-Viewer.jar`.

- On Windows, double-click `360-Viewer.bat`.
- On macOS or Linux, open a terminal in this folder and run `./360-Viewer.sh`.
- On any platform, you can also run `java -jar 360-Viewer.jar`.

To [run from source](../README.md#run-from-source), use the Gradle wrapper. The first build needs an internet connection to download Gradle and the dependencies.

Choose **RU** next to the export button to switch to Russian or **EN** to return to English. The viewer remembers your choice after you close it.

## Load a vehicle

The library starts empty. The repository includes no vehicle models, camera recordings or firmware libraries.

- **Open file…** opens a BIN, OBJ or TAR.GZ file. Keep the texture folder next to its BIN.
- **Models → Add folder…** searches a folder and its subfolders for BIN and OBJ files.
- **Catalog → Refresh** lists available models. Select a card to download its archive. You can open local models offline.

If you have the source code, you can also use the terminal to list the public IDs, download the model you want and open it. These examples use ID `160100`.

### macOS and Linux

```sh
./tools/download-models.sh --list
./tools/download-models.sh 160100
./gradlew :desktopApp:run --args="--model=160100"
```

### Windows PowerShell

```powershell
.\gradlew.bat :desktopApp:downloadModels --args="--list"
.\gradlew.bat :desktopApp:downloadModels --args="160100"
.\gradlew.bat :desktopApp:run --args="--model=160100"
```

The viewer saves archives in `~/Library/Application Support/360 Viewer/models/` on macOS and `~/.viewer360/models/` on other systems. Keep downloaded archives out of Git.

## Inspect and export

Drag to rotate the vehicle and scroll to zoom. Open **Parts** to move doors, switch lights, steer or spin the wheels. The viewer uses the vehicle bounds to place the **Interior** and **Engine bay** cameras. The source model determines which details you can see.

**Export BIN…** saves the updated BIN and available textures in a separate folder. When you export the whole library, the viewer writes a `report.tsv` file in the selected language.

**360° view** requires a [local camera pack](cameras.md). You can use the studio view without it.

[Back to the project guide](../README.md)
