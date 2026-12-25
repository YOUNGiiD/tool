package com.youngiid.quizlens.data.repository

import androidx.room.withTransaction
import com.youngiid.quizlens.data.db.AppDatabase
import com.youngiid.quizlens.data.db.NgramPostingEntity
import com.youngiid.quizlens.data.db.PostingListCodec
import com.youngiid.quizlens.data.db.QuestionBankEntity
import com.youngiid.quizlens.data.db.QuestionEntity
import com.youngiid.quizlens.data.excel.ColumnMappingConfig
import com.youngiid.quizlens.data.excel.CsvParser
import com.youngiid.quizlens.data.excel.ParsedImportQuestion
import com.youngiid.quizlens.data.excel.QuestionRowParser
import com.youngiid.quizlens.data.excel.SheetImportMode
import com.youngiid.quizlens.data.excel.SheetInfo
import com.youngiid.quizlens.data.excel.StreamingXlsxParser
import com.youngiid.quizlens.domain.model.OptionItem
import com.youngiid.quizlens.domain.model.QuestionBankSummary
import com.youngiid.quizlens.domain.model.QuestionRecord
import com.youngiid.quizlens.domain.model.QuestionType
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import com.youngiid.quizlens.domain.search.InMemoryBankIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class ImportProgress(
    val stage: String,
    val processedSheets: Int,
    val totalSheets: Int,
    val importedCount: Int,
    val skippedCount: Int
)

data class ImportSummary(
    val createdBankIds: List<Long>,
    val totalImported: Int,
    val totalSkipped: Int,
    val deduplicatedCount: Int,
    val skippedSheets: List<String>,
    val sampleWarnings: List<String>,
    val elapsedMs: Long
)

