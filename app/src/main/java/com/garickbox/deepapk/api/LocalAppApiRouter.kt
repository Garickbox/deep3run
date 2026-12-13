package com.garickbox.deepapk.api

import android.content.Context
import com.garickbox.deepapk.BuildConfig
import com.garickbox.deepapk.ChatSafController
import com.garickbox.deepapk.ChatStore
import com.garickbox.deepapk.DeepSeekApi
import com.garickbox.deepapk.Message
import com.garickbox.deepapk.PresetStore
import com.garickbox.deepapk.ProjectFs
import com.garickbox.deepapk.SettingsStore
import com.garickbox.deepapk.StreamEvent
import com.garickbox.deepapk.TermuxBridge
import com.garickbox.deepapk.harness.AsyncJobManager
import com.garickbox.deepapk.harness.HarnessRegistry
import org.json.JSONArray
import org.json.JSONObject

data class ApiHttpResponse(
    val statusCode: Int,
    val statusText: String,
    val bodyJson: String
)

object LocalAppApiRouter {
    suspend fun route(
        ctx: Context,
        method: String,
        path: String,
        query: Map<String, String>,
        authHeader: String?,
        body: String
    ): ApiHttpResponse {
        val cleanMethod = method.uppercase()
        if (cleanMethod == "GET" && path == "/health") {
            return okJson(
                JSONObject()
                    .put("ok", true)
                    .put("app", "deep3run")
                    .put("version", BuildConfig.VERSION_NAME)
                    .put("build", BuildConfig.VERSION_CODE)
            )
        }

        val bearer = extractBearer(authHeader)
        if (!LocalAppApiConfig.isValidToken(ctx, bearer)) {
            return errJson(401, "Unauthorized", "Требуется корректный Bearer-токен")
        }

        return when {
            cleanMethod == "GET" && path == "/api/v1/status" -> handleStatus(ctx)
            cleanMethod == "GET" && path == "/api/v1/sessions" -> handleSessions(ctx, query["id"])
            cleanMethod == "GET" && path == "/api/v1/jobs" -> handleListJobs()
            cleanMethod == "POST" && path == "/api/v1/jobs" -> handleStartJob(ctx, body)
            cleanMethod == "POST" && path == "/api/v1/jobs/kill" -> handleKillJob(ctx, body)
            cleanMethod == "GET" && path == "/api/v1/fs/tree" -> handleFsTree(ctx, query["path"].orEmpty())
            cleanMethod == "GET" && path == "/api/v1/fs/read" -> handleFsRead(ctx, query)
            cleanMethod == "POST" && path == "/api/v1/chat/ask" -> handleChatAsk(ctx, body)
            else -> errJson(404, "Not Found", "Неизвестный endpoint: $cleanMethod $path")
        }
    }

    private fun handleStatus(ctx: Context): ApiHttpResponse {
        val st = SettingsStore.load(ctx)
        val enabledPlugins = HarnessRegistry.enabledIds(ctx).map { it.id }
        val obj = JSONObject()
            .put("ok", true)
            .put("provider", st.provider)
            .put("model", st.activeModelLabel())
            .put("hasKey", st.hasKey())
            .put("safReady", ProjectFs.isReady(ctx))
            .put("safLabel", ProjectFs.getLabel(ctx))
            .put("termuxPermission", TermuxBridge.hasRunPermission(ctx))
            .put("jobsCount", AsyncJobManager.list().size)
            .put("plugins", JSONArray(enabledPlugins))
        return okJson(obj)
    }

