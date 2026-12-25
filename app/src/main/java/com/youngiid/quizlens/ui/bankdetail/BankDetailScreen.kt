package com.youngiid.quizlens.ui.bankdetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.youngiid.quizlens.data.repository.QuestionBankRepository
import com.youngiid.quizlens.domain.model.QuestionBankSummary
import com.youngiid.quizlens.domain.model.QuestionRecord

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BankDetailScreen(
    bankId: Long,
    repository: QuestionBankRepository,
    onBack: () -> Unit
) {
    var bank by remember { mutableStateOf<QuestionBankSummary?>(null) }
    var keyword by remember { mutableStateOf("") }
    var questions by remember { mutableStateOf<List<QuestionRecord>>(emptyList()) }

    LaunchedEffect(bankId) {
        bank = repository.getBankSummary(bankId)
    }

    LaunchedEffect(bankId, keyword) {
        questions = repository.searchQuestionsInBank(bankId, keyword, limit = 150)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(bank?.name ?: "题库详情", maxLines = 1, fontWeight = FontWeight.SemiBold)
                        bank?.let {
                            Text(
                                text = "共 ${it.questionCount} 题（展示前 ${questions.size} 条匹配）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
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
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                placeholder = { Text("搜索题干或答案关键词...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(questions, key = { it.id }) { q ->
                    QuestionCard(q)
                }
            }
        }
    }
}

@Composable
private fun QuestionCard(question: QuestionRecord) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.extraSmall
                ) {
                    Text(
                        text = question.type.displayName(),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (question.isGenericStem) {
                    Surface(
                        color = Color(0xFFFFF3E0),
                        shape = MaterialTheme.shapes.extraSmall
                    ) {
                        Text(
                            text = "短题干联合检索",
                            color = Color(0xFFE65100),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Text(
                text = question.stemRaw,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )

            if (question.options.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    question.options.forEach { opt ->
                        Text(
                            text = "${opt.originalLabel}. ${opt.rawText}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (opt.isCorrect) Color(0xFF1B5E20) else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (opt.isCorrect) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }

            Text(
                text = "绑定答案文本：${question.answerTexts.joinToString("；")}",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF2E7D32),
                fontWeight = FontWeight.SemiBold
            )

            question.explanation?.let { exp ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "依据/解析：$exp",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
