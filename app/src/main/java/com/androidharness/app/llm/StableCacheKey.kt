package com.androidharness.app.llm

import java.security.MessageDigest

/**
 * Deterministic prompt-cache key derived from the static request prefix
 * (model id + leading system prompt). Unlike a random UUID, repeated requests
 * with an unchanged prefix land on the same cache lane.
 */
object StableCacheKey {
    fun fromPrefix(model: String, systemPrompt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$model\n${systemPrompt.take(4_096)}".toByteArray(Charsets.UTF_8))
        return "ah-" + digest.joinToString("") { b -> "%02x".format(b) }.take(32)
    }
}
