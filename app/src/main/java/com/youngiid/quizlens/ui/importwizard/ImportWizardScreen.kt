package com.youngiid.quizlens.ui.importwizard

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.youngiid.quizlens.data.excel.ColumnMappingConfig
import com.youngiid.quizlens.data.excel.CsvParser
import com.youngiid.quizlens.data.excel.ExcelTemplateWriter
import com.youngiid.quizlens.data.excel.OptionStorageMode
import com.youngiid.quizlens.data.excel.SheetImportMode
import com.youngiid.quizlens.data.excel.SheetInfo
import com.youngiid.quizlens.data.excel.SheetPreview
import com.youngiid.quizlens.data.excel.StreamingXlsxParser
import com.youngiid.quizlens.data.repository.ImportProgress
import com.youngiid.quizlens.data.repository.ImportSummary
import com.youngiid.quizlens.data.repository.QuestionBankRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportWizardScreen(
    repository: QuestionBankRepository,
    onBack: () -> Unit,
    onImportCompleted: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tempFile by remember { mutableStateOf<File?>(null) }
    var sourceFileName by remember { mutableStateOf("") }
    var bankName by remember { mutableStateOf("") }
    var sheets by remember { mutableStateOf<List<SheetInfo>>(emptyList()) }
    var selectedSheet by remember { mutableStateOf<SheetInfo?>(null) }
    var preview by remember { mutableStateOf<SheetPreview?>(null) }
    var mapping by remember { mutableStateOf(ColumnMappingConfig()) }

    var loadingPreview by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ImportProgress?>(null) }
    var summary by remember { mutableStateOf<ImportSummary?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            tempFile?.delete()
        }
    }

    fun loadSheetPreview(file: File, fileName: String, sheetToPreview: SheetInfo?) {
        scope.launch {
            loadingPreview = true
            errorMessage = null
            try {
                val isCsv = fileName.lowercase().endsWith(".csv")
                if (isCsv) {
                    val p = withContext(Dispatchers.IO) { CsvParser.preview(file, maxRows = 6) }
                    sheets = listOf(p.sheet)
                    selectedSheet = p.sheet
                    preview = p
                    mapping = ColumnMappingConfig.autoDetect(
                        p.rows.firstOrNull().orEmpty(),
                        multiSheetWorkbook = false
                    )
                } else {
                    val result = withContext(Dispatchers.IO) {
                        StreamingXlsxParser(file).use { parser ->
                            val allSheets = parser.listSheets()
                            if (allSheets.isEmpty()) {
                                throw IllegalArgumentException("工作簿中未找到有效工作表")
                            }
                            // Smartly pick first sheet with a question-like header if user hasn't picked one
                            var chosen = sheetToPreview
                            var chosenPreview: SheetPreview? = null
                            if (chosen == null) {
                                for (candidate in allSheets.take(5)) {
                                    val candidatePreview = parser.previewSheet(candidate, maxRows = 6)
                                    val hdr = candidatePreview.rows.firstOrNull().orEmpty()
                                    val auto = ColumnMappingConfig.autoDetect(hdr, allSheets.size > 1)
                                    if (auto.hasHeaderRow && auto.isValid()) {
                                        chosen = candidate
                                        chosenPreview = candidatePreview
                                        break
                                    }
                                }
                            }
                            val finalSheet = chosen ?: allSheets.first()
                            val finalPreview = chosenPreview ?: parser.previewSheet(finalSheet, maxRows = 6)
                            Triple(allSheets, finalSheet, finalPreview)
                        }
                    }
                    sheets = result.first
                    selectedSheet = result.second
                    preview = result.third
                    mapping = ColumnMappingConfig.autoDetect(
                        result.third.rows.firstOrNull().orEmpty(),
                        multiSheetWorkbook = result.first.size > 1
                    )
                }
            } catch (t: Throwable) {
                errorMessage = "解析文件失败：${t.localizedMessage ?: "格式不支持（请使用 .xlsx 或 .csv）"}"
            } finally {
                loadingPreview = false
            }
        }
    }

    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loadingPreview = true
            errorMessage = null
            summary = null
            try {
                val displayName = resolveDisplayName(context, uri)
                val ext = if (displayName.lowercase().endsWith(".csv")) "csv" else "xlsx"
                val copied = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        StreamingXlsxParser.copyStreamToTempFile(input, context.cacheDir, ext)
                    } ?: throw IllegalStateException("无法读取所选文件")
                }
                tempFile?.delete()
                tempFile = copied
                sourceFileName = displayName
                bankName = displayName.substringBeforeLast('.')
                loadSheetPreview(copied, displayName, null)
            } catch (t: Throwable) {
                loadingPreview = false
                errorMessage = "读取文件失败：${t.localizedMessage ?: "未知错误"}"
            }
        }
    }

    val exportTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        ExcelTemplateWriter.writeTemplate(out)
                    }
                }
            }.onSuccess {
                Toast.makeText(context, "标准题库模板已导出", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "导出失败：${it.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("导入 Excel / CSV 题库", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !importing) {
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
            // Step 1: Select file or export template
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        openFileLauncher.launch(
                            arrayOf(
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "text/csv",
                                "text/comma-separated-values",
                                "*/*"
                            )
                        )
                    },
                    enabled = !importing,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("选择 .xlsx / .csv")
                }

                OutlinedButton(
                    onClick = { exportTemplateLauncher.launch("识题助手标准题库模板.xlsx") },
                    enabled = !importing
                ) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导出模板")
                }
            }

            if (loadingPreview) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("正在流式读取前几行预览...", style = MaterialTheme.typography.bodySmall)
            }

            errorMessage?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Step 2: Preview & Column Mapping
            val currentPreview = preview
            if (currentPreview != null && summary == null) {
                OutlinedTextField(
                    value = bankName,
                    onValueChange = { bankName = it },
                    label = { Text("题库名称") },
                    singleLine = true,
                    enabled = !importing,
                    modifier = Modifier.fillMaxWidth()
                )

                // Multi-sheet import mode selector
                if (sheets.size > 1) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "检测到多工作表文件（共 ${sheets.size} 个工作表）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                FilterChip(
                                    selected = mapping.sheetImportMode == SheetImportMode.ALL_VALID_SHEETS_MERGED,
                                    onClick = {
                                        mapping = mapping.copy(sheetImportMode = SheetImportMode.ALL_VALID_SHEETS_MERGED)
                                    },
                                    label = { Text("合并全部有效表") }
                                )
                                FilterChip(
                                    selected = mapping.sheetImportMode == SheetImportMode.SINGLE_SHEET,
                                    onClick = {
                                        mapping = mapping.copy(sheetImportMode = SheetImportMode.SINGLE_SHEET)
                                    },
                                    label = { Text("仅当前预览表") }
                                )
                                FilterChip(
                                    selected = mapping.sheetImportMode == SheetImportMode.ALL_VALID_SHEETS_SEPARATE,
                                    onClick = {
                                        mapping = mapping.copy(sheetImportMode = SheetImportMode.ALL_VALID_SHEETS_SEPARATE)
                                    },
                                    label = { Text("按表拆分建库") }
                                )
                            }

                            if (mapping.sheetImportMode == SheetImportMode.ALL_VALID_SHEETS_MERGED) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = mapping.deduplicateOnMerge,
                                        onCheckedChange = { mapping = mapping.copy(deduplicateOnMerge = it) }
                                    )
                                    Text("合并时自动去除跨表重复题（按题干+答案文本）", style = MaterialTheme.typography.bodySmall)
                                }
                            }

                            SheetDropdownSelector(
                                sheets = sheets,
                                selected = selectedSheet,
                                onSelect = { picked ->
                                    selectedSheet = picked
                                    tempFile?.let { f -> loadSheetPreview(f, sourceFileName, picked) }
                                }
                            )
                        }
                    }
                }

                // Preview table
                PreviewTableCard(currentPreview)

                // Column Mapping Controls
                val colLabels = List(currentPreview.maxColumns) { idx ->
                    val letter = StreamingXlsxParser.columnLetter(idx)
                    val hdr = currentPreview.rows.firstOrNull()?.getOrNull(idx).orEmpty()
                    if (hdr.isNotEmpty()) "$letter 列 ($hdr)" else "$letter 列"
                }

                Card(
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("列映射配置", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = mapping.hasHeaderRow,
                                onCheckedChange = { mapping = mapping.copy(hasHeaderRow = it) }
                            )
                            Text("首行为表头（入库时跳过第 1 行）", style = MaterialTheme.typography.bodySmall)
                        }

                        ColumnSelectorRow(
                            label = "题干列 *",
                            options = colLabels,
                            selectedIndex = mapping.stemColumn,
                            allowNone = false,
                            onSelected = { idx -> if (idx != null) mapping = mapping.copy(stemColumn = idx) }
                        )

                        ColumnSelectorRow(
                            label = "答案列 *",
                            options = colLabels,
                            selectedIndex = mapping.answerColumn,
                            allowNone = false,
                            onSelected = { idx -> if (idx != null) mapping = mapping.copy(answerColumn = idx) }
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = mapping.optionStorageMode == OptionStorageMode.COMBINED_COLUMN,
                                onClick = {
                                    mapping = mapping.copy(optionStorageMode = OptionStorageMode.COMBINED_COLUMN)
                                },
                                label = { Text("单列合并选项 (如 A-xx|B-yy)") }
                            )
                            FilterChip(
                                selected = mapping.optionStorageMode == OptionStorageMode.SEPARATE_COLUMNS,
                                onClick = {
                                    mapping = mapping.copy(optionStorageMode = OptionStorageMode.SEPARATE_COLUMNS)
                                },
                                label = { Text("分列选项 (A/B/C/D)") }
                            )
                        }

                        if (mapping.optionStorageMode == OptionStorageMode.COMBINED_COLUMN) {
                            ColumnSelectorRow(
                                label = "选项列 *",
                                options = colLabels,
                                selectedIndex = mapping.combinedOptionsColumn,
                                allowNone = false,
                                onSelected = { idx -> mapping = mapping.copy(combinedOptionsColumn = idx) }
                            )
                        } else {
                            for (optLabel in ColumnMappingConfig.STANDARD_OPTION_LABELS) {
                                ColumnSelectorRow(
                                    label = "选项 $optLabel",
                                    options = colLabels,
                                    selectedIndex = mapping.separateOptionColumns[optLabel],
                                    allowNone = true,
                                    onSelected = { idx ->
                                        val next = mapping.separateOptionColumns.toMutableMap()
                                        if (idx == null) next.remove(optLabel) else next[optLabel] = idx
                                        mapping = mapping.copy(separateOptionColumns = next)
                                    }
                                )
                            }
                        }

                        ColumnSelectorRow(
                            label = "题型列 (可选)",
                            options = colLabels,
                            selectedIndex = mapping.typeColumn,
                            allowNone = true,
                            onSelected = { idx -> mapping = mapping.copy(typeColumn = idx) }
                        )

                        ColumnSelectorRow(
                            label = "解析/依据列 (可选)",
                            options = colLabels,
                            selectedIndex = mapping.explanationColumn,
                            allowNone = true,
                            onSelected = { idx -> mapping = mapping.copy(explanationColumn = idx) }
                        )
                    }
                }

                if (importing) {
                    val p = progress
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (p != null && p.totalSheets > 0) {
                            LinearProgressIndicator(
                                progress = { (p.processedSheets.toFloat() / p.totalSheets.toFloat()).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "${p.stage}（已解析 ${p.importedCount} 题，跳过 ${p.skippedCount} 行）",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                Button(
                    onClick = {
                        val f = tempFile ?: return@Button
                        importing = true
                        errorMessage = null
                        scope.launch {
                            try {
                                val res = repository.importFromFile(
                                    file = f,
                                    sourceFileName = sourceFileName,
                                    bankName = bankName,
                                    mapping = mapping,
                                    selectedSheet = selectedSheet,
                                    onProgress = { prog -> progress = prog }
                                )
                                summary = res
                            } catch (t: Throwable) {
                                errorMessage = "导入失败：${t.localizedMessage ?: "未知错误"}"
                            } finally {
                                importing = false
                            }
                        }
                    },
                    enabled = !importing && mapping.isValid(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (importing) "正在入库并构建 2-gram 倒排索引..." else "开始导入并构建索引")
                }
            }

            // Step 3: Import Summary Report
            summary?.let { res ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("导入完成", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("成功入库：${res.totalImported} 题（耗时 ${res.elapsedMs} ms）")
                        Text("创建题库数：${res.createdBankIds.size} 套")
                        if (res.deduplicatedCount > 0) {
                            Text("自动去重：${res.deduplicatedCount} 题")
                        }
                        if (res.totalSkipped > 0) {
                            Text("跳过无效行：${res.totalSkipped} 行")
                        }
                        if (res.skippedSheets.isNotEmpty()) {
                            Text(
                                text = "已自动跳过非题库工作表：${res.skippedSheets.joinToString("、")}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (res.sampleWarnings.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("跳过明细示例：", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            res.sampleWarnings.take(6).forEach { w ->
                                Text("• $w", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = onImportCompleted, modifier = Modifier.fillMaxWidth()) {
                            Text("返回首页开始识题")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetDropdownSelector(
    sheets: List<SheetInfo>,
    selected: SheetInfo?,
    onSelect: (SheetInfo) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "当前预览工作表：${selected?.name ?: "未选择"}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            sheets.forEach { sheet ->
                DropdownMenuItem(
                    text = { Text("${sheet.index + 1}. ${sheet.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        onSelect(sheet)
                    }
                )
            }
        }
    }
}

@Composable
private fun PreviewTableCard(preview: SheetPreview) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = "数据预览（前 ${preview.rows.size} 行，横向可滑动）",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                // Column letter header
                Row {
                    for (c in 0 until preview.maxColumns) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.width(120.dp)
                        ) {
                            Text(
                                text = StreamingXlsxParser.columnLetter(c),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(6.dp)
                            )
                        }
                    }
                }
                preview.rows.forEach { row ->
                    Row {
                        for (c in 0 until preview.maxColumns) {
                            Surface(
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.width(120.dp)
                            ) {
                                Text(
                                    text = row.getOrNull(c).orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnSelectorRow(
    label: String,
    options: List<String>,
    selectedIndex: Int?,
    allowNone: Boolean,
    onSelected: (Int?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.42f))
        Box(modifier = Modifier.weight(0.58f)) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                val display = if (selectedIndex != null && selectedIndex in options.indices) {
                    options[selectedIndex]
                } else {
                    if (allowNone) "不映射" else "请选择"
                }
                Text(display, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                if (allowNone) {
                    DropdownMenuItem(
                        text = { Text("不映射") },
                        onClick = {
                            expanded = false
                            onSelected(null)
                        }
                    )
                }
                options.forEachIndexed { idx, text ->
                    DropdownMenuItem(
                        text = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            expanded = false
                            onSelected(idx)
                        }
                    )
                }
            }
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val name = cursor.getString(0)
            if (!name.isNullOrBlank()) return name
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "题库.xlsx"
}
