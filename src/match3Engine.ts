export type TileColor =
  | 'RED'
  | 'BLUE'
  | 'GREEN'
  | 'YELLOW'
  | 'PURPLE'
  | 'ORANGE'
  | 'EMPTY'
  | 'BLOCKED';

export type SpecialType = 'NONE' | 'LINE_H' | 'LINE_V' | 'BOMB' | 'RAINBOW';

export interface TileCell {
  row: number;
  col: number;
  color: TileColor;
  special: SpecialType;
  confidence: number;
  isLocked: boolean;
}

export interface GridPos {
  row: number;
  col: number;
}

export interface MoveCandidate {
  from: GridPos;
  to: GridPos;
  score: number;
  matchedCount: number;
  createdSpecial: SpecialType;
  cascades: number;
  confidence: number;
  reasonRu: string;
  reasonEn: string;
}

export interface SolveResult {
  bestMove: MoveCandidate | null;
  alternatives: MoveCandidate[];
  evaluatedCount: number;
  elapsedMs: number;
}

export const PLAYABLE_COLORS: TileColor[] = [
  'RED',
  'BLUE',
  'GREEN',
  'YELLOW',
  'PURPLE',
  'ORANGE',
];

export const COLOR_META: Record<
  TileColor,
  { hex: string; shortRu: string; shortEn: string; labelRu: string; labelEn: string }
> = {
  RED: { hex: '#EF4444', shortRu: 'К', shortEn: 'R', labelRu: 'Красный', labelEn: 'Red' },
  BLUE: { hex: '#3B82F6', shortRu: 'С', shortEn: 'B', labelRu: 'Синий', labelEn: 'Blue' },
  GREEN: { hex: '#22C55E', shortRu: 'З', shortEn: 'G', labelRu: 'Зелёный', labelEn: 'Green' },
  YELLOW: { hex: '#F59E0B', shortRu: 'Ж', shortEn: 'Y', labelRu: 'Жёлтый', labelEn: 'Yellow' },
  PURPLE: { hex: '#A855F7', shortRu: 'Ф', shortEn: 'P', labelRu: 'Фиолетовый', labelEn: 'Purple' },
  ORANGE: { hex: '#F97316', shortRu: 'О', shortEn: 'O', labelRu: 'Оранжевый', labelEn: 'Orange' },
  EMPTY: { hex: '#1E293B', shortRu: '_', shortEn: '_', labelRu: 'Пусто', labelEn: 'Empty' },
  BLOCKED: { hex: '#475569', shortRu: 'X', shortEn: 'X', labelRu: 'Блок', labelEn: 'Blocked' },
};

const SPECIAL_BONUS: Record<SpecialType, number> = {
  NONE: 0,
  LINE_H: 25,
  LINE_V: 25,
  BOMB: 40,
  RAINBOW: 65,
};

const SPECIAL_RU: Record<SpecialType, string> = {
  NONE: 'Обычная',
  LINE_H: 'Ракета ↔',
  LINE_V: 'Ракета ↕',
  BOMB: 'Бомба',
  RAINBOW: 'Радужный шар',
};

const SPECIAL_EN: Record<SpecialType, string> = {
  NONE: 'Normal',
  LINE_H: 'Line H',
  LINE_V: 'Line V',
  BOMB: 'Bomb',
  RAINBOW: 'Rainbow',
};

function isPlayable(cell: TileCell): boolean {
  return !cell.isLocked && cell.color !== 'EMPTY' && cell.color !== 'BLOCKED';
}

