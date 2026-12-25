package com.youngiid.quizlens

import com.youngiid.quizlens.domain.model.ScreenRect
import com.youngiid.quizlens.ocr.OcrLayoutParser
import com.youngiid.quizlens.ocr.OcrTextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLayoutParserTest {

    @Test
    fun parsesStandardSingleChoiceWithMultilineOptionAndRoiOffset() {
        val lines = listOf(
            OcrTextLine("18:05", ScreenRect(20, 10, 100, 40)),
            OcrTextLine("5G", ScreenRect(900, 10, 960, 40)),
            OcrTextLine("12. 【单选题】根据安全工作规程，", ScreenRect(40, 100, 900, 150)),
            OcrTextLine("作业中断超过多少分钟应重新通风检测？", ScreenRect(40, 160, 880, 210)),
            OcrTextLine("A.", ScreenRect(40, 260, 90, 305)),
            OcrTextLine("15分钟", ScreenRect(100, 262, 300, 307)),
            OcrTextLine("B. 30分钟且需经检测合格", ScreenRect(40, 340, 920, 385)),
            OcrTextLine("后方可再次进入有限空间", ScreenRect(100, 392, 720, 437)),
            OcrTextLine("C. 60分钟", ScreenRect(40, 480, 320, 525)),
            OcrTextLine("D. 90分钟", ScreenRect(40, 560, 320, 605)),
            OcrTextLine("下一题", ScreenRect(760, 950, 920, 1000))
        )

        val parsed = OcrLayoutParser.parse(lines, roiOffsetX = 10, roiOffsetY = 20)
        assertFalse(parsed.usedFallback)
        assertTrue(parsed.stemNorm.contains("根据安全工作规程"))
        assertEquals(4, parsed.options.size)
        assertEquals("A", parsed.options[0].label)
        assertEquals("15分钟", parsed.options[0].rawText)

        // Verify multiline option B merged both lines and unioned BBox + applied ROI offset
        assertEquals("B", parsed.options[1].label)
        assertTrue(parsed.options[1].rawText.contains("后方可再次进入有限空间"))
        assertEquals(50, parsed.options[1].bbox.left)
        assertEquals(360, parsed.options[1].bbox.top)
        assertEquals(457, parsed.options[1].bbox.bottom)
    }

    @Test
    fun parsesTrueFalseButtonsWithoutLetterPrefixes() {
        val lines = listOf(
            OcrTextLine("人在梯子上时，禁止移动梯子。", ScreenRect(40, 120, 800, 170)),
            OcrTextLine("正确", ScreenRect(120, 320, 300, 380)),
            OcrTextLine("错误", ScreenRect(520, 322, 700, 382))
        )

        val parsed = OcrLayoutParser.parse(lines)
        assertFalse(parsed.usedFallback)
        assertEquals("人在梯子上时禁止移动梯子", parsed.stemNorm)
        assertEquals(2, parsed.options.size)
        assertEquals("正确", parsed.options[0].rawText)
        assertEquals("错误", parsed.options[1].rawText)
    }

    @Test
    fun fallsBackGracefullyWhenNoOptionPrefixesPresent() {
        val lines = listOf(
            OcrTextLine("关于电气工具使用安全规范描述", ScreenRect(40, 100, 800, 150)),
            OcrTextLine("绝缘电阻应定期检测合格", ScreenRect(40, 220, 760, 270))
        )

        val parsed = OcrLayoutParser.parse(lines)
        assertTrue(parsed.usedFallback)
        assertTrue(parsed.fullNormText.contains("关于电气工具使用安全规范描述"))
    }
}
