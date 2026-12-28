package ru.match3helper.overlay.model

enum class TileColor(val labelRu: String, val shortCode: String, val argb: Int) {
    RED("Красный", "К", 0xFFEF4444.toInt()),
    BLUE("Синий", "С", 0xFF3B82F6.toInt()),
    GREEN("Зелёный", "З", 0xFF22C55E.toInt()),
    YELLOW("Жёлтый", "Ж", 0xFFF59E0B.toInt()),
    PURPLE("Фиолетовый", "Ф", 0xFFA855F7.toInt()),
    ORANGE("Оранжевый", "О", 0xFFF97316.toInt()),
    EMPTY("Пусто", "_", 0xFF1E293B.toInt()),
    BLOCKED("Блок", "X", 0xFF475569.toInt()),
    UNKNOWN("Неизвестно", "?", 0xFF94A3B8.toInt())
}

enum class SpecialType(val labelRu: String, val bonusScore: Int) {
    NONE("Обычная", 0),
    LINE_H("Горизонтальная ракета", 25),
    LINE_V("Вертикальная ракета", 25),
    BOMB("Бомба", 40),
    RAINBOW("Радужный шар", 65)
}

data class TileCell(
    val row: Int,
    val col: Int,
    val color: TileColor,
    val special: SpecialType = SpecialType.NONE,
    val confidence: Float = 1.0f,
    val isLocked: Boolean = false
) {
    val isPlayable: Boolean
        get() = !isLocked && color != TileColor.EMPTY && color != TileColor.BLOCKED && color != TileColor.UNKNOWN
}

data class BoardState(
    val rows: Int,
    val cols: Int,
    val cells: List<List<TileCell>>
) {
    fun get(row: Int, col: Int): TileCell = cells[row][col]

    fun signature(): String = buildString(rows * cols) {
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                append(cells[r][c].color.shortCode)
            }
        }
    }
}

data class GridPos(val row: Int, val col: Int)

data class MoveCandidate(
    val from: GridPos,
    val to: GridPos,
    val score: Double,
    val matchedCount: Int,
    val createdSpecial: SpecialType,
    val cascades: Int,
    val confidence: Float,
    val reasonRu: String
)

enum class OverlayStatus {
    IDLE,
    SEARCHING,
    MOVE_FOUND,
    EXECUTING,
    PAUSED,
    STOPPED
}

enum class OperationMode {
    HINTS_ONLY,
    AUTO_PLAY
}

enum class ColorPalettePreset(val id: String) {
    STANDARD("standard"),
    PASTEL("pastel"),
    SATURATED("saturated");

    companion object {
        fun fromId(id: String): ColorPalettePreset =
            entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

data class NormalizedPoint(val x: Float, val y: Float)

data class CalibrationProfile(
    val profileName: String = "default_browser",
    val topLeft: NormalizedPoint = NormalizedPoint(0.08f, 0.24f),
    val topRight: NormalizedPoint = NormalizedPoint(0.92f, 0.24f),
    val bottomRight: NormalizedPoint = NormalizedPoint(0.92f, 0.72f),
    val bottomLeft: NormalizedPoint = NormalizedPoint(0.08f, 0.72f),
    val rows: Int = 8,
    val cols: Int = 8
)

data class AppSettings(
    val confidenceThreshold: Float = 0.62f,
    val rows: Int = 8,
    val cols: Int = 8,
    val palettePreset: ColorPalettePreset = ColorPalettePreset.STANDARD,
    val animationDelayMs: Long = 950L,
    val swipeDurationMs: Long = 220L,
    val maxSearchDepth: Int = 2,
    val searchTimeoutMs: Long = 600L,
    val operationMode: OperationMode = OperationMode.HINTS_ONLY,
    val languageCode: String = "ru",
    val activeProfileName: String = "default_browser"
)

data class RecognitionDebugCell(
    val row: Int,
    val col: Int,
    val centerX: Float,
    val centerY: Float,
    val color: TileColor,
    val special: SpecialType,
    val confidence: Float
)

data class RecognitionResult(
    val board: BoardState,
    val debugCells: List<RecognitionDebugCell>,
    val averageConfidence: Float,
    val processingTimeMs: Long
)
