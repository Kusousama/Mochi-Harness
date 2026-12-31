package com.androidharness.app.browser

import android.net.Uri
import android.webkit.CookieManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/**
 * Production-hardened battery, fencing, popup, and takeover controller for
 * AndroidHarness's BrowserController and OffscreenBrowserHost.
 *
 * Key safeguards:
 * 1. OFF mode tears down OffscreenBrowserHost VirtualDisplay + ImageReader + HandlerThread
 *    and omits all 14 browser_* tool schemas from LLM prompts.
 * 2. CookieManager.flush() runs before every hibernate/power-off so logins survive sleep.
 * 3. Monotonic controlEpoch cancels stale in-flight agent clicks/types after Take Control.
 * 4. Auto-pauses on OAuth / 2FA / CAPTCHA / payment / destructive pages & OAuth popups.
 * 5. Caps child popups (MAX_POPUP_TABS = 2) and throttles JS alert/confirm floods.
 * 6. Redacts OAuth codes/tokens/OTPs from URLs & logs; blocks javascript:/file:/intent: URLs.
 * 7. Recovers cleanly from WebView renderer crashes (onRenderProcessGone) and stuck leases.
 */
@Serializable
enum class BrowserPowerMode(val label: String) {
    OFF("Off (save battery)"),
    ON_DEMAND("On-Demand (auto-hibernate)"),
    ALWAYS_ON("Always-On"),
}

@Serializable
enum class BrowserControlOwner { IDLE, AGENT, USER }

data class BrowserControlSnapshot(
    val powerMode: BrowserPowerMode = BrowserPowerMode.ON_DEMAND,
    val owner: BrowserControlOwner = BrowserControlOwner.IDLE,
    val hostActive: Boolean = false,
    val controlEpoch: Long = 1L,
    val openPopupCount: Int = 0,
    val sensitiveReason: String? = null,
    val handoffNote: String = "",
    val lastActivityMs: Long = 0L,
)

