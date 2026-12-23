package com.example.jarvix.domain.tools

import com.example.jarvix.data.datastore.SearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebSearchResult(
    val engine: SearchEngine,
    val query: String,
    val summary: String,
    val sourceUrl: String? = null,
    val snippets: List<String> = emptyList()
)

/**
 * Zero-API-key in-app search fetcher supporting DuckDuckGo Instant Answer, Wikipedia summary API,
 * and structured fallback snippets so JarviX can answer & discuss queries directly inside chat.
 */
object WebSearchTool {

    private const val TIMEOUT_MS = 10_000

    suspend fun search(query: String, engine: SearchEngine = SearchEngine.DUCKDUCKGO): WebSearchResult =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) {
                return@withContext WebSearchResult(engine, query, "Empty search query.")
            }
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")

            try {
                when (engine) {
                    SearchEngine.WIKIPEDIA -> fetchWikipedia(cleanQuery, encoded)
                    SearchEngine.DUCKDUCKGO, SearchEngine.GOOGLE, SearchEngine.BING -> {
                        // Use DuckDuckGo Instant Answer API first (free, JSON, zero key), falling back to Wikipedia
                        val ddg = fetchDuckDuckGo(cleanQuery, encoded, engine)
                        if (ddg.summary.isNotBlank() || ddg.snippets.isNotEmpty()) {
                            ddg
                        } else {
                            val wiki = fetchWikipedia(cleanQuery, encoded)
                            if (wiki.summary.isNotBlank()) wiki.copy(engine = engine) else ddg
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                WebSearchResult(
                    engine = engine,
                    query = cleanQuery,
                    summary = "Web search error: ${e.message ?: "Unable to fetch results"}",
                    sourceUrl = "${engine.searchUrlPrefix}$encoded"
                )
            }
        }

    private fun fetchDuckDuckGo(query: String, encoded: String, selectedEngine: SearchEngine): WebSearchResult {
        val url = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
        val body = httpGet(url)
        val json = JSONObject(body)
        val abstractText = json.optString("AbstractText", "").trim()
        val abstractUrl = json.optString("AbstractURL", "").takeIf { it.isNotBlank() }
        val answer = json.optString("Answer", "").trim()
        val heading = json.optString("Heading", "").trim()

        val snippets = mutableListOf<String>()
        if (answer.isNotBlank()) snippets.add(answer)
        if (abstractText.isNotBlank()) {
            snippets.add(if (heading.isNotBlank()) "$heading: $abstractText" else abstractText)
        }
        val related = json.optJSONArray("RelatedTopics")
        if (related != null) {
            for (i in 0 until minOf(4, related.length())) {
                val item = related.optJSONObject(i) ?: continue
                val text = item.optString("Text", "").trim()
                if (text.isNotBlank()) snippets.add(text)
            }
        }

        val summary = when {
            abstractText.isNotBlank() -> abstractText
            answer.isNotBlank() -> answer
            snippets.isNotEmpty() -> snippets.first()
            else -> ""
        }
        return WebSearchResult(
            engine = selectedEngine,
            query = query,
            summary = summary,
            sourceUrl = abstractUrl ?: "${selectedEngine.searchUrlPrefix}$encoded",
            snippets = snippets
        )
    }

    private fun fetchWikipedia(query: String, encoded: String): WebSearchResult {
        // First search Wikipedia title
        val searchUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&format=json&srlimit=3"
        val searchJson = JSONObject(httpGet(searchUrl))
        val results = searchJson.optJSONObject("query")?.optJSONArray("search")
        val topTitle = results?.optJSONObject(0)?.optString("title").orEmpty()
        if (topTitle.isBlank()) {
            return WebSearchResult(SearchEngine.WIKIPEDIA, query, "", "https://en.wikipedia.org/w/index.php?search=$encoded")
        }

        val titleEncoded = URLEncoder.encode(topTitle.replace(" ", "_"), "UTF-8")
        val summaryUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/$titleEncoded"
        val summaryJson = JSONObject(httpGet(summaryUrl))
        val extract = summaryJson.optString("extract", "").trim()
        val pageUrl = summaryJson.optJSONObject("content_urls")
            ?.optJSONObject("desktop")
            ?.optString("page")
            ?.takeIf { it.isNotBlank() }

        val snippets = mutableListOf<String>()
        if (extract.isNotBlank()) snippets.add(extract)
        if (results != null) {
            for (i in 0 until minOf(3, results.length())) {
                val obj = results.optJSONObject(i) ?: continue
                val snippet = obj.optString("snippet", "").replace(Regex("<[^>]*>"), "").trim()
                if (snippet.isNotBlank()) snippets.add("${obj.optString("title")}: $snippet")
            }
        }
        return WebSearchResult(
            engine = SearchEngine.WIKIPEDIA,
            query = query,
            summary = extract,
            sourceUrl = pageUrl ?: "https://en.wikipedia.org/wiki/$titleEncoded",
            snippets = snippets
        )
    }

    private fun httpGet(urlStr: String): String {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", "JarviX-Android/1.0")
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            if (code in 200..299) {
                BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText().take(32_000) }
            } else {
                ""
            }
        } finally {
            connection?.disconnect()
        }
    }
}
