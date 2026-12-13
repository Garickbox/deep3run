package com.garickbox.deepapk

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garickbox.deepapk.api.LocalAppApiConfig
import com.garickbox.deepapk.api.LocalAppApiServer
import com.garickbox.deepapk.harness.DevToolkitAndSkills
import com.garickbox.deepapk.harness.HarnessPluginId
import com.garickbox.deepapk.harness.HarnessRegistry
import com.garickbox.deepapk.harness.McpHttpClient
import com.garickbox.deepapk.harness.McpServerConfig
import com.garickbox.deepapk.migration.DeepApkMigrator

@Composable
internal fun HarnessPluginsDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(HarnessRegistry.enabledIds(ctx)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🧩 Плагины DeepSeek Harness", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                HarnessPluginId.values().forEach { plugin ->
                    val checked = plugin in enabled
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val next = !checked
                                HarnessRegistry.setEnabled(ctx, plugin, next)
                                enabled = HarnessRegistry.enabledIds(ctx)
                            }
                            .padding(vertical = 6.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { v ->
                                HarnessRegistry.setEnabled(ctx, plugin, v)
                                enabled = HarnessRegistry.enabledIds(ctx)
                            }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(plugin.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(plugin.subtitle, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } }
    )
}

@Composable
internal fun McpServersDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var servers by remember { mutableStateOf(McpHttpClient.listServers(ctx)) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🔌 MCP HTTP-серверы", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (servers.isEmpty()) {
                    Text("Нет добавленных MCP-серверов.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    servers.forEachIndexed { idx, s ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                Text(s.url, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = {
                                val next = servers.filterIndexed { i, _ -> i != idx }
                                McpHttpClient.saveServers(ctx, next)
                                servers = next
                            }) { Text("Удалить", color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                        }
                        if (idx < servers.lastIndex) HorizontalDivider()
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Имя (напр. docs)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL (http:// или https://)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("Bearer token (опц.)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        if (name.isBlank() || !McpHttpClient.isValidHttpUrl(url)) {
                            Toast.makeText(ctx, "Укажи имя и корректный HTTP(S) URL", Toast.LENGTH_SHORT).show()
                        } else {
                            val next = servers + McpServerConfig(name.trim(), url.trim(), token.trim())
                            McpHttpClient.saveServers(ctx, next)
                            servers = next; name = ""; url = ""; token = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("+ Добавить MCP") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

@Composable
internal fun LocalApiDialog(onStatusChanged: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(LocalAppApiConfig.isEnabled(ctx)) }
    var portStr by remember { mutableStateOf(LocalAppApiConfig.getPort(ctx).toString()) }
    var token by remember { mutableStateOf(LocalAppApiConfig.getOrCreateToken(ctx)) }
    var running by remember { mutableStateOf(LocalAppApiServer.isRunning()) }
    val curlCmd = "curl -H \"Authorization: Bearer $token\" http://127.0.0.1:${portStr.toIntOrNull() ?: 8765}/api/v1/status"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🌐 Локальный API приложения", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Сервер 127.0.0.1", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(if (running) "Работает на порту ${LocalAppApiServer.currentPort()}" else "Остановлен", fontSize = 11.5.sp, color = DeepSeekBlue)
                    }
                    Switch(checked = enabled, onCheckedChange = { v ->
                        enabled = v
                        LocalAppApiConfig.setEnabled(ctx, v)
                        LocalAppApiServer.syncWithConfig(ctx)
                        running = LocalAppApiServer.isRunning()
                        onStatusChanged()
                    })
                }
                OutlinedTextField(
                    value = portStr,
                    onValueChange = { portStr = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("Порт (1024..65535)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val p = portStr.toIntOrNull()?.coerceIn(1024, 65535) ?: 8765
                        portStr = p.toString()
                        LocalAppApiConfig.setPort(ctx, p)
                        LocalAppApiServer.syncWithConfig(ctx)
                        running = LocalAppApiServer.isRunning()
                        onStatusChanged()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Применить порт") }

                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text("Bearer-токен: ${token.take(8)}••••${token.takeLast(6)}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(4.dp))
                        Text("Endpoints: /health, /api/v1/status, /api/v1/sessions, /api/v1/jobs, /api/v1/fs/tree, /api/v1/fs/read, /api/v1/chat/ask", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        TermuxBridge.copyToClipboard(ctx, token)
                        Toast.makeText(ctx, "Токен скопирован", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("❐ Токен", fontSize = 12.sp) }
                    OutlinedButton(onClick = {
                        TermuxBridge.copyToClipboard(ctx, curlCmd)
                        Toast.makeText(ctx, "curl скопирован", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("❐ curl", fontSize = 12.sp) }
                    OutlinedButton(onClick = {
                        token = LocalAppApiConfig.rotateToken(ctx)
                        Toast.makeText(ctx, "Токен перевыпущен", Toast.LENGTH_SHORT).show()
                    }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("↻", fontSize = 13.sp) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

@Composable
internal fun MigrationDialog(onImportedSettings: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var reportText by remember { mutableStateOf("") }

    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val res = DeepApkMigrator.importFromUri(ctx, uri)
            reportText = res.message
            if (res.ok && res.importedSettings) onImportedSettings()
        }
    }
    val rulePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val raw = runCatching { ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }.getOrNull().orEmpty()
            val name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
            val preset = DevToolkitAndSkills.importExternalSkillMarkdown(raw, name)
            if (preset == null) {
                reportText = "Не удалось импортировать пустой файл"
            } else {
                val list = PresetStore.load(ctx).filterNot { it.id == preset.id }.toMutableList()
                list.add(preset)
                PresetStore.save(ctx, list)
                reportText = "Импортирован агент/правило «${preset.name}»"
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📦 Миграция DeepApk → deep3run", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Ключи, модели и агенты полностью совместимы с DeepApk. Экспортируй бэкап или загрузи .json / .cursorrules / SKILL.md.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        val path = DeepApkMigrator.exportToDownloads(ctx, includeChats = true)
                        reportText = if (path != null) "Сохранено: $path" else "Ошибка сохранения бэкапа"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("📤 Экспорт бэкапа (.deep2run.json)") }
                OutlinedButton(
                    onClick = { backupPicker.launch(arrayOf("application/json", "text/*", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("📥 Импорт бэкапа / пресетов JSON") }
                OutlinedButton(
                    onClick = { rulePicker.launch(arrayOf("text/*", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("🧩 Импорт .cursorrules / SKILL.md") }
                if (reportText.isNotBlank()) {
                    Text(reportText, fontSize = 12.sp, color = DeepSeekBlue, fontWeight = FontWeight.Medium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}
