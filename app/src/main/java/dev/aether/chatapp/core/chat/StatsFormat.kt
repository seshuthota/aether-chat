package dev.aether.chatapp.core.chat

import java.util.Locale
import kotlin.math.roundToLong

/** The one line under a reply: "prefill 430 tok in 0.4 s · 34.0 tok/s · reused 412". */
fun formatStats(stats: ChatStats): String {
    val prefill = "prefill ${stats.prefillTokens} tok in ${stats.prefillMs.roundToLong()} ms"
    val decode = if (stats.decodeTokens > 0 && stats.decodeMs > 0) {
        " · ${String.format(Locale.US, "%.1f", stats.decodeTokens * 1000.0 / stats.decodeMs)} tok/s"
    } else {
        ""
    }
    val reused = if (stats.reusedTokens > 0) " · reused ${stats.reusedTokens}" else ""
    val experts = stats.experts?.let { e ->
        listOfNotNull(
            e.hitPercent?.let { "experts ${String.format(Locale.US, "%.1f", it)}% from memory" },
            e.mbPerToken(stats.prefillTokens + stats.decodeTokens)?.let { "${it.roundToLong()} MB read/tok" },
            "waited ${String.format(Locale.US, "%.1f", e.waitMs / 1000)} s",
        ).joinToString(" · ", prefix = " · ")
    }.orEmpty()
    val end = when (stats.finish) {
        FinishReason.LENGTH -> " · cut at limit"
        FinishReason.CANCELLED -> " · stopped"
        else -> ""
    }
    return prefill + decode + reused + experts + end
}
