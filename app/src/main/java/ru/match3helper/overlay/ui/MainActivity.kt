package ru.match3helper.overlay.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import ru.match3helper.overlay.R
import ru.match3helper.overlay.automation.GestureAccessibilityService
import ru.match3helper.overlay.data.LocaleHelper
import ru.match3helper.overlay.data.SettingsRepository
import ru.match3helper.overlay.model.AppSettings
import ru.match3helper.overlay.model.CalibrationProfile
import ru.match3helper.overlay.model.ColorPalettePreset
import ru.match3helper.overlay.model.NormalizedPoint
import ru.match3helper.overlay.model.OperationMode
import ru.match3helper.overlay.model.TileColor
import ru.match3helper.overlay.service.Match3ForegroundService
import ru.match3helper.overlay.solver.Match3Solver
import ru.match3helper.overlay.ui.theme.Match3HelperTheme
import ru.match3helper.overlay.vision.BoardRecognizer
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private lateinit var settingsRepo: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsRepo = SettingsRepository(applicationContext)

        setContent {
            val settings by settingsRepo.settingsFlow.collectAsState(initial = AppSettings())
            val localizedContext = remember(settings.languageCode) {
                LocaleHelper.wrapContext(this, settings.languageCode)
            }

            CompositionLocalProvider(LocalContext provides localizedContext) {
                Match3HelperTheme {
                    MainScreen(
                        activity = this,
                        settingsRepo = settingsRepo,
                        settings = settings
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(
    activity: Activity,
    settingsRepo: SettingsRepository,
    settings: AppSettings
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isRunning by Match3ForegroundService.serviceRunning.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }

    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(activity)) }
    var hasAccessibility by remember { mutableStateOf(GestureAccessibilityService.isEnabled(activity)) }
    var hasNotifications by remember { mutableStateOf(checkNotificationPermission(activity)) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlay = Settings.canDrawOverlays(activity)
                hasAccessibility = GestureAccessibilityService.isEnabled(activity)
                hasNotifications = checkNotificationPermission(activity)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifications = granted
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            Match3ForegroundService.startWithProjection(activity, result.resultCode, result.data!!)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(ctx.getString(R.string.app_name), fontWeight = FontWeight.Bold)
                        Text(
                            text = if (isRunning) "Сервис активен" else "Локальный анализ • без сети",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Shield, contentDescription = null) },
                    label = { Text("Управление") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                    label = { Text(ctx.getString(R.string.calib_test_title).substringBefore(" (")) }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(ctx.getString(R.string.btn_settings)) }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> DashboardTab(
                    ctx = ctx,
                    settings = settings,
                    isRunning = isRunning,
                    hasOverlay = hasOverlay,
                    hasAccessibility = hasAccessibility,
                    hasNotifications = hasNotifications,
                    onGrantOverlay = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${activity.packageName}")
                        )
                        activity.startActivity(intent)
                    },
                    onGrantAccessibility = {
                        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onGrantNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onSelectMode = { mode ->
                        scope.launch {
                            settingsRepo.updateSettings { it.copy(operationMode = mode) }
                        }
                    },
                    onLaunchOverlay = {
                        if (!Settings.canDrawOverlays(activity)) {
                            Toast.makeText(
                                ctx,
                                ctx.getString(R.string.err_no_overlay_perm),
                                Toast.LENGTH_LONG
                            ).show()
                            return@DashboardTab
                        }
                        val mgr = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                            as MediaProjectionManager
                        projectionLauncher.launch(mgr.createScreenCaptureIntent())
                    },
                    onStopOverlay = {
                        Match3ForegroundService.stop(activity)
                    }
                )
                1 -> CalibrationTestTab(ctx = ctx, settings = settings)
                2 -> SettingsTab(
                    ctx = ctx,
                    settings = settings,
                    onUpdate = { update ->
                        scope.launch { settingsRepo.updateSettings(update) }
                    }
                )
            }
        }
    }
}

