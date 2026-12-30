360 Viewer for IVICAR

Install a desktop JDK 21. Extract the entire ZIP and keep the lib folder
next to 360-Viewer.jar. The scripts use JAVA_HOME or java on your PATH.

Windows x64
    Double-click 360-Viewer.bat or run .\360-Viewer.bat in PowerShell.

macOS (Apple Silicon and Intel) and Linux (x64 and ARM64, X11)
    Open a terminal in this folder and run ./360-Viewer.sh
    If the executable bit was lost during extraction, run sh 360-Viewer.sh

All platforms
    java -jar 360-Viewer.jar
    java -jar 360-Viewer.jar --model="/path/to/vehicle.bin"

Choose Open file to load a local vehicle, or Catalog > Refresh to browse
public models. Use EN / RU to change the interface language.

https://github.com/KostyaSha/ivicar-360-viewer
