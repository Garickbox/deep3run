package com.garickbox.deepapk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

class TermuxJobHandle {
    @Volatile var cancelled: Boolean = false
    @Volatile internal var pidFile: File? = null

    fun requestCancel(ctx: Context) {
        cancelled = true
        val pf = pidFile ?: return
        val pid = runCatching { if (pf.exists()) pf.readText().trim().toIntOrNull() else null }.getOrNull()
        if (pid != null && pid > 0) TermuxBridge.killPid(ctx, pid)
    }
}

internal object TermuxRunner {
    fun killPid(ctx: Context, pid: Int) {
        if (!TermuxBridge.hasRunPermission(ctx) || pid <= 0) return
        runCatching {
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                component = ComponentName("com.termux", "com.termux.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                putExtra(
                    "com.termux.RUN_COMMAND_ARGUMENTS",
                    arrayOf("-c", "kill -TERM -$pid 2>/dev/null || kill -TERM $pid 2>/dev/null || true")
                )
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            }
            ctx.startService(intent)
        }
    }

    private fun killPidFile(ctx: Context, pidFile: File) {
        val pid = runCatching { if (pidFile.exists()) pidFile.readText().trim().toIntOrNull() else null }.getOrNull()
        if (pid != null && pid > 0) killPid(ctx, pid)
    }

    fun tryRunCommandInline(ctx: Context, isPython: Boolean, code: String): Boolean {
        if (!TermuxBridge.hasRunPermission(ctx)) return false
        return try {
            val bin = if (isPython) "/data/data/com.termux/files/usr/bin/python"
            else "/data/data/com.termux/files/usr/bin/bash"
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                component = ComponentName("com.termux", "com.termux.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", bin)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", code))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
            }
            ctx.startService(intent)
            true
        } catch (e: Exception) {
            Log.w("deep2run", "tryRunCommandInline failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    fun tryRunCommandIntent(ctx: Context, isPython: Boolean, filePath: String): Boolean {
        if (!TermuxBridge.hasRunPermission(ctx)) return false
        return try {
            val bin = if (isPython) "/data/data/com.termux/files/usr/bin/python"
            else "/data/data/com.termux/files/usr/bin/bash"
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                component = ComponentName("com.termux", "com.termux.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", bin)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf(filePath))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
            }
            ctx.startService(intent)
            true
        } catch (e: Exception) {
            Log.w("deep2run", "tryRunCommandIntent failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    suspend fun runScriptAndWatch(
        ctx: Context,
        scriptText: String,
        interpreter: String,
        stallTimeoutSec: Int = 40,
        totalTimeoutSec: Int = 180,
        jobHandle: TermuxJobHandle? = null,
        onLogTail: ((String) -> Unit)? = null,
        onTick: (Int, String) -> Unit,
        onDone: (Int, String, Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            if (!TermuxBridge.hasRunPermission(ctx)) {
                withContext(Dispatchers.Main) {
                    onDone(-1, "Нет разрешения RUN_COMMAND. Настройки → Termux → Прямой запуск команд → Разрешить", 0)
                }
                return@withContext
            }
            val clean = scriptText.replace("\r\n", "\n").replace("\r", "\n")
            if (clean.isBlank()) {
                withContext(Dispatchers.Main) { onDone(-1, "Пустой скрипт", 0) }
                return@withContext
            }
            val pkg = ctx.packageName.ifBlank { "com.garickbox.deep3run" }
            val mediaRoot = File(Environment.getExternalStorageDirectory(), "Android/media/$pkg")
            val jobsDir = File(mediaRoot, "jobs")
            if (!jobsDir.exists() && !jobsDir.mkdirs()) {
                withContext(Dispatchers.Main) { onDone(-1, "Не удалось создать ${jobsDir.absolutePath}", 0) }
                return@withContext
            }
            TermuxStorageAndLog.cleanupOldJobs(jobsDir)
            val jobId = "job_${System.currentTimeMillis()}_${(1000..9999).random()}"
            val isPy = interpreter == "python3"
            val ext = if (isPy) "py" else "sh"
            val scriptFile = File(jobsDir, "$jobId.$ext")
            val logFile = File(jobsDir, "$jobId.log")
            val exitFile = File(jobsDir, "$jobId.exit")
            val pidFile = File(jobsDir, "$jobId.pid")
            jobHandle?.pidFile = pidFile
            scriptFile.writeText(clean)
            val interpBin = if (isPy) "python3" else "bash"
            val wrapper = "$interpBin '${scriptFile.absolutePath}' > '${logFile.absolutePath}' 2>&1 & CPID=\$!; echo \$CPID > '${pidFile.absolutePath}'; wait \$CPID; echo \$? > '${exitFile.absolutePath}'"
            try {
                val intent = Intent("com.termux.RUN_COMMAND").apply {
                    component = ComponentName("com.termux", "com.termux.app.RunCommandService")
                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", wrapper))
                    putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                }
                ctx.startService(intent)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onDone(-1, "Не удалось запустить Termux (${e.javaClass.simpleName}: ${e.message ?: ""}) — открой Termux или проверь автозапуск", 0)
                }
                return@withContext
            }
            val start = System.currentTimeMillis()
            var lastLen = 0L
            var lastChange = start
            while (true) {
                delay(1000)
                val elapsed = ((System.currentTimeMillis() - start) / 1000).toInt()
                if (jobHandle?.cancelled == true) {
                    killPidFile(ctx, pidFile)
                    val body = TermuxStorageAndLog.readLogSmart(logFile)
                    withContext(Dispatchers.Main) { onDone(-4, "$body\n[остановлено пользователем]".trim(), elapsed) }
                    return@withContext
                }
                val exitCode = if (exitFile.exists()) runCatching { exitFile.readText().trim().toIntOrNull() }.getOrNull() else null
                if (exitCode != null) {
                    val body = TermuxStorageAndLog.readLogSmart(logFile)
                    val tailText = TermuxStorageAndLog.readTailUtf8(logFile, 12000).takeLast(4000)
                    withContext(Dispatchers.Main) {
                        onLogTail?.invoke(tailText)
                        onDone(exitCode, body, elapsed)
                    }
                    return@withContext
                }
                val curLen = if (logFile.exists()) logFile.length() else 0L
                if (curLen > lastLen) { lastLen = curLen; lastChange = System.currentTimeMillis() }
                val lastLine = TermuxStorageAndLog.readLastLinesSummary(logFile)
                val liveTail = if (onLogTail != null) TermuxStorageAndLog.readTailUtf8(logFile, 12000).takeLast(4000) else ""
                withContext(Dispatchers.Main) {
                    onTick(elapsed, lastLine)
                    onLogTail?.invoke(liveTail)
                }
                val stall = (System.currentTimeMillis() - lastChange) / 1000
                if (stall > stallTimeoutSec) {
                    killPidFile(ctx, pidFile)
                    val body = TermuxStorageAndLog.readLogSmart(logFile)
                    withContext(Dispatchers.Main) { onDone(-2, "$body\n[stall: нет вывода ${stall}с]", elapsed) }
                    return@withContext
                }
                if (elapsed > totalTimeoutSec) {
                    killPidFile(ctx, pidFile)
                    val body = TermuxStorageAndLog.readLogSmart(logFile)
                    withContext(Dispatchers.Main) { onDone(-3, "$body\n[total: ${elapsed}с]", elapsed) }
                    return@withContext
                }
            }
        } catch (e: Throwable) {
            val msg = (e.message ?: e.javaClass.simpleName).take(400)
            withContext(Dispatchers.Main) { onDone(-1, "exception: $msg", 0) }
        }
    }
}
