package dev.aether.chatapp

import android.app.ActivityManager
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.aether.Aether
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * X0 of docs/moe.md: MiniCPM5-15B-A2.5B opened inside the app's process with its experts read
 * from flash ([Aether.openExperts]), before any screen is built on it. The engine measured all
 * this from `adb shell`; here it is an app, under Android's limits for one.
 *
 * Reads the files where the engine's scripts leave them (`/data/local/tmp/aether/`, made
 * readable by `scripts/phone-test.sh`); SKIPs when they are absent. Each setup gets the same
 * prompt, greedy, thinking off: the cache, the pack and the predictor change speed, never the
 * tokens, so every reply must be the same text. The numbers go into `am instrument`'s output
 * (`MoeMeasure:` lines) and logcat (tag `MoeMeasure`).
 *
 * Run one class: `TEST_CLASS=dev.aether.chatapp.MoeDeviceTest scripts/phone-test.sh`.
 */
@RunWith(AndroidJUnit4::class)
class MoeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File("/data/local/tmp/aether")
    private val model = File(dir, "MiniCPM5-15B-A2.5B-Q4_K_M.gguf")
    private val pack = File(dir, "MiniCPM5-15B-A2.5B-Q4_K_M.experts")
    private val predictor = File(dir, "MiniCPM5-15B-A2_5B-expert_prefetch_predictor.safetensors")

    private fun availMb(): Long = ActivityManager.MemoryInfo()
        .also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        .availMem shr 20

    private fun report(line: String) {
        Log.i("MoeMeasure", line)
        DuplexTestFiles.report("MoeMeasure: $line")
    }

    private val prompt = "Explain in a short paragraph how a mixture-of-experts language model decides which " +
        "experts to use for each token, and why that lets a large model run on a phone. " +
        "Then give two practical tips for someone running such a model on a phone with limited memory."

    /** One setup's reply and numbers. */
    private data class Run(val label: String, val text: String)

    private fun run(label: String, cacheMb: Int, usePack: Boolean, usePredictor: Boolean): Run {
        val pssBefore = Debug.getPss() shr 10
        val availBefore = availMb()
        val opened = SystemClock.elapsedRealtime()
        val out = StringBuilder()
        Aether.openExperts(
            model.path, "2-7", 2048, cacheMb,
            expertPack = if (usePack) pack.path else null,
            expertPredictor = if (usePredictor) predictor.path else null,
        ).use { s ->
            val loadMs = SystemClock.elapsedRealtime() - opened
            val pssLoaded = Debug.getPss() shr 10
            s.setThinking(false)
            val ask = listOf(Aether.Message(Aether.Role.USER, prompt))
            val st = s.chat(ask, 0f, 1f, 256, 1) { out.append(String(it, Charsets.UTF_8)); true }
            val pssAfter = Debug.getPss() shr 10
            val c = s.expertCacheStats()!!
            val needed = c.hits + c.misses
            val hitPct = if (needed > 0) 100.0 * c.hits / needed else 0.0
            val mbPerToken = if (st.decodeTokens > 0) (c.bytesRead / 1e6) / (st.prefillTokens + st.decodeTokens) else 0.0
            report(
                (
                    "%s: cache=%d MB pack=%s predictor=%s load=%d ms prompt=%d tok %.1f tok/s decode=%d tok %.2f tok/s " +
                        "hits=%.1f%% read=%.0f MB (%.1f MB/token) waited=%.0f ms prefetched=%d cancelled=%d " +
                        "PSS %d -> %d (loaded) -> %d MB, avail %d -> %d MB"
                    ).format(
                        label, cacheMb, usePack, usePredictor, loadMs,
                        st.prefillTokens, st.prefillTokens * 1000.0 / st.prefillMs,
                        st.decodeTokens, st.decodeTokens * 1000.0 / st.decodeMs,
                        hitPct, c.bytesRead / 1e6, mbPerToken, c.waitMs, c.prefetched, c.cancelled,
                        pssBefore, pssLoaded, pssAfter, availBefore, availMb(),
                    ),
            )
            assertTrue("$label decoded nothing", st.decodeTokens > 0)
        }
        report("$label reply: ${out.toString().replace('\n', ' ').take(160)}…")
        return Run(label, out.toString())
    }

    /**
     * The four setups the decisions lean on, one after another in one process: pack and
     * predictor at 2000 and 3000 MB, then 2000 MB without the predictor and without the pack.
     */
    @Test
    fun everySetupGivesTheSameReply() {
        assumeTrue("$model, $pack or $predictor missing", model.canRead() && pack.canRead() && predictor.canRead())
        val activity = ActivityScenario.launch(MainActivity::class.java)
        // On battery, `svc power stayon` does nothing: the screen times out, the phone dozes and
        // the CPU is held back (a 3000 MB run fell to 0.55 tok/s). Keep the screen on from here.
        activity.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        try {
            report("phone: avail ${availMb()} MB at the start")
            // `-e moe.setups nopack,pack` (am instrument) picks setups and their order, to tell
            // a setup's own cost from the phone warming up as runs follow each other.
            val setups = mapOf<String, () -> Run>(
                "pack" to { run("pack+predictor 2000", 2000, usePack = true, usePredictor = true) },
                "pack3000" to { run("pack+predictor 3000", 3000, usePack = true, usePredictor = true) },
                "pack3500" to { run("pack+predictor 3500", 3500, usePack = true, usePredictor = true) },
                "nopredictor" to { run("pack, no predictor 2000", 2000, usePack = true, usePredictor = false) },
                "nopack" to { run("predictor, no pack 2000", 2000, usePack = false, usePredictor = true) },
            )
            val chosen = InstrumentationRegistry.getArguments().getString("moe.setups")
                ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
                ?: listOf("pack", "pack3000", "nopredictor", "nopack")
            val runs = chosen.map { name -> (setups[name] ?: error("no setup $name: ${setups.keys}"))() }
            val first = runs.first()
            for (r in runs.drop(1)) assertEquals("${r.label} against ${first.label}", first.text, r.text)
        } finally {
            activity.close()
        }
    }
}
