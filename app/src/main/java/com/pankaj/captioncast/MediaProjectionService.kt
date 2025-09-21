package com.pankaj.captioncast

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.common.model.RemoteModelManager
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import com.google.mlkit.common.model.DownloadConditions

import java.io.File

class MediaProjectionService : Service() {

    private var audioRecord: AudioRecord? = null
    private var recognizer: Recognizer? = null
    private var isListening = false
    private val SAMPLE_RATE = 16000
    private val BUFFER_SIZE = SAMPLE_RATE // 1 second buffer for PCM 16-bit
    private var translator: Translator? = null

    companion object {
        const val ACTION_UPDATE_CAPTION = "com.pankaj.captioncast.UPDATE_CAPTION"
        const val EXTRA_CAPTION_TEXT = "extra_caption_text"
        const val EXTRA_MEDIA_PROJECTION_DATA = "extra_media_projection_data"
        const val EXTRA_LANGUAGE_CODE = "extra_language_code"
        const val EXTRA_TARGET_LANGUAGE = "extra_target_language"
    }

    override fun onCreate() {
        super.onCreate()
        // No pre-initialization needed; handled in onStartCommand
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d("MediaProjectionService", "onStartCommand called with startId=$startId")
        try {
            // Create notification channel
            val channelId = "MediaProjectionServiceChannel"
            val channel = NotificationChannel(
                channelId,
                "Media Projection Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)

            // Start foreground service
            val notification: Notification = NotificationCompat.Builder(this, channelId)
                .setContentTitle("CaptionCast Audio Capture")
                .setContentText("Capturing and translating audio for captions")
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .build()
            startForeground(1, notification)

            // Get language code and initialize Vosk model
            val languageCode = intent?.getStringExtra(EXTRA_LANGUAGE_CODE) ?: "hi"
            val modelPath = filesDir.resolve("vosk-model-small-$languageCode")
            if (!modelPath.exists()) {
                Log.e("MediaProjectionService", "Vosk model not found at $modelPath")
                stopSelf()
                return START_NOT_STICKY
            }
            recognizer = Recognizer(Model(modelPath.absolutePath), SAMPLE_RATE.toFloat())

            // Get MediaProjection data and target language
            val projectionData = intent?.getParcelableExtra<Intent>(EXTRA_MEDIA_PROJECTION_DATA)
            val targetLanguage = intent?.getStringExtra(EXTRA_TARGET_LANGUAGE) ?: "hi" // Default to Hindi
            if (projectionData == null) {
                Log.e("MediaProjectionService", "No MediaProjection data provided")
                stopSelf()
                return START_NOT_STICKY
            }
            val mediaProjection = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
                .getMediaProjection(Activity.RESULT_OK, projectionData)

            // Download translation model if needed
            downloadTranslationModel(languageCode, targetLanguage)

            // Start audio capture
            isListening = true
            startAudioCapture(mediaProjection, targetLanguage)
        } catch (e: Exception) {
            Log.e("MediaProjectionService", "Failed to start service: ${e.message}")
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

        modelManager.download(sourceModel, conditions)
            .addOnSuccessListener {
                modelManager.download(targetModel, conditions)
                    .addOnSuccessListener {
                        Log.d("MediaProjectionService", "Translation models ready (source=$sourceLanguage, target=$targetLanguage)")
                        val options = TranslatorOptions.Builder()
                            .setSourceLanguage(getTranslateLanguage(sourceLanguage))
                            .setTargetLanguage(targetLanguage)
                            .build()
                        translator = Translation.getClient(options)
                    }
                    .addOnFailureListener { exception ->
                        Log.e("MediaProjectionService", "Failed to download target model: ${exception.message}")
                    }
            }
            .addOnFailureListener { exception ->
                Log.e("MediaProjectionService", "Failed to download source model: ${exception.message}")
            }
    }


    private fun getTranslateLanguage(languageCode: String): String {
        return when (languageCode.lowercase()) {
            "hi-in" -> TranslateLanguage.HINDI
            "en-us" -> TranslateLanguage.ENGLISH
            "es" -> TranslateLanguage.SPANISH
            "cn", "zh" -> TranslateLanguage.CHINESE
            "ja" -> TranslateLanguage.JAPANESE
            "ko" -> TranslateLanguage.KOREAN
            "ru" -> TranslateLanguage.RUSSIAN
            "tr" -> TranslateLanguage.TURKISH
            else -> TranslateLanguage.HINDI // Default to Hindi
        }
    }

    private fun startAudioCapture(mediaProjection: MediaProjection, targetLanguage: String) {
        try {
            val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .build()

            val audioFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            audioRecord = AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(BUFFER_SIZE)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            audioRecord?.startRecording()

            Thread {
                val buffer = ShortArray(BUFFER_SIZE / 4) // 0.5 second buffer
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
                                Log.e("MediaProjectionService", "Error in recognition: ${e.message}")
                            }
                        } ?: Log.w("MediaProjectionService", "Recognizer is null")
                    } else if (read < 0) {
                        Log.e("MediaProjectionService", "Audio read error: $read")
                    }
                }
            }.start()
            Log.d("MediaProjectionService", "Audio capture started")
        } catch (e: Exception) {
            Log.e("MediaProjectionService", "Failed to start audio capture: ${e.message}")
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
                        Log.d("MediaProjectionService", "Result: $translatedText")
                    }
                    .addOnFailureListener { exception ->
                        Log.e("MediaProjectionService", "Translation failed: ${exception.message}")
                        sendCaptionToOverlay(text) // fallback
                    }
            } catch (e: Exception) {
                Log.e("MediaProjectionService", "Translation error: ${e.message}")
                sendCaptionToOverlay(text) // fallback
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
            Log.d("MediaProjectionService", "Sent caption: '$text'")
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
            Log.d("MediaProjectionService", "Service destroyed")
        } catch (e: Exception) {
            Log.e("MediaProjectionService", "Cleanup error: ${e.message}")
        }
        stopForeground(true)
    }
}
