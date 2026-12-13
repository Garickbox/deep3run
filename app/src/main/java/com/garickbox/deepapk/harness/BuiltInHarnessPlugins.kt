package com.garickbox.deepapk.harness

import android.content.Context
import com.garickbox.deepapk.ProjectFs
import com.garickbox.deepapk.TermuxBridge
import com.garickbox.deepapk.worker.WorkerClient
import com.garickbox.deepapk.worker.WorkerKeyPool

internal object AsyncJobsPlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.ASYNC_JOBS
    override val stripPatterns = listOf(
        Regex("""<job_start\b[^>]*>([\s\S]*?)</job_start>""", RegexOption.IGNORE_CASE),
        Regex("""<job_list\s*/?>""", RegexOption.IGNORE_CASE),
        Regex("""<job_output\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<job_kill\b[^>]*?/?>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String {
        if (!TermuxBridge.hasRunPermission(ctx)) return ""
        return "ФОНОВЫЕ ЗАДАЧИ (dsh-jobs): для долгих сборок/логов можно запускать асинхронно:\n" +
            "- <job_start>команда</job_start> — вернёт id (например j1)\n" +
            "- <job_list/>, <job_output id=\"j1\"/>, <job_kill id=\"j1\"/>"
    }

    override fun dynamicTurnTailNotice(ctx: Context, sessionId: String): String {
        val notices = AsyncJobManager.drainCompletionNotices()
        return if (notices.isBlank()) "" else "ЗАВЕРШЁННЫЕ ФОНОВЫЕ ЗАДАЧИ:\n$notices"
    }

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        Regex("""<job_start\b([^>]*)>([\s\S]*?)</job_start>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val cmd = ProjectFs.parseAttrs(m.groupValues[1])["cmd"].orEmpty().ifBlank { m.groupValues[2].trim() }
            if (cmd.isNotBlank()) {
                val rec = AsyncJobManager.start(ctx, cmd)
                out.add("[JOB STARTED] id=${rec.id} cmd=\"${rec.cmd.take(80)}\"")
            }
        }
        if (Regex("""<job_list\s*/?>""", RegexOption.IGNORE_CASE).containsMatchIn(rawAssistantText)) {
            val list = AsyncJobManager.list().take(12)
            val rows = if (list.isEmpty()) "(нет задач)"
            else list.joinToString("\n") { "${it.id}: ${it.status} (${it.elapsedSec}с, exit=${it.exitCode}) — ${it.cmd.take(50)}" }
            out.add("[JOB LIST]\n$rows")
        }
        Regex("""<job_output\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val id = ProjectFs.parseAttrs(m.groupValues[1])["id"].orEmpty()
            val rec = AsyncJobManager.get(id)
            if (rec == null) {
                out.add("[JOB $id] не найдена")
            } else {
                val rawOutput = SecretRedactor.redact(rec.tailOutput).ifBlank { "(пока пусто)" }
                val compressed = if (rawOutput.length > 3200 && WorkerKeyPool.loadConfig(ctx).autoCompressLargeLogs) {
                    val wk = WorkerClient.summarizeLargePayload(ctx, "job $id ${rec.cmd.take(40)}", rawOutput, "Оставить только ошибки, предупреждения и финальный результат")
                    if (wk.ok) "[Сводка Субподрядчика (${wk.usedKeyLabel})]\n${wk.text}" else rawOutput
                } else rawOutput
                out.add("[JOB OUTPUT $id · ${rec.status}]\n$compressed")
            }
        }
        Regex("""<job_kill\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val id = ProjectFs.parseAttrs(m.groupValues[1])["id"].orEmpty()
            val ok = AsyncJobManager.kill(ctx, id)
            out.add(if (ok) "[JOB KILLED] $id" else "[JOB $id] уже завершена или не найдена")
        }
        return out
    }
}

internal object GoalTrackerPlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.GOAL_TRACKER
    override val stripPatterns = listOf(
        Regex("""<goal_set\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<goal_done\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<present\b[^>]*?/?>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String =
        "ЦЕЛИ И ФАЙЛЫ: <goal_set title=\"цель\"/>, <goal_done summary=\"итог\"/>, " +
            "<present path=\"путь\" desc=\"описание\"/> для фиксации итоговых артефактов."

    override fun dynamicTurnTailNotice(ctx: Context, sessionId: String): String {
        val g = GoalAndPlanStore.getGoal(ctx, sessionId) ?: return ""
        return if (g.status == "ACTIVE") {
            "Активная цель сессии: «${g.title}» (раунд ${g.roundCount}/${g.maxRounds})."
        } else ""
    }

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        Regex("""<goal_set\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val title = ProjectFs.parseAttrs(m.groupValues[1])["title"].orEmpty().trim()
            if (title.isNotBlank()) {
                GoalAndPlanStore.setGoal(ctx, sessionId, SessionGoal(title = title, status = "ACTIVE"))
                out.add("[GOAL ACTIVE] $title")
            }
        }
        Regex("""<goal_done\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val sum = ProjectFs.parseAttrs(m.groupValues[1])["summary"].orEmpty().trim()
            val cur = GoalAndPlanStore.getGoal(ctx, sessionId)
            if (cur != null) GoalAndPlanStore.setGoal(ctx, sessionId, cur.copy(status = "COMPLETED", summary = sum))
            out.add("[GOAL COMPLETED] ${sum.ifBlank { "выполнено" }}")
        }
        Regex("""<present\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val attrs = ProjectFs.parseAttrs(m.groupValues[1])
            val path = attrs["path"].orEmpty().trim()
            val desc = attrs["desc"].orEmpty().trim()
            if (path.isNotBlank()) {
                GoalAndPlanStore.addDeliverable(ctx, sessionId, DeliverableItem(path, desc))
                out.add("[DELIVERABLE] $path" + if (desc.isNotBlank()) " — $desc" else "")
            }
        }
        return out
    }
}

