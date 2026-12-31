package com.androidharness.app.data.audio

/**
 * NVIDIA Riva preset constants. The gRPC/NVCF Riva runtime is not bundled in
 * this fork; [VoicePresets.NVIDIA_RIVA] exposes the preset so an
 * OpenAI-compatible Riva gateway can be configured as a custom endpoint, and
 * the voice gateway reports a clear unsupported-protocol error otherwise.
 */
object NvidiaRivaVoiceConfig {
    const val ID = VoicePresets.NVIDIA_RIVA
    const val KEY_URL = "https://build.nvidia.com/"
    val sttModels = listOf("parakeet-tdt-0.6b", "nvidia/parakeet-ctc-0.6b")
    val ttsModels = listOf("magpie-tts-multilingual", "fastpitch-hifigan")
    val defaultConfig = mapOf(
        "id" to ID,
        "name" to "NVIDIA Riva",
        "protocol" to "NVIDIA_RIVA",
        "baseUrl" to "https://grpc.nvcf.nvidia.com:443",
        "sttModel" to "parakeet-tdt-0.6b",
        "ttsModel" to "magpie-tts-multilingual",
        "ttsVoice" to "English-US.Female-1",
    )
}
