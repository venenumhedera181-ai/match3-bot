import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  Code2,
  Cpu,
  Download,
  Eye,
  FolderTree,
  GitBranch,
  Grid,
  Hand,
  Layers,
  Pause,
  Play,
  RefreshCw,
  Search,
  Settings,
  ShieldCheck,
  Smartphone,
  Square,
  Target,
  Zap,
} from 'lucide-react';
import {
  COLOR_META,
  createPlayableBoard,
  executeSwapOnBoard,
  MoveCandidate,
  solveBoard,
  TileCell,
} from './match3Engine';

type OverlayStatusKey =
  | 'IDLE'
  | 'SEARCHING'
  | 'MOVE_FOUND'
  | 'EXECUTING'
  | 'PAUSED'
  | 'STOPPED';

type Lang = 'ru' | 'en';
type AppTab = 'simulator' | 'apk' | 'architecture';

const STATUS_LABELS: Record<Lang, Record<OverlayStatusKey, string>> = {
  ru: {
    IDLE: 'Ожидание',
    SEARCHING: 'Поиск хода',
    MOVE_FOUND: 'Ход найден',
    EXECUTING: 'Выполняю',
    PAUSED: 'Пауза',
    STOPPED: 'Остановлено',
  },
  en: {
    IDLE: 'Idle',
    SEARCHING: 'Searching',
    MOVE_FOUND: 'Move Found',
    EXECUTING: 'Executing',
    PAUSED: 'Paused',
    STOPPED: 'Stopped',
  },
};

const STATUS_BADGE_CLASSES: Record<OverlayStatusKey, string> = {
  IDLE: 'bg-slate-800 text-slate-300 border-slate-700',
  SEARCHING: 'bg-sky-950/80 text-sky-300 border-sky-700',
  MOVE_FOUND: 'bg-emerald-950/80 text-emerald-300 border-emerald-700',
  EXECUTING: 'bg-amber-950/80 text-amber-300 border-amber-700',
  PAUSED: 'bg-orange-950/80 text-orange-300 border-orange-700',
  STOPPED: 'bg-rose-950/80 text-rose-300 border-rose-700',
};

const UI_TEXT = {
  ru: {
    appName: 'Помощник Три в ряд',
    subtitle: 'Android-оверлей на Kotlin + Compose • MediaProjection • AccessibilityService • Beam Search',
    tabSim: 'Интерактивный симулятор',
    tabApk: 'Получить APK (1 клик)',
    tabArch: 'Архитектура Kotlin',
    btnStart: 'Старт',
    btnPause: 'Пауза',
    btnFindMove: 'Найти ход',
    btnExecuteMove: 'Выполнить ход',
    btnCalibrate: 'Калибровка',
    btnDebug: 'Отладка',
    btnStop: 'Стоп',
    btnSettings: 'Настройки',
    modeHints: 'Только подсказки (по умолчанию)',
    modeAuto: 'Авто-игра (авто-свайпы)',
    confidence: 'Уверенность',
    newBoard: 'Новое поле',
    scoreLabel: 'Очки сессии',
    movesLabel: 'Ходов',
    solverTime: 'Время поиска',
    evaluated: 'Вариантов',
    alternatives: 'Альтернативные ходы',
    calibHint: 'Перетащите 4 угловых маркера на границы сетки (или нажмите Сохранить).',
    save: 'Сохранить',
    cancel: 'Отмена',
    disclaimer:
      'Только для игр и сайтов, где автоматизация разрешена правилами. Все вычисления выполняются локально на устройстве без отправки данных в сеть.',
  },
  en: {
    appName: 'Match-3 Helper',
    subtitle: 'Android Overlay in Kotlin + Compose • MediaProjection • AccessibilityService • Beam Search',
    tabSim: 'Interactive Simulator',
    tabApk: 'Get APK (1 Click)',
    tabArch: 'Kotlin Architecture',
    btnStart: 'Start',
    btnPause: 'Pause',
    btnFindMove: 'Find Move',
    btnExecuteMove: 'Execute Move',
    btnCalibrate: 'Calibrate',
    btnDebug: 'Debug',
    btnStop: 'Stop',
    btnSettings: 'Settings',
    modeHints: 'Hints Only (Default)',
    modeAuto: 'Auto-Play (Auto Swipes)',
    confidence: 'Confidence',
    newBoard: 'New Board',
    scoreLabel: 'Session Score',
    movesLabel: 'Moves',
    solverTime: 'Search Time',
    evaluated: 'Evaluated',
    alternatives: 'Alternative Moves',
    calibHint: 'Drag the 4 corner markers onto the grid edges and tap Save.',
    save: 'Save',
    cancel: 'Cancel',
    disclaimer:
      'Intended only for games and sites where automation is permitted. All processing runs locally on-device with zero network telemetry.',
  },
};

