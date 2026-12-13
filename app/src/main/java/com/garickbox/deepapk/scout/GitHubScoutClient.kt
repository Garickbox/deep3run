package com.garickbox.deepapk.scout

import android.util.Base64
import com.garickbox.deepapk.ci.CiLogTrimmer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ScoutRepoHit(
    val fullName: String,
    val stars: Int,
    val language: String,
    val description: String,
    val htmlUrl: String
)

data class ScoutProposal(
    val repo: String,
    val title: String,
    val stars: String,
    val url: String,
    val body: String
)

object GitHubScoutParser {
    private val PROP_RX = Regex("""<scout_proposal\b([^>]*)>([\s\S]*?)</scout_proposal>""", RegexOption.IGNORE_CASE)

    fun parseProposals(text: String): List<ScoutProposal> {
        return PROP_RX.findAll(text).mapNotNull { m ->
            val attrs = com.garickbox.deepapk.ProjectFs.parseAttrs(m.groupValues[1])
            val repo = attrs["repo"].orEmpty().trim()
            val title = attrs["title"].orEmpty().trim().ifBlank { repo.ifBlank { "Решение с GitHub" } }
            val body = m.groupValues[2].trim()
            if (body.isBlank()) return@mapNotNull null
            ScoutProposal(
                repo = repo,
                title = title,
                stars = attrs["stars"].orEmpty().trim(),
                url = attrs["url"].orEmpty().trim().ifBlank { if (repo.contains('/')) "https://github.com/$repo" else "" },
                body = body
            )
        }.toList()
    }

    fun stripProposals(text: String): String =
        PROP_RX.replace(text, "").replace(Regex("""\n{3,}"""), "\n\n").trim()
}

object GitHubScoutClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    private fun req(url: String, token: String): Request {
        val b = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "deep3run-scout")
        if (token.isNotBlank()) b.header("Authorization", "Bearer ${token.trim()}")
        return b.build()
    }

    fun searchRepositories(query: String, lang: String = "", token: String = "", limit: Int = 5): Result<List<ScoutRepoHit>> {
        val cleanQ = buildString {
            append(query.trim())
            if (lang.isNotBlank()) append(" language:${lang.trim()}")
        }.trim()
        if (cleanQ.isBlank()) return Result.failure(IllegalArgumentException("Пустой поисковый запрос"))
        val enc = URLEncoder.encode(cleanQ, "UTF-8")
        val url = "https://api.github.com/search/repositories?q=$enc&sort=stars&order=desc&per_page=${limit.coerceIn(1, 8)}"
        return runCatching {
            client.newCall(req(url, token)).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("GitHub Search HTTP ${resp.code}: ${body.take(150)}")
                val items = JSONObject(body).optJSONArray("items") ?: return@use emptyList()
                (0 until items.length()).mapNotNull { i ->
                    val o = items.optJSONObject(i) ?: return@mapNotNull null
                    ScoutRepoHit(
                        fullName = o.optString("full_name"),
                        stars = o.optInt("stargazers_count"),
                        language = o.optString("language", ""),
                        description = o.optString("description", "").take(180),
                        htmlUrl = o.optString("html_url")
                    )
                }
            }
        }
    }

    fun readRepoPath(repo: String, path: String = "", token: String = ""): Result<String> {
        val cleanRepo = CiLogTrimmer.extractOwnerRepo(repo)
            ?: return Result.failure(IllegalArgumentException("Неверный repo: $repo"))
        val cleanPath = path.trim().trimStart('/').replace("..", "")
        val url = if (cleanPath.isBlank()) "https://api.github.com/repos/$cleanRepo/readme"
        else "https://api.github.com/repos/$cleanRepo/contents/$cleanPath"
        return runCatching {
            client.newCall(req(url, token)).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("GitHub HTTP ${resp.code}: ${body.take(140)}")
                if (body.trimStart().startsWith("[")) {
                    val arr = JSONArray(body)
                    (0 until arr.length()).take(40).joinToString("\n") { idx ->
                        val item = arr.getJSONObject(idx)
                        val type = if (item.optString("type") == "dir") "/" else ""
                        "${item.optString("path")}$type (${item.optInt("size")} B)"
                    }
                } else {
                    val o = JSONObject(body)
                    val encoded = o.optString("content", "").replace("\n", "")
                    if (encoded.isNotBlank()) {
                        val decoded = String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
                        decoded.take(6500)
                    } else {
                        o.optString("download_url", body.take(1200))
                    }
                }
            }
        }
    }
}
