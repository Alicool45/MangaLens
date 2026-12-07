package com.livetranslate.mangalens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var status: TextView
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var spinner: Spinner
    private val main = Handler(Looper.getMainLooper())
    private var askedNotify = false

    private val langs = listOf(
        "English" to TranslateLanguage.ENGLISH,
        "العربية (Arabic)" to TranslateLanguage.ARABIC,
        "Español" to TranslateLanguage.SPANISH,
        "Français" to TranslateLanguage.FRENCH,
        "Português" to TranslateLanguage.PORTUGUESE,
        "Deutsch" to TranslateLanguage.GERMAN,
        "Bahasa Indonesia" to TranslateLanguage.INDONESIAN,
        "Русский" to TranslateLanguage.RUSSIAN,
        "Türkçe" to TranslateLanguage.TURKISH,
        "हिन्दी (Hindi)" to TranslateLanguage.HINDI,
        "اردو (Urdu)" to TranslateLanguage.URDU,
        "Tagalog" to TranslateLanguage.TAGALOG
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val d = resources.displayMetrics.density

        fun label(t: String, size: Float, bold: Boolean = false) = TextView(this).apply {
            text = t
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * d).toInt())
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (48 * d).toInt(), (24 * d).toInt(), (32 * d).toInt())
        }
        root.addView(label("Manga Lens", 30f, true))
        root.addView(label("Translates the Japanese in manga on your screen, in any app or browser, even when the text is part of the picture.", 16f))
        root.addView(label("Translate into", 14f, true))

        spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, langs.map { it.first })
        val saved = prefs.getString("target", TranslateLanguage.ENGLISH)
        spinner.setSelection(langs.indexOfFirst { it.second == saved }.coerceAtLeast(0))
        root.addView(spinner)

        startBtn = Button(this).apply { text = "Start the bubble"; setOnClickListener { start() } }
        stopBtn = Button(this).apply {
            text = "Stop"
            setOnClickListener {
                stopService(Intent(this@MainActivity, TranslateService::class.java))
                main.postDelayed({ refresh() }, 400)
            }
        }
        root.addView(startBtn)
        root.addView(stopBtn)

        status = label("", 15f)
        status.setPadding(0, (12 * d).toInt(), 0, (20 * d).toInt())
        root.addView(status)

        root.addView(label("How to use", 18f, true))
        root.addView(
            label(
                "• Open your manga and tap the bubble: the Japanese on screen is replaced with your language.\n" +
                    "• Tap the bubble again to hide the translations.\n" +
                    "• Hold the bubble to turn on auto mode: it re-translates every time you scroll and stop. Hold again to turn it off.\n" +
                    "• Drag the bubble anywhere. Turn it off from the notification or the Stop button.\n" +
                    "• When Android asks what to share, choose the entire screen.",
                15f
            )
        )
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        status.text = when {
            TranslateService.running -> "Running. Open your manga and tap the bubble."
            !Settings.canDrawOverlays(this) -> "Tap Start to set up. It takes two permissions, one time."
            else -> "Ready. Tap Start."
        }
        stopBtn.isEnabled = TranslateService.running
    }

    private fun start() {
        val target = langs[spinner.selectedItemPosition].second
        prefs.edit().putString("target", target).apply()

        if (!Settings.canDrawOverlays(this)) {
            status.text = "Step 1: turn on \"Allow display over other apps\" for Manga Lens, then come back and tap Start again."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedNotify &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotify = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            return
        }
        // A running bubble keeps its old language, so restart it.
        if (TranslateService.running) stopService(Intent(this, TranslateService::class.java))

        status.text = "Getting the translation pack ready (about 30 MB, only the first time)…"
        startBtn.isEnabled = false
        val tr = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.JAPANESE)
                .setTargetLanguage(target)
                .build()
        )
        tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                tr.close()
                startBtn.isEnabled = true
                askCapture()
            }
            .addOnFailureListener { e ->
                tr.close()
                startBtn.isEnabled = true
                status.text = "Couldn't download the translation pack. Check your internet and tap Start again. (${e.message})"
            }
    }

    private fun askCapture() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        status.text = "Step 2: allow screen capture. Choose the entire screen."
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            status.text = "Screen capture wasn't allowed, so the bubble can't read the manga. Tap Start to try again."
            return
        }
        val svc = Intent(this, TranslateService::class.java)
            .putExtra(TranslateService.EXTRA_CODE, resultCode)
            .putExtra(TranslateService.EXTRA_DATA, data)
        startForegroundService(svc)
        status.text = "Running. Open your manga and tap the bubble."
        stopBtn.isEnabled = true
        main.postDelayed({ moveTaskToBack(true) }, 700)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY) start()
    }

    companion object {
        private const val REQ_CAPTURE = 9
        private const val REQ_NOTIFY = 7
    }
}
