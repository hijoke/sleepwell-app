package com.sleeppulse.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sleeppulse.app.data.adapter.GarminRegion
import com.sleeppulse.app.data.prefs.ThemeMode
import com.sleeppulse.app.data.remote.AiProvider
import com.sleeppulse.app.domain.model.RawApiDebugSnapshot
import com.sleeppulse.app.ui.components.PastelCard
import com.sleeppulse.app.ui.theme.AppTheme
import com.sleeppulse.app.ui.viewmodel.BusyFlags
import com.sleeppulse.app.ui.viewmodel.ProviderDraft
import com.sleeppulse.app.ui.viewmodel.SettingsFormState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: SettingsFormState,
    busy: BusyFlags,
    rawSyncLogs: List<RawApiDebugSnapshot>,
    onLoadProviderDraft: (AiProvider) -> ProviderDraft,
    onSaveAiSettings: (AiProvider, String, String, String, String) -> Unit,
    onTestAiConnectivity: () -> Unit,
    onSaveGarminSettings: (GarminRegion, String) -> Unit,
    onSyncGarmin: (Int) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetYamnetEnabled: (Boolean) -> Unit,
    onSetMaxMonitorHours: (Int) -> Unit,
    onSetAutoSync: (Boolean) -> Unit,
    onSetAutoMorningBrief: (Boolean) -> Unit,
    onSetBedtimeReminder: (Boolean) -> Unit,
    onSetCaffeineReminder: (Boolean) -> Unit,
    onSetBedtimeLeadMinutes: (Int) -> Unit,
    onTestMorningBrief: () -> Unit,
    onTestBedtimeReminder: () -> Unit,
    onTestCaffeineReminder: () -> Unit,
    onExportJsonBackup: () -> Unit,
    onExportZipBackup: () -> Unit,
    onImportBackupUri: (Uri) -> Unit,
    onExportClinicalOsa: () -> Unit,
    onGenerateDemoData: () -> Unit,
    onClearAllData: () -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val c = AppTheme.colors
    val context = LocalContext.current

    // Multi-Provider AI form draft state
    var selectedProvider by remember(settings.aiProvider) { mutableStateOf(settings.aiProvider) }
    var aiBaseUrl by remember(settings.aiProvider, settings.aiBaseUrl) { mutableStateOf(settings.aiBaseUrl) }
    var aiApiKey by remember(settings.aiProvider, settings.aiApiKey) { mutableStateOf(settings.aiApiKey) }
    var advisorModel by remember(settings.aiProvider, settings.advisorModel) { mutableStateOf(settings.advisorModel) }
    var audioModel by remember(settings.audioModel) { mutableStateOf(settings.audioModel) }
    var showAiKey by rememberSaveable { mutableStateOf(false) }

    // Garmin form state
    var garminRegion by remember(settings.garminRegion) { mutableStateOf(settings.garminRegion) }
    var garminApiKey by remember(settings.garminApiKey) { mutableStateOf(settings.garminApiKey) }
    var showGarminKey by rememberSaveable { mutableStateOf(false) }

    var showRawLogsDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun ensureNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportBackupUri(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = c.inkPrimary)
            }
            Column {
                Text("设置与连接配置", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                Text("所有密钥仅保存在本机硬件 Keystore 加密库", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }
        HorizontalDivider(color = c.divider)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Multi-Provider AI Engine Card
            item(key = "ai_provider_card") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text("AI 睡眠教练引擎（支持 7 种接口）", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text("每个平台的地址、密钥与模型独立加密保存，随时切换互不覆盖。", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                    Spacer(Modifier.height(10.dp))

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AiProvider.entries.forEach { p ->
                            val active = selectedProvider == p
                            Surface(
                                shape = CircleShape,
                                color = if (active) c.accentSage else c.surface,
                                modifier = Modifier.clickable {
                                    selectedProvider = p
                                    val draft = onLoadProviderDraft(p)
                                    aiBaseUrl = draft.baseUrl
                                    aiApiKey = draft.apiKey
                                    advisorModel = draft.model
                                }
                            ) {
                                Text(
                                    text = p.shortZh,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) c.surfaceElevated else c.inkPrimary,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Surface(shape = RoundedCornerShape(12.dp), color = c.surfaceSage, modifier = Modifier.fillMaxWidth()) {
                        val backupHint = if (settings.backupAiProvidersCount > 0) {
                            "\n⚡ 全模型无缝切换已开启：同渠道全部模型自动轮询 + ${settings.backupAiProvidersCount} 个备用渠道跨平台热备。"
                        } else {
                            "\n⚡ 全模型无缝切换已开启：高峰 503/429 自动轮询同渠道所有模型；多填任意 1 个其他渠道 Key 即可开启跨平台热备。"
                        }
                        Text(
                            text = "${selectedProvider.displayZh}\n${selectedProvider.helperTipZh}$backupHint",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkPrimary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = aiBaseUrl,
                        onValueChange = { aiBaseUrl = it },
                        label = { Text(selectedProvider.baseUrlLabelZh) },
                        placeholder = { Text(selectedProvider.baseUrlPlaceholder, style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = aiApiKey,
                        onValueChange = { aiApiKey = it },
                        label = { Text(selectedProvider.keyLabelZh) },
                        singleLine = true,
                        visualTransformation = if (showAiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showAiKey = !showAiKey }) {
                                Icon(if (showAiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "显隐密钥")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    if (selectedProvider == AiProvider.GEMINI_WORKER) {
                        Spacer(Modifier.height(4.dp))
                        Text("提示：X-App-Auth-Token 是你自己生成的防盗刷暗号（可用 openssl rand -hex 32 生成并填入 Cloudflare Secret）。", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = advisorModel,
                        onValueChange = { advisorModel = it },
                        label = { Text("主教练模型 ID（可自由输入或点下方快捷填充）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    if (selectedProvider.presetModels.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            selectedProvider.presetModels.forEach { preset ->
                                val picked = advisorModel == preset
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (picked) c.surfaceSage else c.surface,
                                    modifier = Modifier.clickable { advisorModel = preset }
                                ) {
                                    Text(preset, style = MaterialTheme.typography.labelMedium, color = if (picked) c.accentSageDark else c.inkSecondary, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                }
                            }
                        }
                    }

                    if (selectedProvider.supportsMultimodalAudio) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = audioModel,
                            onValueChange = { audioModel = it },
                            label = { Text("云端听鼾声模型（仅 Gemini 原生多模态）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onSaveAiSettings(selectedProvider, aiBaseUrl, aiApiKey, advisorModel, audioModel) },
                            colors = ButtonDefaults.buttonColors(containerColor = c.accentSage),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1.1f)
                        ) { Text("保存并启用") }
                        OutlinedButton(
                            onClick = {
                                onSaveAiSettings(selectedProvider, aiBaseUrl, aiApiKey, advisorModel, audioModel)
                                onTestAiConnectivity()
                            },
                            enabled = !busy.isTestingAi,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (busy.isTestingAi) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            else Text("测试连通性", color = c.inkPrimary)
                        }
                    }
                }
            }

            // 2. Sleep Coach Automatic Reminders Card (FIXED Screenshot Bug #3: ONLY 15m & 30m roomy chips!)
            item(key = "reminders_card") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text("睡眠教练自动提醒", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                    Spacer(Modifier.height(8.dp))

                    SettingSwitchRow("后台自动同步佳明", "每 4 小时增量拉取，不重复消耗流量", settings.autoSyncEnabled, onSetAutoSync)
                    SettingSwitchRow("晨起自动推送早报", "仅在检测到昨晚真实睡眠后推送（每天至多1次）", settings.autoMorningBriefEnabled) {
                        if (it) ensureNotifPermission(); onSetAutoMorningBrief(it)
                    }
                    SettingSwitchRow("下午停茶/停咖啡提醒", "按你的生物钟入睡窗动态倒推截止点", settings.caffeineReminderEnabled) {
                        if (it) ensureNotifPermission(); onSetCaffeineReminder(it)
                    }
                    SettingSwitchRow("睡前放手机 / 该睡觉提醒", "在黄金入睡窗前温柔提醒调暗灯光", settings.bedtimeReminderEnabled) {
                        if (it) ensureNotifPermission(); onSetBedtimeReminder(it)
                    }

                    if (settings.bedtimeReminderEnabled) {
                        Spacer(Modifier.height(8.dp))
                        Text("放手机预告时间", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
                        Spacer(Modifier.height(6.dp))
                        // Roomy 2-option segmented row (15 min / 30 min) — 45 min removed so ZERO vertical squishing!
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf(15 to "提前 15 分钟", 30 to "提前 30 分钟").forEach { (mins, label) ->
                                val active = settings.bedtimeLeadMinutes == mins
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (active) c.accentSage else c.surface,
                                    modifier = Modifier.weight(1f).clickable { onSetBedtimeLeadMinutes(mins) }
                                ) {
                                    Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                        Text(label, style = MaterialTheme.typography.labelLarge, color = if (active) c.surfaceElevated else c.inkPrimary, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { ensureNotifPermission(); onTestMorningBrief() }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
                            Text("试早报", color = c.inkPrimary, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                        OutlinedButton(onClick = { ensureNotifPermission(); onTestCaffeineReminder() }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
                            Text("试停茶", color = c.inkPrimary, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                        OutlinedButton(onClick = { ensureNotifPermission(); onTestBedtimeReminder() }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
                            Text("试睡前", color = c.inkPrimary, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
            }

            // 3. Garmin Personal API Card
            item(key = "garmin_card") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text("佳明手表同步（Garmin Personal API）", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(GarminRegion.CN to "中国大陆（garmin.cn）", GarminRegion.GLOBAL to "国际版（garmin.com）").forEach { (r, label) ->
                            val sel = garminRegion == r
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (sel) c.accentSage else c.surface,
                                modifier = Modifier.weight(1f).clickable { garminRegion = r }
                            ) {
                                Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                                    Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) c.surfaceElevated else c.inkPrimary, maxLines = 1)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = garminApiKey,
                        onValueChange = { garminApiKey = it },
                        label = { Text("Garmin Personal API Key") },
                        singleLine = true,
                        visualTransformation = if (showGarminKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showGarminKey = !showGarminKey }) {
                                Icon(if (showGarminKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "显隐 Key")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { onSaveGarminSettings(garminRegion, garminApiKey) },
                        colors = ButtonDefaults.buttonColors(containerColor = c.accentSage),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("保存佳明密钥") }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onSyncGarmin(3) }, enabled = !busy.isSyncingGarmin, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text(if (busy.isSyncingGarmin) "同步中…" else "同步近 3 天", color = c.inkPrimary)
                        }
                        OutlinedButton(onClick = { onSyncGarmin(30) }, enabled = !busy.isSyncingGarmin, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text("全量同步 30 天", color = c.inkPrimary)
                        }
                    }
                }
            }

            // 4. Appearance & On-Device Audio Engine
            item(key = "appearance_audio_card") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text("外观护眼与本地声学引擎", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                    Spacer(Modifier.height(8.dp))
                    Text("界面主题", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ThemeMode.AUTO_NIGHT to "自动护眼", ThemeMode.LIGHT to "柔和浅色", ThemeMode.DARK to "OLED 暗夜").forEach { (m, label) ->
                            val sel = settings.themeMode == m
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (sel) c.accentSage else c.surface,
                                modifier = Modifier.weight(1f).clickable { onSetThemeMode(m) }
                            ) {
                                Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                                    Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) c.surfaceElevated else c.inkPrimary, maxLines = 1)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    SettingSwitchRow(
                        title = "启用本地 YAMNet 神经网络降噪",
                        subtitle = "手机端离线过滤空调、风扇与车流声，零上传隐私",
                        checked = settings.yamnetEnabled,
                        onCheckedChange = onSetYamnetEnabled
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("自动停录上限", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
                        listOf(8, 10, 12).forEach { hrs ->
                            val sel = settings.maxMonitorHours == hrs
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) c.accentSage else c.surface,
                                modifier = Modifier.weight(1f).clickable { onSetMaxMonitorHours(hrs) }
                            ) {
                                Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                                    Text("${hrs} 小时", style = MaterialTheme.typography.labelMedium, color = if (sel) c.surfaceElevated else c.inkPrimary)
                                }
                            }
                        }
                    }
                }
            }

            // 5. Data Backup & Clinical Export
            item(key = "backup_card") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text("数据备份与就医摘要导出", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onExportJsonBackup, enabled = !busy.isExportingBackup, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text("导出 JSON", color = c.inkPrimary)
                        }
                        OutlinedButton(onClick = onExportZipBackup, enabled = !busy.isExportingBackup, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text("导出含录音 ZIP", color = c.inkPrimary)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { importPicker.launch(arrayOf("application/json", "application/zip", "*/*")) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text("导入恢复备份", color = c.inkPrimary)
                        }
                        OutlinedButton(onClick = onExportClinicalOsa, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text("导出睡眠科摘要", color = c.accentSageDark)
                        }
                    }
                }
            }

            // 6. Developer Tools & Data Reset
            item(key = "dev_card") {
                PastelCard(containerColor = c.surface) {
                    Text("调试与数据管理", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showRawLogsDialog = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                            Text("同步日志 (${rawSyncLogs.size})", color = c.inkPrimary, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(onClick = onGenerateDemoData, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                            Text("21天演示数据", color = c.inkPrimary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { showClearConfirm = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("清空本机全部睡眠与录音数据", color = c.statusRed)
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showRawLogsDialog) {
        AlertDialog(
            onDismissRequest = { showRawLogsDialog = false },
            containerColor = c.background,
            title = { Text("最近佳明 API 原始同步日志", color = c.inkPrimary) },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (rawSyncLogs.isEmpty()) {
                        item { Text("暂无同步日志", color = c.inkMuted) }
                    } else {
                        items(rawSyncLogs.take(20)) { log ->
                            Surface(shape = RoundedCornerShape(10.dp), color = c.surfaceElevated) {
                                Column(Modifier.padding(10.dp)) {
                                    Text("${log.endpoint} · HTTP ${log.httpStatus}", style = MaterialTheme.typography.labelLarge, color = c.accentSageDark)
                                    Text(log.payloadJson.take(360), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = c.inkSecondary)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showRawLogsDialog = false }) { Text("关闭", color = c.accentSageDark) } }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = c.background,
            title = { Text("确认清空本机全部数据？", color = c.inkPrimary) },
            text = { Text("将删除所有本地睡眠记录、AI 诊断、微标签及夜间录音 .m4a 文件（已保存的 API 密钥保留）。建议先导出备份。", color = c.inkSecondary) },
            confirmButton = {
                TextButton(onClick = { showClearConfirm = false; onClearAllData() }) {
                    Text("确认清空", color = c.statusRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消", color = c.inkPrimary) }
            }
        )
    }
}

@Composable
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = c.inkPrimary, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
