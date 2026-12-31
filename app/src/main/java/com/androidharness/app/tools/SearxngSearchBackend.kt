package com.androidharness.app.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Self-hosted SearXNG (pip + virtualenv, no Docker) as a web_search provider.
 * Works against the local daemon (http://127.0.0.1:8888) or any user-linked
 * instance URL. A saved "key" for this provider is treated as the base URL.
 */
internal class SearxngSearchBackend(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val categories: String = "general",
) : SearchBackend {
    override val label = "SearXNG"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(
        client: OkHttpClient,
        query: String,
        count: Int,
        options: SearchOptions,
    ): SearchOutcome = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/').removeSuffix("/search")
        val url = "$cleanBase/search".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("q", query)
            ?.addQueryParameter("format", "json")
            ?.addQueryParameter("categories", categories)
            ?.build()
            ?: return@withContext SearchOutcome(emptyList(), "SearXNG (invalid base URL)")
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@use SearchOutcome(emptyList(), "SearXNG (HTTP ${resp.code})")
                val arr = runCatching {
                    json.parseToJsonElement(body).jsonObject["results"]?.jsonArray.orEmpty()
                }.getOrDefault(emptyList())
                val results = arr.take(count.coerceIn(1, 25)).mapNotNull { element ->
                    val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                    val link = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val content = obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    WebSearchResult(title = title, url = link, snippet = content)
                }
                SearchOutcome(results, "SearXNG")
            }
        }.getOrElse { SearchOutcome(emptyList(), "SearXNG (unreachable)") }
    }

    companion object {
        const val DEFAULT_BASE_URL = "http://127.0.0.1:8888"
    }
}