class BrowserPowerAndControl(
    private val idleTimeoutMs: Long = 90_000L,
    private val agentLeaseTimeoutMs: Long = 180_000L,
    private val onHibernateHost: () -> Unit,
    private val onWakeHost: () -> Unit,
    private val onFlushCookies: () -> Unit = { runCatching { CookieManager.getInstance().flush() } },
) {
    private val _state = MutableStateFlow(BrowserControlSnapshot())
    val state: StateFlow<BrowserControlSnapshot> = _state.asStateFlow()

    val isEnabled: Boolean get() = _state.value.powerMode != BrowserPowerMode.OFF

    fun shouldExposeBrowserTools(): Boolean = isEnabled

    /** Returns false if caller should show a confirmation dialog before turning OFF mid-login. */
    fun requestPowerOff(force: Boolean = false): Boolean {
        val s = _state.value
        val hasActiveSession = s.owner == BrowserControlOwner.USER || s.openPopupCount > 0 || s.sensitiveReason != null
        if (hasActiveSession && !force) return false
        onFlushCookies()
        onHibernateHost()
        _state.value = s.copy(
            powerMode = BrowserPowerMode.OFF,
            owner = BrowserControlOwner.IDLE,
            hostActive = false,
            controlEpoch = s.controlEpoch + 1,
            openPopupCount = 0,
            sensitiveReason = null,
            handoffNote = "",
        )
        return true
    }

    fun setPowerMode(mode: BrowserPowerMode) {
        if (mode == BrowserPowerMode.OFF) {
            requestPowerOff(force = true)
            return
        }
        val s = _state.value
        val warm = mode == BrowserPowerMode.ALWAYS_ON || s.owner == BrowserControlOwner.USER
        if (warm && !s.hostActive) onWakeHost()
        _state.value = s.copy(
            powerMode = mode,
            hostActive = warm || s.hostActive,
            controlEpoch = if (s.powerMode == BrowserPowerMode.OFF) s.controlEpoch + 1 else s.controlEpoch,
            lastActivityMs = System.currentTimeMillis(),
        )
    }

    /** Idempotent takeover; bumps controlEpoch so in-flight agent calls abort cleanly. */
    fun takeControl(reason: String? = null): Boolean {
        if (!isEnabled) return false
        val s = _state.value
        if (s.owner == BrowserControlOwner.USER && reason == null) return true
        if (!s.hostActive) onWakeHost()
        _state.value = s.copy(
            owner = BrowserControlOwner.USER,
            hostActive = true,
            controlEpoch = s.controlEpoch + 1,
            sensitiveReason = reason ?: s.sensitiveReason,
            lastActivityMs = System.currentTimeMillis(),
        )
        return true
    }

    fun handBackToAgent(note: String = "") {
        if (!isEnabled) return
        val s = _state.value
        _state.value = s.copy(
            owner = BrowserControlOwner.AGENT,
            controlEpoch = s.controlEpoch + 1,
            sensitiveReason = null,
            handoffNote = redactSecrets(note.trim().take(500)),
            lastActivityMs = System.currentTimeMillis(),
        )
    }

    /** Gate called before every tool action in BrowserTools.kt. */
    fun guardAgentAction(expectedEpoch: Long? = null, targetUrl: String? = null, pageTitle: String = ""): String? {
        val s = _state.value
        if (s.powerMode == BrowserPowerMode.OFF) {
            return "Built-in browser is OFF to save battery."
        }
        if (expectedEpoch != null && expectedEpoch != s.controlEpoch) {
            return "Cancelled stale browser action (epoch $expectedEpoch != ${s.controlEpoch})."
        }
        if (s.owner == BrowserControlOwner.USER) {
            return "Paused: user took control of the built-in browser."
        }
        if (targetUrl != null) {
            val schemeError = validateAgentUrl(targetUrl)
            if (schemeError != null) return schemeError
            val sensitive = detectSensitivePage(targetUrl, pageTitle)
            if (sensitive != null) {
                takeControl(sensitive)
                return "Auto-paused on $sensitive screen. User Take Control required."
            }
        }
        if (!s.hostActive) onWakeHost()
        _state.value = s.copy(
            owner = BrowserControlOwner.AGENT,
            hostActive = true,
            lastActivityMs = System.currentTimeMillis(),
        )
        return null
    }

    fun canOpenPopup(): Boolean = _state.value.openPopupCount < MAX_POPUP_TABS

    fun onPopupOpened(isOAuth: Boolean) {
        val s = _state.value
        val nextCount = (s.openPopupCount + 1).coerceAtMost(MAX_POPUP_TABS)
        _state.value = s.copy(
            openPopupCount = nextCount,
            owner = if (isOAuth) BrowserControlOwner.USER else s.owner,
            controlEpoch = if (isOAuth) s.controlEpoch + 1 else s.controlEpoch,
            sensitiveReason = if (isOAuth) "oauth" else s.sensitiveReason,
            lastActivityMs = System.currentTimeMillis(),
        )
    }

    fun onPopupClosed() {
        val s = _state.value
        val nextCount = (s.openPopupCount - 1).coerceAtLeast(0)
        _state.value = s.copy(
            openPopupCount = nextCount,
            sensitiveReason = if (nextCount == 0 && s.sensitiveReason == "oauth") null else s.sensitiveReason,
            lastActivityMs = System.currentTimeMillis(),
        )
    }

    /** Hook into WebViewClient.onRenderProcessGone to recover without crashing the app. */
    fun onRendererCrash() {
        val s = _state.value
        onFlushCookies()
        onHibernateHost()
        _state.value = s.copy(
            owner = BrowserControlOwner.IDLE,
            hostActive = false,
            controlEpoch = s.controlEpoch + 1,
            openPopupCount = 0,
            lastActivityMs = System.currentTimeMillis(),
        )
    }

    fun maybeHibernateIdle(nowMs: Long = System.currentTimeMillis()) {
        val s = _state.value
        if (s.powerMode == BrowserPowerMode.OFF || s.owner == BrowserControlOwner.USER || s.openPopupCount > 0) return
        val age = nowMs - s.lastActivityMs
        if (s.owner == BrowserControlOwner.AGENT && age >= agentLeaseTimeoutMs) {
            onFlushCookies()
            if (s.powerMode == BrowserPowerMode.ON_DEMAND) onHibernateHost()
            _state.value = s.copy(
                owner = BrowserControlOwner.IDLE,
                hostActive = s.powerMode != BrowserPowerMode.ON_DEMAND,
                controlEpoch = s.controlEpoch + 1,
            )
            return
        }
        if (s.powerMode == BrowserPowerMode.ON_DEMAND && s.hostActive && age >= idleTimeoutMs) {
            onFlushCookies()
            onHibernateHost()
            _state.value = s.copy(owner = BrowserControlOwner.IDLE, hostActive = false)
        }
    }

    companion object {
        const val MAX_POPUP_TABS = 2
        const val MAX_DIALOGS_PER_BURST = 3

        private val sensitiveParams = setOf(
            "access_token", "id_token", "refresh_token", "token", "code", "state", "password", "secret", "otp", "api_key",
        )
        private val secretTextRe = Regex(
            "(Bearer\\s+|(?:password|otp|pin|cvv|secret|access_token|id_token|code)\\s*[:=]\\s*)\\S+",
            RegexOption.IGNORE_CASE,
        )

        fun validateAgentUrl(raw: String): String? {
            val scheme = runCatching { Uri.parse(raw.trim()).scheme?.lowercase() }.getOrNull()
            return if (scheme == "http" || scheme == "https") null
            else "Blocked unsafe URL scheme ($scheme). Only http:// and https:// are allowed."
        }

        fun detectSensitivePage(url: String, title: String = ""): String? {
            val text = "$url $title".lowercase()
            return when {
                Regex("(/oauth|authorize\\?|accounts\\.google\\.com|github\\.com/login|/two-factor|/2fa|/mfa)").containsMatchIn(text) -> "oauth"
                Regex("(captcha|recaptcha|hcaptcha|turnstile)").containsMatchIn(text) -> "captcha"
                Regex("(/checkout|/billing|/payment|stripe\\.com|paypal\\.com)").containsMatchIn(text) -> "payment"
                Regex("(delete.?account|danger.?zone|revoke.?all)").containsMatchIn(text) -> "destructive"
                else -> null
            }
        }

        fun redactUrl(raw: String): String = runCatching {
            val uri = Uri.parse(raw)
            val b = uri.buildUpon().clearQuery()
            uri.queryParameterNames.forEach { k ->
                b.appendQueryParameter(k, if (k.lowercase() in sensitiveParams) "[REDACTED]" else uri.getQueryParameter(k))
            }
            if (uri.fragment?.contains("token=") == true || uri.fragment?.contains("code=") == true) {
                b.fragment("[REDACTED]")
            }
            b.build().toString()
        }.getOrDefault(raw)

        fun redactSecrets(raw: String): String = secretTextRe.replace(raw) { it.groupValues[1] + "[REDACTED]" }
    }
}
