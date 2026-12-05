package com.example.autoscreentranslator

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var tvDetectedLang: TextView
    private lateinit var spinnerSourceLang: Spinner
    private lateinit var spinnerTargetLang: Spinner
    private lateinit var cbAutoDetect: CheckBox
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnDownloadExtraLang: Button

    private val languages = listOf(
        LanguageItem("تلقائي (اكتشاف اللغة)", "AUTO"),
        LanguageItem("الإنجليزية (English)", TranslateLanguage.ENGLISH),
        LanguageItem("العربية (Arabic)", TranslateLanguage.ARABIC),
        LanguageItem("الفرنسية (Français)", TranslateLanguage.FRENCH),
        LanguageItem("الإسبانية (Español)", TranslateLanguage.SPANISH),
        LanguageItem("الألمانية (Deutsch)", TranslateLanguage.GERMAN),
        LanguageItem("التركية (Türkçe)", TranslateLanguage.TURKISH)
    )

    private val targetLanguages = languages.filter { it.code != "AUTO" }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                startTranslatorService(result.resultCode, result.data!!)
            } else {
                statusText.text = "تم إلغاء إذن التقاط الشاشة"
                Toast.makeText(this, "يجب الموافقة على التقاط الشاشة لبدء الترجمة", Toast.LENGTH_SHORT).show()
            }
        }

    private val overlayPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (hasOverlayPermission()) {
                requestScreenCapture()
            } else {
                statusText.text = "يلزم تفعيل صلاحية الظهور فوق التطبيقات"
                Toast.makeText(this, "فعّل صلاحية الظهور فوق التطبيقات ثم حاول مجدداً", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        tvDetectedLang = findViewById(R.id.tvDetectedLang)
        spinnerSourceLang = findViewById(R.id.spinnerSourceLang)
        spinnerTargetLang = findViewById(R.id.spinnerTargetLang)
        cbAutoDetect = findViewById(R.id.cbAutoDetect)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        btnDownloadExtraLang = findViewById(R.id.btnDownloadExtraLang)

        setupSpinners()
        prepareDefaultModel()

        btnDownloadExtraLang.setOnClickListener {
            downloadSelectedPairModel {
                Toast.makeText(this, "تم تجهيز حزمة الترجمة بنجاح", Toast.LENGTH_SHORT).show()
            }
        }

        btnStart.setOnClickListener {
            if (!hasOverlayPermission()) {
                requestOverlayPermission()
            } else {
                requestScreenCapture()
            }
        }

        btnStop.setOnClickListener {
            stopTranslatorService()
        }
    }

    private fun setupSpinners() {
        val sourceAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            languages.map { it.label }
        )
        spinnerSourceLang.adapter = sourceAdapter
        spinnerSourceLang.setSelection(0) // تلقائي

        val targetAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            targetLanguages.map { it.label }
        )
        spinnerTargetLang.adapter = targetAdapter
        val arabicIndex = targetLanguages.indexOfFirst { it.code == TranslateLanguage.ARABIC }
        if (arabicIndex >= 0) {
            spinnerTargetLang.setSelection(arabicIndex)
        }

        val updateSummary = {
            val selectedTarget = targetLanguages[spinnerTargetLang.selectedItemPosition]
            val selectedSource = languages[spinnerSourceLang.selectedItemPosition]
            tvDetectedLang.text = "المصدر: ${selectedSource.label}  |  الهدف: ${selectedTarget.label}"
        }

        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateSummary()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        spinnerSourceLang.onItemSelectedListener = listener
        spinnerTargetLang.onItemSelectedListener = listener
        updateSummary()
    }

    private fun prepareDefaultModel() {
        statusText.text = "جاري التحقق من نموذج الإنجليزية إلى العربية..."
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.ARABIC)
            .build()
        val translator = Translation.getClient(options)
        val conditions = DownloadConditions.Builder().build()

        translator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                statusText.text = "نماذج الذكاء الاصطناعي جاهزة للعمل"
                translator.close()
            }
            .addOnFailureListener { e ->
                statusText.text = "تعذر تحميل النموذج حالياً: ${e.localizedMessage ?: "تحقق من الاتصال"}"
                translator.close()
            }
    }

    private fun downloadSelectedPairModel(onComplete: () -> Unit) {
        val sourceItem = languages[spinnerSourceLang.selectedItemPosition]
        val targetItem = targetLanguages[spinnerTargetLang.selectedItemPosition]
        val effectiveSource = if (sourceItem.code == "AUTO") TranslateLanguage.ENGLISH else sourceItem.code

        if (effectiveSource == targetItem.code) {
            Toast.makeText(this, "اختر لغة مصدر مختلفة عن لغة الترجمة", Toast.LENGTH_SHORT).show()
            return
        }

        statusText.text = "جاري تحميل حزمة (${sourceItem.label} -> ${targetItem.label})..."
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(effectiveSource)
            .setTargetLanguage(targetItem.code)
            .build()
        val translator = Translation.getClient(options)
        val conditions = DownloadConditions.Builder().build()

        translator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                statusText.text = "تم تحميل حزمة الترجمة بنجاح"
                translator.close()
                onComplete()
            }
            .addOnFailureListener { e ->
                statusText.text = "فشل تحميل الحزمة: ${e.localizedMessage ?: "خطأ غير معروف"}"
                translator.close()
            }
    }

    private fun hasOverlayPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Toast.makeText(this, "يرجى تفعيل السماح بالظهور فوق التطبيقات الأخرى", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        }
    }

    private fun requestScreenCapture() {
        val projectionManager = getSystemService(ACTIVITY_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun startTranslatorService(resultCode: Int, data: Intent) {
        val sourceItem = languages[spinnerSourceLang.selectedItemPosition]
        val targetItem = targetLanguages[spinnerTargetLang.selectedItemPosition]

        val intent = Intent(this, ScreenTranslatorService::class.java).apply {
            putExtra("RESULT_CODE", resultCode)
            putExtra("DATA", data)
            putExtra("SOURCE_LANG", sourceItem.code)
            putExtra("TARGET_LANG", targetItem.code)
            putExtra("AUTO_DETECT", cbAutoDetect.isChecked || sourceItem.code == "AUTO")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        statusText.text = "خدمة الترجمة الفورية تعمل الآن"
        Toast.makeText(this, "تم تشغيل مترجم الشاشة", Toast.LENGTH_SHORT).show()
    }

    private fun stopTranslatorService() {
        val intent = Intent(this, ScreenTranslatorService::class.java)
        stopService(intent)
        statusText.text = "تم إيقاف خدمة الترجمة بالكامل"
        Toast.makeText(this, "تم إيقاف الخدمة", Toast.LENGTH_SHORT).show()
    }

    data class LanguageItem(val label: String, val code: String)
}
