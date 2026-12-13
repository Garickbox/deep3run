package com.garickbox.deepapk

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.garickbox.deepapk.harness.ContextCompactor
import com.garickbox.deepapk.harness.GoalAndPlanStore
import com.garickbox.deepapk.harness.HarnessPluginId
import com.garickbox.deepapk.harness.HarnessRegistry
import com.garickbox.deepapk.worker.WorkerKeyPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ChatScreen(
    isDark: Boolean,
    incomingShare: IncomingShare? = null,
    onConsumeShare: () -> Unit = {},
    incomingSkill: SkillPackage? = null,
    onConsumeSkill: () -> Unit = {},
    incomingDeepLink: IncomingDeepLink? = null,
    onConsumeDeepLink: () -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    var settings by remember { mutableStateOf(SettingsStore.load(ctx)) }
    var input by remember { mutableStateOf("") }
    var drawerSearch by remember { mutableStateOf("") }
    var balanceText by remember { mutableStateOf("") }
    val attachments = remember { mutableStateListOf<AttachedFile>() }
    val sessions = remember { mutableStateListOf<ChatSession>().apply { addAll(initChatSessionsList(ctx)) } }
    var activeSessionId by remember { mutableStateOf(ChatStore.getActiveSessionId(ctx)?.takeIf { id -> sessions.any { it.id == id } } ?: sessions.first().id) }
    val messages = remember { mutableStateListOf<Message>().apply { sessions.firstOrNull { it.id == activeSessionId }?.messages?.let { addAll(it) } } }

    var streaming by remember { mutableStateOf(false) }
    var streamJob by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf("") }
    var safStatus by remember { mutableStateOf("") }
    var safRetryTargetIdx by remember { mutableStateOf(-1) }
    var safRetryOps by remember { mutableStateOf<List<FsReadOp>>(emptyList()) }
    var cancelRequested by remember { mutableStateOf(false) }
    var reasoningExpanded by remember { mutableStateOf<Set<Long>>(emptySet()) }

    var contextMenuMsg by remember { mutableStateOf<Message?>(null) }
    var selectTextMsg by remember { mutableStateOf<Message?>(null) }
    var codePickerBlocks by remember { mutableStateOf<List<MdBlock.Code>?>(null) }
    var termuxRunner by remember { mutableStateOf<TermuxRunnerState?>(null) }
    var showAnchorsDialog by remember { mutableStateOf(false) }
    var presets by remember { mutableStateOf(PresetStore.load(ctx)) }
    var activePresetId by remember { mutableStateOf(sessions.firstOrNull { it.id == activeSessionId }?.presetId ?: "default") }
    var showPresetsDialog by remember { mutableStateOf(false) }
    var editingPreset by remember { mutableStateOf<PromptPreset?>(null) }
    var addSkillDraft by remember { mutableStateOf<String?>(null) }
    var projectLabel by remember { mutableStateOf(ProjectFs.getLabel(ctx)) }
    var projectAutoRead by remember { mutableStateOf(ProjectFs.isEnabled(ctx)) }
    var projectAutoTermux by remember { mutableStateOf(ProjectFs.isAutoTermux(ctx)) }
    var autoTermuxHandle by remember { mutableStateOf<TermuxJobHandle?>(null) }
    var showProjectFsDialog by remember { mutableStateOf(false) }
    var showOcrBaseDialog by remember { mutableStateOf(false) }
    var ocrBusy by remember { mutableStateOf(false) }
    var ocrCur by remember { mutableStateOf(0) }
    var ocrTotal by remember { mutableStateOf(0) }
    var ocrJob by remember { mutableStateOf<Job?>(null) }
    var ocrRefreshKey by remember { mutableStateOf(0) }
    var showJobsDialog by remember { mutableStateOf(false) }
    var showPlanDialog by remember { mutableStateOf(false) }
    var showDeliverablesDialog by remember { mutableStateOf(false) }
    var showCiDialog by remember { mutableStateOf(false) }
    var workerBusy by remember { mutableStateOf(false) }
    var harnessRefreshKey by remember { mutableStateOf(0) }
    var sectorEnd by remember { mutableStateOf(messages.size) }
    var sectorStart by remember { mutableStateOf((messages.size - SECTOR_SIZE).coerceAtLeast(0)) }
    var showAttachMenu by remember { mutableStateOf(false) }
    fun resetSectorToTail() { sectorEnd = messages.size; sectorStart = (messages.size - SECTOR_SIZE).coerceAtLeast(0) }
    fun focusSectorAround(idx: Int) { sectorStart = (idx - 10).coerceAtLeast(0); sectorEnd = (idx + 20).coerceAtMost(messages.size) }
    val launchers = rememberChatLaunchers(
        scope, attachments, ocrBusy,
        { lbl -> projectLabel = lbl; projectAutoRead = true },
        { b, c, t -> ocrBusy = b; ocrCur = c; ocrTotal = t },
        { ocrJob = it }, { ocrRefreshKey++ }
    )

    LaunchedEffect(Unit) {
        settings = SettingsStore.load(ctx)
        if (messages.isNotEmpty()) { resetSectorToTail(); listState.scrollToItem(9999) }
        if (settings.apiKey.isNotBlank()) withContext(Dispatchers.IO) { DeepSeekApi.fetchBalance(settings.apiKey) }?.let { balanceText = it.text }
    }

    fun persistCurrentSession(customTitle: String? = null) = persistSessionHelper(ctx, sessions, activeSessionId, messages, customTitle)

    fun setChatPreset(pid: String) {
        activePresetId = pid
        sessions.indexOfFirst { it.id == activeSessionId }.takeIf { it >= 0 }?.let {
            sessions[it] = sessions[it].copy(presetId = pid); ChatStore.saveSessions(ctx, sessions.toList())
        }
    }

    fun switchSession(s: ChatSession) {
        if (streaming) return
        activeSessionId = s.id; activePresetId = s.presetId
        loadSessionForSwitchHelper(ctx, sessions, s, messages); resetSectorToTail()
        reasoningExpanded = emptySet(); error = ""; harnessRefreshKey++
        if (messages.isNotEmpty()) scope.launch { listState.scrollToItem(9999) }
    }

    LaunchedEffect(incomingDeepLink) {
        incomingDeepLink?.let { dl ->
            if (dl.presetId.isNotBlank() && presets.any { it.id == dl.presetId }) setChatPreset(dl.presetId)
            if (dl.prompt.isNotBlank()) input = dl.prompt
            Toast.makeText(ctx, "Запрос загружен из deep3run://", Toast.LENGTH_SHORT).show()
            onConsumeDeepLink()
        }
    }

    fun startStream(continueTargetIdx: Int? = null, scrollAnchorIdx: Int? = null, toolDepth: Int = 0) {
        if (streaming) return
        error = ""; cancelRequested = false; if (toolDepth == 0) safStatus = ""
        val targetIdx = continueTargetIdx ?: run { messages.add(Message(role = "assistant", content = "")); messages.size - 1 }
        if (continueTargetIdx != null) messages[targetIdx] = messages[targetIdx].copy(truncated = false)
        resetSectorToTail()
        val anchorMsg = scrollAnchorIdx ?: (targetIdx - 1).coerceAtLeast(0)
        scope.launch {
            delay(50)
            computeFeedPosForMsg(messages, sectorStart, sectorEnd, streaming, anchorMsg)?.let { pos ->
                val lastIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                listState.animateScrollToItem(if (lastIdx > 0) pos.coerceAtMost(lastIdx) else pos)
            }
        }
        streaming = true
        streamJob = scope.launch {
            val outcome = ChatStreamRunner.runStreamPass(
                ctx, activeSessionId, activePresetId, presets, settings, messages, targetIdx, continueTargetIdx,
                projectAutoRead, projectAutoTermux, toolDepth, { cancelRequested }, { if (safStatus.isNotEmpty()) safStatus = "" },
                { safStatus = it }, {}, { autoTermuxHandle = it }, { error = it }
            )
            outcome.updatedPresets?.let { presets = it.toMutableList() }
            if (outcome.retryOps.isNotEmpty()) { safRetryOps = outcome.retryOps; safRetryTargetIdx = outcome.retryTargetIdx }
            else { safRetryOps = emptyList(); safRetryTargetIdx = -1 }
            persistCurrentSession(); harnessRefreshKey++; streaming = false; streamJob = null
            if (outcome.nextFeedback != null && !cancelRequested) {
                safStatus = "Отправляю результат ИИ…"
                messages.add(Message(role = "user", content = outcome.nextFeedback))
                persistCurrentSession()
                startStream(scrollAnchorIdx = messages.size - 1, toolDepth = toolDepth + 1)
            } else safStatus = ""
        }
    }

    fun triggerCompaction() {
        if (streaming) return
        scope.launch {
            safStatus = "Сжимаю контекст диалога…"
            val note = ChatStreamRunner.executeCompaction(ctx, settings, messages)
            safStatus = ""; resetSectorToTail(); persistCurrentSession()
            Toast.makeText(ctx, note, Toast.LENGTH_SHORT).show()
        }
    }

    fun sendCurrentInput() {
        if (streaming) return
        val typed = input.trim()
        if (typed.equals("/compact", ignoreCase = true) && attachments.isEmpty()) { input = ""; triggerCompaction(); return }
        if (typed.isEmpty() && attachments.isEmpty()) return
        keyboardController?.hide(); focusManager.clearFocus()
        val payload = buildUserSendPayload(typed, attachments)
        val titlePreview = typed.ifBlank { attachments.firstOrNull()?.name ?: "Чат" }.replace("\n", " ").take(36)
        input = ""; attachments.clear()
        if (messages.isEmpty() || sessions.firstOrNull { it.id == activeSessionId }?.title == "Новый чат") persistCurrentSession(titlePreview)
        messages.add(Message(role = "user", content = payload)); persistCurrentSession()
        startStream(scrollAnchorIdx = messages.size - 1)
    }

    fun retrySafRead() {
        val rOps = safRetryOps; val rIdx = safRetryTargetIdx; if (rOps.isEmpty() || rIdx < 0 || streaming) return
        safRetryTargetIdx = -1; safRetryOps = emptyList(); safStatus = "Повторяю SAF-чтение…"
        scope.launch {
            val (ok, _) = ChatStreamRunner.executeSafRetry(ctx, rOps, rIdx, messages)
            if (ok) {
                safStatus = "Отправляю файлы ИИ…"; persistCurrentSession(); startStream(scrollAnchorIdx = messages.size - 1, toolDepth = 1)
            } else {
                safStatus = ""; safRetryTargetIdx = rIdx; safRetryOps = rOps
            }
        }
    }

    fun startTermuxRunner(overrideState: TermuxRunnerState? = null) {
        val cur = overrideState ?: termuxRunner ?: return
        launchTermuxRunnerJob(ctx, scope, cur, { termuxRunner }, { termuxRunner = it })
    }

    fun openTermuxRunner(lang: String, code: String, autoStart: Boolean = true) {
        val clean = code.trim(); if (clean.isBlank()) return
        val init = TermuxRunnerState(clean, TermuxBridge.detectInterpreter(lang, clean))
        termuxRunner = init; if (autoStart && TermuxBridge.hasRunPermission(ctx)) startTermuxRunner(init)
    }

    if (settings.activeKey().isBlank()) {
        ChatKeyOnboarding(settings, input, { input = it }, { u -> SettingsStore.save(ctx, u); settings = u; input = "" }, onOpenSettings)
        return
    }

    val filteredSessions = remember(sessions.toList(), drawerSearch) {
        val q = drawerSearch.trim().lowercase()
        if (q.isEmpty()) sessions.toList() else sessions.filter { it.title.lowercase().contains(q) || it.messages.any { m -> m.content.lowercase().contains(q) } }
    }
    val sessionGoal = remember(activeSessionId, harnessRefreshKey) { GoalAndPlanStore.getGoal(ctx, activeSessionId) }
    val sessionPlan = remember(activeSessionId, harnessRefreshKey) { GoalAndPlanStore.getPlan(ctx, activeSessionId) }
    val deliverables = remember(activeSessionId, harnessRefreshKey) { GoalAndPlanStore.getDeliverables(ctx, activeSessionId) }

    ModalNavigationDrawer(drawerState = drawerState, gesturesEnabled = !streaming, drawerContent = {
        ChatDrawerSheet(
            drawerSearch, { drawerSearch = it }, filteredSessions, activeSessionId,
            onSwitchSession = { switchSession(it); scope.launch { drawerState.close() } },
            onDeleteSession = { id -> if (!streaming) deleteSessionHelper(ctx, sessions, activeSessionId, id) { switchSession(it) } },
            onCloseDrawer = { scope.launch { drawerState.close() } },
            onOpenSettings = onOpenSettings, onOpenOcrBase = { showOcrBaseDialog = true }, onOpenJobs = { showJobsDialog = true },
            settings = settings, balanceText = balanceText
        )
    }) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val topPreset = presets.firstOrNull { it.id == activePresetId } ?: presets.first()
            val safConnected = projectLabel.isNotBlank() && ProjectFs.isReady(ctx)
            ChatTopBar(
                sessions.firstOrNull { it.id == activeSessionId }?.title ?: "Новый чат", topPreset, safConnected, safConnected && projectAutoRead, projectLabel, settings, streaming, isDark,
                { scope.launch { drawerState.open() } }, { showPresetsDialog = true },
                { if (!safConnected) launchers.pickTree() else showProjectFsDialog = true },
                { pid -> val u = settings.copy(provider = pid); settings = u; SettingsStore.save(ctx, u) }, onOpenSettings,
                { if (!streaming) { val s = ChatSession(System.currentTimeMillis().toString(), "Новый чат", System.currentTimeMillis(), emptyList()); sessions.add(0, s); switchSession(s); ChatStore.saveSessions(ctx, sessions.toList()) } },
                onOpenCi = { showCiDialog = true }
            )
            ChatStatusBanners(safStatus, error) { error = "" }
            ChatHarnessBanner(
                goal = sessionGoal, plan = sessionPlan, deliverablesCount = deliverables.size,
                showCompactHint = HarnessRegistry.isEnabled(ctx, HarnessPluginId.CONTEXT_COMPACTOR) && ContextCompactor.needsCompaction(messages),
                isDark = isDark, onOpenJobs = { showJobsDialog = true }, onOpenPlan = { showPlanDialog = true },
                onOpenDeliverables = { showDeliverablesDialog = true }, onCompactClick = { triggerCompaction() }
            )
            ChatFeedPane(
                Modifier.weight(1f).fillMaxWidth(), messages.toList(), sectorStart, sectorEnd,
                { ns, ne -> sectorStart = ns; sectorEnd = ne }, listState, streaming, safStatus,
                reasoningExpanded, { id -> reasoningExpanded = if (id in reasoningExpanded) reasoningExpanded - id else reasoningExpanded + id },
                settings, isDark, safRetryOps, safRetryTargetIdx,
                { n, b -> selectTextMsg = Message(role = "user", content = "$n\n\n$b") }, { contextMenuMsg = it },
                { l, c -> openTermuxRunner(l, c, true) }, { idx -> messages.removeAt(idx); startStream() },
                { idx -> startStream(continueTargetIdx = idx) }, { retrySafRead() }, { showAnchorsDialog = true },
                onScoutAction = { prompt -> if (!streaming) { messages.add(Message(role = "user", content = prompt)); persistCurrentSession(); startStream(scrollAnchorIdx = messages.size - 1) } }
            )
            ChatInputBar(
                input, { input = it }, attachments, { attachments.removeAt(it) },
                { f -> selectTextMsg = Message(role = "user", content = "${f.name}\n\n${f.content}") }, settings, streaming, isDark,
                showAttachMenu, { showAttachMenu = it },
                { val u = settings.copy(thinkingEnabled = !settings.thinkingEnabled); settings = u; SettingsStore.save(ctx, u) },
                { val u = settings.copy(webSearchEnabled = !settings.webSearchEnabled); settings = u; SettingsStore.save(ctx, u) },
                launchers.pickPhotoOcr, launchers.takeCameraOcr, launchers.pickFile,
                { cancelRequested = true; safStatus = ""; autoTermuxHandle?.requestCancel(ctx); autoTermuxHandle = null; streamJob?.cancel() },
                { sendCurrentInput() },
                showWorkerBrief = WorkerKeyPool.hasReadyPool(ctx, settings.geminiApiKey), workerBusy = workerBusy,
                onWorkerBrief = { launchWorkerBriefHelper(ctx, scope, input, projectLabel, { workerBusy = it }, { input = it }) }
            )
        }
    }

    ChatDialogsHost(
        isDark, settings, streaming, activeSessionId, activePresetId, presets, sessions, messages, attachments, listState, scope,
        showAnchorsDialog, { showAnchorsDialog = false }, { focusSectorAround(it) }, { computeFeedPosForMsg(messages, sectorStart, sectorEnd, streaming, it) },
        contextMenuMsg, { contextMenuMsg = null }, { selectTextMsg = it }, { startStream(continueTargetIdx = it) }, { addSkillDraft = it },
        { content -> val b = TermuxBridge.extractRunnableCodeBlocks(content).ifEmpty { TermuxBridge.extractAllCodeBlocks(content) }; when { b.isEmpty() -> Toast.makeText(ctx, "Нет блоков кода", Toast.LENGTH_SHORT).show(); b.size == 1 -> openTermuxRunner(b[0].lang, b[0].code, true); else -> codePickerBlocks = b } },
        codePickerBlocks, { codePickerBlocks = null }, { l, c, a -> openTermuxRunner(l, c, a) }, selectTextMsg, { selectTextMsg = null },
        termuxRunner, { termuxRunner = it }, { startTermuxRunner(it) }, showPresetsDialog, { showPresetsDialog = false }, { setChatPreset(it) },
        editingPreset, { editingPreset = it }, { presets = it.toMutableList() }, showProjectFsDialog, { showProjectFsDialog = false },
        projectLabel, projectAutoRead, projectAutoTermux, { projectAutoRead = it; ProjectFs.setEnabled(ctx, it) }, { projectAutoTermux = it; ProjectFs.setAutoTermux(ctx, it) },
        { showProjectFsDialog = false; launchers.pickTree() }, { ProjectFs.clearTree(ctx); projectLabel = ""; projectAutoRead = false; showProjectFsDialog = false },
        incomingSkill, onConsumeSkill, { switchSession(it) }, incomingShare, onConsumeShare,
        { sh -> if (sh.text.isNotBlank()) input = if (input.isBlank()) sh.text else "${input.trimEnd()}\n\n${sh.text}"; sh.files.forEach { attachments.add(it) }; onConsumeShare() },
        addSkillDraft, { addSkillDraft = null }, showOcrBaseDialog, { showOcrBaseDialog = false }, ocrBusy, ocrCur, ocrTotal, ocrRefreshKey, { ocrJob?.cancel() }, launchers.pickOcrPdf,
        showJobsDialog, { showJobsDialog = false }, sessionGoal, { GoalAndPlanStore.setGoal(ctx, activeSessionId, null); harnessRefreshKey++; showJobsDialog = false },
        showPlanDialog, sessionPlan, { showPlanDialog = false },
        { pl -> GoalAndPlanStore.setPlan(ctx, activeSessionId, pl.copy(approved = true)); harnessRefreshKey++; showPlanDialog = false; messages.add(Message(role = "user", content = "План «${pl.title}» одобрен. Приступай к реализации.")); persistCurrentSession(); startStream(scrollAnchorIdx = messages.size - 1) },
        { GoalAndPlanStore.setPlan(ctx, activeSessionId, null); harnessRefreshKey++; showPlanDialog = false },
        showDeliverablesDialog, deliverables, { showDeliverablesDialog = false },
        showCiDialog, { showCiDialog = false }, { cmd -> openTermuxRunner("bash", cmd, true) }, { logText -> input = logText }
    )
}
