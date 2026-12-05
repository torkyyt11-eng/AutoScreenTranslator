package com.example.autoscreentranslator

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale

class ScreenTranslatorService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayTextView: TextView
    private lateinit var controlBarView: LinearLayout
    private lateinit var tvLangBadge: TextView

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val handler = Handler(Looper.getMainLooper())
    private var isProcessing = false
    private var isOverlayHiddenByUser = false
    private var lastDetectedText = ""

    private var sourceLangCode = "AUTO"
    private var targetLangCode = TranslateLanguage.ARABIC
    private var autoDetectEnabled = true

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val languageIdentifier = LanguageIdentification.getClient()
    private var activeTranslator: Translator? = null
    private var activeTranslatorPair: Pair<String, String>? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        setupOverlayViews()
    }

    private fun startForegroundNotification() {
        val channelId = "screen_translator_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "خدمة الترجمة التلقائية",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("مترجم الشاشة الفوري نشط")
            .setContentText("اضغط لإيقاف الخدمة أو استخدم زر الإيقاف العائم")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .build()

        startForeground(1, notification)
    }

    private fun setupOverlayViews() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // شريط تحكم عائم صغير قابل للسحب مع زر إخفاء وزر إيقاف فوري
        controlBarView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E61A1A1A"))
                cornerRadius = 40f
                setStroke(2, Color.parseColor("#3B82F6"))
            }
        }

        tvLangBadge = TextView(this).apply {
            text = "AUTO → AR"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 12f
            setPadding(8, 0, 14, 0)
        }

        val btnToggle = Button(this).apply {
            text = "إخفاء"
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2563EB"))
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(16, 8, 16, 8)
            setOnClickListener {
                isOverlayHiddenByUser = !isOverlayHiddenByUser
                text = if (isOverlayHiddenByUser) "إظهار" else "إخفاء"
                if (isOverlayHiddenByUser) {
                    overlayTextView.visibility = View.GONE
                } else if (overlayTextView.text.isNotBlank()) {
                    overlayTextView.visibility = View.VISIBLE
                }
            }
        }

        val btnStopOverlay = Button(this).apply {
            text = "إيقاف"
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#DC2626"))
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(16, 8, 16, 8)
            setOnClickListener {
                stopSelf()
            }
        }

        controlBarView.addView(tvLangBadge)
        controlBarView.addView(btnToggle)
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(10, 1)
        }
        controlBarView.addView(spacer)
        controlBarView.addView(btnStopOverlay)

        val controlParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f

        controlBarView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = controlParams.x
                    initialY = controlParams.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (Math.abs(dx) > 8 || Math.abs(dy) > 8) {
                        controlParams.x = initialX + dx
                        controlParams.y = initialY + dy
                        windowManager.updateViewLayout(controlBarView, controlParams)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }

        windowManager.addView(controlBarView, controlParams)

        // صندوق عرض الترجمة في الأسفل
        overlayTextView = TextView(this).apply {
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D9000000"))
                cornerRadius = 24f
                setStroke(2, Color.parseColor("#475569"))
            }
            textSize = 17f
            setPadding(28, 18, 28, 18)
            gravity = Gravity.CENTER
            maxLines = 6
            visibility = View.GONE
        }

        val textParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 90
        }

        windowManager.addView(overlayTextView, textParams)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED)
        val data = intent?.getParcelableExtra<Intent>("DATA")

        sourceLangCode = intent?.getStringExtra("SOURCE_LANG") ?: "AUTO"
        targetLangCode = intent?.getStringExtra("TARGET_LANG") ?: TranslateLanguage.ARABIC
        autoDetectEnabled = intent?.getBooleanExtra("AUTO_DETECT", true) ?: true

        val srcLabel = if (sourceLangCode == "AUTO") "AUTO" else sourceLangCode.uppercase(Locale.ROOT)
        tvLangBadge.text = "$srcLabel → ${targetLangCode.uppercase(Locale.ROOT)}"

        if (resultCode != null && resultCode == Activity.RESULT_OK && data != null && mediaProjection == null) {
            val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = projectionManager.getMediaProjection(resultCode, data)
            startScreenCaptureLoop()
        }

        return START_STICKY
    }

    private fun startScreenCaptureLoop() {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "AutoTranslatorDisplay",
            width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )

        val scanRunnable = object : Runnable {
            override fun run() {
                captureAndTranslateFrame()
                handler.postDelayed(this, 1800)
            }
        }
        handler.post(scanRunnable)
    }

    private fun captureAndTranslateFrame() {
        if (isProcessing) return
        val image = imageReader?.acquireLatestImage() ?: return

        isProcessing = true
        val planes = image.planes
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride
        val rowStride = planes[0].rowStride
        val rowPadding = rowStride - pixelStride * image.width

        val fullBitmap = Bitmap.createBitmap(
            image.width + rowPadding / pixelStride,
            image.height,
            Bitmap.Config.ARGB_8888
        )
        fullBitmap.copyPixelsFromBuffer(buffer)
        image.close()

        val scaledBitmap = Bitmap.createScaledBitmap(
            fullBitmap,
            fullBitmap.width / 2,
            fullBitmap.height / 2,
            true
        )
        fullBitmap.recycle()

        val inputImage = InputImage.fromBitmap(scaledBitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                scaledBitmap.recycle()
                val cleanedText = visionText.text
                    .lines()
                    .map { it.trim() }
                    .filter { it.length > 1 }
                    .joinToString(" ")
                    .trim()

                if (cleanedText.isEmpty() || cleanedText.length < 2) {
                    lastDetectedText = ""
                    overlayTextView.visibility = View.GONE
                    isProcessing = false
                    return@addOnSuccessListener
                }

                if (cleanedText == lastDetectedText) {
                    isProcessing = false
                    return@addOnSuccessListener
                }

                lastDetectedText = cleanedText
                detectAndTranslate(cleanedText)
            }
            .addOnFailureListener {
                scaledBitmap.recycle()
                isProcessing = false
            }
    }

    private fun detectAndTranslate(text: String) {
        if (autoDetectEnabled || sourceLangCode == "AUTO") {
            languageIdentifier.identifyLanguage(text)
                .addOnSuccessListener { detectedCode ->
                    val resolvedSource = if (detectedCode != "und" && detectedCode.isNotBlank()) {
                        TranslateLanguage.fromLanguageTag(detectedCode)
                            ?: if (sourceLangCode != "AUTO") sourceLangCode else TranslateLanguage.ENGLISH
                    } else {
                        if (sourceLangCode != "AUTO") sourceLangCode else TranslateLanguage.ENGLISH
                    }

                    tvLangBadge.text = "${resolvedSource.uppercase(Locale.ROOT)} → ${targetLangCode.uppercase(Locale.ROOT)}"

                    if (resolvedSource == targetLangCode) {
                        overlayTextView.visibility = View.GONE
                        isProcessing = false
                    } else {
                        translateWithPair(resolvedSource, targetLangCode, text)
                    }
                }
                .addOnFailureListener {
                    val fallbackSource = if (sourceLangCode != "AUTO") sourceLangCode else TranslateLanguage.ENGLISH
                    translateWithPair(fallbackSource, targetLangCode, text)
                }
        } else {
            if (sourceLangCode == targetLangCode) {
                overlayTextView.visibility = View.GONE
                isProcessing = false
            } else {
                translateWithPair(sourceLangCode, targetLangCode, text)
            }
        }
    }

    private fun translateWithPair(src: String, dst: String, text: String) {
        val pair = src to dst
        if (activeTranslator == null || activeTranslatorPair != pair) {
            activeTranslator?.close()
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(dst)
                .build()
            val newTranslator = Translation.getClient(options)
            activeTranslator = newTranslator
            activeTranslatorPair = pair

            newTranslator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    runTranslation(newTranslator, text)
                }
                .addOnFailureListener {
                    isProcessing = false
                }
        } else {
            runTranslation(activeTranslator!!, text)
        }
    }

    private fun runTranslation(translator: Translator, text: String) {
        translator.translate(text)
            .addOnSuccessListener { translated ->
                if (translated.isNotBlank() && !isOverlayHiddenByUser) {
                    overlayTextView.text = translated
                    overlayTextView.visibility = View.VISIBLE
                } else {
                    overlayTextView.visibility = View.GONE
                }
                isProcessing = false
            }
            .addOnFailureListener {
                isProcessing = false
            }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        virtualDisplay?.release()
        mediaProjection?.stop()
        recognizer.close()
        languageIdentifier.close()
        activeTranslator?.close()
        if (::overlayTextView.isInitialized) {
            try {
                windowManager.removeView(overlayTextView)
            } catch (_: Exception) {
            }
        }
        if (::controlBarView.isInitialized) {
            try {
                windowManager.removeView(controlBarView)
            } catch (_: Exception) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
