package com.youngiid.quizlens.data.excel

import com.youngiid.quizlens.domain.model.OptionItem
import com.youngiid.quizlens.domain.model.QuestionType
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import com.youngiid.quizlens.domain.normalize.TrueFalseNormalizer

data class ParsedImportQuestion(
    val type: QuestionType,
    val stemRaw: String,
    val stemNorm: String,
    val isGenericStem: Boolean,
    val options: List<OptionItem>,
    val answerTexts: List<String>,
    val explanation: String?
)

data class RowParseOutcome(
    val question: ParsedImportQuestion? = null,
    val skipReason: String? = null
)

/**
 * Converts a mapped Excel/CSV row into a normalized [ParsedImportQuestion] whose answer
 * is bound directly to pure option text rather than fragile A/B/C/D letters.
 */
object QuestionRowParser {

    private val OPTION_PREFIX_REGEX = Regex(
        """^\s*[\(（\[]?\s*([A-Ha-h])\s*[\)）\]\.\-、:：\s]+(.*)$"""
    )

    private val INLINE_OPTION_SPLIT_REGEX = Regex(
        """(?=(?:^|\s)[A-Ha-h][\.\-、\)）:：])"""
    )

    private val LETTER_ONLY_ANSWER_REGEX = Regex("""^[A-Ha-h\s,，、;；/]+$""")