internal object PlanModePlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.PLAN_MODE
    override val stripPatterns = listOf(
        Regex("""<plan_submit\b[^>]*>([\s\S]*?)</plan_submit>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String =
        "РЕЖИМ ПЛАНА: для сложных задач сначала предложи план через <plan_submit title=\"Название\">шаги</plan_submit>."

    override fun dynamicTurnTailNotice(ctx: Context, sessionId: String): String {
        val plan = GoalAndPlanStore.getPlan(ctx, sessionId)
        return if (plan != null && !plan.approved) {
            "ОЖИДАЕТСЯ ОДОБРЕНИЕ ПЛАНА «${plan.title}». Не меняй файлы, пока пользователь не одобрит."
        } else ""
    }

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        Regex("""<plan_submit\b([^>]*)>([\s\S]*?)</plan_submit>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val title = ProjectFs.parseAttrs(m.groupValues[1])["title"].orEmpty().ifBlank { "План действий" }
            val body = m.groupValues[2].trim()
            if (body.isNotBlank()) {
                GoalAndPlanStore.setPlan(ctx, sessionId, SessionPlan(title, body, approved = false))
            }
        }
        return emptyList()
    }
}

internal object DevToolkitPlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.DEV_TOOLKIT
    override val stripPatterns = listOf(
        Regex("""<tool_calc\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<tool_json\b[^>]*>([\s\S]*?)</tool_json>""", RegexOption.IGNORE_CASE),
        Regex("""<tool_regex\b[^>]*>([\s\S]*?)</tool_regex>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String =
        "ЛОКАЛЬНЫЕ ИНСТРУМЕНТЫ (0 токенов): <tool_calc expr=\"...\"/>, <tool_json>{...}</tool_json>, <tool_regex pattern=\"...\">текст</tool_regex>."

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        Regex("""<tool_calc\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val expr = ProjectFs.parseAttrs(m.groupValues[1])["expr"].orEmpty()
            if (expr.isNotBlank()) out.add("[CALC $expr] = ${DevToolkitAndSkills.evalMath(expr)}")
        }
        Regex("""<tool_json\b[^>]*>([\s\S]*?)</tool_json>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            out.add("[JSON]\n${DevToolkitAndSkills.formatJson(m.groupValues[1])}")
        }
        Regex("""<tool_regex\b([^>]*)>([\s\S]*?)</tool_regex>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val pat = ProjectFs.parseAttrs(m.groupValues[1])["pattern"].orEmpty()
            if (pat.isNotBlank()) out.add("[REGEX /$pat/]\n${DevToolkitAndSkills.testRegex(pat, m.groupValues[2])}")
        }
        return out
    }
}

internal object McpHttpPlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.MCP_HTTP
    override val stripPatterns = listOf(
        Regex("""<mcp_call\b[^>]*>([\s\S]*?)</mcp_call>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String {
        val servers = McpHttpClient.listServers(ctx)
        if (servers.isEmpty()) return ""
        val names = servers.joinToString(", ") { it.name }
        return "MCP-СЕРВЕРЫ ($names): вызывай <mcp_call server=\"имя\" tool=\"инструмент\">{\"arg\":1}</mcp_call>."
    }

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        Regex("""<mcp_call\b([^>]*)>([\s\S]*?)</mcp_call>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).forEach { m ->
            val attrs = ProjectFs.parseAttrs(m.groupValues[1])
            val srv = attrs["server"].orEmpty()
            val tool = attrs["tool"].orEmpty()
            if (srv.isNotBlank() && tool.isNotBlank()) {
                val rawOutput = McpHttpClient.callTool(ctx, srv, tool, m.groupValues[2].trim())
                val compressed = if (rawOutput.length > 3200 && WorkerKeyPool.loadConfig(ctx).autoCompressLargeLogs) {
                    val wk = WorkerClient.summarizeLargePayload(ctx, "mcp $srv/$tool", rawOutput, "Сохранить ключевые поля и результат, без лишнего шума")
                    if (wk.ok) "[Сводка Субподрядчика (${wk.usedKeyLabel})]\n${wk.text}" else rawOutput
                } else rawOutput
                out.add("[MCP $srv/$tool]\n$compressed")
            }
        }
        return out
    }
}