    private fun handleSessions(ctx: Context, sessionId: String?): ApiHttpResponse {
        val sessions = ChatStore.loadSessions(ctx)
        if (!sessionId.isNullOrBlank()) {
            val found = sessions.firstOrNull { it.id == sessionId }
                ?: return errJson(404, "Not Found", "Сессия не найдена")
            val msgs = if (found.messages.isNotEmpty()) found.messages else ChatStore.loadSessionMessages(ctx, found.id)
            val mArr = JSONArray()
            msgs.takeLast(40).forEach { m ->
                mArr.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("role", m.role)
                        .put("content", m.content)
                        .put("usage", m.usage)
                )
            }
            return okJson(
                JSONObject()
                    .put("ok", true)
                    .put("id", found.id)
                    .put("title", found.title)
                    .put("presetId", found.presetId)
                    .put("messages", mArr)
            )
        }
        val arr = JSONArray()
        sessions.take(50).forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("updatedAt", s.updatedAt)
                    .put("presetId", s.presetId)
            )
        }
        return okJson(JSONObject().put("ok", true).put("sessions", arr))
    }

    private fun handleListJobs(): ApiHttpResponse {
        val arr = JSONArray()
        AsyncJobManager.list().forEach { j ->
            arr.put(
                JSONObject()
                    .put("id", j.id)
                    .put("cmd", j.cmd)
                    .put("status", j.status)
                    .put("exitCode", j.exitCode)
                    .put("elapsedSec", j.elapsedSec)
                    .put("tailOutput", j.tailOutput)
            )
        }
        return okJson(JSONObject().put("ok", true).put("jobs", arr))
    }

    private fun handleStartJob(ctx: Context, body: String): ApiHttpResponse {
        if (!TermuxBridge.hasRunPermission(ctx)) {
            return errJson(403, "Forbidden", "Нет разрешения com.termux.permission.RUN_COMMAND")
        }
        val obj = runCatching { JSONObject(body) }.getOrNull()
            ?: return errJson(400, "Bad Request", "Ожидается JSON {\"cmd\":\"...\"}")
        val cmd = obj.optString("cmd").trim()
        if (cmd.isBlank()) return errJson(400, "Bad Request", "Поле cmd пустое")
        if (ChatSafController.isBlockedTermuxCmd(cmd)) {
            return errJson(403, "Forbidden", "Опасная команда отклонена политикой безопасности")
        }
        val rec = AsyncJobManager.start(ctx, cmd)
        return okJson(
            JSONObject()
                .put("ok", true)
                .put("id", rec.id)
                .put("status", rec.status)
        )
    }

    private fun handleKillJob(ctx: Context, body: String): ApiHttpResponse {
        val obj = runCatching { JSONObject(body) }.getOrNull()
            ?: return errJson(400, "Bad Request", "Ожидается JSON {\"id\":\"...\"}")
        val id = obj.optString("id").trim()
        if (id.isBlank()) return errJson(400, "Bad Request", "Поле id пустое")
        val killed = AsyncJobManager.kill(ctx, id)
        return okJson(JSONObject().put("ok", killed).put("id", id))
    }

    private fun handleFsTree(ctx: Context, rawPath: String): ApiHttpResponse {
        if (!ProjectFs.isReady(ctx)) return errJson(412, "Precondition Failed", "Папка SAF не подключена")
        val safePath = ProjectFs.sanitizeRelPath(rawPath)
            ?: return errJson(400, "Bad Request", "Некорректный путь")
        val tree = ProjectFs.listTree(ctx, safePath)
        return okJson(JSONObject().put("ok", true).put("path", safePath).put("tree", tree))
    }

    private fun handleFsRead(ctx: Context, query: Map<String, String>): ApiHttpResponse {
        if (!ProjectFs.isReady(ctx)) return errJson(412, "Precondition Failed", "Папка SAF не подключена")
        val safePath = ProjectFs.sanitizeRelPath(query["path"].orEmpty())
            ?.takeIf { it.isNotEmpty() }
            ?: return errJson(400, "Bad Request", "Некорректный путь к файлу")
        val start = query["start"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val end = query["end"]?.toIntOrNull()?.coerceAtLeast(start) ?: (start + 179)
        val content = ProjectFs.readFileLines(ctx, safePath, start, end)
        return okJson(JSONObject().put("ok", true).put("path", safePath).put("content", content))
    }

    private suspend fun handleChatAsk(ctx: Context, body: String): ApiHttpResponse {
        val obj = runCatching { JSONObject(body) }.getOrNull()
            ?: return errJson(400, "Bad Request", "Ожидается JSON {\"prompt\":\"...\"}")
        val prompt = obj.optString("prompt").trim()
        if (prompt.isBlank()) return errJson(400, "Bad Request", "Поле prompt пустое")
        val st = SettingsStore.load(ctx)
        if (!st.hasKey()) return errJson(412, "Precondition Failed", "Не задан API-ключ для ${st.providerLabel()}")
        val presetId = obj.optString("presetId", "default").ifBlank { "default" }
        val presets = PresetStore.load(ctx)
        val preset = presets.firstOrNull { it.id == presetId } ?: presets.first()
        val effective = st.copy(systemPrompt = preset.buildSystemPrompt())
        val reply = StringBuilder()
        var usage = ""
        var err = ""
        DeepSeekApi.chatStream(effective, listOf(Message(role = "user", content = prompt))).collect { ev ->
            when (ev) {
                is StreamEvent.Content -> reply.append(ev.delta)
                is StreamEvent.Done -> usage = ev.usage
                is StreamEvent.Error -> err = ev.msg
                else -> {}
            }
        }
        return if (err.isNotBlank() && reply.isEmpty()) {
            errJson(502, "Bad Gateway", err)
        } else {
            okJson(
                JSONObject()
                    .put("ok", true)
                    .put("presetId", preset.id)
                    .put("reply", reply.toString())
                    .put("usage", usage)
            )
        }
    }

    private fun extractBearer(authHeader: String?): String {
        val raw = authHeader?.trim().orEmpty()
        if (!raw.startsWith("Bearer ", ignoreCase = true)) return ""
        return raw.substring(7).trim()
    }

    private fun okJson(obj: JSONObject) = ApiHttpResponse(200, "OK", obj.toString())
    private fun errJson(code: Int, text: String, msg: String) =
        ApiHttpResponse(code, text, JSONObject().put("ok", false).put("error", msg).toString())
}
