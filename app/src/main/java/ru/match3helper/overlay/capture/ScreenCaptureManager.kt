package ru.match3helper.overlay.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ScreenCaptureManager(
    private val context: Context,
    private val onProjectionStopped: () -> Unit
) {
    private val projectionManager =
        context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    @Volatile
    private var currentWidth: Int = 0

    @Volatile
    private var currentHeight: Int = 0

    @Volatile
    private var currentDpi: Int = 0

    @Volatile
    var isActive: Boolean = false
        private set

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stop()
            onProjectionStopped()
        }
    }

    fun start(resultCode: Int, resultData: Intent): Boolean {
        stop()
        val projection = projectionManager.getMediaProjection(resultCode, resultData) ?: return false
        mediaProjection = projection

        val thread = HandlerThread("Match3ScreenCapture").also { it.start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        projection.registerCallback(projectionCallback, handler)
        setupVirtualDisplay(projection, handler)
        isActive = true
        return true
    }

    private fun setupVirtualDisplay(projection: MediaProjection, handler: Handler) {
        val (w, h, dpi) = readScreenMetrics()
        currentWidth = w
        currentHeight = h
        currentDpi = dpi

        imageReader?.close()
        virtualDisplay?.release()

        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "Match3HelperVirtualDisplay",
            w,
            h,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    /**
     * Захватывает текущий кадр в память без сохранения на диск.
     * При смене ориентации или DPI автоматически пересоздаёт VirtualDisplay.
     */
    suspend fun captureLatestFrame(): Bitmap? = withContext(Dispatchers.Default) {
        val projection = mediaProjection ?: return@withContext null
        val handler = captureHandler ?: return@withContext null

        val (w, h, dpi) = readScreenMetrics()
        if (w != currentWidth || h != currentHeight || dpi != currentDpi) {
            setupVirtualDisplay(projection, handler)
        }

        val reader = imageReader ?: return@withContext null
        val image = reader.acquireLatestImage() ?: return@withContext null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * w
            val paddedWidth = w + rowPadding / pixelStride

            val fullBitmap = Bitmap.createBitmap(paddedWidth, h, Bitmap.Config.ARGB_8888)
            fullBitmap.copyPixelsFromBuffer(buffer)

            return@withContext if (paddedWidth == w) {
                fullBitmap
            } else {
                val cropped = Bitmap.createBitmap(fullBitmap, 0, 0, w, h)
                fullBitmap.recycle()
                cropped
            }
        } finally {
            image.close()
        }
    }

    fun getScreenSize(): Pair<Int, Int> {
        val (w, h, _) = readScreenMetrics()
        return w to h
    }

    @Suppress("DEPRECATION")
    private fun readScreenMetrics(): Triple<Int, Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val dpi = context.resources.displayMetrics.densityDpi
            Triple(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), dpi)
        } else {
            val dm = DisplayMetrics()
            windowManager.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels.coerceAtLeast(1), dm.heightPixels.coerceAtLeast(1), dm.densityDpi)
        }
    }

    fun stop() {
        isActive = false
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { mediaProjection?.stop() }
        runCatching { captureThread?.quitSafely() }

        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        captureThread = null
        captureHandler = null
    }
}