export function createPlayableBoard(rows = 8, cols = 8, includeBlocks = true): TileCell[][] {
  const grid: TileCell[][] = [];
  for (let r = 0; r < rows; r++) {
    const row: TileCell[] = [];
    for (let c = 0; c < cols; c++) {
      let color = PLAYABLE_COLORS[Math.floor(Math.random() * PLAYABLE_COLORS.length)];
      while (
        (c >= 2 && row[c - 1].color === color && row[c - 2].color === color) ||
        (r >= 2 && grid[r - 1][c].color === color && grid[r - 2][c].color === color)
      ) {
        color = PLAYABLE_COLORS[Math.floor(Math.random() * PLAYABLE_COLORS.length)];
      }
      row.push({
        row: r,
        col: c,
        color,
        special: 'NONE',
        confidence: 0.91 + Math.random() * 0.08,
        isLocked: false,
      });
    }
    grid.push(row);
  }

  if (includeBlocks && rows >= 8 && cols >= 8) {
    grid[3][3] = { ...grid[3][3], color: 'BLOCKED', isLocked: true, confidence: 0.89 };
    grid[4][4] = { ...grid[4][4], color: 'BLOCKED', isLocked: true, confidence: 0.88 };
  }

  // Гарантируем хотя бы один хороший ход
  if (solveBoard(grid, 1, 300).bestMove === null && rows >= 6 && cols >= 6) {
    grid[5][1].color = 'RED';
    grid[5][2].color = 'RED';
    grid[4][3].color = 'RED';
  }
  return grid;
}

function cloneGrid(grid: TileCell[][]): TileCell[][] {
  return grid.map((row) => row.map((cell) => ({ ...cell })));
}

function findMatchesOnGrid(
  grid: TileCell[][],
  swapA: GridPos,
  swapB: GridPos,
  preferAnchor: boolean
) {
  const rows = grid.length;
  const cols = grid[0].length;
  const hRuns: GridPos[][] = [];
  const vRuns: GridPos[][] = [];

  for (let r = 0; r < rows; r++) {
    let c = 0;
    while (c < cols) {
      const cell = grid[r][c];
      if (!isPlayable(cell)) {
        c++;
        continue;
      }
      let end = c + 1;
      while (end < cols && isPlayable(grid[r][end]) && grid[r][end].color === cell.color) {
        end++;
      }
      if (end - c >= 3) {
        const run: GridPos[] = [];
        for (let k = c; k < end; k++) run.push({ row: r, col: k });
        hRuns.push(run);
      }
      c = end;
    }
  }

  for (let c = 0; c < cols; c++) {
    let r = 0;
    while (r < rows) {
      const cell = grid[r][c];
      if (!isPlayable(cell)) {
        r++;
        continue;
      }
      let end = r + 1;
      while (end < rows && isPlayable(grid[end][c]) && grid[end][c].color === cell.color) {
        end++;
      }
      if (end - r >= 3) {
        const run: GridPos[] = [];
        for (let k = r; k < end; k++) run.push({ row: k, col: c });
        vRuns.push(run);
      }
      r = end;
    }
  }

  const matchedKey = new Set<string>();
  const matched: GridPos[] = [];
  const hSet = new Set<string>();
  let createdSpecial: SpecialType = 'NONE';
  let spawnPos: GridPos | null = null;
  let specialColor: TileColor = 'EMPTY';

  const pickAnchor = (run: GridPos[]) => {
    if (preferAnchor) {
      if (run.some((p) => p.row === swapB.row && p.col === swapB.col)) return swapB;
      if (run.some((p) => p.row === swapA.row && p.col === swapA.col)) return swapA;
    }
    return run[Math.floor(run.length / 2)];
  };

  for (const run of hRuns) {
    for (const p of run) {
      const k = `${p.row},${p.col}`;
      hSet.add(k);
      if (!matchedKey.has(k)) {
        matchedKey.add(k);
        matched.push(p);
      }
    }
    if (run.length >= 5) {
      createdSpecial = 'RAINBOW';
      spawnPos = pickAnchor(run);
      specialColor = grid[spawnPos.row][spawnPos.col].color;
    } else if (run.length === 4 && SPECIAL_BONUS[createdSpecial] < SPECIAL_BONUS.LINE_V) {
      createdSpecial = 'LINE_V';
      spawnPos = pickAnchor(run);
      specialColor = grid[spawnPos.row][spawnPos.col].color;
    }
  }

  for (const run of vRuns) {
    let inter: GridPos | null = null;
    for (const p of run) {
      const k = `${p.row},${p.col}`;
      if (hSet.has(k) && !inter) inter = p;
      if (!matchedKey.has(k)) {
        matchedKey.add(k);
        matched.push(p);
      }
    }
    if (run.length >= 5) {
      createdSpecial = 'RAINBOW';
      spawnPos = pickAnchor(run);
      specialColor = grid[spawnPos.row][spawnPos.col].color;
    } else if (inter && SPECIAL_BONUS[createdSpecial] < SPECIAL_BONUS.BOMB) {
      createdSpecial = 'BOMB';
      spawnPos = inter;
      specialColor = grid[inter.row][inter.col].color;
    } else if (run.length === 4 && SPECIAL_BONUS[createdSpecial] < SPECIAL_BONUS.LINE_H) {
      createdSpecial = 'LINE_H';
      spawnPos = pickAnchor(run);
      specialColor = grid[spawnPos.row][spawnPos.col].color;
    }
  }

  return { matched, createdSpecial, spawnPos, specialColor };
}

