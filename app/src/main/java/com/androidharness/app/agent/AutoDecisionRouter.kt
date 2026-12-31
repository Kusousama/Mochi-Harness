package com.androidharness.app.agent

import kotlinx.serialization.Serializable

/**
 * OpenChamber-style Auto Decision Router for AndroidHarness.
 * Evaluates incoming user prompts into four buckets before launching a turn,
 * keeping a stable per-bucket cacheKey suffix so switching lanes never busts
 * another lane's warm prompt cache prefix.
 */
@Serializable
enum class RouteBucket(val label: String, val defaultThinking: String) {
    TRIVIAL("Trivial", "off"),
    RESEARCH("Research", "low"),
    IMPLEMENT("Implement", "medium"),
    HARD("Hard", "high"),
}

data class AutoRouteDecision(
    val bucket: RouteBucket,
    val confidence: Double,
    val matchedSignals: List<String>,
    val cacheKeySuffix: String = "route-${bucket.name.lowercase()}",
)

object AutoDecisionRouter {
    private val hardRe = Regex(
        "\\b(race condition|deadlock|concurren|mutex|security|oauth|jwt|csrf|ssrf|encrypt|architect|migrat|memory leak|oom|root cause|cache invalidat|kv cache)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val trivialRe = Regex(
        "\\b(typo|spelling|rename|indent|format|prettier|docstring|comment|whitespace|sort imports|bump version)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val researchRe = Regex(
        "\\b(explain|how does|what is|why does|where is|summarize|compare|audit|inspect|find|list|search|look up)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val implementRe = Regex(
        "\\b(add|implement|build|create|write|wire|integrate|patch|fix|update|modify|support|remove|delete|replace)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun classify(prompt: String, hasAttachments: Boolean = false): AutoRouteDecision {
        val text = prompt.trim()
        if (text.isEmpty()) return AutoRouteDecision(RouteBucket.TRIVIAL, 0.5, listOf("empty"))

        val signals = mutableListOf<String>()
        var hard = 0.0; var trivial = 0.0; var research = 0.0; var implement = 0.0

        if (hardRe.containsMatchIn(text)) { hard += 3.0; signals += "hard-complexity-signal" }
        if (trivialRe.containsMatchIn(text)) { trivial += 3.5; signals += "mechanical-edit" }
        if (researchRe.containsMatchIn(text)) { research += 2.5; signals += "read-explain-intent" }
        if (implementRe.containsMatchIn(text)) { implement += 2.0; signals += "modification-verb" }
        if (hasAttachments) { research += 0.8; signals += "attachment-ocr" }
        if (text.length > 260) { hard += 1.2; signals += "long-prompt" }
        if (text.length < 48 && hard == 0.0 && implement <= 2.0) { trivial += 1.2; signals += "short-prompt" }

        val ranked = listOf(
            RouteBucket.HARD to hard,
            RouteBucket.IMPLEMENT to implement,
            RouteBucket.RESEARCH to research,
            RouteBucket.TRIVIAL to trivial,
        ).sortedByDescending { it.second }

        val winner = if (ranked.first().second > 0.0) ranked.first().first else RouteBucket.IMPLEMENT
        val margin = (ranked[0].second - ranked[1].second).coerceAtLeast(0.0)
        val confidence = (0.55 + margin * 0.1 + ranked[0].second.coerceAtMost(4.0) * 0.04).coerceIn(0.52, 0.98)
        return AutoRouteDecision(winner, confidence, signals.ifEmpty { listOf("default-scoped") })
    }
}
