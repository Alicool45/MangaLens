package com.livetranslate.mangalens

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Runs while the bubble is on screen.
 * Tap: screenshot -> read Japanese (on the phone) -> translate (on the phone) -> draw over the manga.
 * Auto mode: watches for scrolling, clears old boxes, re-translates once the page stops moving.
 */
class TranslateService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.livetranslate.mangalens.STOP"
        private const val CHANNEL = "mangalens"
        private const val GX = 24
        private const val GY = 48
        @Volatile var running = false
    }

    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var bgThread: HandlerThread? = null
    private lateinit var bg: Handler

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val lock = Any()
    private var latest: Image? = null
    private var screenW = 0
    private var screenH = 0

    private var overlay: OverlayView? = null
    private var bubble: BubbleView? = null

    private var recognizer: TextRecognizer? = null
    private var translator: Translator? = null
    private val cache = HashMap<String, String>()

    private var busy = false
    private var hasResult = false
    private var auto = false
    private var reference: IntArray? = null
    private var lastSig: IntArray? = null
    private var stableSince = 0L
    private var needsTranslate = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        // Android 14+ requires the foreground notification before screen capture starts.
        startInForeground()
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            setUp(code, data)
        } catch (e: Exception) {
            toast("Couldn't start screen capture: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Manga Lens", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TranslateService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Manga Lens is on")
            .setContentText("Tap the bubble to translate. Hold it for auto mode.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    @SuppressLint("WrongConstant")
    private fun setUp(code: Int, data: Intent) {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val thread = HandlerThread("capture").also { it.start() }
        bgThread = thread
        bg = Handler(thread.looper)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("permission was not granted")
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)

        val r = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 3)
        reader = r
        r.setOnImageAvailableListener({ rd ->
            val img = try { rd.acquireLatestImage() } catch (e: Exception) { null }
            if (img != null) synchronized(lock) {
                latest?.close()
                latest = img
            }
        }, bg)
        display = p.createVirtualDisplay(
            "MangaLens", screenW, screenH, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, bg
        )

        recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        val target = getSharedPreferences("prefs", MODE_PRIVATE)
            .getString("target", TranslateLanguage.ENGLISH) ?: TranslateLanguage.ENGLISH
        translator = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.JAPANESE)
                .setTargetLanguage(target)
                .build()
        )
        addViews()
        running = true
    }

    private fun addViews() {
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val density = resources.displayMetrics.density

        val ov = OverlayView(this)
        val op = WindowManager.LayoutParams(
            screenW, screenH, type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        op.gravity = Gravity.TOP or Gravity.START
        op.x = 0
        op.y = 0
        // Android 12+ blocks scrolling through overlays that are more than 80% opaque.
        if (Build.VERSION.SDK_INT >= 31) op.alpha = 0.8f
        if (Build.VERSION.SDK_INT >= 28) {
            op.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) op.fitInsetsTypes = 0
        wm.addView(ov, op)
        overlay = ov

        val size = (60 * density).toInt()
        val bp = WindowManager.LayoutParams(
            size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        bp.gravity = Gravity.TOP or Gravity.START
        bp.x = screenW - size - (8 * density).toInt()
        bp.y = (screenH * 0.38f).toInt()
        val b = BubbleView(this)
        b.listener = object : BubbleView.Listener {
            override fun onTap() = onBubbleTap()
            override fun onLongPress() = toggleAuto()
            override fun onDrag(dx: Int, dy: Int) {
                bp.x = (bp.x + dx).coerceIn(0, screenW - size)
                bp.y = (bp.y + dy).coerceIn(0, screenH - size)
                wm.updateViewLayout(b, bp)
            }
        }
        wm.addView(b, bp)
        bubble = b
    }

    // ---- bubble actions ----

    private fun onBubbleTap() {
        if (busy) return
        if (hasResult && overlay?.hasItems() == true) {
            clearResults()
            if (auto) {
                auto = false
                bubble?.setAuto(false)
                main.removeCallbacks(autoTick)
                toast("Auto mode off")
            }
            return
        }
        translateNow()
    }

    private fun toggleAuto() {
        auto = !auto
        bubble?.setAuto(auto)
        main.removeCallbacks(autoTick)
        if (auto) {
            toast("Auto mode on: it re-translates each time you scroll and stop")
            needsTranslate = true
            lastSig = null
            main.post(autoTick)
        } else {
            toast("Auto mode off")
        }
    }

    private fun clearResults() {
        overlay?.setItems(emptyList())
        hasResult = false
        reference = null
        bubble?.setState(BubbleView.IDLE)
    }

    /** Checks the screen a few times a second while auto mode is on. */
    private val autoTick = object : Runnable {
        override fun run() {
            if (!auto) return
            if (!busy) {
                val sig = signature()
                val now = SystemClock.uptimeMillis()
                if (sig != null) {
                    val ref = reference
                    if (hasResult && ref != null) {
                        if (diff(sig, ref) > 6f) {
                            // The page moved: old boxes are in the wrong place now.
                            clearResults()
                            needsTranslate = true
                            lastSig = sig
                            stableSince = now
                        }
                    } else if (needsTranslate) {
                        val last = lastSig
                        if (last == null || diff(sig, last) > 2f) {
                            lastSig = sig
                            stableSince = now
                        } else if (now - stableSince >= 700) {
                            needsTranslate = false
                            translateNow()
                        }
                    }
                }
            }
            main.postDelayed(this, 300)
        }
    }

    // ---- the translate pipeline ----

    private fun translateNow() {
        if (busy) return
        busy = true
        bubble?.setState(BubbleView.BUSY)
        val hadBoxes = overlay?.hasItems() == true
        overlay?.setItems(emptyList())
        hasResult = false
        reference = null
        // Let the screen redraw without our boxes before taking the picture.
        main.postDelayed({
            bg.post {
                val bmp = try { grabBitmap() } catch (e: Exception) { null }
                main.post {
                    if (bmp == null) finishWith(emptyList(), "Nothing on screen yet, try again")
                    else recognize(bmp)
                }
            }
        }, if (hadBoxes) 300L else 80L)
    }

    private fun recognize(bmp: Bitmap) {
        val rec = recognizer ?: return finishWith(emptyList(), null)
        rec.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                val groups = TextGrouper.group(text)
                if (groups.isEmpty()) {
                    finishWith(emptyList(), "No Japanese text found on screen")
                    return@addOnSuccessListener
                }
                val tasks = groups.map { translate(it.text) }
                Tasks.whenAllComplete(tasks).addOnCompleteListener {
                    val items = groups.mapIndexedNotNull { i, g ->
                        val t = tasks[i]
                        if (t.isSuccessful) OverlayView.Item(g.box, t.result ?: "") else null
                    }
                    finishWith(items, if (items.isEmpty()) "Translation failed, try again" else null)
                }
            }
            .addOnFailureListener { finishWith(emptyList(), "Couldn't read the screen") }
            .addOnCompleteListener { bmp.recycle() }
    }

    private fun translate(s: String): Task<String> {
        cache[s]?.let { return Tasks.forResult(it) }
        val tr = translator ?: return Tasks.forException(IllegalStateException("not ready"))
        return tr.translate(s).addOnSuccessListener { cache[s] = it }
    }

    private fun finishWith(items: List<OverlayView.Item>, message: String?) {
        busy = false
        overlay?.setItems(items)
        hasResult = true
        bubble?.setState(if (items.isNotEmpty()) BubbleView.SHOWING else BubbleView.IDLE)
        if (message != null && !auto) toast(message)
        // Remember what the screen looks like with our boxes on it, to spot scrolling.
        main.postDelayed({ if (hasResult && !busy) reference = signature() }, 500)
    }

    // ---- reading the screen ----

    private fun grabBitmap(): Bitmap? {
        synchronized(lock) {
        val img = latest ?: return null
        val plane = img.planes[0]
        val src = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val w = img.width
        val h = img.height
        val row = ByteArray(w * 4)
        val out = ByteBuffer.allocateDirect(w * h * 4)
        for (y in 0 until h) {
            if (pixelStride == 4) {
                src.position(y * rowStride)
                src.get(row, 0, w * 4)
            } else {
                for (x in 0 until w) for (c in 0 until 4) row[x * 4 + c] = src.get(y * rowStride + x * pixelStride + c)
            }
            out.put(row)
        }
        src.rewind()
        out.rewind()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(out)
        return bmp
        }
    }

    /** A tiny grayscale thumbnail of the page (ignoring the status and nav bars). */
    private fun signature(): IntArray? {
        synchronized(lock) {
        val img = latest ?: return null
        val plane = img.planes[0]
        val b = plane.buffer
        val rs = plane.rowStride
        val ps = plane.pixelStride
        val w = img.width
        val h = img.height
        val top = (h * 0.07f).toInt()
        val bottom = (h * 0.95f).toInt()
        val out = IntArray(GX * GY)
        for (gy in 0 until GY) {
            for (gx in 0 until GX) {
                val x = ((gx + 0.5f) * w / GX).toInt()
                val y = (top + (gy + 0.5f) * (bottom - top) / GY).toInt()
                val i = y * rs + x * ps
                out[gy * GX + gx] = (b.get(i).toInt() and 255) + (b.get(i + 1).toInt() and 255) + (b.get(i + 2).toInt() and 255)
            }
        }
        return out
        }
    }

    private fun diff(a: IntArray, b: IntArray): Float {
        var s = 0L
        for (i in a.indices) s += abs(a[i] - b[i])
        return s.toFloat() / a.size / 3f
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        running = false
        auto = false
        main.removeCallbacksAndMessages(null)
        if (::wm.isInitialized) {
            overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
            bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        }
        overlay = null
        bubble = null
        display?.release()
        display = null
        val p = projection
        projection = null
        try { p?.stop() } catch (_: Exception) {}
        synchronized(lock) {
            latest?.close()
            latest = null
            reader?.close()
            reader = null
        }
        recognizer?.close()
        translator?.close()
        bgThread?.quitSafely()
        super.onDestroy()
    }
}
