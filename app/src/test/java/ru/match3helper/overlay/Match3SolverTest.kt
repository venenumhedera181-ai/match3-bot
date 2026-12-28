package ru.match3helper.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.match3helper.overlay.model.BoardState
import ru.match3helper.overlay.model.SpecialType
import ru.match3helper.overlay.model.TileCell
import ru.match3helper.overlay.model.TileColor
import ru.match3helper.overlay.solver.Match3Solver

class Match3SolverTest {

    private val solver = Match3Solver()

    private fun boardFromChars(lines: List<String>): BoardState {
        val rows = lines.size
        val cols = lines.first().length
        val cells = lines.mapIndexed { r, line ->
            line.mapIndexed { c, ch ->
                val color = when (ch) {
                    'R' -> TileColor.RED
                    'B' -> TileColor.BLUE
                    'G' -> TileColor.GREEN
                    'Y' -> TileColor.YELLOW
                    'P' -> TileColor.PURPLE
                    'O' -> TileColor.ORANGE
                    'X' -> TileColor.BLOCKED
                    '_' -> TileColor.EMPTY
                    else -> TileColor.UNKNOWN
                }
                TileCell(
                    row = r,
                    col = c,
                    color = color,
                    special = SpecialType.NONE,
                    confidence = 0.98f,
                    isLocked = color == TileColor.BLOCKED
                )
            }
        }
        return BoardState(rows, cols, cells)
    }

    @Test
    fun findsValidMoveUnderOneSecondOn8x8Board() {
        val board = boardFromChars(
            listOf(
                "RBGYPORB",
                "BGRYOPBG",
                "GYORPBGY",
                "YRBGPOYR",
                "POGYRBPO",
                "OBRPYGOB",
                "RRYBGYOR",
                "GYRPOBGY"
            )
        )
        // В строке 6-7: (6,0)=R, (6,1)=R, (7,2)=R -> свап (6,2) с (7,2) создаёт 3 красных в ряд
        val result = solver.findBestMoves(board, maxDepth = 2, timeLimitMs = 600L)
        assertNotNull("Ожидался найденный ход", result.bestMove)
        assertTrue("Поиск должен укладываться в < 1000 мс, было ${result.elapsedMs}", result.elapsedMs < 1000L)
        assertTrue(result.bestMove!!.matchedCount >= 3)
    }

    @Test
    fun prefersSpecialCreationOverSimpleMatch3() {
        val board = boardFromChars(
            listOf(
                "BGYPORBG",
                "GYPORBGY",
                "YPORBGYP",
                "PORBGYPO",
                "RRBRRGYP",
                "GYRGOPBY",
                "BGYPORBG",
                "YPORBGYP"
            )
        )
        // Свап (4,2) B <-> (5,2) R образует линию из 5 красных (RAINBOW)!
        val result = solver.findBestMoves(board, maxDepth = 1, timeLimitMs = 500L)
        val best = result.bestMove
        assertNotNull(best)
        assertEquals(SpecialType.RAINBOW, best!!.createdSpecial)
        assertEquals(5, best.matchedCount)
    }

    @Test
    fun ignoresBlockedAndEmptyCells() {
        val board = boardFromChars(
            listOf(
                "XX_X_XX_",
                "RBG_YPOB",
                "BRGYOPBG",
                "GYORPBGY",
                "YRBGPOYR",
                "POGYRBPO",
                "OBRPYGOB",
                "RBGYPORB"
            )
        )
        val result = solver.findBestMoves(board, maxDepth = 1, timeLimitMs = 500L)
        assertNull("На доске без ходов солвер должен вернуть null", result.bestMove)
    }
}
