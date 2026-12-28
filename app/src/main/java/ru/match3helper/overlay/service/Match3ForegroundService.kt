package ru.match3helper.overlay.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.match3helper.overlay.Match3App
import ru.match3helper.overlay.R
import ru.match3helper.overlay.automation.GestureAccessibilityService
import ru.match3helper.overlay.capture.ScreenCaptureManager
import ru.match3helper.overlay.data.LocaleHelper
import ru.match3helper.overlay.data.SettingsRepository
import ru.match3helper.overlay.model.AppSettings
import ru.match3helper.overlay.model.BoardState
import ru.match3helper.overlay.model.CalibrationProfile
import ru.match3helper.overlay.model.MoveCandidate
import ru.match3helper.overlay.model.OperationMode
import ru.match3helper.overlay.model.OverlayStatus
import ru.match3helper.overlay.model.RecognitionDebugCell
import ru.match3helper.overlay.overlay.OverlayController
import ru.match3helper.overlay.solver.Match3Solver
import ru.match3helper.overlay.ui.MainActivity
import ru.match3helper.overlay.vision.BoardRecognizer

class Match3ForegroundService : LifecycleService(), OverlayController.OverlayCallbacks {

    private lateinit var settingsRepo: SettingsRepository
    private lateinit var captureManager: ScreenCaptureManager
    private lateinit var overlayController: OverlayController
    private val recognizer = BoardRecognizer()
    private val solver = Match3Solver()

    private var settings = AppSettings()
    private var calibration = CalibrationProfile()
    private var status = OverlayStatus.IDLE
    private var debugEnabled = false

    private var currentBoard: BoardState? = null
    private var currentMove: MoveCandidate? = null
    private var alternatives: List<MoveCandidate> = emptyList()
    private var debugCells: List<RecognitionDebugCell> = emptyList()
    private var errorMessage: String? = null

    private var autoJob: Job? = null
    private var searchJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        settingsRepo = SettingsRepository(applicationContext)
        captureManager = ScreenCaptureManager(applicationContext) {
            // Захват остановлен системой -> безопасная пауза
            lifecycleScope.launch {
                autoJob?.cancel()
                status = OverlayStatus.PAUSED
                val localized = LocaleHelper.wrapContext(this@Match3ForegroundService, settings.languageCode)
                errorMessage = localized.getString(R.string.err_capture_lost)
                pushUiUpdate()
            }
        }
        overlayController = OverlayController(applicationContext, this)

        lifecycleScope.launch {
            settingsRepo.settingsFlow.collectLatest { loaded ->
                val langChanged = loaded.languageCode != settings.languageCode
                settings = loaded
                if (langChanged) {
                    overlayController.setLanguage(loaded.languageCode)
                }
                pushUiUpdate()
            }
        }
        lifecycleScope.launch {
            settingsRepo.activeCalibrationFlow.collectLatest { profile ->
                calibration = profile
                pushUiUpdate()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                startForegroundCompat()
                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    captureManager.start(resultCode, resultData)
                    overlayController.setLanguage(settings.languageCode)
                    overlayController.show()
                    status = OverlayStatus.IDLE
                    errorMessage = null
                    _serviceRunning.value = true
                    pushUiUpdate()
                } else {
                    stopAll()
                }
            }
            ACTION_FIND_MOVE -> onFindMove()
            ACTION_TOGGLE_PAUSE -> {
                if (autoJob?.isActive == true) onPause() else onStartAuto()
            }
            ACTION_STOP -> onStopService()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartAuto() {
        if (!captureManager.isActive) {
            val localized = LocaleHelper.wrapContext(this, settings.languageCode)
            errorMessage = localized.getString(R.string.err_capture_lost)
            status = OverlayStatus.PAUSED
            pushUiUpdate()
            return
        }

        if (settings.operationMode == OperationMode.HINTS_ONLY) {
            // По умолчанию режим «только подсказки» — ищем ход без выполнения свайпов
            onFindMove()
            return
        }

        if (!GestureAccessibilityService.isEnabled(this)) {
            val localized = LocaleHelper.wrapContext(this, settings.languageCode)
            errorMessage = localized.getString(R.string.err_no_accessibility)
            status = OverlayStatus.PAUSED
            pushUiUpdate()
            return
        }

        autoJob?.cancel()
        autoJob = lifecycleScope.launch {
            errorMessage = null
            var retryAltIndex = 0
            var previousSignature: String? = null

            while (isActive && captureManager.isActive) {
                if (!GestureAccessibilityService.isEnabled(this@Match3ForegroundService)) {
                    val localized = LocaleHelper.wrapContext(this@Match3ForegroundService, settings.languageCode)
                    errorMessage = localized.getString(R.string.err_no_accessibility)
                    status = OverlayStatus.PAUSED
                    pushUiUpdate()
                    break
                }

                status = OverlayStatus.SEARCHING
                pushUiUpdate()

                val found = analyzeCurrentFrame()
                if (!found) {
                    status = OverlayStatus.PAUSED
                    pushUiUpdate()
                    delay(800L)
                    continue
                }

                val currentSig = currentBoard?.signature()
                val moveToRun = if (previousSignature != null && currentSig == previousSignature) {
                    // Предыдущий ход не изменил доску — пробуем следующий вариант
                    alternatives.getOrNull(retryAltIndex).also { retryAltIndex++ }
                        ?: currentMove
                } else {
                    retryAltIndex = 0
                    currentMove
                }

                if (moveToRun == null) {
                    status = OverlayStatus.PAUSED
                    pushUiUpdate()
                    delay(700L)
                    continue
                }

                currentMove = moveToRun
                status = OverlayStatus.MOVE_FOUND
                pushUiUpdate()
                delay(250L)

                status = OverlayStatus.EXECUTING
                pushUiUpdate()

                previousSignature = currentSig
                executeSwipeForMove(moveToRun)
                delay(settings.animationDelayMs)
            }
        }
    }

