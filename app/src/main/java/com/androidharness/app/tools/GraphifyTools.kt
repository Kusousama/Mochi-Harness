package com.androidharness.app.tools

import com.androidharness.app.data.env.GraphifyCommandResult
import com.androidharness.app.data.env.GraphifyManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

private fun GraphifyCommandResult.asToolResult(): ToolResult = ToolResult(ok, output)

class GraphifyExploreTool(private val graphify: GraphifyManager) : Tool {
    override fun isAvailable(ctx: ToolContext): Boolean = graphify.isAvailable(ctx.workspace)
    override val name = "graphify_explore"
    override val description =
        "Explore an indexed codebase and docs with Graphify. Returns relevant symbols, EXTRACTED/INFERRED call paths, " +
            "and compact context. Prefer this before grep or broad file reads when Graphify is enabled."
    override val parametersSchema = Schema.obj(
        mapOf("query" to Schema.string("Symbols, files, or a natural-language code question to explore.")),
        required = listOf("query"),
    )
    override val isReadOnly = true
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val query = args["query"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (query.isEmpty()) throw ToolFailure("Missing required argument: query")
        return graphify.explore(ctx.workspace, query).asToolResult()
    }
}

class GraphifyNodeTool(private val graphify: GraphifyManager) : Tool {
    override fun isAvailable(ctx: ToolContext): Boolean = graphify.isAvailable(ctx.workspace)
    override val name = "graphify_node"
    override val description =
        "Read one indexed symbol with callers/callees, or read an indexed file with line numbers and dependents."
    override val parametersSchema = Schema.obj(
        mapOf(
            "name" to Schema.string("Symbol name. Optional when file is provided."),
            "file" to Schema.string("Workspace-relative file path. Optional when name is provided."),
            "offset" to Schema.integer("Optional 1-based first line for file mode."),
            "limit" to Schema.integer("Optional maximum lines for file mode."),
        ),
    )
    override val isReadOnly = true
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val name = args["name"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
        val file = args["file"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
        if (name == null && file == null) throw ToolFailure("graphify_node needs name or file")
        return graphify.node(
            ctx.workspace,
            name,
            file,
            args["offset"]?.jsonPrimitive?.intOrNull,
            args["limit"]?.jsonPrimitive?.intOrNull,
        ).asToolResult()
    }
}

class GraphifyImpactTool(private val graphify: GraphifyManager) : Tool {
    override fun isAvailable(ctx: ToolContext): Boolean = graphify.isAvailable(ctx.workspace)
    override val name = "graphify_impact"
    override val description = "Analyze what indexed code and docs are affected by changing a symbol."
    override val parametersSchema = Schema.obj(
        mapOf(
            "symbol" to Schema.string("Symbol to analyze."),
            "depth" to Schema.integer("Dependency traversal depth, 1-10. Default 2."),
        ),
        required = listOf("symbol"),
    )
    override val isReadOnly = true
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val symbol = args["symbol"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (symbol.isEmpty()) throw ToolFailure("Missing required argument: symbol")
        val depth = (args["depth"]?.jsonPrimitive?.intOrNull ?: 2).coerceIn(1, 10)
        return graphify.impact(ctx.workspace, symbol, depth).asToolResult()
    }
}

class GraphifyAffectedTool(private val graphify: GraphifyManager) : Tool {
    override fun isAvailable(ctx: ToolContext): Boolean = graphify.isAvailable(ctx.workspace)
    override val name = "graphify_affected"
    override val description = "Find tests affected by one or more changed source files using Graphify."
    override val parametersSchema = Schema.obj(
        mapOf(
            "files" to Schema.array(Schema.string("Workspace-relative changed source file."), "Changed source files."),
            "depth" to Schema.integer("Dependency traversal depth, 1-10. Default 5."),
        ),
        required = listOf("files"),
    )
    override val isReadOnly = true
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val files = args["files"]?.jsonArray?.mapNotNull { el ->
            el.jsonPrimitive.content.trim().takeIf { it.isNotEmpty() }
        }.orEmpty()
        if (files.isEmpty()) throw ToolFailure("graphify_affected needs at least one file")
        val depth = (args["depth"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 10)
        return graphify.affected(ctx.workspace, files, depth).asToolResult()
    }
}

class GraphifySyncTool(private val graphify: GraphifyManager) : Tool {
    override fun isAvailable(ctx: ToolContext): Boolean = graphify.isAvailable(ctx.workspace)
    override val name = "graphify_sync"
    override val description = "Sync the workspace's Graphify index incrementally with files changed since the last build."
    override val parametersSchema = Schema.obj(emptyMap())
    override val isReadOnly = true
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult =
        graphify.syncWorkspace(ctx.workspace).asToolResult()
}

class GraphifyPathTool(private val graphify: GraphifyManager) : Tool {
    override fun isAvailable(ctx: ToolContext): Boolean = graphify.isAvailable(ctx.workspace)
    override val name = "graphify_path"
    override val description = "Find the shortest dependency or concept path between two symbols, files, or doc nodes."
    override val parametersSchema = Schema.obj(
        mapOf(
            "from" to Schema.string("Source symbol, file, or concept."),
            "to" to Schema.string("Target symbol, file, or concept."),
        ),
        required = listOf("from", "to"),
    )
    override val isReadOnly = true
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val from = args["from"]?.jsonPrimitive?.content?.trim().orEmpty()
        val to = args["to"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (from.isEmpty() || to.isEmpty()) throw ToolFailure("graphify_path requires both 'from' and 'to'")
        return graphify.path(ctx.workspace, from, to).asToolResult()
    }
}
