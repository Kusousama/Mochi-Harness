package com.androidharness.app.agent

/** Strips half-streamed tool XML / fences / JSON from a subagent preview. */
object SubagentPreviewSanitizer {
    private val trailingToolXml = Regex("<tool_call>[\\s\\S]*$", RegexOption.IGNORE_CASE)
    private val trailingFence = Regex("```[\\s\\S]{0,80}$")
    private val trailingJson = Regex("\\{\"[a-z_]+\":[^}]*$", RegexOption.IGNORE_CASE)

    fun clean(rawText: String, maxChars: Int = 240): String {
        val stripped = rawText.replace(trailingToolXml, "").replace(trailingFence, "")
            .replace(trailingJson, "").replace(Regex("\\s+"), " ").trim()
        if (stripped.isEmpty()) return "Working on next step…"
        if (stripped.length <= maxChars) return stripped
        val sliced = stripped.take(maxChars)
        val boundary = sliced.lastIndexOf(' ').takeIf { it > maxChars * 0.6 } ?: maxChars
        return sliced.take(boundary).trimEnd() + "…"
    }
}
