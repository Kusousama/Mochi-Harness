package com.androidharness.app.projects

import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Replaces the split AddWorkspaceDialog -> ProjectEditorSheet flow with a single
 * OpenCode / OpenChamber-style flow: pick a folder, name the project, optionally
 * link extra directories, and scaffold .harness/config.json + AGENTS.md in one tap.
 */
@kotlinx.serialization.Serializable
data class ProjectHarnessConfig(
    val name: String,
    val root: String,
    val directories: List<String> = emptyList(),
    val instructions: List<String> = listOf("AGENTS.md", "CLAUDE.md"),
    val headroom: Boolean = true,
    val rtk: Boolean = true,
    val caveman: String = "lite",
    val isolatedSubagents: Boolean = true,
)

object OpenProjectWizard {
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun createOrLink(
        name: String,
        rootPath: String,
        extraDirs: List<String> = emptyList(),
        writeAgentsMd: Boolean = true,
    ): Result<File> = runCatching {
        val cleanRoot = rootPath.trim().trimEnd('/')
        require(name.isNotBlank()) { "Project name is required." }
        require(cleanRoot.isNotBlank() && !cleanRoot.contains("..")) { "Invalid directory path." }

        val dir = File(cleanRoot)
        if (!dir.exists()) check(dir.mkdirs()) { "Could not create directory: $cleanRoot" }

        val harnessDir = File(dir, ".harness").apply { mkdirs() }
        val configFile = File(harnessDir, "config.json")
        if (!configFile.exists()) {
            configFile.writeText(
                json.encodeToString(
                    ProjectHarnessConfig(
                        name = name.trim(),
                        root = cleanRoot,
                        directories = extraDirs.map { it.trim() }.filter { it.isNotEmpty() && !it.contains("..") },
                    ),
                ),
            )
        }

        val agentsFile = File(dir, "AGENTS.md")
        if (writeAgentsMd && !agentsFile.exists()) {
            agentsFile.writeText("# ${name.trim()}\n\n## Conventions\n- Keep changes scoped.\n- Run checks before finishing.\n")
        }
        dir
    }
}