class QuestionBankRepository(
    private val db: AppDatabase
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val bankDao = db.questionBankDao()
    private val questionDao = db.questionDao()
    private val postingDao = db.ngramPostingDao()

    private val indexMutex = Mutex()
    private val _activeIndex = MutableStateFlow<InMemoryBankIndex?>(null)
    val activeIndex: StateFlow<InMemoryBankIndex?> = _activeIndex.asStateFlow()

    val banksFlow: Flow<List<QuestionBankSummary>> = bankDao.observeAllBanks().map { list ->
        list.map { it.toSummary() }
    }

    val activeBankFlow: Flow<QuestionBankSummary?> = bankDao.observeActiveBank().map { it?.toSummary() }

    suspend fun ensureActiveIndexLoaded(): InMemoryBankIndex? = withContext(Dispatchers.IO) {
        indexMutex.withLock {
            val activeBank = bankDao.getActiveBank() ?: run {
                _activeIndex.value = null
                return@withLock null
            }
            val cached = _activeIndex.value
            if (cached != null && cached.bankId == activeBank.id) {
                return@withLock cached
            }
            loadIndexLocked(activeBank.id)
        }
    }

    suspend fun setActiveBank(bankId: Long) = withContext(Dispatchers.IO) {
        bankDao.setActiveBank(bankId)
        indexMutex.withLock {
            loadIndexLocked(bankId)
        }
    }

    suspend fun deleteBank(bankId: Long) = withContext(Dispatchers.IO) {
        val wasActive = bankDao.getActiveBank()?.id == bankId
        bankDao.deleteBank(bankId)
        indexMutex.withLock {
            if (_activeIndex.value?.bankId == bankId) {
                _activeIndex.value = null
            }
            if (wasActive) {
                val fallback = bankDao.getAllBanks().firstOrNull()
                if (fallback != null) {
                    bankDao.setActiveBank(fallback.id)
                    loadIndexLocked(fallback.id)
                }
            }
        }
    }

    suspend fun getBankSummary(bankId: Long): QuestionBankSummary? = withContext(Dispatchers.IO) {
        bankDao.getBankById(bankId)?.toSummary()
    }

    suspend fun searchQuestionsInBank(
        bankId: Long,
        keyword: String,
        limit: Int = 100,
        offset: Int = 0
    ): List<QuestionRecord> = withContext(Dispatchers.IO) {
        questionDao.searchInBank(bankId, keyword.trim(), limit, offset).map { it.toRecord() }
    }

    suspend fun importFromFile(
        file: File,
        sourceFileName: String,
        bankName: String,
        mapping: ColumnMappingConfig,
        selectedSheet: SheetInfo?,
        onProgress: (ImportProgress) -> Unit = {}
    ): ImportSummary = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val isCsv = sourceFileName.lowercase().endsWith(".csv")

        val createdBankIds = mutableListOf<Long>()
        var totalImported = 0
        var totalSkipped = 0
        var dedupCount = 0
        val skippedSheets = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        fun addWarning(msg: String) {
            if (warnings.size < 25) warnings.add(msg)
        }

        if (isCsv) {
            onProgress(ImportProgress("解析 CSV...", 0, 1, 0, 0))
            val parsed = ArrayList<ParsedImportQuestion>(1024)
            CsvParser.stream(file) { rowNum, cells ->
                if (mapping.hasHeaderRow && rowNum == 1) return@stream
                val outcome = QuestionRowParser.parseRow(cells, mapping)
                if (outcome.question != null) {
                    parsed.add(outcome.question)
                } else {
                    totalSkipped++
                    addWarning("第 $rowNum 行: ${outcome.skipReason}")
                }
            }
            if (parsed.isNotEmpty()) {
                onProgress(ImportProgress("写入数据库与倒排索引...", 1, 1, parsed.size, totalSkipped))
                val bankId = persistBankAndIndex(bankName, sourceFileName, parsed, activate = true)
                createdBankIds.add(bankId)
                totalImported = parsed.size
            }
        } else {
            StreamingXlsxParser(file).use { parser ->
                val allSheets = parser.listSheets()
                val targetSheets = when (mapping.sheetImportMode) {
                    SheetImportMode.SINGLE_SHEET -> listOfNotNull(selectedSheet ?: allSheets.firstOrNull())
                    SheetImportMode.ALL_VALID_SHEETS_MERGED,
                    SheetImportMode.ALL_VALID_SHEETS_SEPARATE -> allSheets
                }

                when (mapping.sheetImportMode) {
                    SheetImportMode.SINGLE_SHEET,
                    SheetImportMode.ALL_VALID_SHEETS_MERGED -> {
                        val collected = ArrayList<ParsedImportQuestion>(2048)
                        val seenKeys = if (mapping.deduplicateOnMerge) HashSet<String>(4096) else null

                        for ((idx, sheet) in targetSheets.withIndex()) {
                            onProgress(
                                ImportProgress(
                                    stage = "解析工作表: ${sheet.name}",
                                    processedSheets = idx,
                                    totalSheets = targetSheets.size,
                                    importedCount = collected.size,
                                    skippedCount = totalSkipped
                                )
                            )

                            var sheetValid = true
                            var headerChecked = false

                            parser.streamSheet(sheet) { rowNum, cells ->
                                if (!sheetValid) return@streamSheet
                                if (mapping.hasHeaderRow && !headerChecked) {
                                    headerChecked = true
                                    if (mapping.sheetImportMode == SheetImportMode.ALL_VALID_SHEETS_MERGED &&
                                        !ColumnMappingConfig.isSheetHeaderCompatible(cells, mapping)
                                    ) {
                                        sheetValid = false
                                        skippedSheets.add(sheet.name)
                                    }
                                    return@streamSheet
                                }

                                val outcome = QuestionRowParser.parseRow(cells, mapping)
                                if (outcome.question != null) {
                                    val q = outcome.question
                                    if (seenKeys != null) {
                                        val dedupKey = buildDedupKey(q)
                                        if (!seenKeys.add(dedupKey)) {
                                            dedupCount++
                                            return@streamSheet
                                        }
                                    }
                                    collected.add(q)
                                } else {
                                    totalSkipped++
                                    addWarning("[${sheet.name}] 第 $rowNum 行: ${outcome.skipReason}")
                                }
                            }
                        }

                        if (collected.isNotEmpty()) {
                            onProgress(
                                ImportProgress(
                                    stage = "写入题库与 2-gram 倒排索引...",
                                    processedSheets = targetSheets.size,
                                    totalSheets = targetSheets.size,
                                    importedCount = collected.size,
                                    skippedCount = totalSkipped
                                )
                            )
                            val bankId = persistBankAndIndex(bankName, sourceFileName, collected, activate = true)
                            createdBankIds.add(bankId)
                            totalImported = collected.size
                        }
                    }

                    SheetImportMode.ALL_VALID_SHEETS_SEPARATE -> {
                        for ((idx, sheet) in targetSheets.withIndex()) {
                            onProgress(
                                ImportProgress(
                                    stage = "导入分库: ${sheet.name}",
                                    processedSheets = idx,
                                    totalSheets = targetSheets.size,
                                    importedCount = totalImported,
                                    skippedCount = totalSkipped
                                )
                            )
                            val sheetQuestions = ArrayList<ParsedImportQuestion>(256)
                            var sheetValid = true
                            var headerChecked = false

                            parser.streamSheet(sheet) { rowNum, cells ->
                                if (!sheetValid) return@streamSheet
                                if (mapping.hasHeaderRow && !headerChecked) {
                                    headerChecked = true
                                    if (!ColumnMappingConfig.isSheetHeaderCompatible(cells, mapping)) {
                                        sheetValid = false
                                        skippedSheets.add(sheet.name)
                                    }
                                    return@streamSheet
                                }
                                val outcome = QuestionRowParser.parseRow(cells, mapping)
                                if (outcome.question != null) {
                                    sheetQuestions.add(outcome.question)
                                } else {
                                    totalSkipped++
                                    addWarning("[${sheet.name}] 第 $rowNum 行: ${outcome.skipReason}")
                                }
                            }

                            if (sheetValid && sheetQuestions.isNotEmpty()) {
                                val id = persistBankAndIndex(
                                    bankName = sheet.name,
                                    sourceFileName = sourceFileName,
                                    questions = sheetQuestions,
                                    activate = createdBankIds.isEmpty()
                                )
                                createdBankIds.add(id)
                                totalImported += sheetQuestions.size
                            }
                        }
                    }
                }
            }
        }

        // Reload active bank index into memory
        if (createdBankIds.isNotEmpty()) {
            indexMutex.withLock {
                val activeId = bankDao.getActiveBank()?.id ?: createdBankIds.first()
                loadIndexLocked(activeId)
            }
        }

        ImportSummary(
            createdBankIds = createdBankIds,
            totalImported = totalImported,
            totalSkipped = totalSkipped,
            deduplicatedCount = dedupCount,
            skippedSheets = skippedSheets,
            sampleWarnings = warnings,
            elapsedMs = System.currentTimeMillis() - startMs
        )
    }

    private suspend fun persistBankAndIndex(
        bankName: String,
        sourceFileName: String,
        questions: List<ParsedImportQuestion>,
        activate: Boolean
    ): Long {
        val now = System.currentTimeMillis()
        var createdId = 0L

        db.withTransaction {
            if (activate) {
                bankDao.clearAllActive()
            }
            createdId = bankDao.insertBank(
                QuestionBankEntity(
                    name = bankName.ifBlank { sourceFileName.substringBeforeLast('.') },
                    sourceFileName = sourceFileName,
                    questionCount = questions.size,
                    isActive = activate,
                    createdAt = now
                )
            )

            val records = ArrayList<QuestionRecord>(questions.size)
            val chunkSize = 500
            var offset = 0
            while (offset < questions.size) {
                val end = minOf(offset + chunkSize, questions.size)
                val slice = questions.subList(offset, end)
                val entities = slice.map { q ->
                    QuestionEntity(
                        bankId = createdId,
                        type = q.type.name,
                        stemRaw = q.stemRaw,
                        stemNorm = q.stemNorm,
                        stemLength = q.stemNorm.length,
                        isGenericStem = q.isGenericStem,
                        optionsJson = json.encodeToString(q.options),
                        answerTextsJson = json.encodeToString(q.answerTexts),
                        explanation = q.explanation
                    )
                }
                val insertedIds = questionDao.insertQuestions(entities)
                for (i in slice.indices) {
                    val q = slice[i]
                    records.add(
                        QuestionRecord(
                            id = insertedIds[i],
                            bankId = createdId,
                            type = q.type,
                            stemRaw = q.stemRaw,
                            stemNorm = q.stemNorm,
                            isGenericStem = q.isGenericStem,
                            options = q.options,
                            answerTexts = q.answerTexts,
                            explanation = q.explanation
                        )
                    )
                }
                offset = end
            }

            // Build dual-channel 2-gram inverted index and persist compact VarInt blobs
            val builtIndex = InMemoryBankIndex.build(createdId, records)
            val rawPostings = builtIndex.exportRawPostings()
            val postingChunk = 1000
            var pOffset = 0
            while (pOffset < rawPostings.size) {
                val pEnd = minOf(pOffset + postingChunk, rawPostings.size)
                val entities = rawPostings.subList(pOffset, pEnd).map { p ->
                    NgramPostingEntity(
                        bankId = createdId,
                        fieldType = p.fieldType,
                        gramCode = p.gramCode,
                        docFreq = p.questionIds.size,
                        questionIdsBlob = PostingListCodec.encode(p.questionIds)
                    )
                }
                postingDao.insertPostings(entities)
                pOffset = pEnd
            }
        }

        return createdId
    }

    private suspend fun loadIndexLocked(bankId: Long): InMemoryBankIndex {
        val questionEntities = questionDao.getAllByBank(bankId)
        val records = questionEntities.map { it.toRecord() }
        val postingEntities = postingDao.getPostingsByBank(bankId)
        val index = if (postingEntities.isNotEmpty()) {
            val persisted = postingEntities.map { p ->
                InMemoryBankIndex.PersistedPosting(
                    fieldType = p.fieldType,
                    gramCode = p.gramCode,
                    questionIds = PostingListCodec.decode(p.questionIdsBlob)
                )
            }
            InMemoryBankIndex.fromPersisted(bankId, records, persisted)
        } else {
            InMemoryBankIndex.build(bankId, records)
        }
        _activeIndex.value = index
        return index
    }

    private fun buildDedupKey(q: ParsedImportQuestion): String {
        val sortedAnswers = q.answerTexts
            .map { TextNormalizer.normalizeOption(it) }
            .sorted()
            .joinToString("|")
        return "${q.type.name}#${q.stemNorm}#$sortedAnswers"
    }

    private fun QuestionBankEntity.toSummary() = QuestionBankSummary(
        id = id,
        name = name,
        sourceFileName = sourceFileName,
        questionCount = questionCount,
        isActive = isActive,
        createdAt = createdAt
    )

    private fun QuestionEntity.toRecord(): QuestionRecord {
        val parsedOptions = runCatching { json.decodeFromString<List<OptionItem>>(optionsJson) }
            .getOrDefault(emptyList())
        val parsedAnswers = runCatching { json.decodeFromString<List<String>>(answerTextsJson) }
            .getOrDefault(emptyList())
        val parsedType = runCatching { QuestionType.valueOf(type) }
            .getOrDefault(QuestionType.SINGLE)
        return QuestionRecord(
            id = id,
            bankId = bankId,
            type = parsedType,
            stemRaw = stemRaw,
            stemNorm = stemNorm,
            isGenericStem = isGenericStem,
            options = parsedOptions,
            answerTexts = parsedAnswers,
            explanation = explanation
        )
    }
}
