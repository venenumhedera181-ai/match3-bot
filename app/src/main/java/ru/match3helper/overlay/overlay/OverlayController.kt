package ru.match3helper.overlay.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import ru.match3helper.overlay.R
import ru.match3helper.overlay.data.LocaleHelper
import ru.match3helper.overlay.model.CalibrationProfile
import ru.match3helper.overlay.model.MoveCandidate
import ru.match3helper.overlay.model.NormalizedPoint
import ru.match3helper.overlay.model.OperationMode
import ru.match3helper.overlay.model.OverlayStatus
import ru.match3helper.overlay.model.RecognitionDebugCell
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class OverlayController(
    private val baseContext: Context,
    private val callbacks: OverlayCallbacks
) {
    interface OverlayCallbacks {
        fun onStartAuto()
        fun onPause()
        fun onFindMove()
        fun onExecuteMove()
        fun onToggleDebug()
        fun onStopService()
        fun onOpenSettings()
        fun onCalibrationSaved(profile: CalibrationProfile)
    }

    private val windowManager =
        baseContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var localizedContext: Context = baseContext
    private var isShown = false

    private var hintCanvasView: HintCanvasView? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var calibrationView: CalibrationOverlayView? = null

    private var statusView: TextView? = null
    private var errorBannerView: TextView? = null
    private var modeView: TextView? = null
    private var debugButton: Button? = null

    private var currentStatus: OverlayStatus = OverlayStatus.IDLE
    private var currentMode: OperationMode = OperationMode.HINTS_ONLY
    private var currentDebugEnabled: Boolean = false
    private var currentCalibration: CalibrationProfile = CalibrationProfile()
    private var currentMove: MoveCandidate? = null
    private var currentDebugCells: List<RecognitionDebugCell> = emptyList()
    private var currentErrorMessage: String? = null

    fun setLanguage(languageCode: String) {
        localizedContext = LocaleHelper.wrapContext(baseContext, languageCode)
        if (isShown) {
            hide()
            show()
        }
    }

    fun show() {
        if (isShown) return
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Прозрачный слой подсказок — НЕ перехватывает касания
        val canvasView = HintCanvasView(localizedContext)
        val canvasParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(canvasView, canvasParams)
        hintCanvasView = canvasView

        // 2. Плавающая панель управления
        val bar = buildControlPanel(localizedContext)
        val barParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(48)
        }
        windowManager.addView(bar, barParams)
        panelView = bar
        panelParams = barParams

        isShown = true
        refreshUi()
    }

    fun hide() {
        if (!isShown) return
        hideCalibrationOverlay()
        hintCanvasView?.let { runCatching { windowManager.removeView(it) } }
        panelView?.let { runCatching { windowManager.removeView(it) } }
        hintCanvasView = null
        panelView = null
        panelParams = null
        isShown = false
    }

    fun updateState(
        status: OverlayStatus,
        mode: OperationMode,
        calibration: CalibrationProfile,
        bestMove: MoveCandidate?,
        debugEnabled: Boolean,
        debugCells: List<RecognitionDebugCell>,
        errorMessage: String? = null
    ) {
        currentStatus = status
        currentMode = mode
        currentCalibration = calibration
        currentMove = bestMove
        currentDebugEnabled = debugEnabled
        currentDebugCells = debugCells
        currentErrorMessage = errorMessage
        refreshUi()
    }

    private fun refreshUi() {
        statusView?.text = statusText(currentStatus)
        statusView?.setTextColor(statusColor(currentStatus))

        modeView?.text = if (currentMode == OperationMode.AUTO_PLAY) {
            localizedContext.getString(R.string.mode_auto_play)
        } else {
            localizedContext.getString(R.string.mode_hints_only)
        }

        if (currentErrorMessage.isNullOrBlank()) {
            errorBannerView?.visibility = View.GONE
        } else {
            errorBannerView?.text = currentErrorMessage
            errorBannerView?.visibility = View.VISIBLE
        }

        debugButton?.alpha = if (currentDebugEnabled) 1.0f else 0.78f

        hintCanvasView?.updateRenderData(
            calibration = currentCalibration,
            move = currentMove,
            debugEnabled = currentDebugEnabled,
            debugCells = currentDebugCells
        )
    }

    private fun showCalibrationOverlay() {
        if (calibrationView != null) return
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val view = CalibrationOverlayView(
            context = localizedContext,
            initialProfile = currentCalibration,
            onSave = { updated ->
                currentCalibration = updated
                hideCalibrationOverlay()
                callbacks.onCalibrationSaved(updated)
                refreshUi()
            },
            onCancel = {
                hideCalibrationOverlay()
            }
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(view, params)
        calibrationView = view
    }

    private fun hideCalibrationOverlay() {
        calibrationView?.let { runCatching { windowManager.removeView(it) } }
        calibrationView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildControlPanel(ctx: Context): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(0xE80F172A.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF334155.toInt())
            }
        }

        // Верхняя строка: статус + перетаскивание + свернуть
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragBadge = TextView(ctx).apply {
            text = "⋮⋮ ${ctx.getString(R.string.app_name)}"
            setTextColor(0xFF94A3B8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, dp(8), 0)
        }

        val statusTxt = TextView(ctx).apply {
            text = statusText(currentStatus)
            setTextColor(statusColor(currentStatus))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                setColor(0xFF1E293B.toInt())
                cornerRadius = dp(8).toFloat()
            }
        }
        statusView = statusTxt

        var isExpanded = true
        val bodyLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val collapseBtn = Button(ctx).apply {
            text = "—"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(6), 0, dp(6), 0)
            minWidth = dp(28)
            minHeight = dp(24)
            background = GradientDrawable().apply {
                setColor(0xFF334155.toInt())
                cornerRadius = dp(6).toFloat()
            }
            setOnClickListener {
                isExpanded = !isExpanded
                bodyLayout.visibility = if (isExpanded) View.VISIBLE else View.GONE
                text = if (isExpanded) "—" else "+"
            }
        }

        header.addView(dragBadge, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(statusTxt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(6)
        })
        header.addView(collapseBtn, LinearLayout.LayoutParams(dp(30), dp(26)))

        // Перетаскивание панели за шапку
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        header.setOnTouchListener { _, event ->
            val lp = panelParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (event.rawX - downRawX).toInt()
                    lp.y = startY + (event.rawY - downRawY).toInt()
                    panelView?.let { windowManager.updateViewLayout(it, lp) }
                    true
                }
                else -> false
            }
        }

        val modeTxt = TextView(ctx).apply {
            setTextColor(0xFFCBD5E1.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, dp(4), 0, dp(4))
        }
        modeView = modeTxt

        val errTxt = TextView(ctx).apply {
            setTextColor(0xFFFCA5A5.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(6), dp(3), dp(6), dp(3))
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(0x667F1D1D)
                cornerRadius = dp(6).toFloat()
            }
        }
        errorBannerView = errTxt

        // Ряд 1: Старт, Пауза, Найти ход, Выполнить ход
        val row1 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(3))
        }
        row1.addView(panelButton(ctx, ctx.getString(R.string.btn_start), 0xFF16A34A.toInt()) {
            callbacks.onStartAuto()
        })
        row1.addView(panelButton(ctx, ctx.getString(R.string.btn_pause), 0xFFD97706.toInt()) {
            callbacks.onPause()
        })
        row1.addView(panelButton(ctx, ctx.getString(R.string.btn_find_move), 0xFF2563EB.toInt()) {
            callbacks.onFindMove()
        })
        row1.addView(panelButton(ctx, ctx.getString(R.string.btn_execute_move), 0xFF0EA5E9.toInt()) {
            callbacks.onExecuteMove()
        })

        // Ряд 2: Калибровка, Отладка, Настройки, Стоп
        val row2 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, 0)
        }
        row2.addView(panelButton(ctx, ctx.getString(R.string.btn_calibrate), 0xFF475569.toInt()) {
            showCalibrationOverlay()
        })
        val dbgBtn = panelButton(ctx, ctx.getString(R.string.btn_debug), 0xFF6366F1.toInt()) {
            callbacks.onToggleDebug()
        }
        debugButton = dbgBtn
        row2.addView(dbgBtn)
        row2.addView(panelButton(ctx, ctx.getString(R.string.btn_settings), 0xFF334155.toInt()) {
            callbacks.onOpenSettings()
        })
        row2.addView(panelButton(ctx, ctx.getString(R.string.btn_stop), 0xFFDC2626.toInt()) {
            callbacks.onStopService()
        })

        bodyLayout.addView(modeTxt)
        bodyLayout.addView(errTxt)
        bodyLayout.addView(row1)
        bodyLayout.addView(row2)

        root.addView(header)
        root.addView(bodyLayout)
        return root
    }

    private fun panelButton(
        ctx: Context,
        label: String,
        bgColor: Int,
        onClick: () -> Unit
    ): Button {
        return Button(ctx).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(30)
            minimumHeight = dp(30)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(4)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun statusText(status: OverlayStatus): String {
        val resId = when (status) {
            OverlayStatus.IDLE -> R.string.status_idle
            OverlayStatus.SEARCHING -> R.string.status_searching
            OverlayStatus.MOVE_FOUND -> R.string.status_found
            OverlayStatus.EXECUTING -> R.string.status_executing
            OverlayStatus.PAUSED -> R.string.status_paused
            OverlayStatus.STOPPED -> R.string.status_stopped
        }
        return localizedContext.getString(resId)
    }

    private fun statusColor(status: OverlayStatus): Int = when (status) {
        OverlayStatus.IDLE -> 0xFF94A3B8.toInt()
        OverlayStatus.SEARCHING -> 0xFF38BDF8.toInt()
        OverlayStatus.MOVE_FOUND -> 0xFF4ADE80.toInt()
        OverlayStatus.EXECUTING -> 0xFFFBBF24.toInt()
        OverlayStatus.PAUSED -> 0xFFFB923C.toInt()
        OverlayStatus.STOPPED -> 0xFFF87171.toInt()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            baseContext.resources.displayMetrics
        ).toInt()

    private class HintCanvasView(context: Context) : View(context) {
        private var calibration = CalibrationProfile()
        private var move: MoveCandidate? = null
        private var debugEnabled = false
        private var debugCells: List<RecognitionDebugCell> = emptyList()

        private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x8038BDF8.toInt()
            strokeWidth = 3f
            pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
        }

        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x88F8FAFC.toInt()
            strokeWidth = 2f
        }

        private val arrowGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xAA22C55E.toInt()
            strokeWidth = 20f
            strokeCap = Paint.Cap.ROUND
        }

        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFF4ADE80.toInt()
            strokeWidth = 9f
            strokeCap = Paint.Cap.ROUND
        }

        private val arrowHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF4ADE80.toInt()
        }

        private val cellHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFFFDE047.toInt()
            strokeWidth = 6f
        }

        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xD90F172A.toInt()
        }

        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
        }

        private val debugTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }

        fun updateRenderData(
            calibration: CalibrationProfile,
            move: MoveCandidate?,
            debugEnabled: Boolean,
            debugCells: List<RecognitionDebugCell>
        ) {
            this.calibration = calibration
            this.move = move
            this.debugEnabled = debugEnabled
            this.debugCells = debugCells
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            // Граница откалиброванной области
            val tl = point(calibration.topLeft, w, h)
            val tr = point(calibration.topRight, w, h)
            val br = point(calibration.bottomRight, w, h)
            val bl = point(calibration.bottomLeft, w, h)

            val border = Path().apply {
                moveTo(tl.first, tl.second)
                lineTo(tr.first, tr.second)
                lineTo(br.first, br.second)
                lineTo(bl.first, bl.second)
                close()
            }
            canvas.drawPath(border, boardPaint)

            // Режим отладки: сетка, координаты, цвет и уверенность
            if (debugEnabled) {
                val rows = calibration.rows.coerceIn(5, 12)
                val cols = calibration.cols.coerceIn(5, 12)
                for (r in 0..rows) {
                    val v = r.toFloat() / rows
                    val left = bilinear(calibration, 0f, v, w, h)
                    val right = bilinear(calibration, 1f, v, w, h)
                    canvas.drawLine(left.first, left.second, right.first, right.second, gridPaint)
                }
                for (c in 0..cols) {
                    val u = c.toFloat() / cols
                    val top = bilinear(calibration, u, 0f, w, h)
                    val bot = bilinear(calibration, u, 1f, w, h)
                    canvas.drawLine(top.first, top.second, bot.first, bot.second, gridPaint)
                }

                for (cell in debugCells) {
                    val cx = cell.centerX
                    val cy = cell.centerY
                    val label = "${cell.color.shortCode}:${(cell.confidence * 100).toInt()}%"
                    canvas.drawRect(cx - 34f, cy - 22f, cx + 34f, cy + 20f, badgeBgPaint)
                    canvas.drawText(label, cx, cy + 4f, debugTextPaint)
                    canvas.drawText("${cell.row},${cell.col}", cx, cy + 22f, debugTextPaint)
                }
            }

            // Отрисовка лучшего хода (стрелка A -> B)
            val best = move ?: return
            val rows = calibration.rows.coerceIn(5, 12)
            val cols = calibration.cols.coerceIn(5, 12)
            val fromPt = bilinear(
                calibration,
                (best.from.col + 0.5f) / cols,
                (best.from.row + 0.5f) / rows,
                w,
                h
            )
            val toPt = bilinear(
                calibration,
                (best.to.col + 0.5f) / cols,
                (best.to.row + 0.5f) / rows,
                w,
                h
            )

            val cellHalf = min(
                hypot(tr.first - tl.first, tr.second - tl.second) / cols,
                hypot(bl.first - tl.first, bl.second - tl.second) / rows
            ) * 0.42f

            canvas.drawCircle(fromPt.first, fromPt.second, cellHalf, cellHighlightPaint)
            canvas.drawLine(fromPt.first, fromPt.second, toPt.first, toPt.second, arrowGlowPaint)
            canvas.drawLine(fromPt.first, fromPt.second, toPt.first, toPt.second, arrowPaint)

            // Наконечник стрелки
            val angle = atan2(toPt.second - fromPt.second, toPt.first - fromPt.first)
            val headLen = 30f
            val wing = 0.55f
            val p1x = toPt.first - headLen * cos(angle - wing)
            val p1y = toPt.second - headLen * sin(angle - wing)
            val p2x = toPt.first - headLen * cos(angle + wing)
            val p2y = toPt.second - headLen * sin(angle + wing)
            val headPath = Path().apply {
                moveTo(toPt.first, toPt.second)
                lineTo(p1x, p1y)
                lineTo(p2x, p2y)
                close()
            }
            canvas.drawPath(headPath, arrowHeadPaint)

            // Подпись уверенности хода
            val confPct = (best.confidence * 100).toInt()
            val badgeText = "Уверенность: $confPct% • ${best.reasonRu}"
            val textW = textPaint.measureText(badgeText)
            val bx = max(24f, min(w - textW - 44f, (fromPt.first + toPt.first) / 2f - textW / 2f))
            val by = max(90f, min(tl.second, toPt.second) - 38f)
            val rect = RectF(bx - 14f, by - 32f, bx + textW + 14f, by + 14f)
            canvas.drawRoundRect(rect, 14f, 14f, badgeBgPaint)
            canvas.drawText(badgeText, bx, by, textPaint)
        }

        private fun point(p: NormalizedPoint, w: Float, h: Float) = p.x * w to p.y * h

        private fun bilinear(
            calib: CalibrationProfile,
            u: Float,
            v: Float,
            w: Float,
            h: Float
        ): Pair<Float, Float> {
            val topX = calib.topLeft.x + (calib.topRight.x - calib.topLeft.x) * u
            val topY = calib.topLeft.y + (calib.topRight.y - calib.topLeft.y) * u
            val botX = calib.bottomLeft.x + (calib.bottomRight.x - calib.bottomLeft.x) * u
            val botY = calib.bottomLeft.y + (calib.bottomRight.y - calib.bottomLeft.y) * u
            return (topX + (botX - topX) * v) * w to (topY + (botY - topY) * v) * h
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private class CalibrationOverlayView(
        context: Context,
        initialProfile: CalibrationProfile,
        private val onSave: (CalibrationProfile) -> Unit,
        private val onCancel: () -> Unit
    ) : LinearLayout(context) {

        private var profile = initialProfile
        private var activeCorner = -1 // 0=TL, 1=TR, 2=BR, 3=BL

        private val shadePaint = Paint().apply {
            color = 0x66020617
            style = Paint.Style.FILL
        }
        private val quadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF38BDF8.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66FFFFFF
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF59E0B.toInt()
            style = Paint.Style.FILL
        }
        private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }

        init {
            setWillNotDraw(false)
            orientation = VERTICAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            setPadding(24, 24, 24, 64)

            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(24, 18, 24, 18)
                background = GradientDrawable().apply {
                    setColor(0xEE0F172A.toInt())
                    cornerRadius = 24f
                    setStroke(2, 0xFF38BDF8.toInt())
                }
            }

            val title = TextView(context).apply {
                text = context.getString(R.string.calib_title)
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            }
            val hint = TextView(context).apply {
                text = context.getString(R.string.calib_hint)
                setTextColor(0xFFCBD5E1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, 6, 0, 14)
            }

            val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            val saveBtn = Button(context).apply {
                text = context.getString(R.string.btn_save)
                setOnClickListener { onSave(profile) }
            }
            val resetBtn = Button(context).apply {
                text = context.getString(R.string.btn_reset)
                setOnClickListener {
                    profile = CalibrationProfile(
                        profileName = profile.profileName,
                        rows = profile.rows,
                        cols = profile.cols
                    )
                    invalidate()
                }
            }
            val cancelBtn = Button(context).apply {
                text = context.getString(R.string.btn_cancel)
                setOnClickListener { onCancel() }
            }

            btnRow.addView(saveBtn)
            btnRow.addView(resetBtn)
            btnRow.addView(cancelBtn)

            card.addView(title)
            card.addView(hint)
            card.addView(btnRow)
            addView(card)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            canvas.drawRect(0f, 0f, w, h, shadePaint)

            val corners = listOf(
                profile.topLeft,
                profile.topRight,
                profile.bottomRight,
                profile.bottomLeft
            ).map { it.x * w to it.y * h }

            val path = Path().apply {
                moveTo(corners[0].first, corners[0].second)
                lineTo(corners[1].first, corners[1].second)
                lineTo(corners[2].first, corners[2].second)
                lineTo(corners[3].first, corners[3].second)
                close()
            }
            canvas.drawPath(path, quadPaint)

            // Предпросмотр сетки
            for (r in 1 until profile.rows) {
                val v = r.toFloat() / profile.rows
                val lx = (profile.topLeft.x + (profile.bottomLeft.x - profile.topLeft.x) * v) * w
                val ly = (profile.topLeft.y + (profile.bottomLeft.y - profile.topLeft.y) * v) * h
                val rx = (profile.topRight.x + (profile.bottomRight.x - profile.topRight.x) * v) * w
                val ry = (profile.topRight.y + (profile.bottomRight.y - profile.topRight.y) * v) * h
                canvas.drawLine(lx, ly, rx, ry, gridPaint)
            }
            for (c in 1 until profile.cols) {
                val u = c.toFloat() / profile.cols
                val tx = (profile.topLeft.x + (profile.topRight.x - profile.topLeft.x) * u) * w
                val ty = (profile.topLeft.y + (profile.topRight.y - profile.topLeft.y) * u) * h
                val bx = (profile.bottomLeft.x + (profile.bottomRight.x - profile.bottomLeft.x) * u) * w
                val by = (profile.bottomLeft.y + (profile.bottomRight.y - profile.bottomLeft.y) * u) * h
                canvas.drawLine(tx, ty, bx, by, gridPaint)
            }

            for ((cx, cy) in corners) {
                canvas.drawCircle(cx, cy, 28f, handlePaint)
                canvas.drawCircle(cx, cy, 28f, handleStroke)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val x = event.x
            val y = event.y

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    val corners = listOf(
                        profile.topLeft,
                        profile.topRight,
                        profile.bottomRight,
                        profile.bottomLeft
                    )
                    var minDist = 110f
                    activeCorner = -1
                    corners.forEachIndexed { idx, pt ->
                        val d = hypot(x - pt.x * w, y - pt.y * h)
                        if (d < minDist) {
                            minDist = d
                            activeCorner = idx
                        }
                    }
                    return activeCorner != -1
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activeCorner == -1) return false
                    val nx = (x / w).coerceIn(0.02f, 0.98f)
                    val ny = (y / h).coerceIn(0.04f, 0.96f)
                    val pt = NormalizedPoint(nx, ny)
                    profile = when (activeCorner) {
                        0 -> profile.copy(topLeft = pt)
                        1 -> profile.copy(topRight = pt)
                        2 -> profile.copy(bottomRight = pt)
                        3 -> profile.copy(bottomLeft = pt)
                        else -> profile
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activeCorner = -1
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
