package com.pankaj.captioncast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

class MicrophoneService : Service() {

    private var audioRecord: AudioRecord? = null
    private var recognizer: Recognizer? = null
    private var isListening = false
    private val SAMPLE_RATE = 16000
    private val BUFFER_SIZE = SAMPLE_RATE // 1 second buffer for PCM 16-bit
    private var translator: Translator? = null

    companion object {
        const val ACTION_UPDATE_CAPTION = "com.pankaj.captioncast.UPDATE_CAPTION"
        const val EXTRA_CAPTION_TEXT = "extra_caption_text"
        const val EXTRA_LANGUAGE_CODE = "extra_language_code"
        const val EXTRA_TARGET_LANGUAGE = "extra_target_language"
    }

    override fun onCreate() {
        super.onCreate()
        // No pre-initialization needed; handled in onStartCommand
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d("MicrophoneService", "onStartCommand called with startId=$startId")
        try {
            // Create notification channel
            val channelId = "MicrophoneServiceChannel"
            val channel = NotificationChannel(
                channelId,
                "Microphone Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)

            // Start foreground service
            val notification: Notification = NotificationCompat.Builder(this, channelId)
                .setContentTitle("CaptionCast Microphone Capture")
                .setContentText("Capturing and translating audio via microphone")
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .build()
            startForeground(3, notification)

            // Get language code and initialize Vosk model
            val languageCode = intent?.getStringExtra(EXTRA_LANGUAGE_CODE) ?: "hi"
            val modelPath = filesDir.resolve("vosk-model-small-$languageCode")
            if (!modelPath.exists()) {
                Log.e("MicrophoneService", "Vosk model not found at $modelPath")
                stopSelf()
                return START_NOT_STICKY
            }
            recognizer = Recognizer(Model(modelPath.absolutePath), SAMPLE_RATE.toFloat())

            // Get target language
            val targetLanguage = intent?.getStringExtra(EXTRA_TARGET_LANGUAGE) ?: "hi"
            downloadTranslationModel(languageCode, targetLanguage)

            // Start audio capture
            isListening = true
            startAudioCapture(targetLanguage)
        } catch (e: Exception) {
            Log.e("MicrophoneService", "Failed to start service: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun downloadTranslationModel(sourceLanguage: String, targetLanguage: String) {
        val sourceModel = TranslateRemoteModel.Builder(getTranslateLanguage(sourceLanguage)).build()
        val targetModel = TranslateRemoteModel.Builder(targetLanguage).build()
        val modelManager = RemoteModelManager.getInstance()

        val conditions = DownloadConditions.Builder()

            .build()

        // Download source model if needed
        modelManager.isModelDownloaded(sourceModel)
            .addOnSuccessListener { sourceDownloaded ->
                if (!sourceDownloaded) {
                    modelManager.download(sourceModel, conditions)
                        .addOnSuccessListener {
                            Log.d("MicrophoneService", "Source model downloaded for $sourceLanguage")
                            downloadTargetModel(modelManager, targetModel, sourceLanguage, targetLanguage, conditions)
                        }
                        .addOnFailureListener { e ->
                            Log.e("MicrophoneService", "Failed to download source model: ${e.message}")
                        }
                } else {
                    Log.d("MicrophoneService", "Source model already downloaded for $sourceLanguage")
                    downloadTargetModel(modelManager, targetModel, sourceLanguage, targetLanguage, conditions)
                }
            }
            .addOnFailureListener { e ->
                Log.e("MicrophoneService", "Failed to check source model: ${e.message}")
            }
    }

    private fun downloadTargetModel(
        modelManager: RemoteModelManager,
        targetModel: TranslateRemoteModel,
        sourceLanguage: String,
        targetLanguage: String,
        conditions: DownloadConditions
    ) {
        modelManager.isModelDownloaded(targetModel)
            .addOnSuccessListener { targetDownloaded ->
                if (!targetDownloaded) {
                    modelManager.download(targetModel, conditions)
                        .addOnSuccessListener {
                            Log.d("MicrophoneService", "Target model downloaded for $targetLanguage")
                            initTranslator(sourceLanguage, targetLanguage)
                        }
                        .addOnFailureListener { e ->
                            Log.e("MicrophoneService", "Failed to download target model: ${e.message}")
                        }
                } else {
                    Log.d("MicrophoneService", "Target model already downloaded for $targetLanguage")
                    initTranslator(sourceLanguage, targetLanguage)
                }
            }
            .addOnFailureListener { e ->
                Log.e("MicrophoneService", "Failed to check target model: ${e.message}")
            }
    }

    private fun initTranslator(sourceLanguage: String, targetLanguage: String) {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(getTranslateLanguage(sourceLanguage))
            .setTargetLanguage(targetLanguage)
            .build()
        translator = Translation.getClient(options)
        Log.d("MicrophoneService", "Translator initialized for $sourceLanguage → $targetLanguage")
    }

    private fun getTranslateLanguage(languageCode: String): String {
        return when (languageCode.lowercase()) {
            "hi-in" -> TranslateLanguage.HINDI
            "en-us" -> TranslateLanguage.ENGLISH
            "es" -> TranslateLanguage.SPANISH
            "cn", "zh", "zh-cn" -> TranslateLanguage.CHINESE
            "ja" -> TranslateLanguage.JAPANESE
            "ko" -> TranslateLanguage.KOREAN
            "ru" -> TranslateLanguage.RUSSIAN
            "tr" -> TranslateLanguage.TURKISH
            else -> TranslateLanguage.ENGLISH // fallback default
        }
    }

    private fun startAudioCapture(targetLanguage: String) {
        try {
            val audioFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            audioRecord = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(BUFFER_SIZE)
                .build()

            audioRecord?.startRecording()

            Thread {
                val buffer = ShortArray(BUFFER_SIZE / 4) // 0.5 second buffer for 16-bit PCM
                while (isListening && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val read = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                    if (read > 0) {
                        recognizer?.let { rec ->
                            try {
                                if (rec.acceptWaveForm(buffer, read)) {
                                    val result = rec.result
                                    val text = JSONObject(result).optString("text", "")
                                    translateText(text, targetLanguage)
                                } else {
                                    val partial = rec.partialResult
                                    val partialText = JSONObject(partial).optString("partial", "")
                                    translateText(partialText, targetLanguage)
                                }
                            } catch (e: Exception) {
                                Log.e("MicrophoneService", "Error in speech recognition: ${e.message}")
                            }
                        } ?: Log.w("MicrophoneService", "Recognizer is null")
                    } else if (read < 0) {
                        Log.e("MicrophoneService", "Audio read error: $read")
                    }
                }
            }.start()
            Log.d("MicrophoneService", "Audio capture started")
        } catch (e: Exception) {
            Log.e("MicrophoneService", "Failed to start audio capture: ${e.message}")
            isListening = false
            stopSelf()
        }
    }

    private fun translateText(text: String, targetLanguage: String) {
        if (translator != null && text.isNotEmpty()) {
            try {
                translator!!.translate(text)
                    .addOnSuccessListener { translatedText ->
                        sendCaptionToOverlay(translatedText)
                        Log.d("MicrophoneService", "Transcribed and translated: $translatedText")
                    }
                    .addOnFailureListener { e ->
                        Log.e("MicrophoneService", "Translation failed: ${e.message}")
                        sendCaptionToOverlay(text) // fallback to original
                    }
            } catch (e: Exception) {
                Log.e("MicrophoneService", "Translation error: ${e.message}")
                sendCaptionToOverlay(text)
            }
        } else {
            sendCaptionToOverlay(text)
        }
    }

    private fun sendCaptionToOverlay(text: String) {
        if (text.isNotEmpty()) {
            val intent = Intent(ACTION_UPDATE_CAPTION).apply {
                putExtra(EXTRA_CAPTION_TEXT, text)
                setPackage(packageName)
            }
            sendBroadcast(intent)
            Log.d("MicrophoneService", "Sent caption: '$text'")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            audioRecord?.stop()
            audioRecord?.release()
            audioRecord = null
            recognizer?.close()
            recognizer = null
            translator?.close()
            Log.d("MicrophoneService", "Service destroyed")
        } catch (e: Exception) {
            Log.e("MicrophoneService", "Failed to stop audio capture: ${e.message}")
        }
        stopForeground(true)
    }
}