function applyGravityAndRefill(grid: TileCell[][], refill: boolean) {
  const rows = grid.length;
  const cols = grid[0].length;
  for (let c = 0; c < cols; c++) {
    let writeRow = rows - 1;
    for (let r = rows - 1; r >= 0; r--) {
      const cell = grid[r][c];
      if (cell.color === 'BLOCKED' || cell.isLocked) {
        writeRow = r - 1;
      } else if (cell.color !== 'EMPTY') {
        if (writeRow !== r) {
          grid[writeRow][c] = { ...cell, row: writeRow, col: c };
          grid[r][c] = {
            row: r,
            col: c,
            color: 'EMPTY',
            special: 'NONE',
            confidence: 1,
            isLocked: false,
          };
        }
        writeRow--;
      }
    }
    for (let r = writeRow; r >= 0; r--) {
      if (grid[r][c].color !== 'BLOCKED' && !grid[r][c].isLocked) {
        grid[r][c] = {
          row: r,
          col: c,
          color: refill
            ? PLAYABLE_COLORS[Math.floor(Math.random() * PLAYABLE_COLORS.length)]
            : 'EMPTY',
          special: 'NONE',
          confidence: 0.94,
          isLocked: false,
        };
      }
    }
  }
}

export function executeSwapOnBoard(
  board: TileCell[][],
  a: GridPos,
  b: GridPos
): { nextBoard: TileCell[][]; cleared: number; cascades: number } {
  const grid = cloneGrid(board);
  const cellA = grid[a.row][a.col];
  const cellB = grid[b.row][b.col];
  grid[a.row][a.col] = { ...cellB, row: a.row, col: a.col };
  grid[b.row][b.col] = { ...cellA, row: b.row, col: b.col };

  let cleared = 0;
  let cascades = 0;
  let guard = 0;

  while (guard < 12) {
    guard++;
    const outcome = findMatchesOnGrid(grid, a, b, cascades === 0);
    if (outcome.matched.length === 0) break;
    cascades++;
    cleared += outcome.matched.length;

    for (const p of outcome.matched) {
      grid[p.row][p.col] = {
        row: p.row,
        col: p.col,
        color: 'EMPTY',
        special: 'NONE',
        confidence: 1,
        isLocked: false,
      };
    }

    if (outcome.createdSpecial !== 'NONE' && outcome.spawnPos) {
      const sp = outcome.spawnPos;
      grid[sp.row][sp.col] = {
        row: sp.row,
        col: sp.col,
        color: outcome.specialColor,
        special: outcome.createdSpecial,
        confidence: 0.99,
        isLocked: false,
      };
    }

    applyGravityAndRefill(grid, true);
  }

  return { nextBoard: cleared > 0 ? grid : board, cleared, cascades };
}

