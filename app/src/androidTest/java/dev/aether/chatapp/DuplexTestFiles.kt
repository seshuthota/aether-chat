package dev.aether.chatapp

import android.os.Bundle
import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.chatapp.core.duplex.DuplexPaths
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The duplex files for the device tests. They are the non-commercial
 * LFM3 Duplex release, so they are never in the repo or the APKs: the
 * engine's `scripts/duplex-phone.sh` pushes them (with `q1.wav` and the
 * CLI's `q1-cli.json`) to the engine tests' folder on the phone, and
 * `scripts/phone-test.sh` opens that folder to the app for the run. The
 * tests read them there, never the user's imported files in
 * `filesDir/duplex/`.
 */
object DuplexTestFiles {
    val dir = File("/data/local/tmp/aether/duplex")
    val model = File(dir, "LFM3-Duplex-2B-Q4_0.gguf")
    val mmproj = File(dir, "mmproj-LFM3-Duplex-Q8_0.gguf")
    val sidecar = File(dir, "duplex.json")
    val earhead = File(dir, "earhead.safetensors")
    val q1 = File(dir, "q1.wav")
    val q1Cli = File(dir, "q1-cli.json")

    val paths = DuplexPaths(model, mmproj, sidecar)

    val present: Boolean get() = listOf(model, mmproj, sidecar, earhead).all { it.canRead() }

    /**
     * [folder] emptied and refilled with links to the four tested files only, for a test that
     * scans a folder as the app's adb option does: the engine's own folder holds other builds.
     */
    fun linkedFolder(folder: File): File {
        folder.deleteRecursively()
        folder.mkdirs()
        for (f in listOf(model, mmproj, sidecar, earhead)) Os.symlink(f.path, File(folder, f.name).path)
        return folder
    }

    const val MISSING = "the duplex files are not readable in /data/local/tmp/aether/duplex " +
        "(push them with aether-infer's scripts/duplex-phone.sh, run through scripts/phone-test.sh)"

    /** Mono 16-bit PCM from a WAV file, the `data` chunk as f32 in [-1, 1] (as the engine's DuplexTest reads it). */
    fun wav(file: File): FloatArray {
        val b = file.readBytes()
        var p = 12
        while (p + 8 <= b.size) {
            val id = String(b, p, 4, Charsets.US_ASCII)
            val n = ByteBuffer.wrap(b, p + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "data") {
                val s = ByteBuffer.wrap(b, p + 8, n).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                return FloatArray(s.remaining()) { s.get(it) / 32768f }
            }
            p += 8 + n + (n and 1)
        }
        error("no data chunk in ${file.path}")
    }

    /** A line in `am instrument`'s output (the measurements T3 asks for). */
    fun report(line: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", "$line\n") })
    }
}
