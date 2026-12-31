package com.androidharness.app.tools

import com.androidharness.app.data.KeyStoreManager

/**
 * Credential lookup for utility tools (AMD Token Factory OCR + NVIDIA NIM/Riva).
 *
 * Design: shared built-in provider key with an optional separate tool override slot.
 * 1. If the user sets a dedicated key in Settings -> AI Tools & OCR, use it first.
 * 2. Otherwise fall back to the built-in provider key in KeyStoreManager, regardless
 *    of whether that provider is enabled/selected for chat.
 */
data class ResolvedToolKey(
    val key: String,
    val source: String,
)

object ToolKeyResolver {
    const val SLOT_AMD_OCR = "tool_api_key:amd_ocr"
    const val SLOT_NVIDIA_TOOLS = "tool_api_key:nvidia_tools"
    const val PROVIDER_AMD = "amd_token_factory"
    const val PROVIDER_NVIDIA = "nvidia"

    fun resolveAmdOcr(keyStore: KeyStoreManager): ResolvedToolKey? =
        resolve(
            keyStore = keyStore,
            toolSlot = SLOT_AMD_OCR,
            providerId = PROVIDER_AMD,
            providerLabel = "AMD Token Factory provider key",
        )

    fun resolveNvidiaTools(keyStore: KeyStoreManager): ResolvedToolKey? =
        resolve(
            keyStore = keyStore,
            toolSlot = SLOT_NVIDIA_TOOLS,
            providerId = PROVIDER_NVIDIA,
            providerLabel = "NVIDIA built-in provider key",
        )

    private fun resolve(
        keyStore: KeyStoreManager,
        toolSlot: String,
        providerId: String,
        providerLabel: String,
    ): ResolvedToolKey? {
        // 1. Dedicated override slot (separate from chat provider)
        keyStore.localSecret(toolSlot)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            return ResolvedToolKey(it, "Dedicated tool key override")
        }
        // 2. Built-in provider key pool — works even when the chat provider is OFF
        keyStore.getKey(providerId)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            return ResolvedToolKey(it, "$providerLabel (provider toggle not required)")
        }
        return null
    }
}