function evaluateSwap(board: TileCell[][], a: GridPos, b: GridPos) {
  const grid = cloneGrid(board);
  const rows = grid.length;
  const cellA = grid[a.row][a.col];
  const cellB = grid[b.row][b.col];

  grid[a.row][a.col] = { ...cellB, row: a.row, col: a.col };
  grid[b.row][b.col] = { ...cellA, row: b.row, col: b.col };

  let totalMatched = 0;
  let cascades = 0;
  let bestSpecial: SpecialType = 'NONE';
  let specialBonus = 0;

  let guard = 0;
  while (guard < 10) {
    guard++;
    const outcome = findMatchesOnGrid(grid, a, b, cascades === 0);
    if (outcome.matched.length === 0) break;
    cascades++;
    totalMatched += outcome.matched.length;

    for (const p of outcome.matched) {
      grid[p.row][p.col] = {
        row: p.row,
        col: p.col,
        color: 'EMPTY',
        special: 'NONE',
        confidence: 1,
        isLocked: false,
      };
    }

    if (outcome.createdSpecial !== 'NONE' && outcome.spawnPos) {
      const sp = outcome.spawnPos;
      grid[sp.row][sp.col] = {
        row: sp.row,
        col: sp.col,
        color: outcome.specialColor,
        special: outcome.createdSpecial,
        confidence: 1,
        isLocked: false,
      };
      if (SPECIAL_BONUS[outcome.createdSpecial] > SPECIAL_BONUS[bestSpecial]) {
        bestSpecial = outcome.createdSpecial;
      }
      specialBonus += SPECIAL_BONUS[outcome.createdSpecial];
    }

    applyGravityAndRefill(grid, false);
  }

  if (totalMatched === 0) return null;

  const bottomBias = ((a.row + b.row) / 2 / Math.max(1, rows - 1)) * 6;
  const cascadeBonus = Math.max(0, cascades - 1) * 18;
  const score = totalMatched * 10 + specialBonus + cascadeBonus + bottomBias;
  const confidence = Math.min(cellA.confidence, cellB.confidence);

  const reasonPartsRu = [`совпадений: ${totalMatched}`];
  const reasonPartsEn = [`matches: ${totalMatched}`];
  if (bestSpecial !== 'NONE') {
    reasonPartsRu.push(`создаёт: ${SPECIAL_RU[bestSpecial]}`);
    reasonPartsEn.push(`creates: ${SPECIAL_EN[bestSpecial]}`);
  }
  if (cascades > 1) {
    reasonPartsRu.push(`каскады: ×${cascades}`);
    reasonPartsEn.push(`cascades: ×${cascades}`);
  }

  return {
    candidate: {
      from: a,
      to: b,
      score,
      matchedCount: totalMatched,
      createdSpecial: bestSpecial,
      cascades,
      confidence,
      reasonRu: reasonPartsRu.join(' • '),
      reasonEn: reasonPartsEn.join(' • '),
    } as MoveCandidate,
    resultingBoard: grid,
  };
}

export function solveBoard(
  board: TileCell[][],
  maxDepth = 2,
  timeLimitMs = 600
): SolveResult {
  const t0 = performance.now();
  const rows = board.length;
  const cols = board[0]?.length ?? 0;
  const firstNodes: Array<{ candidate: MoveCandidate; resultingBoard: TileCell[][] }> = [];

  for (let r = 0; r < rows; r++) {
    for (let c = 0; c < cols; c++) {
      const cell = board[r][c];
      if (!isPlayable(cell)) continue;
      if (c + 1 < cols && isPlayable(board[r][c + 1]) && board[r][c + 1].color !== cell.color) {
        const res = evaluateSwap(board, { row: r, col: c }, { row: r, col: c + 1 });
        if (res) firstNodes.push(res);
      }
      if (r + 1 < rows && isPlayable(board[r + 1][c]) && board[r + 1][c].color !== cell.color) {
        const res = evaluateSwap(board, { row: r, col: c }, { row: r + 1, col: c });
        if (res) firstNodes.push(res);
      }
    }
  }

  if (firstNodes.length === 0) {
    return { bestMove: null, alternatives: [], evaluatedCount: 0, elapsedMs: performance.now() - t0 };
  }

  let evaluatedCount = firstNodes.length;
  if (maxDepth > 1 && performance.now() - t0 < timeLimitMs) {
    firstNodes.sort((a, b) => b.candidate.score - a.candidate.score);
    const beam = firstNodes.slice(0, 6);
    for (const node of beam) {
      if (performance.now() - t0 >= timeLimitMs) break;
      const follow = solveBoard(node.resultingBoard, 1, 150);
      evaluatedCount += follow.evaluatedCount;
      if (follow.bestMove) {
        node.candidate.score += follow.bestMove.score * 0.45;
      }
    }
  }

  const sorted = firstNodes.map((n) => n.candidate).sort((a, b) => b.score - a.score);
  return {
    bestMove: sorted[0] ?? null,
    alternatives: sorted.slice(1, 5),
    evaluatedCount,
    elapsedMs: Math.max(1, Math.round(performance.now() - t0)),
  };
}
