package com.youngiid.quizlens.data.excel

enum class OptionStorageMode {
    COMBINED_COLUMN,
    SEPARATE_COLUMNS
}

enum class SheetImportMode {
    SINGLE_SHEET,
    ALL_VALID_SHEETS_MERGED,
    ALL_VALID_SHEETS_SEPARATE
}

data class ColumnMappingConfig(
    val hasHeaderRow: Boolean = true,
    val stemColumn: Int = 0,
    val answerColumn: Int = 1,
    val optionStorageMode: OptionStorageMode = OptionStorageMode.COMBINED_COLUMN,
    val combinedOptionsColumn: Int? = null,
    val separateOptionColumns: Map<String, Int> = emptyMap(),
    val typeColumn: Int? = null,
    val explanationColumn: Int? = null,
    val sheetImportMode: SheetImportMode = SheetImportMode.SINGLE_SHEET,
    val deduplicateOnMerge: Boolean = true
) {
    fun isValid(): Boolean {
        if (stemColumn < 0 || answerColumn < 0) return false
        return when (optionStorageMode) {
            OptionStorageMode.COMBINED_COLUMN -> combinedOptionsColumn != null && combinedOptionsColumn >= 0
            OptionStorageMode.SEPARATE_COLUMNS -> separateOptionColumns.isNotEmpty()
        }
    }

    companion object {
        val STANDARD_OPTION_LABELS = listOf("A", "B", "C", "D", "E", "F")

        /**
         * Automatically infers column mappings from a header row.
         * Recognizes both combined option columns ("选项", "备选项") and split columns ("选项A"/"A" .. "F").
         */
        fun autoDetect(headerRow: List<String>, multiSheetWorkbook: Boolean = false): ColumnMappingConfig {
            val normalized = headerRow.map { it.trim().lowercase().replace(Regex("""[\s_:\-：]"""), "") }

            var stemCol = -1
            var ansCol = -1
            var combinedOptCol: Int? = null
            var typeCol: Int? = null
            var expCol: Int? = null
            val sepOpts = LinkedHashMap<String, Int>()

            for (i in normalized.indices) {
                val h = normalized[i]
                if (h.isEmpty()) continue

                if (stemCol == -1 && (h.contains("题干") || h.contains("题目内容") || h == "题目" || h == "问题" || h == "stem" || h == "question")) {
                    stemCol = i
                    continue
                }
                if (ansCol == -1 && (h.contains("答案") || h == "answer" || h == "正确答案" || h == "标准答案")) {
                    ansCol = i
                    continue
                }
                if (typeCol == -1 && (h == "题型" || h.contains("题目类型") || h == "type")) {
                    typeCol = i
                    continue
                }
                if (expCol == -1 && (h.contains("解析") || h.contains("依据") || h.contains("出处") || h.contains("说明") || h == "explanation")) {
                    expCol = i
                    continue
                }

                // Check separate option columns like "选项a", "a", "optiona"
                val matchedLabel = STANDARD_OPTION_LABELS.firstOrNull { label ->
                    val l = label.lowercase()
                    h == l || h == "选项$l" || h == "option$l" || h == "备选$l"
                }
                if (matchedLabel != null) {
                    sepOpts[matchedLabel] = i
                    continue
                }

                if (combinedOptCol == null && (h == "选项" || h.contains("选项内容") || h.contains("备选项") || h == "options")) {
                    combinedOptCol = i
                }
            }

            val useSeparate = sepOpts.size >= 2 && combinedOptCol == null
            val defaultStem = if (stemCol >= 0) stemCol else 0
            val defaultAns = if (ansCol >= 0) ansCol else (if (headerRow.size > 2) headerRow.lastIndex else 1)

            return ColumnMappingConfig(
                hasHeaderRow = stemCol >= 0 || ansCol >= 0 || combinedOptCol != null || sepOpts.isNotEmpty(),
                stemColumn = defaultStem,
                answerColumn = defaultAns,
                optionStorageMode = if (useSeparate) OptionStorageMode.SEPARATE_COLUMNS else OptionStorageMode.COMBINED_COLUMN,
                combinedOptionsColumn = if (!useSeparate) combinedOptCol else null,
                separateOptionColumns = if (useSeparate) sepOpts else emptyMap(),
                typeColumn = typeCol,
                explanationColumn = expCol,
                sheetImportMode = if (multiSheetWorkbook) {
                    SheetImportMode.ALL_VALID_SHEETS_MERGED
                } else {
                    SheetImportMode.SINGLE_SHEET
                }
            )
        }

        /**
         * Checks whether a sheet's first row looks compatible with the chosen mapping
         * (used when batch-importing multi-sheet workbooks containing report/summary tabs).
         */
        fun isSheetHeaderCompatible(
            headerRow: Map<Int, String>,
            mapping: ColumnMappingConfig
        ): Boolean {
            if (!mapping.hasHeaderRow) return true
            val stemHeader = headerRow[mapping.stemColumn]?.trim().orEmpty()
            val ansHeader = headerRow[mapping.answerColumn]?.trim().orEmpty()
            if (stemHeader.isEmpty() || ansHeader.isEmpty()) return false
            val looksLikeStem = stemHeader.contains("题干") || stemHeader.contains("题目") ||
                stemHeader.equals("question", ignoreCase = true) || stemHeader.equals("stem", ignoreCase = true)
            val looksLikeAns = ansHeader.contains("答案") || ansHeader.equals("answer", ignoreCase = true)
            return looksLikeStem && looksLikeAns
        }
    }
}
