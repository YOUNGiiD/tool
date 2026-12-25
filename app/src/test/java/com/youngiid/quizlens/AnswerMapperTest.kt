package com.youngiid.quizlens

import com.youngiid.quizlens.domain.model.OptionItem
import com.youngiid.quizlens.domain.model.QuestionRecord
import com.youngiid.quizlens.domain.model.QuestionType
import com.youngiid.quizlens.domain.model.ScreenOption
import com.youngiid.quizlens.domain.model.ScreenRect
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import com.youngiid.quizlens.domain.search.AnswerMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerMapperTest {

    @Test
    fun mapsShuffledSingleChoiceWithOcrTypo() {
        val q = QuestionRecord(
            id = 1,
            bankId = 1,
            type = QuestionType.SINGLE,
            stemRaw = "以下哪项属于一级动火区？",
            stemNorm = TextNormalizer.normalizeStem("以下哪项属于一级动火区？"),
            isGenericStem = false,
            options = listOf(
                OptionItem("A", "变压器室及油库区", TextNormalizer.normalizeOption("变压器室及油库区"), true),
                OptionItem("B", "普通办公会议室", TextNormalizer.normalizeOption("普通办公会议室"), false),
                OptionItem("C", "食堂用餐区", TextNormalizer.normalizeOption("食堂用餐区"), false),
                OptionItem("D", "室外停车场", TextNormalizer.normalizeOption("室外停车场"), false)
            ),
            answerTexts = listOf("变压器室及油库区")
        )

        // Screen options are shuffled so the correct text is now at D with an OCR typo ("变乐器")
        val screenOptions = listOf(
            screenOpt("A", "室外停车场"),
            screenOpt("B", "普通办公会议室"),
            screenOpt("C", "食堂用餐区"),
            screenOpt("D", "变乐器室及油库区")
        )

        val result = AnswerMapper.mapAnswers(q, screenOptions)
        assertEquals(1, result.matchedOptions.size)
        assertEquals("D", result.matchedOptions[0].screenOption.label)
        assertTrue(result.unmatchedAnswerTexts.isEmpty())
    }

    @Test
    fun mapsShuffledMultiChoiceAndReportsOffscreenMissingAnswer() {
        val q = QuestionRecord(
            id = 2,
            bankId = 1,
            type = QuestionType.MULTIPLE,
            stemRaw = "现场作业人员必须具备的安全条件包括？",
            stemNorm = TextNormalizer.normalizeStem("现场作业人员必须具备的安全条件包括？"),
            isGenericStem = false,
            options = listOf(
                OptionItem("A", "佩戴合格安全帽", TextNormalizer.normalizeOption("佩戴合格安全帽"), true),
                OptionItem("B", "经安全规程考试合格", TextNormalizer.normalizeOption("经安全规程考试合格"), true),
                OptionItem("C", "具备应急救护知识", TextNormalizer.normalizeOption("具备应急救护知识"), true),
                OptionItem("D", "可无票直接操作", TextNormalizer.normalizeOption("可无票直接操作"), false)
            ),
            answerTexts = listOf("佩戴合格安全帽", "经安全规程考试合格", "具备应急救护知识")
        )

        // Only 3 options are visible on screen (one correct answer scrolled offscreen)
        val screenOptions = listOf(
            screenOpt("A", "可无票直接操作"),
            screenOpt("B", "经安全规程考试合格"),
            screenOpt("C", "佩戴合格安全帽")
        )

        val result = AnswerMapper.mapAnswers(q, screenOptions)
        assertEquals(listOf("B", "C"), result.matchedOptions.map { it.screenOption.label })
        assertEquals(listOf("具备应急救护知识"), result.unmatchedAnswerTexts)
    }

    @Test
    fun mapsTrueFalseRegardlessOfWordChoice() {
        val q = QuestionRecord(
            id = 3,
            bankId = 1,
            type = QuestionType.TRUE_FALSE,
            stemRaw = "带电设备着火时可以直接用水扑救。",
            stemNorm = TextNormalizer.normalizeStem("带电设备着火时可以直接用水扑救。"),
            isGenericStem = false,
            options = listOf(
                OptionItem("A", "正确", "正确", false),
                OptionItem("B", "错误", "错误", true)
            ),
            answerTexts = listOf("错误")
        )

        // Screen swaps order and writes "×" / "√"
        val screenOptions = listOf(
            screenOpt("A", "× 错"),
            screenOpt("B", "√ 对")
        )

        val result = AnswerMapper.mapAnswers(q, screenOptions)
        assertEquals(false, result.trueFalseAnswer)
        assertEquals(1, result.matchedOptions.size)
        assertEquals("A", result.matchedOptions[0].screenOption.label)
    }

    private fun screenOpt(label: String, text: String) = ScreenOption(
        label = label,
        rawText = text,
        normText = TextNormalizer.normalizeOption(text),
        bbox = ScreenRect(0, 0, 100, 50)
    )
}
