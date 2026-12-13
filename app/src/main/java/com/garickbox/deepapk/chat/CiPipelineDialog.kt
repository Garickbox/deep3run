package com.garickbox.deepapk.chat

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garickbox.deepapk.DeepSeekBlue
import com.garickbox.deepapk.TermuxBridge
import com.garickbox.deepapk.UpdateChecker
import com.garickbox.deepapk.UpdateInfo
import com.garickbox.deepapk.ci.CiConfigStore
import com.garickbox.deepapk.ci.CiWorkflowRun
import com.garickbox.deepapk.ci.GitHubCiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CiPipelineDialog(
    onRunTermuxPush: (String) -> Unit,
    onInsertLogToChat: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf(CiConfigStore.load(ctx)) }
    val resolvedPair = remember(cfg.manualRepo) { CiConfigStore.resolveActiveRepo(ctx) }
    var activeRepoInput by remember { mutableStateOf(resolvedPair.first) }
    var patInput by remember { mutableStateOf(cfg.githubToken) }
    var termuxDir by remember { mutableStateOf(CiConfigStore.resolveTermuxDir(ctx)) }
    var commitMsg by remember { mutableStateOf("fix: update") }
    var runs by remember { mutableStateOf<List<CiWorkflowRun>>(emptyList()) }
    var statusMsg by remember { mutableStateOf("Источник: ${resolvedPair.second}") }
    var busy by remember { mutableStateOf(false) }
    var releaseInfo by remember { mutableStateOf<UpdateInfo?>(null) }

    fun refreshRuns() {
        if (busy) return
        busy = true; statusMsg = "Запрашиваю Actions $activeRepoInput…"
        scope.launch {
            val res = withContext(Dispatchers.IO) { GitHubCiClient.fetchLatestRuns(activeRepoInput, patInput, 5) }
            busy = false
            res.fold(
                onSuccess = { list ->
                    runs = list
                    statusMsg = if (list.isEmpty()) "Запусков пока нет" else "Найдено запусков: ${list.size}"
                },
                onFailure = { statusMsg = "Ошибка: ${it.message}" }
            )
        }
    }

    LaunchedEffect(Unit) { refreshRuns() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🚀 GitHub + Termux CI", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = activeRepoInput.equals(CiConfigStore.SELF_REPO, true),
                        onClick = {
                            activeRepoInput = CiConfigStore.SELF_REPO
                            termuxDir = "~/deep2run"
                            CiConfigStore.save(ctx, cfg.copy(manualRepo = activeRepoInput, termuxDir = termuxDir, githubToken = patInput))
                            refreshRuns()
                        },
                        label = { Text("🛠 Себя (deep3run)", fontSize = 11.5.sp) }
                    )
                    CiConfigStore.detectSafRepo(ctx)?.let { saf ->
                        FilterChip(
                            selected = activeRepoInput.equals(saf, true),
                            onClick = {
                                activeRepoInput = saf
                                CiConfigStore.save(ctx, cfg.copy(manualRepo = "", termuxDir = termuxDir, githubToken = patInput))
                                refreshRuns()
                            },
                            label = { Text("📂 SAF ($saf)", fontSize = 11.5.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = activeRepoInput,
                    onValueChange = { activeRepoInput = it },
                    label = { Text("Репозиторий (owner/repo)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = termuxDir,
                    onValueChange = { termuxDir = it },
                    label = { Text("Папка Termux (напр. ~/deep2run)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = patInput,
                    onValueChange = { patInput = it },
                    label = { Text("GitHub PAT (опц., для скачивания ZIP-логов)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = commitMsg,
                    onValueChange = { commitMsg = it },
                    label = { Text("Commit сообщение для Push") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            val updated = cfg.copy(manualRepo = activeRepoInput, githubToken = patInput, termuxDir = termuxDir)
                            cfg = updated; CiConfigStore.save(ctx, updated)
                            refreshRuns()
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) { Text("🔄 Статус CI", fontSize = 12.sp) }

                    OutlinedButton(
                        onClick = {
                            val updated = cfg.copy(manualRepo = activeRepoInput, githubToken = patInput, termuxDir = termuxDir)
                            cfg = updated; CiConfigStore.save(ctx, updated)
                            val safeMsg = commitMsg.replace("\"", "'").ifBlank { "update" }
                            val pushCmd = "cd $termuxDir && git status -s && git add -A && (git commit -m \"$safeMsg\" || true) && git push"
                            onDismiss()
                            onRunTermuxPush(pushCmd)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) { Text("📤 Push Termux", fontSize = 12.sp) }
                }

                if (statusMsg.isNotBlank()) {
                    Text(statusMsg, fontSize = 11.5.sp, color = DeepSeekBlue)
                }

                runs.forEach { run ->
                    val badge = when {
                        run.status != "completed" -> "⏳"
                        run.conclusion == "success" -> "✅"
                        else -> "❌"
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(9.dp)) {
                            Text(
                                "$badge #${run.runNumber} · ${run.shortSha} · ${run.conclusion.ifBlank { run.status }}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (run.commitTitle.isNotBlank()) {
                                Text(run.commitTitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (run.conclusion == "failure") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        enabled = !busy,
                                        onClick = {
                                            busy = true; statusMsg = "Читаю лог ошибки #${run.runNumber}…"
                                            scope.launch {
                                                val logRes = withContext(Dispatchers.IO) {
                                                    GitHubCiClient.fetchFailureLog(ctx, activeRepoInput, run.id, patInput)
                                                }
                                                busy = false
                                                logRes.fold(
                                                    onSuccess = { trimmed ->
                                                        onDismiss()
                                                        onInsertLogToChat("Билд #${run.runNumber} ($activeRepoInput) упал. Разбери и исправь:\n\n$trimmed")
                                                    },
                                                    onFailure = { statusMsg = "Ошибка лога: ${it.message}" }
                                                )
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp)
                                    ) { Text("🪵 Лог ошибки → в чат", fontSize = 11.5.sp) }

                                    if (TermuxBridge.hasRunPermission(ctx)) {
                                        TextButton(
                                            onClick = {
                                                onDismiss()
                                                onRunTermuxPush("gh run view ${run.id} -R $activeRepoInput --log-failed | tail -n 120")
                                            },
                                            contentPadding = PaddingValues(horizontal = 4.dp)
                                        ) { Text("💻 gh лог", fontSize = 11.5.sp) }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true; statusMsg = "Ищу последний APK-релиз $activeRepoInput…"
                        scope.launch {
                            val rel = withContext(Dispatchers.IO) { UpdateChecker.check(activeRepoInput) }
                            busy = false
                            releaseInfo = rel
                            statusMsg = if (rel == null) "APK-релиз в $activeRepoInput не найден"
                            else "Доступен APK: ${rel.fileName} (build-${rel.latestBuild})"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("📲 Проверить APK-релиз ($activeRepoInput)", fontSize = 12.sp) }

                releaseInfo?.let { rel ->
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true; statusMsg = "Скачиваю ${rel.fileName}…"
                            scope.launch {
                                val f = withContext(Dispatchers.IO) {
                                    UpdateChecker.downloadApk(ctx, rel) { pct -> statusMsg = "Скачивание: $pct%" }
                                }
                                busy = false
                                if (f != null) {
                                    Toast.makeText(ctx, "Запуск установки ${rel.fileName}", Toast.LENGTH_SHORT).show()
                                    UpdateChecker.installApk(ctx, f)
                                } else {
                                    statusMsg = "Ошибка загрузки APK"
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("⬇ Установить ${rel.fileName}") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}
