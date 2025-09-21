package com.pankaj.captioncast

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.pankaj.captioncast.databinding.ActivityMainBinding
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var mediaProjectionManager: MediaProjectionManager? = null
    private var isListening = false
    private var isDownloading = false
    private val handler = Handler(Looper.getMainLooper())

    private val languages = listOf("Chinese", "English (US)", "Spanish", "Hindi", "Japanese", "Korean", "Russian", "Turkish")
    private val languageCodes = listOf("zh", "en", "es", "hi", "ja", "ko", "ru", "tr")
    private var selectedSourceLanguageCode = languageCodes[0]
    private var selectedTargetLanguageCode = languageCodes[0]
    private var mode = "Transcribe Only"

    companion object {
        const val ACTION_UPDATE_CAPTION = "com.pankaj.captioncast.UPDATE_CAPTION"
        const val EXTRA_CAPTION_TEXT = "extra_caption_text"
        const val EXTRA_LANGUAGE_CODE = "extra_language_code"
        const val EXTRA_TARGET_LANGUAGE = "extra_target_language"
        private const val REQUEST_MEDIA_PROJECTION = 101
        private const val REQUEST_OVERLAY = 100
    }

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            if (permissions[Manifest.permission.RECORD_AUDIO] == true) {
                binding.startButton.isEnabled = true
                binding.downloadModelsButton.isEnabled = true
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "Please grant overlay permission", Toast.LENGTH_LONG).show()
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    startActivityForResult(intent, REQUEST_OVERLAY)
                } else {
                    copyVoskModel()
                    startOverlayService()
                }
            } else {
                binding.statusText.text = "Status: Microphone permission required"
                Toast.makeText(this, "Microphone permission denied", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        binding.startButton.isEnabled = false
        binding.downloadModelsButton.isEnabled = false
        requestPermissionLauncher.launch(
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.SYSTEM_ALERT_WINDOW)
        )

        setupSourceLanguageSpinner()
        setupTargetLanguageSpinner()
        setupModeSpinner()

        binding.startButton.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Please grant overlay permission to show captions", Toast.LENGTH_LONG).show()
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                startActivityForResult(intent, REQUEST_OVERLAY)
                return@setOnClickListener
            }
            copyVoskModel()
            startOverlayService()
            startActivityForResult(mediaProjectionManager!!.createScreenCaptureIntent(), REQUEST_MEDIA_PROJECTION)
        }

        binding.stopButton.setOnClickListener {
            isListening = false
            binding.statusText.text = "Status: Stopped."
            stopService(Intent(this, MediaProjectionService::class.java))
            stopService(Intent(this, MicrophoneService::class.java))
            stopService(Intent(this, OverlayService::class.java))
            Log.d("MainActivity", "Stop button clicked, services stopped")
        }

        binding.downloadModelsButton.setOnClickListener {
            downloadAllTranslationModels()
        }

        // Test single translation (long press)
        binding.downloadModelsButton.setOnLongClickListener {
            testSingleTranslation()
            true
        }
    }

    private fun downloadAllTranslationModels() {
        if (isDownloading) {
            Toast.makeText(this, "Download already in progress", Toast.LENGTH_SHORT).show()
            return
        }

        isDownloading = true
        binding.statusText.text = "Status: Downloading translation models..."
        binding.downloadModelsButton.isEnabled = false

        val languagePairs = listOf(
            TranslateLanguage.CHINESE,
            TranslateLanguage.SPANISH,
            TranslateLanguage.HINDI,
            TranslateLanguage.JAPANESE,
            TranslateLanguage.KOREAN,
            TranslateLanguage.RUSSIAN,
            TranslateLanguage.TURKISH
        )

        val totalLanguages = languagePairs.size
        val completedDownloads = AtomicInteger(0)
        val successfulDownloads = AtomicInteger(0)

        fun finishDownload() {
            isDownloading = false
            binding.downloadModelsButton.isEnabled = true
            handler.removeCallbacksAndMessages(null)

            val successful = successfulDownloads.get()
            binding.statusText.text = "Status: $successful/$totalLanguages models ready"
            Toast.makeText(this@MainActivity,
                "$successful translation models downloaded!",
                Toast.LENGTH_LONG).show()
        }

        fun downloadNext(index: Int) {
            if (index >= languagePairs.size) return

            val sourceLanguage = languagePairs[index]
            val langName = getLanguageDisplayName(sourceLanguage)

            Log.d("MainActivity", "Setting up translator for $langName...")

            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(TranslateLanguage.ENGLISH)
                .build()

            val translator = Translation.getClient(options)
            val conditions = DownloadConditions.Builder().build()

            // Use individual translator download - more reliable
            translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener {
                    Log.d("MainActivity", "✅ $langName model ready")
                    successfulDownloads.incrementAndGet()
                    completedDownloads.incrementAndGet()

                    val completed = completedDownloads.get()
                    val progress = (completed.toDouble() / totalLanguages * 100).toInt()

                    runOnUiThread {
                        binding.statusText.text = "Status: Downloaded ($completed/$totalLanguages, $progress%)"
                        if (completed == totalLanguages) {
                            finishDownload()
                        } else {
                            // Continue with next model
                            downloadNext(index + 1)
                        }
                    }

                    translator.close()
                }
                .addOnFailureListener { exception ->
                    Log.e("MainActivity", "❌ Failed $langName: ${exception.message}")
                    completedDownloads.incrementAndGet()

                    val completed = completedDownloads.get()
                    runOnUiThread {
                        if (completed == totalLanguages) {
                            finishDownload()
                        } else {
                            // Continue with next model even if this failed
                            downloadNext(index + 1)
                        }
                    }

                    translator.close()
                }
        }

        // Start sequential downloads
        downloadNext(0)

        // Extended timeout - 10 minutes total
        handler.postDelayed({
            if (isDownloading) {
                Log.w("MainActivity", "Download timeout - finishing")
                finishDownload()
            }
        }, 600000) // 10 minutes
    }


    private fun testSingleTranslation() {
        binding.statusText.text = "Status: Testing Chinese translation..."

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.CHINESE)
            .setTargetLanguage(TranslateLanguage.ENGLISH)
            .build()

        val translator = Translation.getClient(options)
        lifecycle.addObserver(translator) // Automatic resource management

        val conditions = DownloadConditions.Builder().build()

        translator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                Log.d("MainActivity", "✅ Chinese model ready, testing translation")

                // Test translation
                translator.translate("你好世界")
                    .addOnSuccessListener { translatedText ->
                        Log.d("MainActivity", "✅ Translation successful: $translatedText")
                        binding.statusText.text = "Status: Test successful: '$translatedText'"
                        Toast.makeText(this, "Chinese translation works: $translatedText", Toast.LENGTH_LONG).show()
                    }
                    .addOnFailureListener { exception ->
                        Log.e("MainActivity", "❌ Translation failed: ${exception.message}")
                        binding.statusText.text = "Status: Translation test failed"
                        Toast.makeText(this, "Translation failed: ${exception.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
            }
            .addOnFailureListener { exception ->
                Log.e("MainActivity", "❌ Model download failed: ${exception.message}")
                binding.statusText.text = "Status: Model download failed"
                Toast.makeText(this, "Model download failed: ${exception.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun copyVoskModel() {
        try {
            val assetManager = assets
            val modelFolder = "vosk-model-small-$selectedSourceLanguageCode"
            val assetList = assetManager.list(modelFolder)
            if (assetList == null || assetList.isEmpty()) {
                Log.e("MainActivity", "No Vosk model found in assets for $modelFolder")
                binding.statusText.text = "Status: Speech model not found for $selectedSourceLanguageCode"
                binding.startButton.isEnabled = false
                Toast.makeText(this, "Speech model not found for $selectedSourceLanguageCode", Toast.LENGTH_LONG).show()
                return
            }
            val outputDir = File(filesDir, modelFolder)
            if (!outputDir.exists()) {
                outputDir.mkdirs()
                fun copyAssetFolder(assetPath: String, outputPath: File) {
                    val childAssets = assetManager.list(assetPath) ?: return
                    if (childAssets.isEmpty()) {
                        assetManager.open(assetPath).use { input: InputStream ->
                            outputPath.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    } else {
                        outputPath.mkdirs()
                        for (child in childAssets) {
                            copyAssetFolder("$assetPath/$child", File(outputPath, child))
                        }
                    }
                }
                copyAssetFolder(modelFolder, outputDir)
                Log.d("MainActivity", "Copied Vosk model for $selectedSourceLanguageCode")
            }
        } catch (e: IOException) {
            Log.e("MainActivity", "Failed to copy Vosk model: ${e.message}")
            binding.statusText.text = "Status: Failed to copy speech model"
            binding.startButton.isEnabled = false
            Toast.makeText(this, "Failed to copy speech model", Toast.LENGTH_LONG).show()
        }
    }

    private fun startOverlayService() {
        try {
            val intent = Intent(this, OverlayService::class.java)
            startForegroundService(intent)
            Log.d("MainActivity", "Started OverlayService")
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to start OverlayService: ${e.message}")
            Toast.makeText(this, "Failed to start overlay service", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                try {
                    val intent = Intent(this, MediaProjectionService::class.java)
                    intent.putExtra(MediaProjectionService.EXTRA_MEDIA_PROJECTION_DATA, data)
                    intent.putExtra(MediaProjectionService.EXTRA_LANGUAGE_CODE, selectedSourceLanguageCode)
                    if (mode == "Translate") {
                        intent.putExtra(MediaProjectionService.EXTRA_TARGET_LANGUAGE, selectedTargetLanguageCode)
                    }
                    startForegroundService(intent)
                    isListening = true
                    binding.statusText.text = "Status: Starting..."
                    Log.d("MainActivity", "MediaProjection granted, audio capture service started")
                } catch (e: Exception) {
                    Log.e("MainActivity", "Failed to start MediaProjectionService: ${e.message}")
                    Toast.makeText(this, "Failed to start audio capture", Toast.LENGTH_LONG).show()
                    startMicrophoneFallback()
                }
            } else {
                Toast.makeText(this, "Media projection permission denied", Toast.LENGTH_SHORT).show()
                startMicrophoneFallback()
            }
        } else if (requestCode == REQUEST_OVERLAY) {
            if (Settings.canDrawOverlays(this)) {
                startOverlayService()
                Log.d("MainActivity", "Overlay permission granted, service started")
            } else {
                Toast.makeText(this, "Overlay permission denied", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startMicrophoneFallback() {
        try {
            val intent = Intent(this, MicrophoneService::class.java)
            intent.putExtra(MicrophoneService.EXTRA_LANGUAGE_CODE, selectedSourceLanguageCode)
            if (mode == "Translate") {
                intent.putExtra(MicrophoneService.EXTRA_TARGET_LANGUAGE, selectedTargetLanguageCode)
            }
            startForegroundService(intent)
            isListening = true
            binding.statusText.text = "Status: Starting (Microphone Fallback)..."
            Log.d("MainActivity", "Microphone fallback service started")
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to start MicrophoneService: ${e.message}")
            binding.statusText.text = "Status: Failed to start audio capture"
            Toast.makeText(this, "Failed to start audio capture", Toast.LENGTH_LONG).show()
        }
    }

    private fun setupSourceLanguageSpinner() {
        binding.sourceLanguageSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, languages)
        binding.sourceLanguageSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                selectedSourceLanguageCode = languageCodes[position]
                Log.i("SourceLanguage", "Selected source language: $selectedSourceLanguageCode")
            }
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
    }

    private fun setupTargetLanguageSpinner() {
        binding.targetLanguageSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, languages)
        binding.targetLanguageSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                selectedTargetLanguageCode = languageCodes[position]
                Log.i("TargetLanguage", "Selected target language: $selectedTargetLanguageCode")
            }
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
    }

    private fun setupModeSpinner() {
        val modes = listOf("Transcribe Only", "Translate")
        binding.modeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)
        binding.modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                mode = modes[position]
                binding.targetLanguageSpinner.isEnabled = mode == "Translate"
                Log.i("Mode", "Selected mode: $mode")
            }
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
    }

    private fun getLanguageDisplayName(languageTag: String): String {
        return when (languageTag) {
            TranslateLanguage.CHINESE -> "Chinese"
            TranslateLanguage.ENGLISH -> "English"
            TranslateLanguage.SPANISH -> "Spanish"
            TranslateLanguage.HINDI -> "Hindi"
            TranslateLanguage.JAPANESE -> "Japanese"
            TranslateLanguage.KOREAN -> "Korean"
            TranslateLanguage.RUSSIAN -> "Russian"
            TranslateLanguage.TURKISH -> "Turkish"
            else -> "Unknown ($languageTag)"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopService(Intent(this, MediaProjectionService::class.java))
        stopService(Intent(this, MicrophoneService::class.java))
        stopService(Intent(this, OverlayService::class.java))
        Log.d("MainActivity", "MainActivity destroyed, services stopped")
    }
}