@Composable
private fun DashboardTab(
    ctx: Context,
    settings: AppSettings,
    isRunning: Boolean,
    hasOverlay: Boolean,
    hasAccessibility: Boolean,
    hasNotifications: Boolean,
    onGrantOverlay: () -> Unit,
    onGrantAccessibility: () -> Unit,
    onGrantNotifications: () -> Unit,
    onSelectMode: (OperationMode) -> Unit,
    onLaunchOverlay: () -> Unit,
    onStopOverlay: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Главная кнопка запуска / остановки
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isRunning) "Оверлей запущен поверх системы" else "Готово к запуску поверх браузера",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Text(
                    text = "1. Выдайте разрешения ниже.\n2. Нажмите «${ctx.getString(R.string.btn_launch_overlay)}».\n3. Переключитесь в браузер с игрой и нажмите «${ctx.getString(R.string.btn_calibrate)}».",
                    fontSize = 13.sp,
                    color = Color(0xFFCBD5E1)
                )
                if (!isRunning) {
                    Button(
                        onClick = onLaunchOverlay,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A))
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(ctx.getString(R.string.btn_launch_overlay))
                    }
                } else {
                    Button(
                        onClick = onStopOverlay,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(ctx.getString(R.string.btn_stop))
                    }
                }
            }
        }

        // Режим работы
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(ctx.getString(R.string.mode_title), fontWeight = FontWeight.Bold, fontSize = 15.sp)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = settings.operationMode == OperationMode.HINTS_ONLY,
                        onClick = { onSelectMode(OperationMode.HINTS_ONLY) }
                    )
                    Text(ctx.getString(R.string.mode_hints_only), fontSize = 14.sp)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = settings.operationMode == OperationMode.AUTO_PLAY,
                        onClick = { onSelectMode(OperationMode.AUTO_PLAY) }
                    )
                    Text(ctx.getString(R.string.mode_auto_play), fontSize = 14.sp)
                }

                if (settings.operationMode == OperationMode.AUTO_PLAY) {
                    Text(
                        text = ctx.getString(R.string.mode_auto_warning),
                        fontSize = 12.sp,
                        color = Color(0xFFFBBF24)
                    )
                }
            }
        }

        Text(ctx.getString(R.string.perm_section_title), fontWeight = FontWeight.Bold, fontSize = 15.sp)

        PermissionCard(
            title = ctx.getString(R.string.perm_overlay_title),
            description = ctx.getString(R.string.perm_overlay_desc),
            granted = hasOverlay,
            statusLabel = if (hasOverlay) ctx.getString(R.string.perm_granted) else ctx.getString(R.string.perm_missing),
            buttonLabel = ctx.getString(R.string.btn_grant),
            onAction = onGrantOverlay
        )

        PermissionCard(
            title = ctx.getString(R.string.perm_capture_title),
            description = ctx.getString(R.string.perm_capture_desc),
            granted = true,
            statusLabel = ctx.getString(R.string.perm_session_required),
            buttonLabel = null,
            onAction = {}
        )

        PermissionCard(
            title = ctx.getString(R.string.perm_accessibility_title),
            description = ctx.getString(R.string.perm_accessibility_desc),
            granted = hasAccessibility,
            statusLabel = if (hasAccessibility) ctx.getString(R.string.perm_granted) else ctx.getString(R.string.perm_missing),
            buttonLabel = ctx.getString(R.string.btn_grant),
            onAction = onGrantAccessibility
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionCard(
                title = ctx.getString(R.string.perm_notifications_title),
                description = ctx.getString(R.string.perm_notifications_desc),
                granted = hasNotifications,
                statusLabel = if (hasNotifications) ctx.getString(R.string.perm_granted) else ctx.getString(R.string.perm_missing),
                buttonLabel = ctx.getString(R.string.btn_grant),
                onAction = onGrantNotifications
            )
        }

        // Дисклеймер
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF172554)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                text = ctx.getString(R.string.disclaimer_text),
                modifier = Modifier.padding(14.dp),
                fontSize = 12.sp,
                color = Color(0xFFBFDBFE)
            )
        }
    }
}

@Composable
private fun PermissionCard(
    title: String,
    description: String,
    granted: Boolean,
    statusLabel: String,
    buttonLabel: String?,
    onAction: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (granted) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(
                    text = statusLabel,
                    fontSize = 11.sp,
                    color = if (granted) Color(0xFF4ADE80) else Color(0xFFFBBF24)
                )
            }
            Text(description, fontSize = 12.sp, color = Color(0xFFCBD5E1))
            if (!granted && buttonLabel != null) {
                OutlinedButton(onClick = onAction) {
                    Text(buttonLabel)
                }
            }
        }
    }
}

