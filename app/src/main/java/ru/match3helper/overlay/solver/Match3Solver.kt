package ru.match3helper.overlay.solver

import ru.match3helper.overlay.model.BoardState
import ru.match3helper.overlay.model.GridPos
import ru.match3helper.overlay.model.MoveCandidate
import ru.match3helper.overlay.model.SpecialType
import ru.match3helper.overlay.model.TileCell
import ru.match3helper.overlay.model.TileColor
import kotlin.math.max
import kotlin.math.min

data class SolveResult(
    val bestMove: MoveCandidate?,
    val alternatives: List<MoveCandidate>,
    val evaluatedCount: Int,
    val elapsedMs: Long
)

class Match3Solver {

    fun findBestMoves(
        board: BoardState,
        maxDepth: Int = 2,
        timeLimitMs: Long = 600L,
        maxAlternatives: Int = 4
    ): SolveResult {
        val startNs = System.nanoTime()
        val clampedBudgetMs = timeLimitMs.coerceIn(300L, 800L)
        val deadlineNs = startNs + clampedBudgetMs * 1_000_000L
        val depthLimit = maxDepth.coerceIn(1, 3)

        val firstMoves = generateAndScoreMoves(board, deadlineNs)
        if (firstMoves.isEmpty()) {
            val elapsed = (System.nanoTime() - startNs) / 1_000_000L
            return SolveResult(null, emptyList(), 0, elapsed)
        }

        var evaluatedCount = firstMoves.size
        if (depthLimit == 1 || System.nanoTime() >= deadlineNs) {
            val sorted = firstMoves.map { it.candidate }.sortedByDescending { it.score }
            val elapsed = (System.nanoTime() - startNs) / 1_000_000L
            return SolveResult(
                bestMove = sorted.firstOrNull(),
                alternatives = sorted.drop(1).take(maxAlternatives),
                evaluatedCount = evaluatedCount,
                elapsedMs = elapsed
            )
        }

        // Beam search для оценки комбинаций на глубину 2..3 в пределах бюджета времени
        val beamWidth = 6
        val topBeam = firstMoves.sortedByDescending { it.candidate.score }.take(beamWidth)
        val refinedCandidates = ArrayList<MoveCandidate>(firstMoves.size)
        val topSet = HashSet<Pair<GridPos, GridPos>>(topBeam.size)

        for (node in topBeam) {
            topSet.add(node.candidate.from to node.candidate.to)
            var followUpBonus = 0.0
            if (System.nanoTime() < deadlineNs) {
                val (bonus, visited) = searchFollowUp(
                    board = node.resultingBoard,
                    depthLeft = depthLimit - 1,
                    discount = 0.45,
                    deadlineNs = deadlineNs
                )
                followUpBonus = bonus
                evaluatedCount += visited
            }
            val finalScore = node.candidate.score + followUpBonus
            refinedCandidates.add(node.candidate.copy(score = finalScore))
        }

        for (node in firstMoves) {
            if ((node.candidate.from to node.candidate.to) !in topSet) {
                refinedCandidates.add(node.candidate)
            }
        }

        val sorted = refinedCandidates.sortedByDescending { it.score }
        val elapsed = (System.nanoTime() - startNs) / 1_000_000L
        return SolveResult(
            bestMove = sorted.firstOrNull(),
            alternatives = sorted.drop(1).take(maxAlternatives),
            evaluatedCount = evaluatedCount,
            elapsedMs = elapsed
        )
    }

    private fun searchFollowUp(
        board: BoardState,
        depthLeft: Int,
        discount: Double,
        deadlineNs: Long
    ): Pair<Double, Int> {
        if (depthLeft <= 0 || System.nanoTime() >= deadlineNs) return 0.0 to 0
        val nextMoves = generateAndScoreMoves(board, deadlineNs)
        if (nextMoves.isEmpty()) return 0.0 to 0

        var visited = nextMoves.size
        val top = nextMoves.sortedByDescending { it.candidate.score }.take(3)
        var best = 0.0
        for (node in top) {
            var sub = node.candidate.score * discount
            if (depthLeft > 1 && System.nanoTime() < deadlineNs) {
                val (deeper, subVisited) = searchFollowUp(
                    board = node.resultingBoard,
                    depthLeft = depthLeft - 1,
                    discount = discount * 0.5,
                    deadlineNs = deadlineNs
                )
                sub += deeper
                visited += subVisited
            }
            if (sub > best) best = sub
        }
        return best to visited
    }

    private data class ScoredNode(
        val candidate: MoveCandidate,
        val resultingBoard: BoardState
    )

