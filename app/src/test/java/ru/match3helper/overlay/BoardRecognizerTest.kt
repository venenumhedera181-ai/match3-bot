package ru.match3helper.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.match3helper.overlay.model.CalibrationProfile
import ru.match3helper.overlay.model.ColorPalettePreset
import ru.match3helper.overlay.model.NormalizedPoint
import ru.match3helper.overlay.model.TileColor
import ru.match3helper.overlay.vision.BoardRecognizer
import ru.match3helper.overlay.vision.PixelBuffer

class BoardRecognizerTest {

    @Test
    fun recognizesSynthetic8x8GridAccurately() {
        val expected = arrayOf(
            arrayOf(TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE, TileColor.RED, TileColor.BLUE),
            arrayOf(TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE, TileColor.RED, TileColor.BLUE, TileColor.GREEN),
            arrayOf(TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE, TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW),
            arrayOf(TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE, TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE),
            arrayOf(TileColor.PURPLE, TileColor.ORANGE, TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE),
            arrayOf(TileColor.ORANGE, TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE, TileColor.RED),
            arrayOf(TileColor.EMPTY, TileColor.BLOCKED, TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE),
            arrayOf(TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE, TileColor.EMPTY, TileColor.BLOCKED)
        )

        val width = 320
        val height = 320
        val cellPx = 40
        val pixels = IntArray(width * height)

        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val colorArgb = when (expected[r][c]) {
                    TileColor.EMPTY -> 0xFF0A0A0D.toInt()
                    TileColor.BLOCKED -> 0xFF6B7280.toInt()
                    else -> expected[r][c].argb
                }
                for (py in r * cellPx until (r + 1) * cellPx) {
                    for (px in c * cellPx until (c + 1) * cellPx) {
                        pixels[py * width + px] = colorArgb
                    }
                }
            }
        }

        val recognizer = BoardRecognizer()
        val calibration = CalibrationProfile(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f),
            rows = 8,
            cols = 8
        )

        val result = recognizer.recognizePixels(
            buffer = PixelBuffer(width, height, pixels),
            calibration = calibration,
            palette = ColorPalettePreset.STANDARD,
            confidenceThreshold = 0.60f
        )

        for (r in 0 until 8) {
            for (c in 0 until 8) {
                assertEquals(
                    "Неверный цвет в клетке ($r,$c)",
                    expected[r][c],
                    result.board.get(r, c).color
                )
            }
        }
        assertTrue("Средняя уверенность должна быть > 0.75", result.averageConfidence > 0.75f)
    }
}
