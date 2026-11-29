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
        var sessionToken: String? = null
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
    private var overlay: YukiOverlay? = null
    private val network = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var audio: android.media.MediaPlayer? = null
    private var audioFile: java.io.File? = null
    private var retryVoiceAt = 0L
    private var chatting = false
    @Volatile private var captureGeneration = 0
    @Volatile private var capturing = false
    private val microphone = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var conversationTurns = 0
    private var localWakeActive = false
    private var token: String? = sessionToken

    fun updateToken(value: String?) { token = value }
    private fun stopAudio() { audio?.release(); audio=null; audioFile?.delete(); audioFile=null }

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var voiceReady = false
    private var speaking = false
    @Volatile private var alive = true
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
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { it.setRecognitionListener(this) } }.getOrNull()
        }
        tts = TextToSpeech(this) { status ->
            if (!alive) return@TextToSpeech
            voiceReady = status == TextToSpeech.SUCCESS
            if (voiceReady) {
                val hindi = Locale.forLanguageTag("hi-IN")
                voiceReady = (tts?.setLanguage(hindi) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE
                tts?.setSpeechRate(0.94f)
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
        overlay?.close(); overlay=null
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
        overlay = YukiOverlay(this, avatar, name, profile.orEmpty(),
            { beginConversation() }, ::typed)

    }

    private fun schedule(delay: Long) {
        ui.removeCallbacks(listen)
        if (alive && !speaking && !capturing && !chatting && (prompt != Prompt.WAKE || recognizer != null)) ui.postDelayed(listen, delay)
    }
    private fun recognitionLanguage(): String {
        val english = if (prompt == Prompt.TITLE) !triedAlternateLanguage else englishOnly
        return if (english) "en-IN" else "hi-IN"
    }
    private fun beginConversation() {
        if (!alive || speaking || chatting || capturing) return
        conversationTurns = 5
        prompt = Prompt.COMMAND
        expires = SystemClock.elapsedRealtime() + 30000
        ui.removeCallbacks(listen)
        localWakeActive = false
        recognizer?.cancel()
        // Explicit interaction starts a bounded cloud voice session; idle wake
        // recognition, if available, stays on the device and never uploads audio.
        ui.postDelayed({ if (alive && !speaking && !chatting) captureSpeech() }, 200)
    }
    private fun listenNow() {
        if (!alive || speaking || chatting || capturing) return
        if (prompt != Prompt.WAKE && conversationTurns > 0 && SystemClock.elapsedRealtime() <= expires) {
            captureSpeech()
            return
        }
        prompt = Prompt.WAKE
        val local = recognizer ?: return
        localWakeActive = true
        try {
            local.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, recognitionLanguage())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            })
        } catch (_: Exception) { localWakeActive = false; recognizer?.destroy(); recognizer = null }
    }
    private fun captureSpeech() {
        if (!alive || speaking || chatting || capturing) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            overlay?.add(false, "बात करने के लिए माइक्रोफ़ोन की अनुमति चाहिए।")
            return
        }
        if (conversationTurns <= 0) { prompt=Prompt.WAKE; schedule(500); return }
        conversationTurns--
        capturing = true
        localWakeActive = false
        recognizer?.cancel()
        val generation = ++captureGeneration
        overlay?.phase("listening")
        val access = token
        microphone.execute {
            val result = runCatching {
                YukiSpeechCapture.record { alive && capturing && generation == captureGeneration }
            }
            ui.post {
                if (!alive || generation != captureGeneration) return@post
                capturing = false
                val wav = result.getOrNull()
                if (wav == null) {
                    if (result.isFailure) overlay?.add(false,"माइक्रोफ़ोन चालू नहीं हो पाया। फिर से कोशिश कीजिए।")
                    prompt = Prompt.WAKE
                    conversationTurns = 0
                    overlay?.phase("idle")
                    schedule(500)
                    return@post
                }
                chatting = true
                overlay?.phase("thinking")
                network.execute {
                    val words = runCatching {
                        val payload = org.json.JSONObject().put("audio", android.util.Base64.encodeToString(wav,android.util.Base64.NO_WRAP))
                        val response = try { cloud("/transcribe",payload,access) } catch (e: CloudFailure) {
                            if(e.status==401 && !access.isNullOrEmpty()) cloud("/transcribe",payload,null) else throw e
                        }
                        org.json.JSONObject(String(response,Charsets.UTF_8)).getString("text")
                    }
                    ui.post {
                        if (!alive || generation != captureGeneration) return@post
                        chatting = false
                        val transcript = words.getOrNull().orEmpty().trim()
                        if (transcript.isEmpty()) {
                            val error=words.exceptionOrNull()
                            val message=when(error) {
                                is CloudFailure -> when(error.status) {
                                    400,413 -> "आवाज़ का प्रारूप सही नहीं था। फिर से बोलिए। (${error.status})"
                                    401,403 -> "साइन इन की जाँच कीजिए। (${error.status})"
                                    429 -> "अभी बहुत अनुरोध हैं। थोड़ी देर बाद बोलिए। (429)"
                                    else -> "आवाज़ पहचानने की सेवा अभी उपलब्ध नहीं है। (${error.status})"
                                }
                                is java.net.SocketTimeoutException -> "आवाज़ पहचानने में ज़्यादा समय लगा। फिर से कोशिश कीजिए।"
                                is java.net.UnknownHostException -> "आवाज़ की सेवा से संपर्क नहीं हो पाया। (DNS)"
                                null -> "आपकी आवाज़ साफ़ सुनाई नहीं दी। फिर से बोलिए।"
                                else -> "आवाज़ भेजने में दिक्कत हुई। (${error.javaClass.simpleName})"
                            }
                            overlay?.add(false,message)
                            prompt=Prompt.WAKE; conversationTurns=0; overlay?.phase("idle"); schedule(500)
                        } else handleWords(transcript,false)
                    }
                }
            }
        }
    }
    private fun cancelCapture() {
        captureGeneration++
        capturing = false
        localWakeActive = false
        recognizer?.cancel()
    }
    private fun finishSpeech(id: String?) {
        if (!alive || id != utterance.toString()) return
        overlay?.phase("idle"); speaking = false; schedule(350)
    }
    private fun ask(next: Prompt, message: String) {
        prompt = next; expires = SystemClock.elapsedRealtime() + 60000
        ui.removeCallbacks(listen); speaking = true; cancelCapture()
        val id = (++utterance).toString()
        overlay?.add(false,message)
        val reaction=when {
            listOf("माफ़","दुख","अफ़सोस","नहीं मिल").any { message.contains(it) } -> "sad"
            listOf("वाह","कमाल","खुशी","बढ़िया","ज़रूर").any { message.contains(it) } -> "happy"
            listOf("सच में","अरे","वाकई").any { message.contains(it) } -> "surprised"
            else -> "neutral"
        }
        overlay?.reaction(reaction)
        overlay?.phase("thinking")
        stopAudio(); tts?.stop()
        val access = token
        if (access == null || SystemClock.elapsedRealtime() < retryVoiceAt) { localVoice(id,message); return }
        network.execute {
            val bytes = runCatching { cloud("/speech", org.json.JSONObject().put("text",message.take(800)), access) }.getOrNull()
            ui.post {
                if (!alive || id != utterance.toString()) return@post
                if (bytes == null) {
                    retryVoiceAt = SystemClock.elapsedRealtime()+60000
                    localVoice(id,message)
                } else try {
                    val file = java.io.File.createTempFile("yuki-", ".mp3", cacheDir); audioFile=file; file.writeBytes(bytes)
                    val player = android.media.MediaPlayer(); audio=player; player.setDataSource(file.absolutePath)
                    player.setOnCompletionListener { stopAudio(); finishSpeech(id) }
                    player.setOnErrorListener { _,_,_ -> stopAudio(); localVoice(id,message); true }
                    player.setOnPreparedListener { if (alive && id == utterance.toString()) { overlay?.phase("speaking"); it.start() } }; player.prepareAsync()
                } catch (_:Exception) { stopAudio(); localVoice(id,message) }
            }
        }
    }
    private fun localVoice(id:String,message:String){
        if (!voiceReady || tts?.speak(message,TextToSpeech.QUEUE_FLUSH,null,id) != TextToSpeech.SUCCESS) {
            overlay?.add(false,"आवाज़ अभी उपलब्ध नहीं है। अपना इंटरनेट और साइन इन जाँचिए।")
            finishSpeech(id)
        } else {
            overlay?.phase("speaking")
            ui.postDelayed({ if(speaking && id==utterance.toString()) finishSpeech(id) },45000)
        }
    }
    private class CloudFailure(val status:Int): java.io.IOException("HTTP "+status)
    private fun cloud(path:String, body:org.json.JSONObject, access:String?):ByteArray {
        val conn=java.net.URL("https://animeplex-yuki.ttest.workers.dev"+path).openConnection() as java.net.HttpURLConnection
        try {
            conn.connectTimeout=12000; conn.readTimeout=60000; conn.requestMethod="POST"; conn.doOutput=true
            conn.instanceFollowRedirects=false
            if(!access.isNullOrEmpty()) conn.setRequestProperty("Authorization","Bearer "+access)
            conn.setRequestProperty("Content-Type","application/json")
            val bytes=body.toString().toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code=conn.responseCode
            if(code !in 200..299) throw CloudFailure(code)
            return conn.inputStream.use { it.readBytes() }
        } finally { conn.disconnect() }
    }
    private fun chat(words:String, typed:Boolean){
        val access=token
        if(chatting){overlay?.add(false,"एक पल, मैं जवाब दे रही हूँ।");return}
        ui.removeCallbacks(listen)
        cancelCapture()
        overlay?.phase("thinking")
        if(!typed) overlay?.add(true,words)
        val messages=org.json.JSONArray()
        overlay?.history()?.forEach { (user,text) ->
            messages.put(org.json.JSONObject().put("role",if(user) "user" else "assistant").put("content",text))
        }
        if (messages.length() == 0 || messages.optJSONObject(messages.length()-1)?.optString("role") != "user") {
            messages.put(org.json.JSONObject().put("role","user").put("content",words))
        }
        chatting=true
        network.execute {
            val reply=runCatching {
                org.json.JSONObject(String(cloud("/chat",org.json.JSONObject().put("messages",messages),access),Charsets.UTF_8)).getString("reply")
            }.getOrElse { if(it.message=="HTTP 401") "AnimePlex फिर से खोलकर साइन इन जाँचिए।" else "अभी जवाब नहीं दे पा रही हूँ। फिर से कोशिश कीजिए।" }
            ui.post { chatting=false; if(alive) ask(Prompt.COMMAND,reply) }
        }
    }
    private fun typed(words:String){ if(!chatting && !speaking) { cancelCapture(); handleWords(words,true) } }

    override fun onResults(results: Bundle?) {
        if (speaking || !alive || !localWakeActive) return
        localWakeActive=false
        val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        handleWords(words,false)
    }
    private fun handleWords(words:String, typed:Boolean) {
        triedAlternateLanguage = false
        val phrase = words.lowercase().trim(' ','.','!','?')
        if (SystemClock.elapsedRealtime() > expires) prompt = Prompt.WAKE
        val aliases = mutableListOf(name.lowercase())
        if (name.equals("Yuki", true)) aliases.addAll(listOf("यूकी", "युकी", "यु क़ी", "यूकि"))
        val called = aliases.any { phrase.contains(it) }
        if(called && !typed) conversationTurns=5
        when {
            phrase.isEmpty() -> { overlay?.phase("idle"); schedule(350) }
            prompt == Prompt.CONFIRM -> {
                if (phrase in setOf("yes","haan","ha","हाँ","हां","यस","जी हाँ")) { stopSelf(); return }
                ask(Prompt.WAKE, "ठीक है")
            }
            prompt == Prompt.TITLE -> {
                prompt = Prompt.WAKE
                overlay?.collapse()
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
            !typed && !called && prompt == Prompt.WAKE -> { overlay?.phase("idle"); schedule(250) }
            listOf("sleep","stop","सो जाओ","स्लीप","स्टॉप","बंद").any { it in phrase } ->
                ask(Prompt.CONFIRM, "क्या मैं सो जाऊँ?")
            listOf("hindi","हिंदी","हिन्दी","language","भाषा","लैंग्वेज",
                "not playing","play nahi","चल नहीं","नहीं चल","प्ले नहीं","playback issue").any { it in phrase } -> {
                prompt = Prompt.WAKE; checkHindi(true, 0); schedule(400)
            }
            listOf("movie","film","मूवी","फिल्म","फ़िल्म").any { it in phrase } &&
                listOf("dekh","play","watch","देख","चला","चलाओ","प्ले").any { it in phrase } ->
                ask(Prompt.TITLE, "कौन सी मूवी देखनी है? नाम बताइए")
            called && aliases.any { it == phrase } -> ask(Prompt.COMMAND, "हाँ, मैं सुन रही हूँ। बोलिए।")
            else -> chat(words,typed)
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
        if (!localWakeActive) return
        localWakeActive = false
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
            // No manual language pack requirement. The avatar tap still opens
            // cloud transcription even when Android has no local recognizer.
            recognizer?.destroy(); recognizer=null
            overlay?.phase("idle")
            return
        }
        overlay?.phase("idle")
        schedule(if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 350 else 3500)
    }
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() { if(localWakeActive) overlay?.phase("listening") }
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() { if(localWakeActive) overlay?.phase("thinking") }
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
    override fun onDestroy() {
        alive = false; cancelCapture(); instance = null; ui.removeCallbacksAndMessages(null)
        microphone.shutdownNow(); network.shutdownNow(); stopAudio(); recognizer?.destroy(); tts?.stop(); tts?.shutdown()
        overlay?.close(); overlay=null
        super.onDestroy()
    }
}