    override fun onPause() {
        autoJob?.cancel()
        searchJob?.cancel()
        status = OverlayStatus.PAUSED
        pushUiUpdate()
    }

    override fun onFindMove() {
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            errorMessage = null
            status = OverlayStatus.SEARCHING
            pushUiUpdate()

            val ok = analyzeCurrentFrame()
            status = if (ok) OverlayStatus.MOVE_FOUND else OverlayStatus.IDLE
            pushUiUpdate()
        }
    }

    override fun onExecuteMove() {
        lifecycleScope.launch {
            val move = currentMove ?: run {
                analyzeCurrentFrame()
                currentMove
            }
            if (move == null) return@launch

            if (!GestureAccessibilityService.isEnabled(this@Match3ForegroundService)) {
                val localized = LocaleHelper.wrapContext(this@Match3ForegroundService, settings.languageCode)
                errorMessage = localized.getString(R.string.err_no_accessibility)
                pushUiUpdate()
                return@launch
            }

            val beforeSig = currentBoard?.signature()
            status = OverlayStatus.EXECUTING
            pushUiUpdate()

            executeSwipeForMove(move)
            delay(settings.animationDelayMs)

            // Проверяем, изменилась ли доска после хода
            analyzeCurrentFrame()
            val afterSig = currentBoard?.signature()
            if (beforeSig != null && afterSig == beforeSig && alternatives.isNotEmpty()) {
                val localized = LocaleHelper.wrapContext(this@Match3ForegroundService, settings.languageCode)
                errorMessage = localized.getString(R.string.err_move_no_effect)
                currentMove = alternatives.first()
            }
            status = if (currentMove != null) OverlayStatus.MOVE_FOUND else OverlayStatus.IDLE
            pushUiUpdate()
        }
    }

    override fun onToggleDebug() {
        debugEnabled = !debugEnabled
        pushUiUpdate()
    }

    override fun onStopService() {
        stopAll()
    }

    override fun onOpenSettings() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    override fun onCalibrationSaved(profile: CalibrationProfile) {
        calibration = profile
        lifecycleScope.launch {
            settingsRepo.saveCalibrationProfile(profile)
        }
        pushUiUpdate()
    }

    private suspend fun analyzeCurrentFrame(): Boolean {
        val localized = LocaleHelper.wrapContext(this, settings.languageCode)
        val bitmap = captureManager.captureLatestFrame()
        if (bitmap == null) {
            errorMessage = localized.getString(R.string.err_capture_lost)
            return false
        }

        return try {
            val recognition = recognizer.recognizeBitmap(
                bitmap = bitmap,
                calibration = calibration.copy(rows = settings.rows, cols = settings.cols),
                palette = settings.palettePreset,
                confidenceThreshold = settings.confidenceThreshold
            )
            currentBoard = recognition.board
            debugCells = recognition.debugCells

            if (recognition.averageConfidence < settings.confidenceThreshold) {
                errorMessage = localized.getString(R.string.err_low_confidence)
                currentMove = null
                alternatives = emptyList()
                return false
            }

            val solved = solver.findBestMoves(
                board = recognition.board,
                maxDepth = settings.maxSearchDepth,
                timeLimitMs = settings.searchTimeoutMs
            )
            currentMove = solved.bestMove
            alternatives = solved.alternatives

            if (solved.bestMove == null) {
                errorMessage = localized.getString(R.string.err_no_moves)
                false
            } else {
                errorMessage = null
                true
            }
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun executeSwipeForMove(move: MoveCandidate): Boolean {
        val service = GestureAccessibilityService.instance ?: return false
        val (screenW, screenH) = captureManager.getScreenSize()
        val cal = calibration.copy(rows = settings.rows, cols = settings.cols)
        val (sx, sy) = recognizer.cellCenterScreenPx(cal, move.from.row, move.from.col, screenW, screenH)
        val (ex, ey) = recognizer.cellCenterScreenPx(cal, move.to.row, move.to.col, screenW, screenH)
        return service.performSwipe(sx, sy, ex, ey, settings.swipeDurationMs)
    }

    private fun pushUiUpdate() {
        overlayController.updateState(
            status = status,
            mode = settings.operationMode,
            calibration = calibration.copy(rows = settings.rows, cols = settings.cols),
            bestMove = currentMove,
            debugEnabled = debugEnabled,
            debugCells = debugCells,
            errorMessage = errorMessage
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val ctx = LocaleHelper.wrapContext(this, settings.languageCode)
        val statusLabel = when (status) {
            OverlayStatus.IDLE -> ctx.getString(R.string.status_idle)
            OverlayStatus.SEARCHING -> ctx.getString(R.string.status_searching)
            OverlayStatus.MOVE_FOUND -> ctx.getString(R.string.status_found)
            OverlayStatus.EXECUTING -> ctx.getString(R.string.status_executing)
            OverlayStatus.PAUSED -> ctx.getString(R.string.status_paused)
            OverlayStatus.STOPPED -> ctx.getString(R.string.status_stopped)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val findIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, Match3ForegroundService::class.java).setAction(ACTION_FIND_MOVE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val pauseResumeIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, Match3ForegroundService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, Match3ForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val toggleLabel = if (autoJob?.isActive == true) {
            ctx.getString(R.string.btn_pause)
        } else {
            ctx.getString(R.string.btn_start)
        }

        return NotificationCompat.Builder(this, Match3App.CHANNEL_ID)
            .setContentTitle(ctx.getString(R.string.notif_title))
            .setContentText(ctx.getString(R.string.notif_text_status, statusLabel))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, ctx.getString(R.string.btn_find_move), findIntent)
            .addAction(0, toggleLabel, pauseResumeIntent)
            .addAction(0, ctx.getString(R.string.btn_stop), stopIntent)
            .build()
    }

    private fun stopAll() {
        autoJob?.cancel()
        searchJob?.cancel()
        status = OverlayStatus.STOPPED
        overlayController.hide()
        captureManager.stop()
        _serviceRunning.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        overlayController.hide()
        captureManager.stop()
        _serviceRunning.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    companion object {
        const val NOTIFICATION_ID = 4091
        const val ACTION_START = "ru.match3helper.overlay.action.START"
        const val ACTION_FIND_MOVE = "ru.match3helper.overlay.action.FIND_MOVE"
        const val ACTION_TOGGLE_PAUSE = "ru.match3helper.overlay.action.TOGGLE_PAUSE"
        const val ACTION_STOP = "ru.match3helper.overlay.action.STOP"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private val _serviceRunning = MutableStateFlow(false)
        val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

        fun startWithProjection(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, Match3ForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, Match3ForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
