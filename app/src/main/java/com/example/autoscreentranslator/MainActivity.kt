package com.example.autoscreentranslator

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var mediaProjectionManager: MediaProjectionManager

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, ScreenTranslatorService::class.java).apply {
                putExtra("RESULT_CODE", result.resultCode)
                putExtra("DATA", result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "يجب السماح بالتقاط الشاشة لتشغيل الترجمة التلقائية", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        val btnStart = findViewById<Button>(R.id.btnStart)
        val btnDownloadExtra = findViewById<Button>(R.id.btnDownloadExtraLang)

        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        prepareDefaultModel()

        btnStart.setOnClickListener {
            checkPermissionsAndStart()
        }

        btnDownloadExtra.setOnClickListener {
            downloadExtraLanguage(TranslateLanguage.SPANISH, "الإسبانية")
        }
    }

    private fun prepareDefaultModel() {
        statusText.text = "جاري تجهيز الذكاء الاصطناعي (الإنجليزية -> العربية)..."
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.ARABIC)
            .build()
        val translator = Translation.getClient(options)

        val conditions = DownloadConditions.Builder().build()
        translator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                statusText.text = "الذكاء الاصطناعي جاهز للعمل بدون إنترنت!"
            }
            .addOnFailureListener { e ->
                statusText.text = "خطأ في تحميل حزمة اللغة: ${e.message}"
            }
    }

    private fun downloadExtraLanguage(langCode: String, langName: String) {
        Toast.makeText(this, "جاري تحميل حزمة اللغة $langName...", Toast.LENGTH_SHORT).show()
        val modelManager = RemoteModelManager.getInstance()
        val model = TranslateRemoteModel.Builder(langCode).build()
        val conditions = DownloadConditions.Builder().build()

        modelManager.download(model, conditions)
            .addOnSuccessListener {
                Toast.makeText(this, "تم تحميل اللغة $langName بنجاح!", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener {
                Toast.makeText(this, "فشل تحميل اللغة $langName", Toast.LENGTH_SHORT).show()
            }
    }

    private fun checkPermissionsAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(this, "يرجى تفعيل الظهور فوق التطبيقات الأخرى", Toast.LENGTH_LONG).show()
            return
        }
        screenCaptureLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
    }
}
