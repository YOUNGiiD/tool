package com.youngiid.quizlens.ui.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.youngiid.quizlens.data.repository.QuestionBankRepository
import com.youngiid.quizlens.domain.model.QuestionBankSummary
import com.youngiid.quizlens.overlay.PermissionHelper
import com.youngiid.quizlens.overlay.PermissionStatus
import com.youngiid.quizlens.overlay.ScreenCaptureService
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repository: QuestionBankRepository,
    onRequestStartCapture: () -> Unit,
    onStopCapture: () -> Unit,
    onOpenImportWizard: () -> Unit,
    onOpenBankDetail: (Long) -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val banks by repository.banksFlow.collectAsState(initial = emptyList())
    val activeBank by repository.activeBankFlow.collectAsState(initial = null)
    val isCaptureRunning by ScreenCaptureService.isRunning.collectAsState()

    var permissionStatus by remember { mutableStateOf(PermissionHelper.checkAll(context)) }
    var bankPendingDelete by remember { mutableStateOf<QuestionBankSummary?>(null) }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        permissionStatus = PermissionHelper.checkAll(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStatus = PermissionHelper.checkAll(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("识题助手", fontWeight = FontWeight.Bold)
                        Text(
                            text = "全离线 OCR · 2-gram 检索 · 内容级防乱序",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenImportWizard,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("导入题库") }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Floating Recognition Control Card
            item {
                CaptureControlCard(
                    isRunning = isCaptureRunning,
                    activeBank = activeBank,
                    overlayGranted = permissionStatus.overlayGranted,
                    onStart = {
                        if (!permissionStatus.overlayGranted) {
                            PermissionHelper.openOverlaySettings(context)
                        } else {
                            onRequestStartCapture()
                        }
                    },
                    onStop = onStopCapture
                )
            }

            // 2. Permission & HyperOS Status Card
            if (!permissionStatus.overlayGranted ||
                !permissionStatus.batteryUnrestricted ||
                !permissionStatus.notificationGranted ||
                permissionStatus.isXiaomiHyperOs
            ) {
                item {
                    PermissionChecklistCard(
                        status = permissionStatus,
                        onGrantOverlay = { PermissionHelper.openOverlaySettings(context) },
                        onGrantBattery = { PermissionHelper.openBatteryOptimizationSettings(context) },
                        onGrantNotification = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onOpenXiaomiPerm = { PermissionHelper.openXiaomiPermissionEditor(context) },
                        onOpenXiaomiAutoStart = { PermissionHelper.openXiaomiAutoStartSettings(context) }
                    )
                }
            }

            // 3. Question Banks Section
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "本地题库 (${banks.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "点击一键切换激活题库",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (banks.isEmpty()) {
                item {
                    EmptyBanksCard(onImport = onOpenImportWizard)
                }
            } else {
                items(banks, key = { it.id }) { bank ->
                    BankItemCard(
                        bank = bank,
                        onSelect = {
                            scope.launch { repository.setActiveBank(bank.id) }
                        },
                        onInspect = { onOpenBankDetail(bank.id) },
                        onDelete = { bankPendingDelete = bank }
                    )
                }
            }
        }
    }

    bankPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { bankPendingDelete = null },
            title = { Text("删除题库") },
            text = { Text("确定要删除「${target.name}」（共 ${target.questionCount} 题）及其倒排索引吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        bankPendingDelete = null
                        scope.launch { repository.deleteBank(target.id) }
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { bankPendingDelete = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun CaptureControlCard(
    isRunning: Boolean,
    activeBank: QuestionBankSummary?,
    overlayGranted: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isRunning) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isRunning) "悬浮识题运行中" else "悬浮识题未开启",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (activeBank != null) {
                            "当前题库：${activeBank.name}（${activeBank.questionCount} 题）"
                        } else {
                            "请先导入至少一套 Excel / CSV 题库"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isRunning) {
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("停止")
                    }
                } else {
                    Button(
                        onClick = onStart,
                        enabled = activeBank != null
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (overlayGranted) "启动悬浮球" else "授权悬浮窗")
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "操作提示：单击悬浮球 = 识题高亮答案 · 双击悬浮球 = 开关透明选区框(ROI) · 长按悬浮球 = 停止服务",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionChecklistCard(
    status: PermissionStatus,
    onGrantOverlay: () -> Unit,
    onGrantBattery: () -> Unit,
    onGrantNotification: () -> Unit,
    onOpenXiaomiPerm: () -> Unit,
    onOpenXiaomiAutoStart: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = Color(0xFFEF6C00),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (status.isXiaomiHyperOs) "权限与小米 HyperOS 保活配置" else "运行权限自检",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }

            PermissionRow(
                label = "悬浮窗权限（显示悬浮球与答案高亮）",
                granted = status.overlayGranted,
                onAction = onGrantOverlay
            )
            PermissionRow(
                label = "前台服务通知权限",
                granted = status.notificationGranted,
                onAction = onGrantNotification
            )
            PermissionRow(
                label = "无限制省电（防止切屏被杀后台）",
                granted = status.batteryUnrestricted,
                onAction = onGrantBattery
            )

            if (status.isXiaomiHyperOs) {
                Text(
                    text = "检测到小米/HyperOS 机型：建议开启「后台弹出界面」「悬浮窗」和「自启动」，截屏授权时请选择「整个屏幕」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenXiaomiPerm, modifier = Modifier.weight(1f)) {
                        Text("HyperOS 权限管理", maxLines = 1)
                    }
                    OutlinedButton(onClick = onOpenXiaomiAutoStart, modifier = Modifier.weight(1f)) {
                        Text("自启动设置", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        if (granted) {
            Text(
                text = "已开启",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF2E7D32),
                fontWeight = FontWeight.SemiBold
            )
        } else {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text("去开启")
            }
        }
    }
}

@Composable
private fun EmptyBanksCard(onImport: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.AutoMirrored.Filled.LibraryBooks,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text("还没有导入本地题库", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "支持 .xlsx（含多工作表总题库）与 .csv 流式入库，导入时可自定义列映射。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onImport) {
                Text("立即导入题库")
            }
        }
    }
}

@Composable
private fun BankItemCard(
    bank: QuestionBankSummary,
    onSelect: () -> Unit,
    onInspect: () -> Unit,
    onDelete: () -> Unit
) {
    val border = if (bank.isActive) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() },
        border = border,
        colors = CardDefaults.cardColors(
            containerColor = if (bank.isActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (bank.isActive) Icons.Default.CheckCircle else Icons.AutoMirrored.Filled.LibraryBooks,
                contentDescription = null,
                tint = if (bank.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = bank.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (bank.isActive) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = MaterialTheme.shapes.extraSmall
                        ) {
                            Text(
                                text = "当前激活",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${bank.questionCount} 题 · ${bank.sourceFileName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onInspect) {
                Icon(Icons.Default.Visibility, contentDescription = "查看题目")
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "删除题库",
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                )
            }
        }
    }
}
