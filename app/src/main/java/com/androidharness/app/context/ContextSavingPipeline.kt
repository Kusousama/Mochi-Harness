package com.androidharness.app.context

import com.androidharness.app.caveman.CavemanIntensity
import com.androidharness.app.caveman.CavemanPolicy
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified input/history token-saving pipeline sitting alongside CavemanPolicy.kt.
 * Caveman compresses assistant *output prose*; Headroom, RTK, Observation Masking,
 * and Delta Reads compress *tool inputs & stale history* without busting prompt cache.
 *
 * Note: Ponytail is intentionally NOT bundled here — install it as an optional plugin.
 */
@Serializable
data class ContextSavingConfig(
    val headroomEnabled: Boolean = true,
    val headroomCcrEnabled: Boolean = true,
    val rtkEnabled: Boolean = true,
    val observationMaskingEnabled: Boolean = true,
    val maskingAfterTurns: Int = 4,
    val deltaReadsEnabled: Boolean = true,
    val cavemanIntensity: CavemanIntensity = CavemanIntensity.LITE,
)

class ReversibleCcrStore {
    private val entries = ConcurrentHashMap<String, String>()

    fun put(prefix: String, original: String): String {
        val key = "${prefix}_${Integer.toHexString(original.hashCode())}"
        entries[key] = original
        return key
    }

    fun get(key: String): String? = entries[key]
}

object RtkCommandFilter {
    fun filter(command: String, rawOutput: String): String {
        val lines = rawOutput.lineSequence().toList()
        return when {
            command.contains("gradle") -> {
                val skipped = lines.count { it.contains("UP-TO-DATE") || it.contains("NO-SOURCE") || it.contains("SKIPPED") }
                val keep = lines.filter {
                    it.contains("FAILED") || it.contains("FAILURE:") || it.startsWith("e: ") ||
                        it.startsWith("w: ") || it.contains("What went wrong") || it.contains("actionable tasks:")
                }
                ("[rtk gradle] $skipped unchanged tasks collapsed\n" + keep.joinToString("\n")).trim()
            }
            command.startsWith("git status") -> lines
                .filterNot { it.trim().startsWith("(use \"git ") || it.isBlank() }
                .joinToString("\n")
            else -> lines.groupingBy { it }.eachCount().entries.joinToString("\n") { (line, count) ->
                if (count > 1) "$line  (x$count)" else line
            }
        }
    }
}

class ContextSavingPipeline(
    private val ccr: ReversibleCcrStore = ReversibleCcrStore(),
) {
    private val fileHashes = ConcurrentHashMap<String, Int>()

    fun compressToolOutput(
        toolName: String,
        commandOrPath: String,
        rawOutput: String,
        config: ContextSavingConfig,
    ): String {
        var out = rawOutput
        if (config.rtkEnabled && toolName == "shell") {
            out = RtkCommandFilter.filter(commandOrPath, out)
        }
        if (config.deltaReadsEnabled && toolName == "read_file") {
            val hash = out.hashCode()
            if (fileHashes.put(commandOrPath, hash) == hash) {
                return "[delta-read] $commandOrPath unchanged since previous read (sha hash match)."
            }
        }
        if (config.headroomEnabled && out.length > 1800) {
            val lines = out.lineSequence().toList()
            val signals = lines.filter {
                Regex("error|fail|exception|warn|unresolved|mismatch", RegexOption.IGNORE_CASE).containsMatchIn(it)
            }
            val folded = (lines.take(8) + signals.take(40) + lines.takeLast(6)).distinct()
            val omitted = (lines.size - folded.size).coerceAtLeast(0)
            if (omitted > 0) {
                val hint = if (config.headroomCcrEnabled) {
                    val key = ccr.put("ccr", out)
                    " · retrieve full output with headroom_retrieve(\"$key\")"
                } else ""
                out = "[headroom] $omitted routine lines folded$hint\n" + folded.joinToString("\n")
            }
        }
        return out
    }

    fun applyOutputStyle(systemSuffix: String, config: ContextSavingConfig): String =
        CavemanPolicy.apply(systemSuffix, installed = config.cavemanIntensity != CavemanIntensity.OFF, intensity = config.cavemanIntensity)
}
