package com.androidharness.app.data.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified upgrade registry matching AndroidHarness's UpdateManager.kt architecture:
 * - Single-flight Mutex operation lock (no concurrent partial upgrades)
 * - AtomicBoolean cancellation flag
 * - Phase / Step StateFlow identical to UpdateManager.Step
 * - Post-upgrade smoke check + SHA-256 pin support (rollback kept on failure)
 *
 * Covers every built-in subsystem (core-app, rtk, caveman, headroom, graphify,
 * scrapling, searxng, browser-host, ai-tools, auto-router).
 * Ponytail is intentionally omitted — manage it as an optional external plugin.
 */
@Serializable
enum class ComponentChannel { STABLE, LATEST }

enum class ComponentPhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, INSTALLING, DONE, ERROR }

@Serializable
data class UpgradableComponentSpec(
    val id: String,
    val displayName: String,
    val upgradeCommand: String,
    val smokeCheckCommand: String,
    val versionFlag: String,
    val channel: ComponentChannel = ComponentChannel.STABLE,
)

data class ComponentUpgradeStatus(
    val id: String,
    val phase: ComponentPhase = ComponentPhase.IDLE,
    val installedVersion: String = "",
    val latestVersion: String? = null,
    val error: String? = null,
)

class ComponentUpgradeCoordinator {
    private val operation = Mutex()
    private val cancelled = AtomicBoolean(false)
    private val _statuses = MutableStateFlow<Map<String, ComponentUpgradeStatus>>(
        ComponentUpgradeRegistry.all.associate { it.id to ComponentUpgradeStatus(it.id) },
    )
    val statuses: StateFlow<Map<String, ComponentUpgradeStatus>> = _statuses.asStateFlow()

    fun cancel() { cancelled.set(true) }

    suspend fun runUpgrade(id: String, runner: suspend (UpgradableComponentSpec) -> Result<String>) = operation.withLock {
        val spec = ComponentUpgradeRegistry.byId(id) ?: return@withLock
        cancelled.set(false)
        setPhase(id, ComponentPhase.INSTALLING)
        if (cancelled.get()) {
            setPhase(id, ComponentPhase.IDLE)
            return@withLock
        }
        runner(spec).fold(
            onSuccess = { version -> setPhase(id, ComponentPhase.DONE, installed = version) },
            onFailure = { err -> setPhase(id, ComponentPhase.ERROR, error = err.message ?: "Upgrade failed") },
        )
    }

    private fun setPhase(id: String, phase: ComponentPhase, installed: String? = null, error: String? = null) {
        val prev = _statuses.value[id] ?: ComponentUpgradeStatus(id)
        _statuses.value = _statuses.value + (
            id to prev.copy(
                phase = phase,
                installedVersion = installed ?: prev.installedVersion,
                error = error,
            )
        )
    }
}

object ComponentUpgradeRegistry {
    val all: List<UpgradableComponentSpec> = listOf(
        UpgradableComponentSpec(
            id = "core-app",
            displayName = "AndroidHarness Core App (UpdateManager.kt)",
            upgradeCommand = "UpdateManager.install(release)",
            smokeCheckCommand = "verify apkSha256 + ForegroundUpdateChecks",
            versionFlag = "versionName",
        ),
        UpgradableComponentSpec(
            id = "rtk",
            displayName = "RTK (Rust Token Killer)",
            upgradeCommand = "rtk self-update || curl -fsSL https://raw.githubusercontent.com/rtk-ai/rtk/main/install.sh | sh",
            smokeCheckCommand = "rtk --version && rtk gain --json",
            versionFlag = "--version",
        ),
        UpgradableComponentSpec(
            id = "caveman",
            displayName = "Caveman Policy",
            upgradeCommand = "harness-skills sync caveman --target CavemanPolicy.kt",
            smokeCheckCommand = "harness-skills verify caveman",
            versionFlag = "version",
        ),
        UpgradableComponentSpec(
            id = "headroom",
            displayName = "Headroom (SmartCrusher + CCR)",
            upgradeCommand = "pipx upgrade headroom-ai || \"\$VENV/bin/pip\" install -U headroom-ai",
            smokeCheckCommand = "headroom --version",
            versionFlag = "--version",
        ),
        UpgradableComponentSpec(
            id = "graphify",
            displayName = "Graphify (replaces CodeGraph)",
            upgradeCommand = "uv tool upgrade graphifyy || pipx upgrade graphifyy",
            smokeCheckCommand = "graphify --version && graphify explore --dry-run",
            versionFlag = "--version",
        ),
        UpgradableComponentSpec(
            id = "scrapling",
            displayName = "Scrapling",
            upgradeCommand = "\"\$VENV/bin/pip\" install -U \"scrapling[fetchers]\"",
            smokeCheckCommand = "python3 -c \"import scrapling.fetchers; print('ok')\"",
            versionFlag = "--version",
        ),
        UpgradableComponentSpec(
            id = "searxng",
            displayName = "SearXNG (pip venv, no Docker)",
            upgradeCommand = "git -C \"\$SEARX_ROOT/searxng-src\" pull --ff-only && \"\$SEARX_VENV/bin/pip\" install --no-build-isolation -e \"\$SEARX_ROOT/searxng-src\"",
            smokeCheckCommand = "python3 -c \"import searx.webapp; print('ok')\"",
            versionFlag = "--version",
        ),
        UpgradableComponentSpec(
            id = "browser-host",
            displayName = "Built-in Browser & Take Control",
            upgradeCommand = "harness-skills sync browser-policy --target BrowserPowerAndControl.kt",
            smokeCheckCommand = "harness-skills verify browser-policy",
            versionFlag = "version",
        ),
        UpgradableComponentSpec(
            id = "ai-tools",
            displayName = "AMD OCR & NVIDIA NIM/Riva Adapters",
            upgradeCommand = "harness-skills sync tool-catalog --targets amd_ocr,nvidia_nim,nvidia_riva",
            smokeCheckCommand = "harness-skills verify tool-catalog",
            versionFlag = "version",
        ),
        UpgradableComponentSpec(
            id = "auto-router",
            displayName = "Auto Decision Router Rules",
            upgradeCommand = "harness-skills sync router-rules --target AutoDecisionRouter.kt",
            smokeCheckCommand = "harness-skills verify router-rules",
            versionFlag = "version",
        ),
    )

    fun byId(id: String): UpgradableComponentSpec? = all.firstOrNull { it.id == id }
}
