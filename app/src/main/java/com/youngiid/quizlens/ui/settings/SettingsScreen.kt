package com.youngiid.quizlens.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.youngiid.quizlens.data.preferences.AppPreferences
import com.youngiid.quizlens.data.preferences.AppSettings
import com.youngiid.quizlens.overlay.PermissionHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferences,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by preferences.settingsFlow.collectAsState(initial = AppSettings())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("识别与保活设置", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("识题与匹配参数", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("默认启用透明选区框 (ROI)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "双栏排版或干扰元素较多时建议开启，也可双击悬浮球随时切换",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.roiEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { preferences.setRoiEnabled(enabled) }
                            }
                        )
                    }

                    Column {
                        Text(
                            text = "高置信匹配阈值：${(settings.highConfidenceThreshold * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = settings.highConfidenceThreshold.toFloat(),
                            onValueChange = { v ->
                                scope.launch {
                                    preferences.updateThresholds(
                                        high = v.toDouble(),
                                        medium = settings.mediumConfidenceThreshold.coerceAtMost(v.toDouble() - 0.08)
                                    )
                                }
                            },
                            valueRange = 0.65f..0.92f
                        )
                    }

                    Column {
                        Text(
                            text = "屏幕高亮自动消失时长：${settings.highlightDurationMs / 1000.0} 秒",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = settings.highlightDurationMs.toFloat(),
                            onValueChange = { v ->
                                scope.launch { preferences.updateHighlightDuration(v.toLong()) }
                            },
                            valueRange = 2000f..10000f
                        )
                    }
                }
            }

            Card(
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("小米 HyperOS / 国产机型保活指南", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "1. 开启「悬浮窗」与「后台弹出界面」权限；\n" +
                            "2. 在应用省电策略中选择「无限制」；\n" +
                            "3. 开启「自启动」并在最近任务中下拉锁定本应用；\n" +
                            "4. Android 14+ 授权录屏时请选择「整个屏幕」，避免切 App 后画面暂停。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { PermissionHelper.openOverlaySettings(context) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("悬浮窗设置")
                        }
                        OutlinedButton(
                            onClick = { PermissionHelper.openBatteryOptimizationSettings(context) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("省电白名单")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { PermissionHelper.openXiaomiPermissionEditor(context) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("HyperOS 权限")
                        }
                        OutlinedButton(
                            onClick = { PermissionHelper.openXiaomiAutoStartSettings(context) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("自启动管理")
                        }
                    }
                }
            }
        }
    }
}
