package com.androidharness.app.data.env

import com.androidharness.app.workspace.WorkspaceFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** A run against one workspace, so sync output shows up in its card instead of the install card. */
data class GraphifyRunState(
    val busy: Boolean = false,
    val action: String? = null,
    val message: String? = null,
    val failed: Boolean = false,
)

data class GraphifyState(
    val version: String? = null,
    val latest: String? = null,
    val busy: Boolean = false,
    val action: String? = null,
    val message: String? = null,
    val failed: Boolean = false,
) {
    val updateAvailable: Boolean
        get() = version != null && latest != null && GraphifyManager.isNewer(latest, version)
}

data class GraphifyCommandResult(val ok: Boolean, val output: String)

/**
 * Graphify (pip `graphifyy`) replaces CodeGraph 1:1: same on-demand tools,
 * same indexed-workspace card, zero Docker and zero vendored Node runtime.
 * Installation runs in the app's Linux environment through uv/pipx/pip.
 */
class GraphifyManager(private val linuxEnv: LinuxEnvironmentManager) {
    private val marker get() = File(linuxEnv.prefix, VERSION_MARKER)
    private val binary get() = File(linuxEnv.prefix, "bin/graphify")
    private val home get() = File(linuxEnv.prefix, "home").apply { mkdirs() }
    private val mcp = GraphifyMcp(linuxEnv)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).build()

    private val _state = MutableStateFlow(GraphifyState(version = markerVersion()))
    val state: StateFlow<GraphifyState> = _state

    private val _workspaceState = MutableStateFlow(GraphifyRunState())
    val workspaceState: StateFlow<GraphifyRunState> = _workspaceState

    suspend fun agentTools(workspace: WorkspaceFs): List<com.androidharness.app.tools.Tool> =
        mcp.tools(workspace) { isAvailable(workspace) }

    fun isIndexed(workspace: WorkspaceFs?): Boolean =
        workspace?.shellRoot?.resolve(".graphify")?.isDirectory == true

    fun isAvailable(workspace: WorkspaceFs): Boolean {
        if (workspace is com.androidharness.app.workspace.SshFs) return true
        return linuxEnv.isReady && binary.exists() && isIndexed(workspace)
    }

    suspend fun refresh(): GraphifyState {
        if (!linuxEnv.isReady || !binary.exists()) {
            marker.delete()
            _state.value = GraphifyState()
            return _state.value
        }
        val result = run("graphify --version", 30_000)
        val version = if (result.ok) versionIn(result.output) else null
        if (version != null) marker.writeText(version) else marker.delete()
        val next = _state.value.copy(
            version = version,
            message = when {
                !result.ok -> result.output.ifBlank { "Graphify could not be started." }
                version == null -> "Graphify started, but did not report a version: ${result.output.take(200)}"
                else -> null
            },
            failed = version == null,
        )
        _state.value = next
        return next
    }

    suspend fun checkForUpdates(): GraphifyState {
        val installed = _state.value.version ?: return _state.value
        _state.value = _state.value.copy(busy = true, action = "Checking for updates", message = null, failed = false)
        val latest = withContext(Dispatchers.IO) { latestFromPypi() }
        val newer = latest != null && isNewer(latest, installed)
        val next = _state.value.copy(
            busy = false, action = null,
            latest = latest ?: _state.value.latest,
            message = when {
                latest == null -> "Could not check PyPI for graphifyy updates."
                newer -> "Graphify $latest is available."
                else -> "Graphify $installed is the latest version."
            },
            failed = latest == null,
        )
        _state.value = next
        return next
    }

    private fun latestFromPypi(): String? = runCatching {
        val req = Request.Builder().url("https://pypi.org/pypi/graphifyy/json").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            Json { ignoreUnknownKeys = true }.parseToJsonElement(body)
                .jsonObject["info"]?.jsonObject?.get("version")?.jsonPrimitive?.content
        }
    }.getOrNull()

    suspend fun installOrUpdate(): GraphifyState = busy("Installing Graphify") {
        val prepared = linuxEnv.install(listOf("python3"))
        if (prepared.isFailure) {
            return@busy GraphifyCommandResult(false, "The Linux environment could not be prepared: ${prepared.exceptionOrNull()?.message}")
        }
        val command = "if command -v uv >/dev/null 2>&1; then uv tool install graphifyy || uv tool upgrade graphifyy; " +
            "elif command -v pipx >/dev/null 2>&1; then pipx install graphifyy || pipx upgrade graphifyy; " +
            "else python3 -m pip install --user -U graphifyy; fi"
        val result = run(command, 600_000)
        if (!result.ok) return@busy GraphifyCommandResult(false, "Could not install graphifyy:\n${result.output.take(1_500)}")
        linuxEnv.invalidateExternalToolDeploy()
        val refreshed = refresh()
        GraphifyCommandResult(refreshed.version != null, refreshed.message ?: "Graphify ${refreshed.version} installed.")
    }

    suspend fun uninstall(): GraphifyState = busy("Uninstalling Graphify") {
        val result = run("python3 -m pip uninstall -y graphifyy >/dev/null 2>&1 || true; rm -f '${binary.absolutePath}'", 120_000)
        marker.delete()
        CodeGraphCompat.cleanup(linuxEnv)
        linuxEnv.invalidateExternalToolDeploy()
        GraphifyCommandResult(result.ok, if (result.ok) "Graphify removed." else "Graphify could not be removed: ${result.output.take(400)}")
    }

    suspend fun initWorkspace(workspace: WorkspaceFs): GraphifyCommandResult =
        workspaceCommand(workspace, "graphify build .", "Initialize Graphify", 600_000)

    suspend fun syncWorkspace(workspace: WorkspaceFs): GraphifyCommandResult =
        workspaceCommand(workspace, "graphify sync .", "Sync Graphify", 180_000)

    suspend fun reindexWorkspace(workspace: WorkspaceFs): GraphifyCommandResult =
        workspaceCommand(workspace, "graphify build --force .", "Re-index Graphify", 600_000)

    suspend fun disableWorkspace(workspace: WorkspaceFs): GraphifyCommandResult =
        workspaceCommand(workspace, "graphify clean .", "Disable Graphify", 120_000)

    suspend fun explore(workspace: WorkspaceFs, query: String): GraphifyCommandResult =
        queryWorkspace(workspace, "graphify explore --json ${quote(query)}")

    suspend fun node(workspace: WorkspaceFs, name: String?, file: String?, offset: Int?, limit: Int?): GraphifyCommandResult =
        queryWorkspace(workspace, buildString {
            append("graphify node")
            name?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" --name ").append(quote(it)) }
            file?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" --file ").append(quote(it)) }
            offset?.let { append(" --offset ").append(it.coerceAtLeast(1)) }
            limit?.let { append(" --limit ").append(it.coerceIn(1, 500)) }
        })

    suspend fun impact(workspace: WorkspaceFs, symbol: String, depth: Int): GraphifyCommandResult =
        queryWorkspace(workspace, "graphify impact ${quote(symbol)} --depth ${depth.coerceIn(1, 10)}")

    suspend fun affected(workspace: WorkspaceFs, files: List<String>, depth: Int): GraphifyCommandResult =
        queryWorkspace(workspace, "graphify affected --depth ${depth.coerceIn(1, 10)} " + files.joinToString(" ") { quote(it) })

    suspend fun path(workspace: WorkspaceFs, from: String, to: String): GraphifyCommandResult =
        queryWorkspace(workspace, "graphify path ${quote(from)} ${quote(to)}")

    private suspend fun queryWorkspace(workspace: WorkspaceFs, command: String): GraphifyCommandResult {
        if (workspace is com.androidharness.app.workspace.SshFs) {
            val result = workspace.run(command, timeoutMs = 180_000, maxOutput = 80_000)
            return GraphifyCommandResult(result.exitCode == 0, result.rawOutput + result.rawStderr)
        }
        val root = workspace.shellRoot
            ?: return GraphifyCommandResult(false, "Graphify needs a workspace with a real filesystem path.")
        val synced = runIn(root, "graphify sync .", 180_000)
        if (!synced.ok) return GraphifyCommandResult(false, "Graphify sync failed before the query:\n${synced.output}")
        return runIn(root, command, 180_000)
    }

    private suspend fun workspaceCommand(
        workspace: WorkspaceFs,
        command: String,
        label: String,
        timeoutMs: Long,
    ): GraphifyCommandResult {
        if (workspace is com.androidharness.app.workspace.SshFs) {
            val result = workspace.run(command, timeoutMs = timeoutMs.toInt(), maxOutput = 40_000)
            return GraphifyCommandResult(result.exitCode == 0, result.rawOutput + result.rawStderr)
        }
        val root = workspace.shellRoot
            ?: return GraphifyCommandResult(false, "Graphify needs a workspace with a real filesystem path.")
        if (_state.value.version == null) refresh()
        if (_state.value.version == null) {
            return GraphifyCommandResult(false, "Install Graphify in Settings → Code intelligence first.")
        }
        _workspaceState.value = GraphifyRunState(busy = true, action = label)
        val result = mcp.paused { runIn(root, command, timeoutMs) }
        _workspaceState.value = GraphifyRunState(
            message = result.output.ifBlank { if (result.ok) "$label complete." else "$label failed." },
            failed = !result.ok,
        )
        return result
    }

    private suspend fun runIn(root: File, command: String, timeoutMs: Long): GraphifyCommandResult = withContext(Dispatchers.IO) {
        runCatching {
            val process = linuxEnv.shellProcessBuilder(command)
                .directory(root)
                .redirectErrorStream(true)
                .apply { environment()["DO_NOT_TRACK"] = "1"; environment()["GRAPHIFY_TELEMETRY"] = "0" }
                .start()
            val input = process.inputStream.bufferedReader()
            val out = StringBuilder()
            val reader = Thread {
                runCatching { input.forEachLine { out.appendLine(it) } }
            }.apply { isDaemon = true; start() }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return@runCatching GraphifyCommandResult(false, "Graphify timed out after ${timeoutMs / 1000}s")
            }
            reader.join(2_000)
            GraphifyCommandResult(process.exitValue() == 0, out.toString().trim().takeLast(40_000))
        }.getOrElse { GraphifyCommandResult(false, "Graphify failed: ${it.message}") }
    }

    private suspend fun run(command: String, timeoutMs: Long): GraphifyCommandResult = runIn(home, command, timeoutMs)

    private suspend fun busy(label: String, block: suspend () -> GraphifyCommandResult): GraphifyState {
        _state.value = _state.value.copy(busy = true, action = label, message = null, failed = false)
        val result = runCatching { mcp.paused { block() } }.getOrElse {
            GraphifyCommandResult(false, it.message ?: "$label failed.")
        }
        val current = if (binary.exists()) refresh().version else null
        if (current == null) marker.delete()
        return _state.value.copy(
            version = current,
            latest = _state.value.latest.takeIf { current != null },
            busy = false, action = null,
            message = result.output.ifBlank { if (result.ok) "$label complete." else "$label failed." },
            failed = !result.ok,
        ).also { _state.value = it }
    }

    private fun markerVersion(): String? =
        runCatching { marker.readText().trim().takeIf { it.isNotEmpty() } }.getOrNull()

    companion object {
        const val VERSION_MARKER = ".harness-graphify-version"
        private val VERSION_RE = Regex("(\\d+\\.\\d+(?:\\.\\d+)?(?:[-+][A-Za-z0-9.]+)?)")

        fun versionIn(text: String?): String? = text?.let { VERSION_RE.find(it)?.groupValues?.get(1) }

        fun isNewer(candidate: String, installed: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate); val b = parts(installed)
            for (i in 0 until maxOf(a.size, b.size)) {
                val diff = (a.getOrNull(i) ?: 0) - (b.getOrNull(i) ?: 0)
                if (diff != 0) return diff > 0
            }
            return false
        }

        private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    }
}

/** Cleans up leftovers from the previous CodeGraph install. */
internal object CodeGraphCompat {
    fun cleanup(linuxEnv: LinuxEnvironmentManager) {
        runCatching { File(linuxEnv.prefix, "codegraph").deleteRecursively() }
        runCatching { File(linuxEnv.prefix, "bin/codegraph").delete() }
    }
}
