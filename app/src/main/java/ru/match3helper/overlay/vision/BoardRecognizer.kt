package ru.match3helper.overlay.vision

import android.graphics.Bitmap
import ru.match3helper.overlay.model.BoardState
import ru.match3helper.overlay.model.CalibrationProfile
import ru.match3helper.overlay.model.ColorPalettePreset
import ru.match3helper.overlay.model.RecognitionDebugCell
import ru.match3helper.overlay.model.RecognitionResult
import ru.match3helper.overlay.model.SpecialType
import ru.match3helper.overlay.model.TileCell
import ru.match3helper.overlay.model.TileColor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class PixelBuffer(
    val width: Int,
    val height: Int,
    val pixels: IntArray
)

class BoardRecognizer {

    fun recognizeBitmap(
        bitmap: Bitmap,
        calibration: CalibrationProfile,
        palette: ColorPalettePreset,
        confidenceThreshold: Float
    ): RecognitionResult {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return recognizePixels(
            buffer = PixelBuffer(w, h, pixels),
            calibration = calibration,
            palette = palette,
            confidenceThreshold = confidenceThreshold
        )
    }

    fun recognizePixels(
        buffer: PixelBuffer,
        calibration: CalibrationProfile,
        palette: ColorPalettePreset,
        confidenceThreshold: Float
    ): RecognitionResult {
        val startNs = System.nanoTime()
        val rows = calibration.rows.coerceIn(5, 12)
        val cols = calibration.cols.coerceIn(5, 12)

        val cells = ArrayList<List<TileCell>>(rows)
        val debugCells = ArrayList<RecognitionDebugCell>(rows * cols)
        var confidenceSum = 0f

        for (r in 0 until rows) {
            val rowCells = ArrayList<TileCell>(cols)
            for (c in 0 until cols) {
                val uCenter = (c + 0.5f) / cols
                val vCenter = (r + 0.5f) / rows
                val (cx, cy) = bilinearPoint(calibration, uCenter, vCenter, buffer.width, buffer.height)

                val sample = analyzeCellRegion(buffer, calibration, r, c, rows, cols)
                val classified = classifySample(sample, palette, confidenceThreshold)

                val tileCell = TileCell(
                    row = r,
                    col = c,
                    color = classified.color,
                    special = classified.special,
                    confidence = classified.confidence,
                    isLocked = classified.color == TileColor.BLOCKED
                )
                rowCells.add(tileCell)
                debugCells.add(
                    RecognitionDebugCell(
                        row = r,
                        col = c,
                        centerX = cx,
                        centerY = cy,
                        color = classified.color,
                        special = classified.special,
                        confidence = classified.confidence
                    )
                )
                confidenceSum += classified.confidence
            }
            cells.add(rowCells)
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        val avgConf = if (debugCells.isNotEmpty()) confidenceSum / debugCells.size else 0f

        return RecognitionResult(
            board = BoardState(rows, cols, cells),
            debugCells = debugCells,
            averageConfidence = avgConf,
            processingTimeMs = elapsedMs
        )
    }

    /**
     * Переводит координаты ячейки (row, col) в экранные пиксели для свайпа.
     */
    fun cellCenterScreenPx(
        calibration: CalibrationProfile,
        row: Int,
        col: Int,
        screenWidth: Int,
        screenHeight: Int
    ): Pair<Float, Float> {
        val u = (col + 0.5f) / calibration.cols.coerceIn(5, 12)
        val v = (row + 0.5f) / calibration.rows.coerceIn(5, 12)
        return bilinearPoint(calibration, u, v, screenWidth, screenHeight)
    }

    private fun bilinearPoint(
        calib: CalibrationProfile,
        u: Float,
        v: Float,
        width: Int,
        height: Int
    ): Pair<Float, Float> {
        val topX = calib.topLeft.x + (calib.topRight.x - calib.topLeft.x) * u
        val topY = calib.topLeft.y + (calib.topRight.y - calib.topLeft.y) * u
        val botX = calib.bottomLeft.x + (calib.bottomRight.x - calib.bottomLeft.x) * u
        val botY = calib.bottomLeft.y + (calib.bottomRight.y - calib.bottomLeft.y) * u

        val normX = topX + (botX - topX) * v
        val normY = topY + (botY - topY) * v
        return (normX * width).coerceIn(0f, max(1f, width - 1f)) to
            (normY * height).coerceIn(0f, max(1f, height - 1f))
    }

    private data class RegionStats(
        val avgHue: Float,
        val avgSat: Float,
        val avgVal: Float,
        val hueSpread: Float,
        val brightnessSpread: Float,
        val highlightRatio: Float
    )

    private fun analyzeCellRegion(
        buffer: PixelBuffer,
        calib: CalibrationProfile,
        row: Int,
        col: Int,
        rows: Int,
        cols: Int
    ): RegionStats {
        // Сэмплируем сетку 5x5 в центральной 44% области ячейки, избегая границ
        val gridSamples = 5
        var sinSum = 0.0
        var cosSum = 0.0
        var satSum = 0.0
        var valSum = 0.0
        var valSqSum = 0.0
        var highlightCount = 0
        var total = 0

        val uStart = (col + 0.28f) / cols
        val uEnd = (col + 0.72f) / cols
        val vStart = (row + 0.28f) / rows
        val vEnd = (row + 0.72f) / rows

        for (sy in 0 until gridSamples) {
            val v = vStart + (vEnd - vStart) * (sy / (gridSamples - 1f))
            for (sx in 0 until gridSamples) {
                val u = uStart + (uEnd - uStart) * (sx / (gridSamples - 1f))
                val (pxF, pyF) = bilinearPoint(calib, u, v, buffer.width, buffer.height)
                val px = pxF.toInt().coerceIn(0, buffer.width - 1)
                val py = pyF.toInt().coerceIn(0, buffer.height - 1)
                val argb = buffer.pixels[py * buffer.width + px]

                val hsv = rgbToHsv(argb)
                val rad = Math.toRadians(hsv[0].toDouble())
                sinSum += kotlin.math.sin(rad) * hsv[1]
                cosSum += kotlin.math.cos(rad) * hsv[1]
                satSum += hsv[1]
                valSum += hsv[2]
                valSqSum += hsv[2] * hsv[2]
                if (hsv[2] > 0.90f && hsv[1] < 0.22f) {
                    highlightCount++
                }
                total++
            }
        }

        val count = max(1, total)
        val avgSat = (satSum / count).toFloat()
        val avgVal = (valSum / count).toFloat()
        val meanVecLen = sqrt(sinSum * sinSum + cosSum * cosSum) / count
        val hueSpread = (1.0 - (meanVecLen / max(0.05, avgSat.toDouble()))).toFloat().coerceIn(0f, 1f)
        val rawHue = Math.toDegrees(kotlin.math.atan2(sinSum, cosSum)).toFloat()
        val avgHue = if (rawHue < 0f) rawHue + 360f else rawHue
        val variance = max(0.0, (valSqSum / count) - (avgVal * avgVal))
        val brightnessSpread = sqrt(variance).toFloat()

        return RegionStats(
            avgHue = avgHue,
            avgSat = avgSat,
            avgVal = avgVal,
            hueSpread = hueSpread,
            brightnessSpread = brightnessSpread,
            highlightRatio = highlightCount.toFloat() / count
        )
    }

    private data class Classification(
        val color: TileColor,
        val special: SpecialType,
        val confidence: Float
    )

    private fun classifySample(
        stats: RegionStats,
        palette: ColorPalettePreset,
        confidenceThreshold: Float
    ): Classification {
        // Пустая клетка: очень низкая яркость и низкая насыщенность
        if (stats.avgVal < 0.17f && stats.avgSat < 0.24f) {
            return Classification(TileColor.EMPTY, SpecialType.NONE, 0.92f)
        }

        // Заблокированная клетка (камень / лёд / решётка): средняя яркость, очень низкая насыщенность
        if (stats.avgSat < 0.16f && stats.avgVal in 0.18f..0.82f) {
            return Classification(TileColor.BLOCKED, SpecialType.NONE, 0.85f)
        }

        // Радужная фишка: очень высокий разброс оттенков при высокой яркости
        if (stats.hueSpread > 0.58f && stats.avgVal > 0.45f) {
            return Classification(TileColor.PURPLE, SpecialType.RAINBOW, 0.80f)
        }

        val anchors = paletteAnchors(palette)
        var bestColor = TileColor.UNKNOWN
        var bestDist = Float.MAX_VALUE
        var secondDist = Float.MAX_VALUE

        for ((tileColor, anchorHsv) in anchors) {
            val dh = circularHueDist(stats.avgHue, anchorHsv[0]) / 180f
            val ds = abs(stats.avgSat - anchorHsv[1]) * 0.35f
            val dv = abs(stats.avgVal - anchorHsv[2]) * 0.25f
            val dist = dh + ds + dv
            if (dist < bestDist) {
                secondDist = bestDist
                bestDist = dist
                bestColor = tileColor
            } else if (dist < secondDist) {
                secondDist = dist
            }
        }

        val margin = (secondDist - bestDist).coerceIn(0f, 0.4f)
        val rawConfidence = (1f - bestDist * 1.35f + margin * 0.5f).coerceIn(0f, 0.99f)

        // Признаки спец-фишки: заметные белые полосы / блики на фишке
        val special = when {
            stats.highlightRatio >= 0.28f && stats.brightnessSpread > 0.22f -> SpecialType.BOMB
            stats.highlightRatio >= 0.18f && stats.brightnessSpread > 0.16f -> SpecialType.LINE_H
            else -> SpecialType.NONE
        }

        return if (rawConfidence < confidenceThreshold * 0.7f) {
            Classification(TileColor.UNKNOWN, SpecialType.NONE, rawConfidence)
        } else {
            Classification(bestColor, special, rawConfidence)
        }
    }

    private fun paletteAnchors(preset: ColorPalettePreset): Map<TileColor, FloatArray> {
        return when (preset) {
            ColorPalettePreset.STANDARD -> mapOf(
                TileColor.RED to floatArrayOf(0f, 0.85f, 0.92f),
                TileColor.ORANGE to floatArrayOf(26f, 0.88f, 0.96f),
                TileColor.YELLOW to floatArrayOf(46f, 0.90f, 0.96f),
                TileColor.GREEN to floatArrayOf(135f, 0.78f, 0.78f),
                TileColor.BLUE to floatArrayOf(216f, 0.78f, 0.95f),
                TileColor.PURPLE to floatArrayOf(275f, 0.72f, 0.92f)
            )
            ColorPalettePreset.PASTEL -> mapOf(
                TileColor.RED to floatArrayOf(355f, 0.55f, 0.92f),
                TileColor.ORANGE to floatArrayOf(24f, 0.58f, 0.95f),
                TileColor.YELLOW to floatArrayOf(48f, 0.55f, 0.96f),
                TileColor.GREEN to floatArrayOf(140f, 0.50f, 0.84f),
                TileColor.BLUE to floatArrayOf(210f, 0.52f, 0.92f),
                TileColor.PURPLE to floatArrayOf(280f, 0.48f, 0.88f)
            )
            ColorPalettePreset.SATURATED -> mapOf(
                TileColor.RED to floatArrayOf(2f, 0.95f, 0.98f),
                TileColor.ORANGE to floatArrayOf(28f, 0.95f, 0.98f),
                TileColor.YELLOW to floatArrayOf(54f, 0.95f, 0.99f),
                TileColor.GREEN to floatArrayOf(128f, 0.92f, 0.90f),
                TileColor.BLUE to floatArrayOf(220f, 0.92f, 0.98f),
                TileColor.PURPLE to floatArrayOf(285f, 0.88f, 0.96f)
            )
        }
    }

    private fun circularHueDist(h1: Float, h2: Float): Float {
        val diff = abs(h1 - h2) % 360f
        return min(diff, 360f - diff)
    }

    private fun rgbToHsv(argb: Int): FloatArray {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f

        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC

        val hue = when {
            delta < 1e-5f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (maxC < 1e-5f) 0f else delta / maxC
        return floatArrayOf(hue, sat, maxC)
    }
}
