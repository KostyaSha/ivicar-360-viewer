package io.viewer360.desktop

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import io.viewer360.renderer.CameraCalibration
import io.viewer360.renderer.Catalog
import io.viewer360.renderer.TargetPixel

/** Only this process runs the ARM64 code. Preview and loading a profile need no emulator. */
internal class CameraSetup(private val file: File = viewerStorage().resolve("calibration/8296-v2.txt")) {
    private val dir = Catalog.root.parentFile.resolve("calibration")
    private val solver = dir.resolve("avm-calibrate")
    private val library = dir.resolve("ivicar.arm64")
    val available get() = System.getenv("VIEWER360_ENABLE_SOLVER") == "1" && solver.canExecute() && library.isFile

    fun saved(): CameraCalibration? = if (!file.isFile) null else CameraCalibration.parse(file.readText())

    fun reset() = Files.deleteIfExists(file.toPath())

    private fun validate(targets: List<List<TargetPixel>>) {
        require(targets.size == 4 && targets.all { it.size == 8 })
        for ((i, marks) in targets.withIndex()) {
            for (square in marks.chunked(4)) {
                // Stored in row order. Require a convex target in clockwise image order.
                val p = listOf(square[0], square[1], square[3], square[2])
                require(p.indices.all { j ->
                    val a = p[j]
                    val b = p[(j+1)%4]
                    val c = p[(j+2)%4]
                    (b.x-a.x)*(c.y-b.y) > (b.y-a.y)*(c.x-b.x)
                }) { "Check the order of the target corners for camera ${i+1}." }
            }
        }
    }

    /** With no manual input, the native type 1 detector finds the targets on the four NV21 frames. */
    fun solve(targets: List<List<TargetPixel>>? = null): CameraCalibration {
        check(available) { "Calibration requires the local IVICAR v2 module." }
        targets?.let(::validate)
        val mode = if (targets == null) "auto" else "manual"
        val process = ProcessBuilder(solver.path, library.path, CameraCalibration.lensFile.path,
            CameraCalibration.frameDirectory.path, mode)
            .redirectErrorStream(true).start()
        val result = try {
            process.outputStream.bufferedWriter().use { out ->
                for (marks in targets.orEmpty()) out.appendLine(marks.joinToString(" ") { "${it.x} ${it.y}" })
            }
            check(process.waitFor(90, TimeUnit.SECONDS)) { "Calibration timed out." }
            val text = process.inputStream.bufferedReader().use { it.readText() }
            check(process.exitValue() == 0) { "Check the target points. ${text.trim().take(180)}" }
            text
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
        val profile = CameraCalibration.parse(result)
        check(targets == null || profile.targets == targets) { "The profile does not match the selected points." }
        profile.validateProjection()
        file.replaceWith(result.encodeToByteArray())
        return profile
    }
}
