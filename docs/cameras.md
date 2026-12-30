# Four-camera preview

The optional preview uses four synchronized 1280 × 720 NV21 stills, a matching lens profile, an existing calibration and compatible bgfx shaders. Use a trusted local asset pack that you have permission to use. The normal studio view works without a pack.

Set `VIEWER360_ASSETS` to the directory containing both `aw3603D` and `calibration` before starting the application. The default directory is `~/.viewer360/assets`.

```text
aw3603D/
  param/8296_225_720p.brp
  textures/nv21/8296_1017/
    frame0_0.nv21
    frame0_1.nv21
    frame0_2.nv21
    frame0_3.nv21
  shaders/
    essl/     (Metal)
    glsl/     (OpenGL)
calibration/
  8296-v2.txt
```

The frame order is front, rear, left and right. Each file contains 1,382,400 bytes. The lens uses the SphereTable format. The profile header is `IVICAR-v2 8296_1017 1`. See [CameraCalibration.kt](../renderer-bgfx-jvm/src/main/kotlin/io/viewer360/renderer/CameraCalibration.kt) for the matrix and target layout.

The active shader directory must contain these compatible programs.

```text
vs_positive_area.bin
fs_positive_area_nv21.bin
fs_positive_area_nv21_v2_tone.bin
vs_overlap_area.bin
fs_overlap_area_nv21.bin
fs_overlap_area_nv21_v2_tone.bin
vs_color_input.bin
fs_color_input.bin
```

To start from a shell on macOS or Linux, run the following command.

```sh
VIEWER360_ASSETS=/path/to/assets ./gradlew :desktopApp:run
```

Select a model and click **360° view**. The viewer also scans optional `aw3603D/models` and `aw3603D/extra_models` folders on startup. If the camera pack is incomplete, the viewer keeps the studio view available.

Recalculating calibration requires a separately supplied, trusted executable at `calibration/avm-calibrate` and its matching `calibration/ivicar.arm64` file. Set `VIEWER360_ENABLE_SOLVER=1` only if you intend to run that local executable. Viewing an existing profile requires neither file.