export function App() {
  const [lang, setLang] = useState<Lang>('ru');
  const [activeTab, setActiveTab] = useState<AppTab>('simulator');

  const [board, setBoard] = useState<TileCell[][]>(() => createPlayableBoard(8, 8, true));
  const [status, setStatus] = useState<OverlayStatusKey>('IDLE');
  const [autoMode, setAutoMode] = useState(false);
  const [isAutoRunning, setIsAutoRunning] = useState(false);
  const [debugMode, setDebugMode] = useState(false);
  const [calibrating, setCalibrating] = useState(false);
  const [showSettingsDrawer, setShowSettingsDrawer] = useState(false);

  const [bestMove, setBestMove] = useState<MoveCandidate | null>(null);
  const [alternatives, setAlternatives] = useState<MoveCandidate[]>([]);
  const [solveTimeMs, setSolveTimeMs] = useState<number>(0);
  const [evaluatedCount, setEvaluatedCount] = useState<number>(0);

  const [sessionScore, setSessionScore] = useState(0);
  const [movesMade, setMovesMade] = useState(0);
  const [selectedCell, setSelectedCell] = useState<{ row: number; col: number } | null>(null);

  // Настройки
  const [animationDelayMs, setAnimationDelayMs] = useState(850);
  const [searchDepth, setSearchDepth] = useState(2);
  const [confidenceThreshold, setConfidenceThreshold] = useState(0.62);
  const [paletteName, setPaletteName] = useState<'standard' | 'pastel' | 'saturated'>('standard');

  // 4 угла калибровки (в процентах 0..100 внутри области игры)
  const [corners, setCorners] = useState({
    tl: { x: 4, y: 4 },
    tr: { x: 96, y: 4 },
    br: { x: 96, y: 96 },
    bl: { x: 4, y: 96 },
  });
  const [draggingCorner, setDraggingCorner] = useState<keyof typeof corners | null>(null);
  const boardContainerRef = useRef<HTMLDivElement | null>(null);

  const t = UI_TEXT[lang];

  const runFindMove = (targetBoard: TileCell[][] = board): MoveCandidate | null => {
    setStatus('SEARCHING');
    const solved = solveBoard(targetBoard, searchDepth, 600);
    setBestMove(solved.bestMove);
    setAlternatives(solved.alternatives);
    setSolveTimeMs(solved.elapsedMs);
    setEvaluatedCount(solved.evaluatedCount);
    setStatus(solved.bestMove ? 'MOVE_FOUND' : 'IDLE');
    return solved.bestMove;
  };

  const runExecuteMove = (moveOverride?: MoveCandidate | null) => {
    const move = moveOverride ?? bestMove ?? runFindMove(board);
    if (!move) return;
    setStatus('EXECUTING');
    const res = executeSwapOnBoard(board, move.from, move.to);
    if (res.cleared > 0) {
      setBoard(res.nextBoard);
      setSessionScore((s) => s + res.cleared * 25 * Math.max(1, res.cascades));
      setMovesMade((m) => m + 1);
      setBestMove(null);
      setAlternatives([]);
      setTimeout(() => {
        setStatus((prev) => (prev === 'STOPPED' ? 'STOPPED' : 'IDLE'));
      }, 220);
    } else {
      setStatus('IDLE');
    }
  };

  // Авто-цикл (если включён режим Авто-игра и нажата кнопка «Старт»)
  useEffect(() => {
    if (!isAutoRunning) return;
    const timer = setTimeout(() => {
      const found = runFindMove(board);
      if (!found) {
        setIsAutoRunning(false);
        setStatus('PAUSED');
        return;
      }
      setTimeout(() => {
        if (!isAutoRunning) return;
        const res = executeSwapOnBoard(board, found.from, found.to);
        if (res.cleared > 0) {
          setBoard(res.nextBoard);
          setSessionScore((s) => s + res.cleared * 25 * Math.max(1, res.cascades));
          setMovesMade((m) => m + 1);
          setBestMove(null);
          setStatus('EXECUTING');
        } else {
          setIsAutoRunning(false);
          setStatus('PAUSED');
        }
      }, 280);
    }, animationDelayMs);

    return () => clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [isAutoRunning, board, animationDelayMs]);

  const handleManualTileClick = (row: number, col: number) => {
    if (calibrating || status === 'STOPPED') return;
    if (!selectedCell) {
      setSelectedCell({ row, col });
      return;
    }
    const dr = Math.abs(selectedCell.row - row);
    const dc = Math.abs(selectedCell.col - col);
    if (dr + dc === 1) {
      const res = executeSwapOnBoard(board, selectedCell, { row, col });
      if (res.cleared > 0) {
        setBoard(res.nextBoard);
        setSessionScore((s) => s + res.cleared * 25);
        setMovesMade((m) => m + 1);
        setBestMove(null);
      }
    }
    setSelectedCell(null);
  };

  const handleCornerPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingCorner || !boardContainerRef.current) return;
    const rect = boardContainerRef.current.getBoundingClientRect();
    const x = Math.min(98, Math.max(2, ((e.clientX - rect.left) / rect.width) * 100));
    const y = Math.min(98, Math.max(2, ((e.clientY - rect.top) / rect.height) * 100));
    setCorners((prev) => ({ ...prev, [draggingCorner]: { x, y } }));
  };

  const arrowCoords = useMemo(() => {
    if (!bestMove) return null;
    const cols = board[0]?.length || 8;
    const rows = board.length || 8;
    return {
      x1: ((bestMove.from.col + 0.5) / cols) * 100,
      y1: ((bestMove.from.row + 0.5) / rows) * 100,
      x2: ((bestMove.to.col + 0.5) / cols) * 100,
      y2: ((bestMove.to.row + 0.5) / rows) * 100,
    };
  }, [bestMove, board]);

  const handleResetBoard = () => {
    setIsAutoRunning(false);
    setBoard(createPlayableBoard(8, 8, true));
    setBestMove(null);
    setAlternatives([]);
    setStatus('IDLE');
  };

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100 flex flex-col">
      {/* Шапка */}
      <header className="border-b border-slate-800/80 bg-slate-900/70 backdrop-blur sticky top-0 z-30">
        <div className="max-w-7xl mx-auto px-4 py-3 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-xl bg-gradient-to-br from-sky-500 to-emerald-500 flex items-center justify-center shadow-lg shadow-sky-500/20">
              <Target className="w-6 h-6 text-slate-950" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <h1 className="font-bold text-lg tracking-tight">{t.appName}</h1>
                <span className="text-[11px] px-2 py-0.5 rounded-full bg-emerald-500/15 text-emerald-300 border border-emerald-500/30 font-medium">
                  Android APK v1.0.0
                </span>
              </div>
              <p className="text-xs text-slate-400">{t.subtitle}</p>
            </div>
          </div>

          <div className="flex items-center gap-2">
            {/* Переключатель языка */}
            <div className="flex rounded-lg bg-slate-800 p-0.5 border border-slate-700 text-xs">
              <button
                onClick={() => setLang('ru')}
                className={`px-2.5 py-1 rounded-md font-medium transition ${
                  lang === 'ru' ? 'bg-sky-500 text-slate-950' : 'text-slate-300 hover:text-white'
                }`}
              >
                Русский
              </button>
              <button
                onClick={() => setLang('en')}
                className={`px-2.5 py-1 rounded-md font-medium transition ${
                  lang === 'en' ? 'bg-sky-500 text-slate-950' : 'text-slate-300 hover:text-white'
                }`}
              >
                English
              </button>
            </div>
          </div>
        </div>

        {/* Навигация по вкладкам */}
        <div className="max-w-7xl mx-auto px-4 flex gap-1 overflow-x-auto">
          <button
            onClick={() => setActiveTab('simulator')}
            className={`px-4 py-2.5 text-sm font-medium border-b-2 transition flex items-center gap-2 whitespace-nowrap ${
              activeTab === 'simulator'
                ? 'border-sky-400 text-sky-300'
                : 'border-transparent text-slate-400 hover:text-slate-200'
            }`}
          >
            <Smartphone className="w-4 h-4" />
            {t.tabSim}
          </button>
          <button
            onClick={() => setActiveTab('apk')}
            className={`px-4 py-2.5 text-sm font-medium border-b-2 transition flex items-center gap-2 whitespace-nowrap ${
              activeTab === 'apk'
                ? 'border-emerald-400 text-emerald-300'
                : 'border-transparent text-slate-400 hover:text-slate-200'
            }`}
          >
            <Download className="w-4 h-4" />
            {t.tabApk}
          </button>
          <button
            onClick={() => setActiveTab('architecture')}
            className={`px-4 py-2.5 text-sm font-medium border-b-2 transition flex items-center gap-2 whitespace-nowrap ${
              activeTab === 'architecture'
                ? 'border-purple-400 text-purple-300'
                : 'border-transparent text-slate-400 hover:text-slate-200'
            }`}
          >
            <FolderTree className="w-4 h-4" />
            {t.tabArch}
          </button>
        </div>
      </header>

      <main className="flex-1 max-w-7xl w-full mx-auto p-4 md:p-6">
        {activeTab === 'simulator' && (
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
            {/* Левая колонка: Макет Android-смартфона с браузерной игрой и оверлеем */}
            <div className="lg:col-span-7 flex justify-center">
              <div className="w-full max-w-[440px] rounded-[2.2rem] bg-slate-900 border-[6px] border-slate-800 shadow-2xl overflow-hidden">
                {/* Статус-бар Android + уведомление сервиса */}
                <div className="bg-slate-950 px-4 py-2 flex items-center justify-between text-[11px] text-slate-400 border-b border-slate-800">
                  <span className="font-mono">14:20 • LTE</span>
                  <div className="flex items-center gap-1.5">
                    <span className="w-2 h-2 rounded-full bg-emerald-400 animate-pulse" />
                    <span className="text-slate-300">MediaProjection</span>
                  </div>
                </div>

                {/* Адресная строка браузера поверх игры */}
                <div className="bg-slate-800/80 px-3 py-2 flex items-center justify-between gap-2 border-b border-slate-700/70">
                  <div className="flex-1 bg-slate-900/90 rounded-lg px-3 py-1 text-xs text-slate-400 truncate border border-slate-700">
                    https://m.match3-browser-game.example/level-14
                  </div>
                  <button
                    onClick={handleResetBoard}
                    className="px-2 py-1 rounded-lg bg-slate-700 hover:bg-slate-600 text-xs flex items-center gap-1"
                    title={t.newBoard}
                  >
                    <RefreshCw className="w-3.5 h-3.5" />
                    {t.newBoard}
                  </button>
                </div>

                {/* ПЛАВАЮЩАЯ ПАНЕЛЬ ОВЕРЛЕЯ (WindowManager TYPE_APPLICATION_OVERLAY) */}
                <div className="m-2.5 rounded-2xl bg-slate-950/95 border border-slate-700 p-2.5 shadow-xl space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-[11px] text-slate-400 font-medium">
                      ⋮⋮ {t.appName}
                    </span>
                    <span
                      className={`text-xs font-bold px-2.5 py-0.5 rounded-full border ${STATUS_BADGE_CLASSES[status]}`}
                    >
                      {STATUS_LABELS[lang][status]}
                    </span>
                  </div>

                  {/* Ряд кнопок 1 */}
                  <div className="grid grid-cols-4 gap-1.5">
                    <button
                      onClick={() => {
                        if (!autoMode) {
                          runFindMove(board);
                        } else {
                          setIsAutoRunning(true);
                          setStatus('SEARCHING');
                        }
                      }}
                      className="px-2 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white text-[11px] font-semibold flex items-center justify-center gap-1"
                    >
                      <Play className="w-3 h-3" />
                      {t.btnStart}
                    </button>
                    <button
                      onClick={() => {
                        setIsAutoRunning(false);
                        setStatus('PAUSED');
                      }}
                      className="px-2 py-1.5 rounded-lg bg-amber-600 hover:bg-amber-500 text-white text-[11px] font-semibold flex items-center justify-center gap-1"
                    >
                      <Pause className="w-3 h-3" />
                      {t.btnPause}
                    </button>
                    <button
                      onClick={() => runFindMove(board)}
                      className="px-2 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-500 text-white text-[11px] font-semibold flex items-center justify-center gap-1"
                    >
                      <Search className="w-3 h-3" />
                      {t.btnFindMove}
                    </button>
                    <button
                      onClick={() => runExecuteMove()}
                      className="px-2 py-1.5 rounded-lg bg-sky-600 hover:bg-sky-500 text-white text-[11px] font-semibold flex items-center justify-center gap-1"
                    >
                      <Hand className="w-3 h-3" />
                      {t.btnExecuteMove}
                    </button>
                  </div>

                  {/* Ряд кнопок 2 */}
                  <div className="grid grid-cols-4 gap-1.5">
                    <button
                      onClick={() => setCalibrating((c) => !c)}
                      className={`px-2 py-1.5 rounded-lg text-white text-[11px] font-semibold flex items-center justify-center gap-1 ${
                        calibrating ? 'bg-amber-500 text-slate-950' : 'bg-slate-700 hover:bg-slate-600'
                      }`}
                    >
                      <Grid className="w-3 h-3" />
                      {t.btnCalibrate}
                    </button>
                    <button
                      onClick={() => setDebugMode((d) => !d)}
                      className={`px-2 py-1.5 rounded-lg text-white text-[11px] font-semibold flex items-center justify-center gap-1 ${
                        debugMode ? 'bg-indigo-500' : 'bg-indigo-700/70 hover:bg-indigo-600'
                      }`}
                    >
                      <Eye className="w-3 h-3" />
                      {t.btnDebug}
                    </button>
                    <button
                      onClick={() => setShowSettingsDrawer((s) => !s)}
                      className="px-2 py-1.5 rounded-lg bg-slate-700 hover:bg-slate-600 text-white text-[11px] font-semibold flex items-center justify-center gap-1"
                    >
                      <Settings className="w-3 h-3" />
                      {t.btnSettings}
                    </button>
                    <button
                      onClick={() => {
                        setIsAutoRunning(false);
                        setBestMove(null);
                        setStatus('STOPPED');
                      }}
                      className="px-2 py-1.5 rounded-lg bg-rose-600 hover:bg-rose-500 text-white text-[11px] font-semibold flex items-center justify-center gap-1"
                    >
                      <Square className="w-3 h-3" />
                      {t.btnStop}
                    </button>
                  </div>
                </div>

                {/* Игровое поле 8×8 + прозрачный слой подсказок поверх */}
                <div className="px-3 pb-4">
                  <div className="flex items-center justify-between text-xs text-slate-400 mb-2 px-1">
                    <span>
                      {t.scoreLabel}: <strong className="text-white">{sessionScore}</strong>
                    </span>
                    <span>
                      {t.movesLabel}: <strong className="text-white">{movesMade}</strong>
                    </span>
                  </div>

                  <div
                    ref={boardContainerRef}
                    onPointerMove={handleCornerPointerMove}
                    onPointerUp={() => setDraggingCorner(null)}
                    className="relative aspect-square w-full rounded-2xl bg-slate-950 p-2 border border-slate-800 select-none touch-none"
                  >
                    {/* Сетка 8x8 */}
                    <div className="grid grid-cols-8 gap-1 w-full h-full">
                      {board.flatMap((row) =>
                        row.map((cell) => {
                          const meta = COLOR_META[cell.color];
                          const isSelected =
                            selectedCell?.row === cell.row && selectedCell?.col === cell.col;
                          const isBestFrom =
                            bestMove?.from.row === cell.row && bestMove?.from.col === cell.col;
                          const isBestTo =
                            bestMove?.to.row === cell.row && bestMove?.to.col === cell.col;

                          return (
                            <button
                              key={`${cell.row}-${cell.col}`}
                              onClick={() => handleManualTileClick(cell.row, cell.col)}
                              className={`relative rounded-lg flex items-center justify-center transition-transform ${
                                isSelected ? 'ring-2 ring-white scale-95' : ''
                              } ${isBestFrom || isBestTo ? 'ring-2 ring-amber-300' : ''}`}
                              style={{
                                backgroundColor:
                                  cell.color === 'BLOCKED' ? '#334155' : `${meta.hex}22`,
                                border: `1.5px solid ${meta.hex}99`,
                              }}
                            >
                              {cell.color !== 'BLOCKED' && cell.color !== 'EMPTY' ? (
                                <div
                                  className="w-[68%] h-[68%] rounded-full shadow-inner flex items-center justify-center text-[10px] font-bold text-white"
                                  style={{
                                    background: `radial-gradient(circle at 30% 30%, #ffffff55, ${meta.hex})`,
                                  }}
                                >
                                  {cell.special !== 'NONE' && '★'}
                                </div>
                              ) : (
                                <span className="text-[10px] font-bold text-slate-400">
                                  {cell.color === 'BLOCKED' ? '🪨' : ''}
                                </span>
                              )}

                              {/* Debug слой: координаты и уверенность */}
                              {debugMode && (
                                <div className="absolute inset-0 bg-slate-950/75 rounded-lg flex flex-col items-center justify-center text-[8px] leading-tight font-mono text-white pointer-events-none">
                                  <span className="text-sky-300 font-bold">
                                    {lang === 'ru' ? meta.shortRu : meta.shortEn}:
                                    {Math.round(cell.confidence * 100)}%
                                  </span>
                                  <span className="text-slate-400">
                                    {cell.row},{cell.col}
                                  </span>
                                </div>
                              )}
                            </button>
                          );
                        })
                      )}
                    </div>

                    {/* SVG-слой подсказки (не перехватывает касания — pointer-events-none) */}
                    {arrowCoords && !calibrating && (
                      <svg
                        viewBox="0 0 100 100"
                        className="absolute inset-2 w-[calc(100%-1rem)] h-[calc(100%-1rem)] pointer-events-none"
                      >
                        <defs>
                          <marker
                            id="arrowhead"
                            markerWidth="6"
                            markerHeight="6"
                            refX="4"
                            refY="3"
                            orient="auto"
                          >
                            <polygon points="0 0, 6 3, 0 6" fill="#4ADE80" />
                          </marker>
                        </defs>
                        <line
                          x1={arrowCoords.x1}
                          y1={arrowCoords.y1}
                          x2={arrowCoords.x2}
                          y2={arrowCoords.y2}
                          stroke="#22C55E55"
                          strokeWidth="4.2"
                          strokeLinecap="round"
                        />
                        <line
                          x1={arrowCoords.x1}
                          y1={arrowCoords.y1}
                          x2={arrowCoords.x2}
                          y2={arrowCoords.y2}
                          stroke="#4ADE80"
                          strokeWidth="2.1"
                          strokeLinecap="round"
                          markerEnd="url(#arrowhead)"
                        />
                      </svg>
                    )}

                    {/* Интерактивная 4-точечная калибровка */}
                    {calibrating && (
                      <div className="absolute inset-0 bg-slate-950/50 rounded-2xl">
                        <svg viewBox="0 0 100 100" className="w-full h-full pointer-events-none">
                          <polygon
                            points={`${corners.tl.x},${corners.tl.y} ${corners.tr.x},${corners.tr.y} ${corners.br.x},${corners.br.y} ${corners.bl.x},${corners.bl.y}`}
                            fill="rgba(56, 189, 248, 0.12)"
                            stroke="#38BDF8"
                            strokeWidth="1.2"
                          />
                        </svg>
                        {(['tl', 'tr', 'br', 'bl'] as const).map((key) => (
                          <button
                            key={key}
                            onPointerDown={() => setDraggingCorner(key)}
                            style={{
                              left: `${corners[key].x}%`,
                              top: `${corners[key].y}%`,
                            }}
                            className="absolute -translate-x-1/2 -translate-y-1/2 w-6 h-6 rounded-full bg-amber-400 border-2 border-white shadow-lg cursor-grab active:cursor-grabbing"
                            title={key.toUpperCase()}
                          />
                        ))}
                        <div className="absolute bottom-2 inset-x-2 bg-slate-900/95 border border-sky-500/50 rounded-xl p-2 flex items-center justify-between gap-2 text-[11px]">
                          <span className="text-slate-300">{t.calibHint}</span>
                          <button
                            onClick={() => setCalibrating(false)}
                            className="px-2.5 py-1 rounded-lg bg-sky-500 text-slate-950 font-bold shrink-0"
                          >
                            {t.save}
                          </button>
                        </div>
                      </div>
                    )}
                  </div>

                  {/* Бейдж уверенности найденного хода */}
                  {bestMove && (
                    <div className="mt-2.5 rounded-xl bg-emerald-950/60 border border-emerald-700/60 px-3 py-2 text-xs flex items-center justify-between gap-2">
                      <div>
                        <span className="font-bold text-emerald-300">
                          ({bestMove.from.row},{bestMove.from.col}) → ({bestMove.to.row},
                          {bestMove.to.col})
                        </span>
                        <span className="text-slate-300 ml-2">
                          {lang === 'ru' ? bestMove.reasonRu : bestMove.reasonEn}
                        </span>
                      </div>
                      <span className="font-mono text-emerald-300 font-bold shrink-0">
                        {t.confidence}: {Math.round(bestMove.confidence * 100)}%
                      </span>
                    </div>
                  )}
                </div>
              </div>
            </div>

            {/* Правая колонка: Режим работы, аналитика солвера и настройки */}
            <div className="lg:col-span-5 space-y-4">
              {/* Режим работы */}
              <div className="rounded-2xl bg-slate-900 border border-slate-800 p-4 space-y-3">
                <div className="flex items-center justify-between">
                  <h2 className="font-semibold flex items-center gap-2">
                    <Zap className="w-4 h-4 text-amber-400" />
                    {lang === 'ru' ? 'Режим работы оверлея' : 'Overlay Mode'}
                  </h2>
                  <span className="text-[11px] text-slate-400">DataStore</span>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                  <button
                    onClick={() => {
                      setAutoMode(false);
                      setIsAutoRunning(false);
                    }}
                    className={`p-3 rounded-xl border text-left transition ${
                      !autoMode
                        ? 'bg-sky-500/15 border-sky-400 text-white'
                        : 'bg-slate-950/60 border-slate-800 text-slate-400'
                    }`}
                  >
                    <div className="text-xs font-bold">{t.modeHints}</div>
                    <div className="text-[11px] text-slate-400 mt-1">
                      {lang === 'ru'
                        ? 'Рисует стрелку, не перехватывает касания.'
                        : 'Draws hint arrow without touching the screen.'}
                    </div>
                  </button>

                  <button
                    onClick={() => setAutoMode(true)}
                    className={`p-3 rounded-xl border text-left transition ${
                      autoMode
                        ? 'bg-emerald-500/15 border-emerald-400 text-white'
                        : 'bg-slate-950/60 border-slate-800 text-slate-400'
                    }`}
                  >
                    <div className="text-xs font-bold">{t.modeAuto}</div>
                    <div className="text-[11px] text-slate-400 mt-1">
                      {lang === 'ru'
                        ? 'Свайпы через AccessibilityService.dispatchGesture().'
                        : 'Dispatches swipes via AccessibilityService.'}
                    </div>
                  </button>
                </div>
              </div>

              {/* Телеметрия солвера */}
              <div className="rounded-2xl bg-slate-900 border border-slate-800 p-4 space-y-3">
                <h2 className="font-semibold flex items-center gap-2">
                  <Cpu className="w-4 h-4 text-sky-400" />
                  {lang === 'ru' ? 'Солвер (Beam Search)' : 'Beam Search Solver'}
                </h2>
                <div className="grid grid-cols-2 gap-3 text-xs">
                  <div className="bg-slate-950 rounded-xl p-3 border border-slate-800">
                    <div className="text-slate-400">{t.solverTime}</div>
                    <div className="text-lg font-bold text-emerald-400">{solveTimeMs} мс</div>
                  </div>
                  <div className="bg-slate-950 rounded-xl p-3 border border-slate-800">
                    <div className="text-slate-400">{t.evaluated}</div>
                    <div className="text-lg font-bold text-sky-400">{evaluatedCount}</div>
                  </div>
                </div>

                {alternatives.length > 0 && (
                  <div className="space-y-1.5">
                    <div className="text-xs text-slate-400 font-medium">{t.alternatives}:</div>
                    {alternatives.map((alt, idx) => (
                      <div
                        key={idx}
                        className="flex items-center justify-between text-xs bg-slate-950/80 border border-slate-800 rounded-lg px-2.5 py-1.5"
                      >
                        <span className="font-mono text-slate-200">
                          ({alt.from.row},{alt.from.col}) → ({alt.to.row},{alt.to.col})
                        </span>
                        <span className="text-slate-400">
                          {lang === 'ru' ? alt.reasonRu : alt.reasonEn}
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              {/* Настройки (раскрываемые или по кнопке «Настройки») */}
              <div
                className={`rounded-2xl bg-slate-900 border p-4 space-y-3 transition ${
                  showSettingsDrawer ? 'border-sky-500' : 'border-slate-800'
                }`}
              >
                <h2 className="font-semibold flex items-center gap-2">
                  <Settings className="w-4 h-4 text-purple-400" />
                  {t.btnSettings}
                </h2>

                <div className="space-y-2.5 text-xs">
                  <div>
                    <div className="flex justify-between text-slate-300 mb-1">
                      <span>
                        {lang === 'ru' ? 'Задержка анимации' : 'Animation delay'}
                      </span>
                      <span className="font-mono">{animationDelayMs} мс</span>
                    </div>
                    <input
                      type="range"
                      min={400}
                      max={2000}
                      step={50}
                      value={animationDelayMs}
                      onChange={(e) => setAnimationDelayMs(Number(e.target.value))}
                      className="w-full accent-sky-400"
                    />
                  </div>

                  <div>
                    <div className="flex justify-between text-slate-300 mb-1">
                      <span>
                        {lang === 'ru' ? 'Порог уверенности' : 'Confidence threshold'}
                      </span>
                      <span className="font-mono">{Math.round(confidenceThreshold * 100)}%</span>
                    </div>
                    <input
                      type="range"
                      min={40}
                      max={90}
                      value={Math.round(confidenceThreshold * 100)}
                      onChange={(e) => setConfidenceThreshold(Number(e.target.value) / 100)}
                      className="w-full accent-sky-400"
                    />
                  </div>

                  <div className="flex items-center justify-between gap-2">
                    <span className="text-slate-300">
                      {lang === 'ru' ? 'Глубина поиска' : 'Search depth'}
                    </span>
                    <div className="flex gap-1">
                      {[1, 2, 3].map((d) => (
                        <button
                          key={d}
                          onClick={() => setSearchDepth(d)}
                          className={`px-3 py-1 rounded-lg font-mono ${
                            searchDepth === d
                              ? 'bg-sky-500 text-slate-950 font-bold'
                              : 'bg-slate-800 text-slate-300'
                          }`}
                        >
                          {d}
                        </button>
                      ))}
                    </div>
                  </div>

                  <div className="flex items-center justify-between gap-2">
                    <span className="text-slate-300">
                      {lang === 'ru' ? 'Палитра цветов' : 'Color palette'}
                    </span>
                    <select
                      value={paletteName}
                      onChange={(e) =>
                        setPaletteName(e.target.value as 'standard' | 'pastel' | 'saturated')
                      }
                      className="bg-slate-800 border border-slate-700 rounded-lg px-2 py-1 text-xs"
                    >
                      <option value="standard">Стандартная яркая</option>
                      <option value="pastel">Пастельная веб-игра</option>
                      <option value="saturated">Контрастная неоновая</option>
                    </select>
                  </div>
                </div>
              </div>

              {/* Дисклеймер */}
              <div className="rounded-2xl bg-sky-950/30 border border-sky-800/50 p-3.5 text-xs text-sky-200 flex gap-2.5">
                <ShieldCheck className="w-5 h-5 text-sky-400 shrink-0" />
                <p>{t.disclaimer}</p>
              </div>
            </div>
          </div>
        )}

        {activeTab === 'apk' && (
          <div className="max-w-4xl mx-auto space-y-6">
            <div className="rounded-2xl bg-slate-900 border border-slate-800 p-6 space-y-4">
              <div className="flex items-start gap-3">
                <GitBranch className="w-7 h-7 text-emerald-400 shrink-0 mt-0.5" />
                <div>
                  <h2 className="text-xl font-bold">
                    Получение готового APK за 1 клик через GitHub Actions
                  </h2>
                  <p className="text-sm text-slate-300 mt-1">
                    В текущей веб-песочнице не установлен Android SDK / JDK, поэтому бинарный{' '}
                    <code className="text-emerald-300">.apk</code> не может быть скомпилирован
                    локально внутри браузера. В проект добавлен полностью настроенный{' '}
                    <code className="text-sky-300">.github/workflows/build-apk.yml</code>, который
                    автоматически прогоняет unit-тесты и собирает готовые APK.
                  </p>
                </div>
              </div>

              <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs pt-2">
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-slate-400">Имя APK</div>
                  <div className="font-mono font-semibold text-emerald-300 mt-0.5 truncate">
                    Match3Helper-v1.0.0-release.apk
                  </div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-slate-400">Версия / ID</div>
                  <div className="font-mono font-semibold mt-0.5">1.0.0 • ru.match3helper.overlay</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-slate-400">Android SDK</div>
                  <div className="font-mono font-semibold mt-0.5">minSdk 26 / targetSdk 35</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-slate-400">Подпись / SHA-256</div>
                  <div className="font-mono font-semibold mt-0.5">debug-key + SHA256SUMS.txt</div>
                </div>
              </div>
            </div>

            {/* Пошаговая инструкция */}
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              <div className="rounded-2xl bg-slate-900 border border-slate-800 p-5 space-y-3">
                <h3 className="font-bold text-base flex items-center gap-2">
                  <Download className="w-4 h-4 text-sky-400" />
                  1. Как скачать APK из GitHub Actions
                </h3>
                <ol className="list-decimal list-inside space-y-2 text-sm text-slate-300">
                  <li>Отправьте проект в свой GitHub-репозиторий (или откройте Actions).</li>
                  <li>
                    Выберите workflow <strong>«Сборка Android APK (Помощник Три в ряд)»</strong>.
                  </li>
                  <li>
                    Нажмите <strong>Run workflow</strong> (при желании отметьте{' '}
                    <em>«Создать GitHub Release с готовым APK»</em>).
                  </li>
                  <li>
                    Через ~2 минуты откройте завершённый запуск и скачайте артефакт{' '}
                    <code className="text-emerald-300">Match3Helper-APK</code>.
                  </li>
                </ol>
              </div>

              <div className="rounded-2xl bg-slate-900 border border-slate-800 p-5 space-y-3">
                <h3 className="font-bold text-base flex items-center gap-2">
                  <Smartphone className="w-4 h-4 text-emerald-400" />
                  2. Установка на Android-устройство
                </h3>
                <ol className="list-decimal list-inside space-y-2 text-sm text-slate-300">
                  <li>
                    Перенесите <code>Match3Helper-v1.0.0-release.apk</code> на телефон.
                  </li>
                  <li>Откройте файл и разрешите «Установку из неизвестных источников» для проводника/браузера.</li>
                  <li>Выдайте разрешения: Оверлей, Уведомления (Android 13+), Захват экрана при старте.</li>
                  <li>Для авто-свайпов включите «Помощник Три в ряд (жесты)» в Спец. возможностях.</li>
                </ol>
              </div>
            </div>

            {/* Разрешения и безопасность */}
            <div className="rounded-2xl bg-slate-900 border border-slate-800 p-5 space-y-3">
              <h3 className="font-bold text-base flex items-center gap-2">
                <ShieldCheck className="w-4 h-4 text-emerald-400" />
                Прозрачность разрешений (только локально)
              </h3>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
                {[
                  {
                    perm: 'SYSTEM_ALERT_WINDOW',
                    desc: 'Прозрачный слой для стрелки-подсказки и панели управления поверх браузера.',
                  },
                  {
                    perm: 'MediaProjection + FOREGROUND_SERVICE_MEDIA_PROJECTION',
                    desc: 'Запрос захвата экрана в каждом сеансе; скриншоты обрабатываются в RAM и не сохраняются.',
                  },
                  {
                    perm: 'AccessibilityService (canRetrieveWindowContent="false")',
                    desc: 'Только dispatchGesture() для свайпов. Чтение текста и паролей запрещено в XML-конфиге.',
                  },
                  {
                    perm: 'POST_NOTIFICATIONS (Android 13+)',
                    desc: 'Постоянное уведомление на русском с кнопками «Найти ход», «Пауза», «Стоп».',
                  },
                ].map((item) => (
                  <div
                    key={item.perm}
                    className="bg-slate-950 border border-slate-800 rounded-xl p-3 flex gap-2.5"
                  >
                    <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0 mt-0.5" />
                    <div>
                      <div className="font-mono font-semibold text-sky-300">{item.perm}</div>
                      <div className="text-slate-400 mt-0.5">{item.desc}</div>
                    </div>
                  </div>
                ))}
              </div>
            </div>
          </div>
        )}

        {activeTab === 'architecture' && (
          <div className="max-w-5xl mx-auto space-y-5">
            <div className="rounded-2xl bg-slate-900 border border-slate-800 p-5 space-y-3">
              <h2 className="text-lg font-bold flex items-center gap-2">
                <Code2 className="w-5 h-5 text-purple-400" />
                Модульная архитектура Kotlin-проекта
              </h2>
              <p className="text-sm text-slate-300">
                Все исходные файлы Android-приложения созданы в корне репозитория и готовы к сборке
                через Gradle 8.7 / AGP 8.5.2 / Kotlin 2.0.20 (Jetpack Compose).
              </p>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
                {[
                  {
                    pkg: 'overlay/OverlayController.kt',
                    title: 'Оверлей поверх браузера',
                    text: 'Три слоя WindowManager (TYPE_APPLICATION_OVERLAY): не перехватывающий касания HintCanvasView со стрелкой и debug-сеткой, перетаскиваемая панель управления и 4-угловая калибровка.',
                  },
                  {
                    pkg: 'capture/ScreenCaptureManager.kt',
                    title: 'Захват экрана',
                    text: 'MediaProjection + VirtualDisplay + ImageReader (RGBA_8888). Автоматически пересоздаётся при смене ориентации и DPI, останавливается при отзыве разрешения.',
                  },
                  {
                    pkg: 'vision/BoardRecognizer.kt',
                    title: 'Распознавание сетки и цветов',
                    text: 'Билинейная интерполяция 4 углов, сэмплинг центра ячеек 5×5, классификация HSV по палитрам (стандартная/пастельная/контрастная), детекция пустых, заблокированных и спец-фишек.',
                  },
                  {
                    pkg: 'solver/Match3Solver.kt',
                    title: 'Солвер и Beam Search',
                    text: 'Генерация допустимых свапов, симуляция каскадов, ракет, бомб и радужных шаров, эвристическая оценка и ограниченный по времени (300–800 мс) поиск.',
                  },
                  {
                    pkg: 'automation/GestureAccessibilityService.kt',
                    title: 'Автоматизация жестов',
                    text: 'Выполнение свайпов через dispatchGesture() с пересчётом координат доски в пиксели экрана и проверкой изменения доски после хода.',
                  },
                  {
                    pkg: 'service/Match3ForegroundService.kt',
                    title: 'Foreground Service + DataStore',
                    text: 'Android 14+ foregroundServiceType="mediaProjection", русское уведомление с действиями, безопасная остановка и цикл авто-игры.',
                  },
                ].map((m) => (
                  <div
                    key={m.pkg}
                    className="bg-slate-950 border border-slate-800 rounded-xl p-3.5 space-y-1"
                  >
                    <div className="flex items-center gap-2">
                      <Layers className="w-4 h-4 text-sky-400" />
                      <span className="font-bold text-sm text-white">{m.title}</span>
                    </div>
                    <div className="font-mono text-[11px] text-emerald-300">{m.pkg}</div>
                    <p className="text-slate-400 leading-relaxed">{m.text}</p>
                  </div>
                ))}
              </div>
            </div>

            <div className="rounded-2xl bg-amber-950/30 border border-amber-800/50 p-4 text-xs text-amber-200 flex gap-3">
              <AlertTriangle className="w-5 h-5 text-amber-400 shrink-0" />
              <div className="space-y-1">
                <div className="font-bold">Известные ограничения (подробно в README.md)</div>
                <p>
                  Разные браузерные игры используют отличающиеся палитры, анимации падения и
                  визуальные эффекты. Для стабильной работы откалибруйте 4 угла поля и настройте
                  задержку анимации. Никакого root, обхода античита или сетевой телеметрии в проекте нет.
                </p>
              </div>
            </div>

            <div className="rounded-2xl bg-slate-900 border border-slate-800 p-4 text-xs text-slate-300 flex items-center gap-3">
              <Activity className="w-5 h-5 text-emerald-400 shrink-0" />
              <span>
                Unit-тесты находятся в{' '}
                <code className="text-sky-300">
                  app/src/test/java/ru/match3helper/overlay/Match3SolverTest.kt
                </code>{' '}
                и <code className="text-sky-300">BoardRecognizerTest.kt</code> и автоматически
                выполняются при каждой сборке в GitHub Actions.
              </span>
            </div>
          </div>
        )}
      </main>
    </div>
  );
}

export default App;
