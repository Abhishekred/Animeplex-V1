package com.spyou.watch_app

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.*
import android.webkit.*
import android.widget.TextView
import io.flutter.plugin.common.MethodChannel
import java.util.Locale
import kotlin.math.roundToInt

class YukiService : Service(), RecognitionListener {
    companion object {
        var bridge: MethodChannel? = null
        var instance: YukiService? = null
        private const val channelId = "animeplex_assistant"
        fun resume(activity: Activity) {
            val prefs = activity.getSharedPreferences("yuki", MODE_PRIVATE)
            val profile = prefs.getString("profile", "")
            if (!prefs.getBoolean("enabled/" + profile, false) || !Settings.canDrawOverlays(activity) ||
                activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            if (instance == null) {
                val intent = Intent(activity, YukiService::class.java)
                if (Build.VERSION.SDK_INT >= 26) activity.startForegroundService(intent) else activity.startService(intent)
            }
        }
    }

    private val prefs by lazy { getSharedPreferences("yuki", MODE_PRIVATE) }
    private val profile get() = prefs.getString("profile", "")
    private val name get() = prefs.getString("name/" + profile, "Yuki") ?: "Yuki"
    private val ui = Handler(Looper.getMainLooper())
    private val windows by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private var view: View? = null
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var voiceReady = false
    private var speaking = false
    private var alive = true
    private var pendingMovie: String? = null
    private enum class Prompt { WAKE, COMMAND, TITLE, CONFIRM }
    private var prompt = Prompt.WAKE
    private var expires = 0L
    private val listen = Runnable { listenNow() }
    private var utterance = 0
    private var englishOnly = false
    private var triedAlternateLanguage = false

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(channelId, "AnimePlex assistant", NotificationManager.IMPORTANCE_LOW))
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId)
                      else Notification.Builder(this)
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch != null) builder.setContentIntent(PendingIntent.getActivity(this, 0, launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        startForeground(29473, builder.setContentTitle(name).setContentText("AnimePlex voice assistant")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build())
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        reloadModel()
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            android.widget.Toast.makeText(this, "On-device voice recognition unavailable", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { it.setRecognitionListener(this) }
        tts = TextToSpeech(this) { status ->
            if (!alive) return@TextToSpeech
            voiceReady = status == TextToSpeech.SUCCESS
            if (voiceReady) {
                tts?.language = Locale.forLanguageTag("hi-IN")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { ui.post { finishSpeech(id) } }
                    override fun onError(id: String?) { ui.post { finishSpeech(id) } }
                })
            }
            schedule(300)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    fun reloadModel() {
        view?.let { windows.removeView(it); (it as? WebView)?.destroy() }
        val uri = prefs.getString("model/" + profile, null)
        val avatar: View = if (uri == null) TextView(this).apply {
            text = "🎙 " + name
            setTextColor(Color.WHITE); setBackgroundColor(0xaa292339.toInt())
            gravity = Gravity.CENTER
        } else WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest) = true
                override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                    val u = req.url
                    if (u.scheme == "https" && u.host == "appassets.androidplatform.net") {
                        try {
                            if (u.path == "/avatar.vrm") return WebResourceResponse("application/octet-stream", null,
                                contentResolver.openInputStream(Uri.parse(uri)))
                            if (u.path == "/bundle.js" || u.path == "/avatar.js") return WebResourceResponse("text/javascript", "UTF-8", assets.open("yuki" + u.path))
                            if (u.path == "/index.html") return WebResourceResponse("text/html", "UTF-8", assets.open("yuki/avatar.html"))
                        } catch (_: Exception) {}
                    }
                    if (u.scheme == "https" && u.host == "cdn.jsdelivr.net" &&
                        (u.path.orEmpty().startsWith("/npm/three@0.180.0/") ||
                         u.path == "/npm/@pixiv/three-vrm@3.4.2/lib/three-vrm.module.min.js")) return null
                    return WebResourceResponse("text/plain","utf-8", java.io.ByteArrayInputStream(byteArrayOf()))
                }
            }
            loadUrl("https://appassets.androidplatform.net/index.html")
        }
        val density = resources.displayMetrics.density
        val params = WindowManager.LayoutParams(((if (uri == null) 92 else 106)*density).roundToInt(),
            ((if (uri == null) 44 else 160)*density).roundToInt(),
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; y = (110*density).roundToInt() }
        avatar.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                (avatar as? WebView)?.evaluateJavascript("window.wave?.()", null)
                ask(Prompt.COMMAND, "हाँ, बताइए")
            }
            true
        }
        view = avatar
        windows.addView(avatar, params)
    }

    private fun schedule(delay: Long) {
        ui.removeCallbacks(listen)
        if (alive && !speaking && recognizer != null) ui.postDelayed(listen, delay)
    }
    private fun recognitionLanguage(): String {
        val english = if (prompt == Prompt.TITLE) !triedAlternateLanguage else englishOnly
        return if (english) "en-IN" else "hi-IN"
    }
    private fun listenNow() {
        if (!alive || speaking) return
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, recognitionLanguage())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }
    private fun finishSpeech(id: String?) {
        if (!alive || id != utterance.toString()) return
        speaking = false; schedule(350)
    }
    private fun ask(next: Prompt, message: String) {
        prompt = next; expires = SystemClock.elapsedRealtime() + 30000
        ui.removeCallbacks(listen); speaking = true; recognizer?.cancel()
        val id = (++utterance).toString()
        if (!voiceReady || tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
            finishSpeech(id)
        } else ui.postDelayed({ if (speaking) finishSpeech(id) }, 8000)
    }

    override fun onResults(results: Bundle?) {
        if (speaking || !alive) return
        val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        triedAlternateLanguage = false
        val phrase = words.lowercase().trim(' ','.','!','?')
        if (SystemClock.elapsedRealtime() > expires) prompt = Prompt.WAKE
        val aliases = mutableListOf(name.lowercase())
        if (name.equals("Yuki", true)) aliases.addAll(listOf("यूकी", "युकी", "यु क़ी", "यूकि"))
        val called = aliases.any { phrase.contains(it) }
        when {
            phrase.isEmpty() -> schedule(350)
            prompt == Prompt.CONFIRM -> {
                if (phrase in setOf("yes","haan","ha","हाँ","हां","यस","जी हाँ")) { stopSelf(); return }
                ask(Prompt.WAKE, "ठीक है")
            }
            prompt == Prompt.TITLE -> {
                prompt = Prompt.WAKE
                pendingMovie = words
                val launch = packageManager.getLaunchIntentForPackage(packageName)
                if (launch != null) try {
                    startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                } catch (_: RuntimeException) {
                    ask(Prompt.WAKE, "मूवी खोलने के लिए AnimePlex नोटिफिकेशन पर टैप करें")
                }
                if (MainActivity.current?.get()?.hasWindowFocus() == true) deliverMovie()
                schedule(450)
            }
            !called && prompt == Prompt.WAKE -> schedule(250)
            listOf("sleep","stop","सो जाओ","स्लीप","स्टॉप","बंद").any { it in phrase } ->
                ask(Prompt.CONFIRM, "क्या मैं सो जाऊँ?")
            listOf("hindi","हिंदी","हिन्दी","language","भाषा","लैंग्वेज",
                "not playing","play nahi","चल नहीं","नहीं चल","प्ले नहीं","playback issue").any { it in phrase } -> {
                prompt = Prompt.WAKE; checkHindi(true, 0); schedule(400)
            }
            listOf("movie","film","मूवी","फिल्म","फ़िल्म").any { it in phrase } ->
                ask(Prompt.TITLE, "कौन सी मूवी देखनी है? नाम बताइए")
            else -> ask(Prompt.COMMAND, "बताइए")
        }
    }
    fun deliverMovie() {
        val title = pendingMovie ?: return
        val target = bridge ?: return
        pendingMovie = null
        target.invokeMethod("movie", title, object : MethodChannel.Result {
            override fun success(value: Any?) { if (alive && value is String && value.isNotEmpty()) ask(Prompt.WAKE, value) }
            override fun error(code: String, message: String?, details: Any?) { if (alive) ask(Prompt.WAKE, "मूवी नहीं खुल पाई") }
            override fun notImplemented() { pendingMovie = title }
        })
    }
    private fun checkHindi(switch: Boolean, attempt: Int, previousNative: Boolean? = null) {
        if (!alive) return
        val native = PhonePlayerActivity.active?.takeUnless { it.isFinishing || it.isDestroyed }
        if (previousNative != null && previousNative == (native != null)) {
            if (attempt < 10) ui.postDelayed({ checkHindi(false, attempt + 1, previousNative) }, 700)
            else ask(Prompt.WAKE, "दूसरा प्लेयर नहीं खुला")
            return
        }
        fun handle(value: Any?) {
            if (!alive) return
            when (value) {
                "found" -> ask(Prompt.WAKE, "हिंदी ऑडियो चुन लिया")
                "switch" -> ui.postDelayed({ checkHindi(false, 0, native != null) }, 700)
                "wait" -> if (attempt < 5) ui.postDelayed({ checkHindi(switch, attempt + 1) }, 1000)
                          else ask(Prompt.WAKE, "ऑडियो ट्रैक नहीं मिला")
                else -> ask(Prompt.WAKE, "हिंदी ऑडियो उपलब्ध नहीं है")
            }
        }
        if (native != null) { handle(native.yukiHindi(switch)); return }
        bridge?.invokeMethod("hindi", switch, object : MethodChannel.Result {
            override fun success(result: Any?) = handle(result)
            override fun error(code: String, message: String?, details: Any?) = handle(null)
            override fun notImplemented() = handle(null)
        }) ?: handle(null)
    }
    override fun onError(error: Int) {
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { stopSelf(); return }
        if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
            if (!triedAlternateLanguage) {
                triedAlternateLanguage = true
                englishOnly = !englishOnly
                schedule(500)
                return
            }
            android.widget.Toast.makeText(this, "Install Hindi or English (India) offline speech in Android settings, then reopen AnimePlex.", android.widget.Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }
        schedule(if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 350 else 3500)
    }
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
    override fun onDestroy() {
        alive = false; instance = null; ui.removeCallbacksAndMessages(null)
        recognizer?.destroy(); tts?.stop(); tts?.shutdown()
        view?.let { windows.removeView(it); (it as? WebView)?.destroy() }
        super.onDestroy()
    }
}
