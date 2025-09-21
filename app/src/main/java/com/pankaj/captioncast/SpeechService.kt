//package com.pankaj.captioncast
//
//import android.app.Notification
//import android.app.NotificationChannel
//import android.app.NotificationManager
//import android.app.Service
//import android.content.Intent
//import android.os.Bundle
//import android.os.Handler
//import android.os.IBinder
//import android.os.Looper
//import android.speech.RecognitionListener
//import android.speech.RecognizerIntent
//import android.speech.SpeechRecognizer
//import android.util.Log
//import androidx.core.app.NotificationCompat
//
//class SpeechService : Service() {
//
//    private lateinit var speechRecognizer: SpeechRecognizer
//    private lateinit var recognitionIntent: Intent
//    private val handler = Handler(Looper.getMainLooper())
//    @Volatile private var isListening = false
//
//    companion object {
//        const val CHANNEL_ID = "SpeechServiceChannel"
//        const val ACTION_STATE_UPDATE = "com.pankaj.captioncast.STATE_UPDATE"
//        const val EXTRA_STATE_TYPE = "extra_state_type"
//        const val EXTRA_STATE_VALUE = "extra_state_value"
//        const val STATE_TYPE_TEXT = "state_text"
//        const val STATE_TYPE_STATUS = "state_status"
//        @Volatile var isRunning = false
//    }
//
//    override fun onCreate() {
//        super.onCreate()
//        isRunning = true
//        setupSpeechRecognizer()
//        Log.i("SpeechService", "Service Created")
//    }
//
//    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
//        createNotificationChannel()
//        val notification = createNotification()
//        startForeground(1, notification)
//        startListening()
//        return START_STICKY
//    }
//
//    private fun startListening() {
//        if (!isListening) {
//            isListening = true
//            speechRecognizer.cancel()
//            speechRecognizer.startListening(recognitionIntent)
//        }
//    }
//
//    private fun setupSpeechRecognizer() {
//        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
//        recognitionIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
//            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
//            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
//            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
//            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
//        }
//
//        speechRecognizer.setRecognitionListener(object : RecognitionListener {
//            override fun onReadyForSpeech(params: Bundle?) {
//                isListening = true
//                updateState(STATE_TYPE_STATUS, "Listening...")
//                Log.d("SpeechService", "Ready for speech")
//            }
//
//            override fun onBeginningOfSpeech() {
//                updateState(STATE_TYPE_STATUS, "I hear you...")
//                Log.d("SpeechService", "Speech started")
//            }
//
//            override fun onPartialResults(partialResults: Bundle?) {
//                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.get(0)
//                text?.let { updateState(STATE_TYPE_TEXT, it) }
//            }
//
//            override fun onResults(results: Bundle?) {
//                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.get(0)
//                text?.let { updateState(STATE_TYPE_TEXT, it) }
//                isListening = false
//                restartListeningAfterDelay()
//            }
//
//            override fun onEndOfSpeech() {
//                isListening = false
//                updateState(STATE_TYPE_STATUS, "Processing...")
//                Log.d("SpeechService", "End of speech detected")
//            }
//
//            override fun onError(error: Int) {
//                isListening = false
//                Log.e("SpeechService", "Error: $error")
//                restartListeningAfterDelay()
//            }
//
//            override fun onRmsChanged(rmsdB: Float) {}
//            override fun onBufferReceived(buffer: ByteArray?) {}
//            override fun onEvent(eventType: Int, params: Bundle?) {}
//        })
//    }
//
//    private fun restartListeningAfterDelay() {
//        handler.postDelayed({ startListening() }, 500)
//    }
//
//    private fun updateState(type: String, value: String) {
//        val intent = Intent(ACTION_STATE_UPDATE).apply {
//            putExtra(EXTRA_STATE_TYPE, type)
//            putExtra(EXTRA_STATE_VALUE, value)
//        }
//        sendBroadcast(intent)
//    }
//
//    private fun createNotificationChannel() {
//        val serviceChannel = NotificationChannel(CHANNEL_ID, "Speech Service Channel", NotificationManager.IMPORTANCE_DEFAULT)
//        getSystemService(NotificationManager::class.java).createNotificationChannel(serviceChannel)
//    }
//
//    private fun createNotification(): Notification {
//        val icon = R.drawable.ic_mic
//        return NotificationCompat.Builder(this, CHANNEL_ID)
//            .setContentTitle("Caption Cast")
//            .setContentText("Live captioning is active...")
//            .setSmallIcon(icon)
//            .build()
//    }
//
//    override fun onDestroy() {
//        super.onDestroy()
//        isRunning = false
//        handler.removeCallbacksAndMessages(null)
//        speechRecognizer.destroy()
//        Log.i("SpeechService", "Service Destroyed")
//    }
//
//    override fun onBind(intent: Intent?): IBinder? = null
//}
