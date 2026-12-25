package com.youngiid.quizlens.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.youngiid.quizlens.domain.model.ScreenRect
import kotlinx.coroutines.tasks.await

/**
 * Offline on-device Chinese + Latin OCR engine backed by ML Kit bundled model.
 * Works fully offline without Google Play Services.
 */
class MlKitOcrEngine : AutoCloseable {

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(bitmap: Bitmap): OcrRecognitionResult {
        val startNs = System.nanoTime()
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(inputImage).await()

        val lines = ArrayList<OcrTextLine>(32)
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val rect = line.boundingBox ?: continue
                val text = line.text.trim()
                if (text.isNotEmpty()) {
                    lines.add(
                        OcrTextLine(
                            text = text,
                            bbox = ScreenRect(rect.left, rect.top, rect.right, rect.bottom)
                        )
                    )
                }
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        return OcrRecognitionResult(lines = lines, elapsedMs = elapsedMs)
    }

    override fun close() {
        runCatching { recognizer.close() }
    }
}
