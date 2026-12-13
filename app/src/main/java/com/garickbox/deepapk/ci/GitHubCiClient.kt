package com.garickbox.deepapk.ci

import android.content.Context
import com.garickbox.deepapk.worker.WorkerClient
import com.garickbox.deepapk.worker.WorkerKeyPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class CiWorkflowRun(
    val id: Long,
    val runNumber: Int,
    val name: String,
    val status: String,
    val conclusion: String,
    val headBranch: String,
    val shortSha: String,
    val commitTitle: String,
    val htmlUrl: String
)

data class CiJobSummary(
    val id: Long,
    val name: String,
    val conclusion: String,
    val failedSteps: List<String>
)

object GitHubCiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun buildReq(url: String, token: String): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "deep3run-android")
        if (token.isNotBlank()) b.header("Authorization", "Bearer ${token.trim()}")
        return b
    }

    fun fetchLatestRuns(repo: String, token: String, limit: Int = 5): Result<List<CiWorkflowRun>> {
        val clean = CiLogTrimmer.extractOwnerRepo(repo)
            ?: return Result.failure(IllegalArgumentException("Неверный формат repo: ожидается owner/repo"))
        val url = "https://api.github.com/repos/$clean/actions/runs?per_page=${limit.coerceIn(1, 10)}"
        return runCatching {
            client.newCall(buildReq(url, token).build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("GitHub HTTP ${resp.code}: ${body.take(180)}")
                val arr = JSONObject(body).optJSONArray("workflow_runs") ?: return@use emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val msg = o.optJSONObject("head_commit")?.optString("message").orEmpty()
                        .lineSequence().firstOrNull().orEmpty().take(72)
                    CiWorkflowRun(
                        id = o.optLong("id"),
                        runNumber = o.optInt("run_number"),
                        name = o.optString("name", "CI"),
                        status = o.optString("status", ""),
                        conclusion = o.optString("conclusion", ""),
                        headBranch = o.optString("head_branch", ""),
                        shortSha = o.optString("head_sha", "").take(7),
                        commitTitle = msg,
                        htmlUrl = o.optString("html_url", "")
                    )
                }
            }
        }
    }

    fun fetchRunJobs(repo: String, runId: Long, token: String): Result<List<CiJobSummary>> {
        val clean = CiLogTrimmer.extractOwnerRepo(repo)
            ?: return Result.failure(IllegalArgumentException("Неверный repo"))
        val url = "https://api.github.com/repos/$clean/actions/runs/$runId/jobs"
        return runCatching {
            client.newCall(buildReq(url, token).build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("GitHub HTTP ${resp.code}")
                val arr = JSONObject(body).optJSONArray("jobs") ?: return@use emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    val j = arr.optJSONObject(i) ?: return@mapNotNull null
                    val steps = j.optJSONArray("steps")
                    val failed = mutableListOf<String>()
                    if (steps != null) {
                        for (s in 0 until steps.length()) {
                            val so = steps.optJSONObject(s) ?: continue
                            val conc = so.optString("conclusion", "")
                            if (conc == "failure" || conc == "cancelled") {
                                failed.add("${so.optInt("number")}. ${so.optString("name")} ($conc)")
                            }
                        }
                    }
                    CiJobSummary(
                        id = j.optLong("id"),
                        name = j.optString("name", "job"),
                        conclusion = j.optString("conclusion", j.optString("status", "")),
                        failedSteps = failed
                    )
                }
            }
        }
    }

    fun fetchFailureLog(
        ctx: Context,
        repo: String,
        runId: Long,
        token: String,
        compressWithWorker: Boolean = true
    ): Result<String> {
        val clean = CiLogTrimmer.extractOwnerRepo(repo)
            ?: return Result.failure(IllegalArgumentException("Неверный repo"))
        val jobs = fetchRunJobs(clean, runId, token).getOrDefault(emptyList())
        val stepHeader = buildString {
            append("Репозиторий: $clean · Run #$runId\n")
            jobs.forEach { j ->
                append("Job: ${j.name} -> ${j.conclusion}\n")
                j.failedSteps.forEach { append("  Упавший шаг: $it\n") }
            }
        }

        val zipUrl = "https://api.github.com/repos/$clean/actions/runs/$runId/logs"
        val rawExtracted = if (token.isNotBlank()) {
            runCatching {
                client.newCall(buildReq(zipUrl, token).build()).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val bytes = resp.body?.bytes() ?: error("Пустой архив логов")
                    extractErrorsFromLogZip(bytes)
                }
            }.getOrNull()
        } else null

        if (!rawExtracted.isNullOrBlank()) {
            val trimmed = CiLogTrimmer.trimBuildLog(rawExtracted, 6500)
            if (compressWithWorker && WorkerKeyPool.loadConfig(ctx).autoCompressLargeLogs && trimmed.length > 3200) {
                val wk = WorkerClient.summarizeLargePayload(ctx, "$clean CI #$runId", "$stepHeader\n$trimmed", "Найти причину падения сборки/тестов")
                if (wk.ok) return Result.success("$stepHeader\n[Сводка Субподрядчика (${wk.usedKeyLabel})]\n${wk.text}")
            }
            return Result.success("$stepHeader\n$trimmed")
        }

        val noTokHint = if (token.isBlank()) {
            "GitHub API не отдаёт ZIP-логи без токена (403). Укажи GitHub PAT в CI-настройках ИЛИ выполни в Termux:\ngh run view $runId -R $clean --log-failed"
        } else {
            "Не удалось скачать ZIP-лог (проверь scope actions:read токена)."
        }
        return Result.success("$stepHeader\n$noTokHint")
    }

    private fun extractErrorsFromLogZip(zipBytes: ByteArray): String {
        val scored = mutableListOf<Pair<Int, String>>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".txt")) {
                    val content = zis.bufferedReader(Charsets.UTF_8).readText()
                    var score = 0
                    if (content.contains("FAILURE:", true) || content.contains("Execution failed", true)) score += 10
                    if (content.contains("e: file://", true)) score += 12
                    if (content.contains("FAILED", false)) score += 6
                    if (score > 0) scored.add(score to "=== ${entry.name} ===\n$content")
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return scored.sortedByDescending { it.first }
            .take(3)
            .joinToString("\n\n") { it.second }
    }
}