    private fun generateAndScoreMoves(board: BoardState, deadlineNs: Long): List<ScoredNode> {
        val rows = board.rows
        val cols = board.cols
        val results = ArrayList<ScoredNode>(32)

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (System.nanoTime() >= deadlineNs && results.isNotEmpty()) {
                    return results
                }
                val cell = board.cells[r][c]
                if (!cell.isPlayable) continue

                if (c + 1 < cols) {
                    val right = board.cells[r][c + 1]
                    if (right.isPlayable && (cell.color != right.color || cell.special == SpecialType.RAINBOW || right.special == SpecialType.RAINBOW)) {
                        evaluateSwap(board, GridPos(r, c), GridPos(r, c + 1))?.let { results.add(it) }
                    }
                }
                if (r + 1 < rows) {
                    val down = board.cells[r + 1][c]
                    if (down.isPlayable && (cell.color != down.color || cell.special == SpecialType.RAINBOW || down.special == SpecialType.RAINBOW)) {
                        evaluateSwap(board, GridPos(r, c), GridPos(r + 1, c))?.let { results.add(it) }
                    }
                }
            }
        }
        return results
    }

    private fun evaluateSwap(
        board: BoardState,
        a: GridPos,
        b: GridPos
    ): ScoredNode? {
        val grid = Array(board.rows) { r ->
            Array(board.cols) { c -> board.cells[r][c] }
        }

        // Выполняем свап
        val cellA = grid[a.row][a.col]
        val cellB = grid[b.row][b.col]
        grid[a.row][a.col] = cellB.copy(row = a.row, col = a.col)
        grid[b.row][b.col] = cellA.copy(row = b.row, col = b.col)

        var totalMatched = 0
        var cascades = 0
        var bestSpecialCreated = SpecialType.NONE
        var specialBonusSum = 0.0

        // Особый случай: обмен с радужным шаром всегда валиден
        val rainbowSwap = cellA.special == SpecialType.RAINBOW || cellB.special == SpecialType.RAINBOW
        if (rainbowSwap) {
            val targetColor = if (cellA.special == SpecialType.RAINBOW) cellB.color else cellA.color
            val cleared = clearColorOnGrid(grid, targetColor, board.rows, board.cols)
            grid[a.row][a.col] = grid[a.row][a.col].copy(color = TileColor.EMPTY, special = SpecialType.NONE)
            grid[b.row][b.col] = grid[b.row][b.col].copy(color = TileColor.EMPTY, special = SpecialType.NONE)
            totalMatched += max(cleared, 2)
            cascades = 1
            specialBonusSum += 55.0
            applyGravity(grid, board.rows, board.cols)
        }

        // Основной цикл каскадов
        var loopGuard = 0
        while (loopGuard < 12) {
            loopGuard++
            val matchOutcome = findMatches(grid, board.rows, board.cols, a, b, cascades == 0)
            if (matchOutcome.matchedPositions.isEmpty()) break

            cascades++
            val expanded = expandWithTriggeredSpecials(grid, matchOutcome.matchedPositions, board.rows, board.cols)
            totalMatched += expanded.size

            for (pos in expanded) {
                grid[pos.row][pos.col] = TileCell(
                    row = pos.row,
                    col = pos.col,
                    color = TileColor.EMPTY,
                    special = SpecialType.NONE,
                    confidence = 1f,
                    isLocked = false
                )
            }

            if (matchOutcome.createdSpecial != SpecialType.NONE && matchOutcome.specialSpawnPos != null) {
                val sp = matchOutcome.specialSpawnPos
                grid[sp.row][sp.col] = TileCell(
                    row = sp.row,
                    col = sp.col,
                    color = matchOutcome.specialColor,
                    special = matchOutcome.createdSpecial,
                    confidence = 1f,
                    isLocked = false
                )
                if (matchOutcome.createdSpecial.bonusScore > bestSpecialCreated.bonusScore) {
                    bestSpecialCreated = matchOutcome.createdSpecial
                }
                specialBonusSum += matchOutcome.createdSpecial.bonusScore
            }

            applyGravity(grid, board.rows, board.cols)
        }

        if (totalMatched == 0) return null

        val bottomBias = ((a.row + b.row) / 2.0) / max(1, board.rows - 1) * 6.0
        val cascadeBonus = max(0, cascades - 1) * 18.0
        val resultingBoard = BoardState(
            rows = board.rows,
            cols = board.cols,
            cells = grid.map { rowArr -> rowArr.toList() }
        )
        val comboPotential = countPotentialFollowUps(resultingBoard) * 4.5
        val score = totalMatched * 10.0 + specialBonusSum + cascadeBonus + bottomBias + comboPotential

        val confidence = min(cellA.confidence, cellB.confidence)
        val reason = buildReasonRu(totalMatched, bestSpecialCreated, cascades)

        return ScoredNode(
            candidate = MoveCandidate(
                from = a,
                to = b,
                score = score,
                matchedCount = totalMatched,
                createdSpecial = bestSpecialCreated,
                cascades = cascades,
                confidence = confidence,
                reasonRu = reason
            ),
            resultingBoard = resultingBoard
        )
    }

    private data class MatchOutcome(
        val matchedPositions: Set<GridPos>,
        val createdSpecial: SpecialType,
        val specialSpawnPos: GridPos?,
        val specialColor: TileColor
    )

    private fun findMatches(
        grid: Array<Array<TileCell>>,
        rows: Int,
        cols: Int,
        swapA: GridPos,
        swapB: GridPos,
        preferSwapAnchor: Boolean
    ): MatchOutcome {
        val hRuns = ArrayList<List<GridPos>>()
        val vRuns = ArrayList<List<GridPos>>()

        // Горизонтальные совпадения
        for (r in 0 until rows) {
            var c = 0
            while (c < cols) {
                val cell = grid[r][c]
                if (!cell.isPlayable) {
                    c++
                    continue
                }
                var end = c + 1
                while (end < cols && grid[r][end].isPlayable && grid[r][end].color == cell.color) {
                    end++
                }
                if (end - c >= 3) {
                    hRuns.add((c until end).map { GridPos(r, it) })
                }
                c = end
            }
        }

        // Вертикальные совпадения
        for (c in 0 until cols) {
            var r = 0
            while (r < rows) {
                val cell = grid[r][c]
                if (!cell.isPlayable) {
                    r++
                    continue
                }
                var end = r + 1
                while (end < rows && grid[end][c].isPlayable && grid[end][c].color == cell.color) {
                    end++
                }
                if (end - r >= 3) {
                    vRuns.add((r until end).map { GridPos(it, c) })
                }
                r = end
            }
        }

        if (hRuns.isEmpty() && vRuns.isEmpty()) {
            return MatchOutcome(emptySet(), SpecialType.NONE, null, TileColor.EMPTY)
        }

        val matched = HashSet<GridPos>()
        var createdSpecial = SpecialType.NONE
        var spawnPos: GridPos? = null
        var specialColor = TileColor.EMPTY

        val hSet = HashSet<GridPos>()
        for (run in hRuns) {
            matched.addAll(run)
            hSet.addAll(run)
            if (run.size >= 5) {
                createdSpecial = SpecialType.RAINBOW
                spawnPos = pickAnchor(run, swapA, swapB, preferSwapAnchor)
                specialColor = grid[spawnPos.row][spawnPos.col].color
            } else if (run.size == 4 && createdSpecial.bonusScore < SpecialType.LINE_V.bonusScore) {
                createdSpecial = SpecialType.LINE_V
                spawnPos = pickAnchor(run, swapA, swapB, preferSwapAnchor)
                specialColor = grid[spawnPos.row][spawnPos.col].color
            }
        }

        for (run in vRuns) {
            matched.addAll(run)
            val intersection = run.firstOrNull { it in hSet }
            if (run.size >= 5) {
                createdSpecial = SpecialType.RAINBOW
                spawnPos = pickAnchor(run, swapA, swapB, preferSwapAnchor)
                specialColor = grid[spawnPos.row][spawnPos.col].color
            } else if (intersection != null && createdSpecial.bonusScore < SpecialType.BOMB.bonusScore) {
                createdSpecial = SpecialType.BOMB
                spawnPos = intersection
                specialColor = grid[intersection.row][intersection.col].color
            } else if (run.size == 4 && createdSpecial.bonusScore < SpecialType.LINE_H.bonusScore) {
                createdSpecial = SpecialType.LINE_H
                spawnPos = pickAnchor(run, swapA, swapB, preferSwapAnchor)
                specialColor = grid[spawnPos.row][spawnPos.col].color
            }
        }

        return MatchOutcome(matched, createdSpecial, spawnPos, specialColor)
    }

    private fun pickAnchor(
        run: List<GridPos>,
        swapA: GridPos,
        swapB: GridPos,
        preferSwapAnchor: Boolean
    ): GridPos {
        if (preferSwapAnchor) {
            if (swapB in run) return swapB
            if (swapA in run) return swapA
        }
        return run[run.size / 2]
    }

    private fun expandWithTriggeredSpecials(
        grid: Array<Array<TileCell>>,
        initial: Set<GridPos>,
        rows: Int,
        cols: Int
    ): Set<GridPos> {
        val result = HashSet<GridPos>(initial)
        val queue = ArrayDeque<GridPos>(initial)
        val processedSpecials = HashSet<GridPos>()

        while (queue.isNotEmpty()) {
            val pos = queue.removeFirst()
            if (pos in processedSpecials) continue
            val cell = grid[pos.row][pos.col]
            if (cell.special == SpecialType.NONE) continue
            processedSpecials.add(pos)

            when (cell.special) {
                SpecialType.LINE_H -> {
                    for (c in 0 until cols) {
                        val target = GridPos(pos.row, c)
                        if (!grid[target.row][target.col].isLocked && grid[target.row][target.col].color != TileColor.BLOCKED) {
                            if (result.add(target)) queue.addLast(target)
                        }
                    }
                }
                SpecialType.LINE_V -> {
                    for (r in 0 until rows) {
                        val target = GridPos(r, pos.col)
                        if (!grid[target.row][target.col].isLocked && grid[target.row][target.col].color != TileColor.BLOCKED) {
                            if (result.add(target)) queue.addLast(target)
                        }
                    }
                }
                SpecialType.BOMB -> {
                    for (dr in -1..1) {
                        for (dc in -1..1) {
                            val nr = pos.row + dr
                            val nc = pos.col + dc
                            if (nr in 0 until rows && nc in 0 until cols) {
                                val target = GridPos(nr, nc)
                                if (!grid[nr][nc].isLocked && grid[nr][nc].color != TileColor.BLOCKED) {
                                    if (result.add(target)) queue.addLast(target)
                                }
                            }
                        }
                    }
                }
                SpecialType.RAINBOW -> {
                    clearColorPositions(grid, cell.color, rows, cols).forEach { target ->
                        if (result.add(target)) queue.addLast(target)
                    }
                }
                SpecialType.NONE -> Unit
            }
        }
        return result
    }

    private fun clearColorOnGrid(
        grid: Array<Array<TileCell>>,
        color: TileColor,
        rows: Int,
        cols: Int
    ): Int {
        var count = 0
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (grid[r][c].isPlayable && grid[r][c].color == color) {
                    grid[r][c] = grid[r][c].copy(color = TileColor.EMPTY, special = SpecialType.NONE)
                    count++
                }
            }
        }
        return count
    }

    private fun clearColorPositions(
        grid: Array<Array<TileCell>>,
        color: TileColor,
        rows: Int,
        cols: Int
    ): List<GridPos> {
        val list = ArrayList<GridPos>()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (grid[r][c].isPlayable && grid[r][c].color == color) {
                    list.add(GridPos(r, c))
                }
            }
        }
        return list
    }

    private fun applyGravity(grid: Array<Array<TileCell>>, rows: Int, cols: Int) {
        for (c in 0 until cols) {
            var writeRow = rows - 1
            for (r in rows - 1 downTo 0) {
                val cell = grid[r][c]
                if (cell.color == TileColor.BLOCKED || cell.isLocked) {
                    writeRow = r - 1
                } else if (cell.color != TileColor.EMPTY) {
                    if (writeRow != r) {
                        grid[writeRow][c] = cell.copy(row = writeRow, col = c)
                        grid[r][c] = TileCell(r, c, TileColor.EMPTY)
                    }
                    writeRow--
                }
            }
            for (r in writeRow downTo 0) {
                if (grid[r][c].color != TileColor.BLOCKED && !grid[r][c].isLocked) {
                    grid[r][c] = TileCell(r, c, TileColor.EMPTY)
                }
            }
        }
    }

    private fun countPotentialFollowUps(board: BoardState): Int {
        var pairs = 0
        for (r in 0 until board.rows) {
            for (c in 0 until board.cols) {
                val cell = board.cells[r][c]
                if (!cell.isPlayable) continue
                if (c + 1 < board.cols && board.cells[r][c + 1].isPlayable && board.cells[r][c + 1].color == cell.color) {
                    pairs++
                }
                if (r + 1 < board.rows && board.cells[r + 1][c].isPlayable && board.cells[r + 1][c].color == cell.color) {
                    pairs++
                }
            }
        }
        return pairs
    }

    private fun buildReasonRu(matched: Int, special: SpecialType, cascades: Int): String {
        val parts = ArrayList<String>(3)
        parts.add("совпадений: $matched")
        if (special != SpecialType.NONE) {
            parts.add("создаёт: ${special.labelRu}")
        }
        if (cascades > 1) {
            parts.add("каскады: ×$cascades")
        }
        return parts.joinToString(" • ")
    }
}
