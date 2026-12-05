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
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class ScreenTranslatorService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayTextView: TextView
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val handler = Handler(Looper.getMainLooper())
    private var isProcessing = false
    private var lastDetectedText = ""

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.ARABIC)
            .build()
    )

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        setupOverlayWindow()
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
            .setContentTitle("مترجم الشاشة نشط")
            .setContentText("يتم ترجمة نصوص الشاشة بالكامل تلقائياً")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .build()

        startForeground(1, notification)
    }

    private fun setupOverlayWindow() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        overlayTextView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#B3000000"))
            textSize = 18f
            setPadding(32, 20, 32, 20)
            gravity = Gravity.CENTER
            maxLines = 5
            visibility = View.GONE
        }

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 120
        }

        windowManager.addView(overlayTextView, params)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: return START_NOT_STICKY
        val data = intent.getParcelableExtra<Intent>("DATA") ?: return START_NOT_STICKY

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = projectionManager.getMediaProjection(resultCode, data)

        startScreenCaptureLoop()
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
                handler.postDelayed(this, 1500)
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
                val detectedText = visionText.text.trim()
                if (detectedText.isNotEmpty() && detectedText != lastDetectedText) {
                    lastDetectedText = detectedText
                    translateToArabic(detectedText)
                } else if (detectedText.isEmpty()) {
                    lastDetectedText = ""
                    overlayTextView.visibility = View.GONE
                    isProcessing = false
                } else {
                    isProcessing = false
                }
            }
            .addOnFailureListener {
                scaledBitmap.recycle()
                isProcessing = false
            }
    }

    private fun translateToArabic(englishText: String) {
        translator.translate(englishText)
            .addOnSuccessListener { arabicText ->
                overlayTextView.text = arabicText
                overlayTextView.visibility = View.VISIBLE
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
        if (::overlayTextView.isInitialized) {
            windowManager.removeView(overlayTextView)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