@Composable
private fun CalibrationTestTab(ctx: Context, settings: AppSettings) {
    var testSummary by remember { mutableStateOf("Нажмите кнопку ниже для самопроверки распознавания и солвера на синтетической доске 8×8.") }
    var previewGrid by remember { mutableStateOf<List<List<TileColor>>>(emptyList()) }
    var bestMoveText by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(ctx.getString(R.string.calib_test_title), fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Button(
            onClick = {
                val sampleColors = arrayOf(
                    arrayOf(TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE, TileColor.RED, TileColor.BLUE),
                    arrayOf(TileColor.BLUE, TileColor.RED, TileColor.RED, TileColor.BLUE, TileColor.GREEN, TileColor.YELLOW, TileColor.PURPLE, TileColor.ORANGE),
                    arrayOf(TileColor.GREEN, TileColor.YELLOW, TileColor.BLUE, TileColor.RED, TileColor.ORANGE, TileColor.PURPLE, TileColor.GREEN, TileColor.YELLOW),
                    arrayOf(TileColor.PURPLE, TileColor.ORANGE, TileColor.GREEN, TileColor.YELLOW, TileColor.RED, TileColor.BLUE, TileColor.YELLOW, TileColor.GREEN),
                    arrayOf(TileColor.YELLOW, TileColor.GREEN, TileColor.PURPLE, TileColor.ORANGE, TileColor.BLUE, TileColor.RED, TileColor.ORANGE, TileColor.PURPLE),
                    arrayOf(TileColor.ORANGE, TileColor.PURPLE, TileColor.YELLOW, TileColor.GREEN, TileColor.BLUE, TileColor.YELLOW, TileColor.RED, TileColor.BLUE),
                    arrayOf(TileColor.RED, TileColor.BLUE, TileColor.ORANGE, TileColor.PURPLE, TileColor.GREEN, TileColor.ORANGE, TileColor.BLUE, TileColor.RED),
                    arrayOf(TileColor.BLUE, TileColor.GREEN, TileColor.RED, TileColor.YELLOW, TileColor.PURPLE, TileColor.GREEN, TileColor.YELLOW, TileColor.ORANGE)
                )

                val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val paint = Paint()
                val cellSize = 50f
                for (r in 0 until 8) {
                    for (c in 0 until 8) {
                        paint.color = sampleColors[r][c].argb
                        canvas.drawRect(c * cellSize + 3f, r * cellSize + 3f, (c + 1) * cellSize - 3f, (r + 1) * cellSize - 3f, paint)
                    }
                }

                val recognizer = BoardRecognizer()
                val calib = CalibrationProfile(
                    topLeft = NormalizedPoint(0f, 0f),
                    topRight = NormalizedPoint(1f, 0f),
                    bottomRight = NormalizedPoint(1f, 1f),
                    bottomLeft = NormalizedPoint(0f, 1f),
                    rows = 8,
                    cols = 8
                )
                val rec = recognizer.recognizeBitmap(bmp, calib, settings.palettePreset, settings.confidenceThreshold)
                bmp.recycle()

                val solver = Match3Solver()
                val solved = solver.findBestMoves(rec.board, settings.maxSearchDepth, settings.searchTimeoutMs)

                previewGrid = rec.board.cells.map { row -> row.map { it.color } }
                testSummary = "Распознано за ${rec.processingTimeMs} мс • Средняя уверенность: ${(rec.averageConfidence * 100).roundToInt()}% • Солвер: ${solved.elapsedMs} мс (${solved.evaluatedCount} ходов)"
                bestMoveText = solved.bestMove?.let {
                    "Лучший ход: (${it.from.row},${it.from.col}) → (${it.to.row},${it.to.col}) • ${it.reasonRu}"
                } ?: ctx.getString(R.string.err_no_moves)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(ctx.getString(R.string.calib_test_btn))
        }

        Text(testSummary, fontSize = 13.sp, color = Color(0xFFCBD5E1))
        bestMoveText?.let {
            Text(it, fontWeight = FontWeight.Bold, color = Color(0xFF4ADE80), fontSize = 14.sp)
        }

        if (previewGrid.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F172A), RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                previewGrid.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        row.forEach { tileColor ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(tileColor.argb)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(tileColor.shortCode, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    ctx: Context,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(ctx.getString(R.string.settings_title), fontWeight = FontWeight.Bold, fontSize = 17.sp)

        // Язык
        Text(ctx.getString(R.string.settings_language), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.languageCode == "ru",
                onClick = { onUpdate { it.copy(languageCode = "ru") } },
                label = { Text(ctx.getString(R.string.lang_ru)) }
            )
            FilterChip(
                selected = settings.languageCode == "en",
                onClick = { onUpdate { it.copy(languageCode = "en") } },
                label = { Text(ctx.getString(R.string.lang_en)) }
            )
        }

        // Профиль браузера/игры
        OutlinedTextField(
            value = settings.activeProfileName,
            onValueChange = { text -> onUpdate { it.copy(activeProfileName = text.ifBlank { "default_browser" }) } },
            label = { Text(ctx.getString(R.string.settings_profile_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // Сетка Rows / Cols
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StepperControl(
                label = "${ctx.getString(R.string.settings_rows)}: ${settings.rows}",
                onMinus = { onUpdate { it.copy(rows = (it.rows - 1).coerceAtLeast(5)) } },
                onPlus = { onUpdate { it.copy(rows = (it.rows + 1).coerceAtMost(12)) } },
                modifier = Modifier.weight(1f)
            )
            StepperControl(
                label = "${ctx.getString(R.string.settings_cols)}: ${settings.cols}",
                onMinus = { onUpdate { it.copy(cols = (it.cols - 1).coerceAtLeast(5)) } },
                onPlus = { onUpdate { it.copy(cols = (it.cols + 1).coerceAtMost(12)) } },
                modifier = Modifier.weight(1f)
            )
        }

        // Палитра цветов
        Text(ctx.getString(R.string.settings_palette), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                ColorPalettePreset.STANDARD to ctx.getString(R.string.palette_standard),
                ColorPalettePreset.PASTEL to ctx.getString(R.string.palette_pastel),
                ColorPalettePreset.SATURATED to ctx.getString(R.string.palette_saturated)
            ).forEach { (preset, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = settings.palettePreset == preset,
                        onClick = { onUpdate { it.copy(palettePreset = preset) } }
                    )
                    Text(label, fontSize = 13.sp)
                }
            }
        }

        // Порог уверенности
        SliderSetting(
            label = "${ctx.getString(R.string.settings_confidence_threshold)}: ${(settings.confidenceThreshold * 100).roundToInt()}%",
            value = settings.confidenceThreshold,
            range = 0.40f..0.90f,
            onValueChange = { v -> onUpdate { it.copy(confidenceThreshold = v) } }
        )

        // Задержка анимации
        SliderSetting(
            label = "${ctx.getString(R.string.settings_animation_delay)}: ${settings.animationDelayMs} мс",
            value = settings.animationDelayMs.toFloat(),
            range = 400f..2500f,
            onValueChange = { v -> onUpdate { it.copy(animationDelayMs = v.toLong()) } }
        )

        // Длительность свайпа
        SliderSetting(
            label = "${ctx.getString(R.string.settings_swipe_duration)}: ${settings.swipeDurationMs} мс",
            value = settings.swipeDurationMs.toFloat(),
            range = 100f..600f,
            onValueChange = { v -> onUpdate { it.copy(swipeDurationMs = v.toLong()) } }
        )

        // Глубина поиска и лимит времени
        SliderSetting(
            label = "${ctx.getString(R.string.settings_search_depth)}: ${settings.maxSearchDepth}",
            value = settings.maxSearchDepth.toFloat(),
            range = 1f..3f,
            steps = 1,
            onValueChange = { v -> onUpdate { it.copy(maxSearchDepth = v.roundToInt()) } }
        )

        SliderSetting(
            label = "${ctx.getString(R.string.settings_search_timeout)}: ${settings.searchTimeoutMs} мс",
            value = settings.searchTimeoutMs.toFloat(),
            range = 300f..800f,
            onValueChange = { v -> onUpdate { it.copy(searchTimeoutMs = v.toLong()) } }
        )
    }
}

@Composable
private fun StepperControl(
    label: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onMinus) { Text("−") }
                OutlinedButton(onClick = onPlus) { Text("+") }
            }
        }
    }
}

@Composable
private fun SliderSetting(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    Column {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps
        )
    }
}

private fun checkNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}