    fun parseRow(
        cells: Map<Int, String>,
        mapping: ColumnMappingConfig
    ): RowParseOutcome {
        val stemRaw = cells[mapping.stemColumn]?.trim().orEmpty()
        if (stemRaw.isEmpty()) {
            return RowParseOutcome(skipReason = "题干为空")
        }
        val stemNorm = TextNormalizer.normalizeStem(stemRaw)
        if (stemNorm.isEmpty()) {
            return RowParseOutcome(skipReason = "题干无有效字符")
        }

        val answerRaw = cells[mapping.answerColumn]?.trim().orEmpty()
        if (answerRaw.isEmpty()) {
            return RowParseOutcome(skipReason = "答案为空")
        }

        val typeRaw = mapping.typeColumn?.let { cells[it]?.trim() }.orEmpty()
        val explanation = mapping.explanationColumn?.let { cells[it]?.trim() }?.takeIf { it.isNotEmpty() }

        val rawOptions: List<Pair<String, String>> = when (mapping.optionStorageMode) {
            OptionStorageMode.COMBINED_COLUMN -> {
                val cell = mapping.combinedOptionsColumn?.let { cells[it]?.trim() }.orEmpty()
                parseCombinedOptions(cell)
            }
            OptionStorageMode.SEPARATE_COLUMNS -> {
                mapping.separateOptionColumns.entries
                    .sortedBy { it.key }
                    .mapNotNull { (label, colIdx) ->
                        val text = cells[colIdx]?.trim().orEmpty()
                        if (text.isEmpty() || text == "\\" || text == "/") null
                        else label.uppercase() to TextNormalizer.stripOptionPrefixRaw(text)
                    }
            }
        }

        val explicitType = parseExplicitType(typeRaw)

        // Short answer detection (e.g. 简答题 with "\" or blank options)
        if (explicitType == QuestionType.SHORT_ANSWER ||
            (rawOptions.isEmpty() && TrueFalseNormalizer.parsePolarity(answerRaw) == null)
        ) {
            return RowParseOutcome(
                question = ParsedImportQuestion(
                    type = QuestionType.SHORT_ANSWER,
                    stemRaw = stemRaw,
                    stemNorm = stemNorm,
                    isGenericStem = TextNormalizer.isGenericOrShortStem(stemNorm),
                    options = emptyList(),
                    answerTexts = listOf(answerRaw),
                    explanation = explanation
                )
            )
        }

        // True/False detection
        val optionsAreTrueFalse = rawOptions.size == 2 &&
            rawOptions.all { TrueFalseNormalizer.parsePolarity(it.second) != null }
        val isTrueFalse = explicitType == QuestionType.TRUE_FALSE ||
            optionsAreTrueFalse ||
            (rawOptions.isEmpty() && TrueFalseNormalizer.parsePolarity(answerRaw) != null)

        if (isTrueFalse) {
            val polarity = resolveTrueFalsePolarity(answerRaw, rawOptions)
                ?: return RowParseOutcome(skipReason = "无法解析判断题答案: $answerRaw")
            val canonicalAnswer = TrueFalseNormalizer.canonicalText(polarity)
            val tfOptions = if (rawOptions.isNotEmpty()) {
                rawOptions.map { (label, text) ->
                    val optPolarity = TrueFalseNormalizer.parsePolarity(text)
                    OptionItem(
                        originalLabel = label,
                        rawText = text,
                        normText = TextNormalizer.normalizeOption(text),
                        isCorrect = optPolarity == polarity
                    )
                }
            } else {
                listOf(
                    OptionItem("A", "正确", "正确", polarity),
                    OptionItem("B", "错误", "错误", !polarity)
                )
            }
            return RowParseOutcome(
                question = ParsedImportQuestion(
                    type = QuestionType.TRUE_FALSE,
                    stemRaw = stemRaw,
                    stemNorm = stemNorm,
                    isGenericStem = TextNormalizer.isGenericOrShortStem(stemNorm),
                    options = tfOptions,
                    answerTexts = listOf(canonicalAnswer),
                    explanation = explanation
                )
            )
        }

        // Single / Multiple choice: bind answer letters directly to option pure texts
        val answerLetters = extractAnswerLetters(answerRaw)
        val matchedLabels = HashSet<String>()
        val answerTexts = ArrayList<String>()

        if (answerLetters.isNotEmpty() && rawOptions.isNotEmpty()) {
            val byLabel = rawOptions.associate { it.first.uppercase() to it.second }
            for (letter in answerLetters) {
                val optText = byLabel[letter]
                if (optText != null) {
                    matchedLabels.add(letter)
                    answerTexts.add(optText)
                }
            }
        }

        // Fallback: answer column already contains pure answer text (not letters)
        if (answerTexts.isEmpty()) {
            val splitAnswerTexts = answerRaw.split('|', '\n', '；', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            for (ansText in splitAnswerTexts) {
                val ansNorm = TextNormalizer.normalizeOption(ansText)
                val matchingOpt = rawOptions.firstOrNull { (_, optText) ->
                    TextNormalizer.normalizeOption(optText) == ansNorm
                }
                if (matchingOpt != null) {
                    matchedLabels.add(matchingOpt.first.uppercase())
                    answerTexts.add(matchingOpt.second)
                } else {
                    answerTexts.add(ansText)
                }
            }
        }

        if (answerTexts.isEmpty()) {
            return RowParseOutcome(skipReason = "答案与选项无法关联: $answerRaw")
        }

        val resolvedType = when {
            explicitType == QuestionType.MULTIPLE -> QuestionType.MULTIPLE
            explicitType == QuestionType.SINGLE -> QuestionType.SINGLE
            answerTexts.size > 1 -> QuestionType.MULTIPLE
            else -> QuestionType.SINGLE
        }

        val optionItems = rawOptions.map { (label, text) ->
            OptionItem(
                originalLabel = label.uppercase(),
                rawText = text,
                normText = TextNormalizer.normalizeOption(text),
                isCorrect = label.uppercase() in matchedLabels
            )
        }

        return RowParseOutcome(
            question = ParsedImportQuestion(
                type = resolvedType,
                stemRaw = stemRaw,
                stemNorm = stemNorm,
                isGenericStem = TextNormalizer.isGenericOrShortStem(stemNorm),
                options = optionItems,
                answerTexts = answerTexts,
                explanation = explanation
            )
        )
    }

    /**
     * Parses combined option cells supporting:
     * 1. Pipe-delimited: "A-15|B-20|C-30|D-40" or "A.xxx|B.yyy"
     * 2. Newline-delimited: "A. xxx\nB. yyy\nC. zzz"
     * 3. Inline letter-prefixed: "A. xxx B. yyy C. zzz"
     */
    fun parseCombinedOptions(rawCell: String): List<Pair<String, String>> {
        val trimmed = rawCell.trim()
        if (trimmed.isEmpty() || trimmed == "\\" || trimmed == "/" || trimmed == "-") {
            return emptyList()
        }

        val segments: List<String> = when {
            trimmed.contains('|') -> trimmed.split('|')
            trimmed.contains('\n') -> trimmed.split('\n')
            else -> trimmed.split(INLINE_OPTION_SPLIT_REGEX)
        }.map { it.trim() }.filter { it.isNotEmpty() }

        val parsed = ArrayList<Pair<String, String>>(segments.size)
        for ((idx, seg) in segments.withIndex()) {
            val match = OPTION_PREFIX_REGEX.matchEntire(seg)
            if (match != null) {
                val label = match.groupValues[1].uppercase()
                val text = match.groupValues[2].trim()
                if (text.isNotEmpty()) {
                    parsed.add(label to text)
                }
            } else {
                val fallbackLabel = ('A'.code + idx).toChar().toString()
                parsed.add(fallbackLabel to seg)
            }
        }
        return parsed
    }

    private fun parseExplicitType(raw: String): QuestionType? {
        val t = raw.trim()
        return when {
            t.contains("单选") -> QuestionType.SINGLE
            t.contains("多选") || t.contains("不定项") -> QuestionType.MULTIPLE
            t.contains("判断") || t.contains("是非") -> QuestionType.TRUE_FALSE
            t.contains("简答") || t.contains("填空") || t.contains("论述") || t.contains("问答") -> QuestionType.SHORT_ANSWER
            else -> null
        }
    }

    private fun resolveTrueFalsePolarity(
        answerRaw: String,
        rawOptions: List<Pair<String, String>>
    ): Boolean? {
        // First check if answerRaw is a letter referencing an option (e.g. "A" -> "正确", "B" -> "错误")
        val letters = extractAnswerLetters(answerRaw)
        if (letters.size == 1 && rawOptions.isNotEmpty()) {
            val matchedOpt = rawOptions.firstOrNull { it.first.equals(letters[0], ignoreCase = true) }
            if (matchedOpt != null) {
                TrueFalseNormalizer.parsePolarity(matchedOpt.second)?.let { return it }
            }
        }
        return TrueFalseNormalizer.parsePolarity(answerRaw)
    }

    private fun extractAnswerLetters(answerRaw: String): List<String> {
        val trimmed = answerRaw.trim()
        if (!LETTER_ONLY_ANSWER_REGEX.matches(trimmed)) return emptyList()
        val result = ArrayList<String>(6)
        val seen = HashSet<Char>()
        for (c in trimmed.uppercase()) {
            if (c in 'A'..'H' && seen.add(c)) {
                result.add(c.toString())
            }
        }
        return result
    }
}
