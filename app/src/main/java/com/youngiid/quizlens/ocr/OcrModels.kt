package com.youngiid.quizlens.ocr

import com.youngiid.quizlens.domain.model.ScreenRect

data class OcrTextLine(
    val text: String,
    val bbox: ScreenRect
)

data class OcrRecognitionResult(
    val lines: List<OcrTextLine>,
    val elapsedMs: Double
)
