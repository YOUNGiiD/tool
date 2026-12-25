package com.youngiid.quizlens

import com.youngiid.quizlens.data.db.PostingListCodec
import com.youngiid.quizlens.data.excel.ColumnMappingConfig
import com.youngiid.quizlens.data.excel.CsvParser
import com.youngiid.quizlens.data.excel.ExcelTemplateWriter
import com.youngiid.quizlens.data.excel.OptionStorageMode
import com.youngiid.quizlens.data.excel.QuestionRowParser
import com.youngiid.quizlens.data.excel.StreamingXlsxParser
import com.youngiid.quizlens.domain.model.ParsedScreenQuestion
import com.youngiid.quizlens.domain.model.QuestionRecord
import com.youngiid.quizlens.domain.model.QuestionType
import com.youngiid.quizlens.domain.model.ScreenOption
import com.youngiid.quizlens.domain.model.ScreenRect
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import com.youngiid.quizlens.domain.search.InMemoryBankIndex
import com.youngiid.quizlens.domain.search.QuestionMatcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random

class ExcelAndPostingCodecTest {

    @Test
    fun templateRoundTripAndRowParsing() {
        val tmp = File.createTempFile("quizlens_tpl_", ".xlsx")
        try {
            tmp.outputStream().use { ExcelTemplateWriter.writeTemplate(it) }
            StreamingXlsxParser(tmp).use { parser ->
                val sheets = parser.listSheets()
                assertEquals(1, sheets.size)
                val preview = parser.previewSheet(sheets[0], maxRows = 10)
                assertEquals(4, preview.rows.size)

                val mapping = ColumnMappingConfig.autoDetect(preview.rows[0])
                assertTrue(mapping.isValid())
                assertEquals(OptionStorageMode.COMBINED_COLUMN, mapping.optionStorageMode)

                val parsed = mutableListOf<com.youngiid.quizlens.data.excel.ParsedImportQuestion>()
                parser.streamSheet(sheets[0]) { rowNum, cells ->
                    if (rowNum == 1) return@streamSheet
                    val outcome = QuestionRowParser.parseRow(cells, mapping)
                    assertNotNull("Unexpected skip on row $rowNum: ${outcome.skipReason}", outcome.question)
                    parsed.add(outcome.question!!)
                }

                assertEquals(3, parsed.size)
                assertEquals(QuestionType.SINGLE, parsed[0].type)
                assertEquals(listOf("30"), parsed[0].answerTexts)

                assertEquals(QuestionType.MULTIPLE, parsed[1].type)
                assertEquals(listOf("佩戴合格安全帽", "严禁无票作业", "做好验电接地"), parsed[1].answerTexts)

                assertEquals(QuestionType.TRUE_FALSE, parsed[2].type)
                assertEquals(listOf("正确"), parsed[2].answerTexts)
            }
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun csvParserHandlesBomAndQuotedFields() {
        val tmp = File.createTempFile("quizlens_csv_", ".csv")
        try {
            tmp.writeText(
                "\uFEFF题干,选项A,选项B,选项C,选项D,答案\n" +
                    "\"水的化学式是,请选择\",H2O,CO2,O2,N2,A\n",
                Charsets.UTF_8
            )
            val preview = CsvParser.preview(tmp)
            assertEquals(2, preview.rows.size)
            val mapping = ColumnMappingConfig.autoDetect(preview.rows[0])
            assertEquals(OptionStorageMode.SEPARATE_COLUMNS, mapping.optionStorageMode)
            assertTrue(mapping.isValid())

            var parsedCount = 0
            CsvParser.stream(tmp) { rowNum, cells ->
                if (rowNum == 1) return@stream
                val out = QuestionRowParser.parseRow(cells, mapping)
                assertNotNull(out.question)
                assertEquals(listOf("H2O"), out.question!!.answerTexts)
                parsedCount++
            }
            assertEquals(1, parsedCount)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun postingListCodecRoundTrip() {
        val ids = longArrayOf(1L, 3L, 4L, 129L, 5000L, 10001L, 99999L)
        val encoded = PostingListCodec.encode(ids)
        val decoded = PostingListCodec.decode(encoded)
        assertArrayEquals(ids, decoded)
        assertTrue("Expected compact VarInt encoding", encoded.size < ids.size * 4)
    }

    @Test
    fun realUploadedWorkbookParseAndSearchBenchmark() {
        val realFile = File("/home/antigravity/upload/000329d7-e5bd-415b-8ddc-09afc7d91d34/总题库_(1).xlsx")
        assumeTrue("Real uploaded workbook not present on this machine", realFile.exists())

        val parseStart = System.currentTimeMillis()
        val records = ArrayList<QuestionRecord>(14000)
        val skippedSheets = mutableListOf<String>()
        var skippedRows = 0
        var nextId = 1L

        StreamingXlsxParser(realFile).use { parser ->
            val sheets = parser.listSheets()
            assertTrue("Expected multi-sheet workbook", sheets.size > 50)

            // Auto-detect mapping from the first valid question sheet
            var mapping: ColumnMappingConfig? = null
            for (s in sheets.take(5)) {
                val p = parser.previewSheet(s, maxRows = 3)
                val auto = ColumnMappingConfig.autoDetect(p.rows.firstOrNull().orEmpty(), true)
                if (auto.hasHeaderRow && auto.isValid()) {
                    mapping = auto
                    break
                }
            }
            assertNotNull("Auto-detect should succeed on real workbook", mapping)
            val cfg = mapping!!

            val dedupKeys = HashSet<String>(16384)
            for (sheet in sheets) {
                var validSheet = true
                var headerChecked = false
                parser.streamSheet(sheet) { _, cells ->
                    if (!validSheet) return@streamSheet
                    if (!headerChecked) {
                        headerChecked = true
                        if (!ColumnMappingConfig.isSheetHeaderCompatible(cells, cfg)) {
                            validSheet = false
                            skippedSheets.add(sheet.name)
                        }
                        return@streamSheet
                    }
                    val out = QuestionRowParser.parseRow(cells, cfg)
                    val q = out.question
                    if (q != null) {
                        val key = "${q.type.name}#${q.stemNorm}#${q.answerTexts.sorted().joinToString("|")}"
                        if (dedupKeys.add(key)) {
                            records.add(
                                QuestionRecord(
                                    id = nextId++,
                                    bankId = 1L,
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
                    } else {
                        skippedRows++
                    }
                }
            }
        }
        val parseMs = System.currentTimeMillis() - parseStart

        val indexStart = System.currentTimeMillis()
        val index = InMemoryBankIndex.build(1L, records)
        val indexMs = System.currentTimeMillis() - indexStart

        // Sample 200 real questions, shuffle options, inject OCR typos & header noise, verify search
        val rng = Random(2026)
        val matcher = QuestionMatcher()
        val choiceQuestions = records.filter { it.type == QuestionType.SINGLE || it.type == QuestionType.MULTIPLE }
        var correctQuestionHits = 0
        var correctMappedAnswers = 0
        var totalSearchMs = 0.0
        val sampleSize = 200

        for (i in 0 until sampleSize) {
            val target = choiceQuestions[rng.nextInt(choiceQuestions.size)]
            val shuffled = target.options.shuffled(rng)
            val screenOpts = shuffled.mapIndexed { idx, opt ->
                val label = ('A'.code + idx).toChar().toString()
                val noisyRaw = injectLightNoise(opt.rawText, rng)
                ScreenOption(
                    label = label,
                    rawText = noisyRaw,
                    normText = TextNormalizer.normalizeOption(noisyRaw),
                    bbox = ScreenRect(40, 400 + idx * 120, 1000, 490 + idx * 120)
                )
            }
            val noisyStem = "${i + 1}. 【${target.type.displayName()}】" + injectLightNoise(target.stemRaw, rng)
            val query = ParsedScreenQuestion(
                stemRaw = noisyStem,
                stemNorm = TextNormalizer.normalizeStem(noisyStem),
                options = screenOpts,
                fullRawText = noisyStem,
                fullNormText = TextNormalizer.normalize(noisyStem)
            )
            val resp = matcher.search(index, query, topResultCount = 3)
            totalSearchMs += resp.totalTimeMs
            val top = resp.candidates.firstOrNull()
            if (top != null && top.question.stemNorm == target.stemNorm) {
                correctQuestionHits++
                val expectedLabels = shuffled.mapIndexedNotNull { idx, opt ->
                    if (opt.isCorrect) ('A'.code + idx).toChar().toString() else null
                }.toSet()
                val mappedLabels = top.answerMapping.matchedOptions.map { it.screenOption.label }.toSet()
                if (expectedLabels == mappedLabels) {
                    correctMappedAnswers++
                }
            }
        }

        val avgMs = totalSearchMs / sampleSize
        println(
            "=== REAL WORKBOOK BENCHMARK (总题库_(1).xlsx) ===\n" +
                "Unique questions parsed: ${records.size} (skippedSheets=$skippedSheets, skippedRows=$skippedRows)\n" +
                "Stream parse time: ${parseMs}ms | Index build time: ${indexMs}ms\n" +
                "200 noisy+shuffled queries -> Question Top-1: $correctQuestionHits/$sampleSize (${correctQuestionHits * 100 / sampleSize}%) | " +
                "Exact shuffled option letter mapping: $correctMappedAnswers/$sampleSize (${correctMappedAnswers * 100 / sampleSize}%) | " +
                "Avg query time: ${"%.2f".format(avgMs)}ms"
        )

        assertTrue("Expected >10,000 unique questions from real workbook", records.size > 10_000)
        assertTrue("Real workbook Top-1 accuracy should be >= 95%, got $correctQuestionHits/$sampleSize", correctQuestionHits >= 190)
        assertTrue("Real workbook shuffled answer mapping should be >= 94%, got $correctMappedAnswers/$sampleSize", correctMappedAnswers >= 188)
        assertTrue("Average query latency should be < 50ms, got ${avgMs}ms", avgMs < 50.0)
    }

    private fun injectLightNoise(text: String, rng: Random): String {
        if (text.length < 8) return text
        val sb = StringBuilder(text)
        // Corrupt 1 random character to simulate OCR substitution/omission
        val pos = rng.nextInt(sb.length)
        if (rng.nextBoolean()) {
            sb.setCharAt(pos, '口')
        } else {
            sb.deleteCharAt(pos)
        }
        return sb.toString()
    }
}
