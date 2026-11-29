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
import android.view.*
import android.webkit.*
import android.widget.TextView
import io.flutter.plugin.common.MethodChannel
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
    private var speaking = false
    @Volatile private var alive = true
    private var pendingMovie: String? = null
    private var movieBusy = false
    private var catalogBusy = false
    private var lastMovie: String? = null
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
        schedule(300)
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
        if (alive && !speaking && !capturing && !chatting && !movieBusy && !catalogBusy && (prompt != Prompt.WAKE || recognizer != null)) ui.postDelayed(listen, delay)
    }
    private fun recognitionLanguage(): String {
        val english = if (prompt == Prompt.TITLE) !triedAlternateLanguage else englishOnly
        return if (english) "en-IN" else "hi-IN"
    }
    private fun beginConversation() {
        if (!alive || speaking || chatting || capturing || movieBusy || catalogBusy) return
        conversationTurns = 8
        prompt = Prompt.COMMAND
        overlay?.phase("listening")
        expires = SystemClock.elapsedRealtime() + 60000
        ui.removeCallbacks(listen)
        localWakeActive = false
        recognizer?.cancel()
        // Explicit interaction starts a bounded cloud voice session; idle wake
        // recognition, if available, stays on the device and never uploads audio.
        ui.postDelayed({ if (alive && !speaking && !chatting) captureSpeech() }, 200)
    }
    private fun listenNow() {
        if (!alive || speaking || chatting || capturing || movieBusy || catalogBusy) return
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
        if (!alive || speaking || chatting || capturing || movieBusy || catalogBusy) return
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
                                    400 -> "आवाज़ का प्रारूप सही नहीं था। फिर से बोलिए। (400)"
                                    413 -> "आवाज़ की रिकॉर्डिंग बड़ी हो गई। छोटा वाक्य बोलिए। (413)"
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
                        } else { expires=SystemClock.elapsedRealtime()+60000; handleWords(transcript,false) }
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
        stopAudio()
        val access = token
        if (access.isNullOrBlank()) {
            voiceUnavailable(id,"ElevenLabs की आवाज़ के लिए साइन इन कीजिए।")
            return
        }
        network.execute {
            val result = runCatching { cloud("/speech", org.json.JSONObject().put("text",message.take(800)), access) }
            ui.post {
                if (!alive || id != utterance.toString()) return@post
                val bytes=result.getOrNull()
                if (bytes == null || bytes.isEmpty()) {
                    val error=result.exceptionOrNull()
                    val note=when ((error as? CloudFailure)?.status) {
                        401,403 -> "ElevenLabs की आवाज़ के लिए साइन इन फिर से जाँचिए।"
                        402 -> "आवाज़ का क्रेडिट खत्म हो गया है।"
                        429 -> "आवाज़ की सेवा अभी व्यस्त है। थोड़ी देर बाद कोशिश कीजिए।"
                        502 -> when ((error as? CloudFailure)?.reason) {
                            "VOICE_AUTH" -> "आवाज़ की सेवा की अनुमति जाँचने की ज़रूरत है।"
                            "VOICE_SELECTION" -> "चुनी हुई आवाज़ अभी उपलब्ध नहीं है।"
                            else -> "आवाज़ की सेवा अभी उपलब्ध नहीं है। जवाब चैट में है।"
                        }
                        else -> "ElevenLabs की आवाज़ अभी उपलब्ध नहीं है। जवाब चैट में है।"
                    }
                    voiceUnavailable(id,note)
                } else try {
                    val file = java.io.File.createTempFile("yuki-", ".mp3", cacheDir); audioFile=file; file.writeBytes(bytes)
                    val player = android.media.MediaPlayer(); audio=player; player.setDataSource(file.absolutePath)
                    player.setOnCompletionListener { stopAudio(); finishSpeech(id) }
                    player.setOnErrorListener { _,_,_ -> stopAudio(); voiceUnavailable(id,"ElevenLabs की आवाज़ चल नहीं पाई।"); true }
                    player.setOnPreparedListener { if (alive && id == utterance.toString()) { overlay?.phase("speaking"); it.start() } }; player.prepareAsync()
                } catch (_:Exception) { stopAudio(); voiceUnavailable(id,"ElevenLabs की आवाज़ चल नहीं पाई।") }
            }
        }
    }
    private fun voiceUnavailable(id:String,message:String) {
        if (!alive || id != utterance.toString()) return
        overlay?.add(false,message)
        finishSpeech(id)
    }
    private class CloudFailure(val status:Int,val reason:String=""): java.io.IOException("HTTP "+status)
    private fun cloud(path:String, body:org.json.JSONObject, access:String?):ByteArray {
        val conn=java.net.URL("https://animeplex-yuki.ttest.workers.dev"+path).openConnection() as java.net.HttpURLConnection
        try {
            conn.connectTimeout=12000; conn.readTimeout=60000; conn.requestMethod="POST"; conn.doOutput=true
            conn.instanceFollowRedirects=false
            if(!access.isNullOrEmpty()) conn.setRequestProperty("Authorization","Bearer "+access)
            conn.setRequestProperty("Content-Type","application/json")
            // Base64 contains no JSON quote or backslash. Avoid Android's
            // optional slash escaping so audio uploads stay compact.
            val json=if(path=="/transcribe") "{\"audio\":\""+body.getString("audio")+"\"}" else body.toString()
            val bytes=json.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code=conn.responseCode
            if(code !in 200..299) {
                val reason=runCatching { conn.errorStream?.bufferedReader()?.use { org.json.JSONObject(it.readText()).optString("error") }.orEmpty() }.getOrDefault("")
                throw CloudFailure(code,reason)
            }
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
            val result=runCatching {
                org.json.JSONObject(String(cloud("/chat",org.json.JSONObject().put("messages",messages),access),Charsets.UTF_8))
            }.getOrElse { org.json.JSONObject().put("action","other").put("reply","अभी जवाब नहीं दे पा रही हूँ। फिर से कोशिश कीजिए।") }
            ui.post {
                chatting=false
                if(!alive) return@post
                val title=result.optString("title").trim().take(120)
                when(result.optString("action")) {
                    "play" -> if(title.isNotBlank()) startMovie(title) else ask(Prompt.TITLE,"कौन सी फ़िल्म देखनी है?")
                    "ask_title" -> ask(Prompt.TITLE,"कौन सी फ़िल्म देखनी है?")
                    "repeat" -> ask(Prompt.TITLE,"नाम साफ़ समझ नहीं आया। फ़िल्म का नाम फिर से बोलो।")
                    "catalog","recommend" -> catalog(result.optString("action"),title)
                    "hindi" -> checkHindi(true,0)
                    else -> ask(Prompt.COMMAND,result.optString("reply","मैं AnimePlex में क्या देखने में मदद करूँ?"))
                }
            }
        }
    }
    private fun typed(words:String){ if(!chatting && !speaking && !movieBusy && !catalogBusy) { cancelCapture(); handleWords(words,true) } }

    override fun onResults(results: Bundle?) {
        if (speaking || !alive || !localWakeActive) return
        localWakeActive=false
        val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        handleWords(words,false)
    }
    private fun handleWords(words:String, typed:Boolean) {
        if(movieBusy || catalogBusy) return
        triedAlternateLanguage = false
        var phrase = words.lowercase().trim(' ','.','!','?')
        if (SystemClock.elapsedRealtime() > expires) prompt = Prompt.WAKE
        val aliases = mutableListOf(name.lowercase())
        if (name.equals("Yuki", true)) aliases.addAll(listOf("यूकी", "युकी", "यु क़ी", "यूकि"))
        val called = aliases.any { phrase.startsWith(it) }
        if(called) {
            conversationTurns=8
            aliases.firstOrNull { phrase.startsWith(it) }?.let { phrase=phrase.removePrefix(it).trim(' ', ',', '।') }
        }
        if (!typed && !called && prompt==Prompt.WAKE) { overlay?.phase("idle");schedule(300);return }
        if(!typed) overlay?.add(true,words)
        if (phrase.isEmpty()) { ask(Prompt.COMMAND,"हाँ, मैं सुन रही हूँ। बोलो।"); return }
        if (prompt==Prompt.CONFIRM) {
            if (phrase in setOf("yes","haan","ha","हाँ","हां","यस","जी हाँ")) { stopSelf();return }
            ask(Prompt.COMMAND,"ठीक है।");return
        }
        if(phrase in setOf("sleep","stop","सो जाओ","स्लीप","स्टॉप","बंद हो जाओ")) {
            ask(Prompt.CONFIRM,"क्या मैं सो जाऊँ?");return
        }
        if (listOf("हिंदी ऑडियो","हिन्दी ऑडियो","hindi audio","hindi language","ऑडियो हिंदी","भाषा बदल","प्ले नहीं","चल नहीं","नहीं चल").any { it in phrase }) {
            checkHindi(true,0);return
        }
        if (phrase.length>120) { ask(Prompt.COMMAND,"थोड़ा छोटा वाक्य बोलो।");return }
        if (prompt==Prompt.TITLE) {
            if (phrase in setOf("वही","same","वही वाली","वही फ़िल्म") && lastMovie!=null) startMovie(lastMovie!!) else {
                // Let the brain correct/transliterate a spoken title in context.
                chat(words,true)
            }
            return
        }
        if (phrase in setOf("movie chalao","play movie","मूवी चलाओ","फिल्म चलाओ","फ़िल्म चलाओ","कोई मूवी चलाओ","movie play karo","प्ले मूवी")) {
            ask(Prompt.TITLE,"कौन सी फ़िल्म देखनी है?");return
        }
        val direct=Regex("^(?:play|प्ले)\\s+(.+)$",RegexOption.IGNORE_CASE).find(phrase)?.groupValues?.get(1)
            ?: Regex("^(.+?)\\s+(?:movie|film|मूवी|फिल्म|फ़िल्म)?\\s*(?:chalao|chalado|play karo|चलाओ|चला दो|प्ले करो)$",RegexOption.IGNORE_CASE).find(phrase)?.groupValues?.get(1)
        if(typed && direct!=null && direct.matches(Regex("[a-zA-Z0-9 .:'’!&()\\-]+"))) {
            val title=direct.replace(Regex("(?i)\\s+(movie|film)$"),"").trim()
            if(title.isNotBlank() && title !in setOf("movie","film","some","a")) { startMovie(title);return }
        }
        chat(words,true)
    }
    private fun startMovie(title:String) {
        if(!alive || movieBusy || catalogBusy || title.isBlank()) return
        movieBusy=true
        lastMovie=title
        prompt=Prompt.WAKE
        ui.removeCallbacks(listen);cancelCapture()
        overlay?.collapse()
        overlay?.add(false,"रुको, मैं तुम्हारे लिए फ़िल्म ढूँढ रही हूँ।")
        overlay?.phase("searching")
        pendingMovie=title
        val launch=packageManager.getLaunchIntentForPackage(packageName)
        if (launch!=null) runCatching { startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
        if(MainActivity.current?.get()?.hasWindowFocus()==true) deliverMovie()
        ui.postDelayed({
            if(alive && movieBusy && pendingMovie!=null) { pendingMovie=null; movieBusy=false;ask(Prompt.COMMAND,"AnimePlex खोलो, ताकि मैं फ़िल्म ढूँढ सकूँ।") }
        },10000)
    }
    fun deliverMovie() {
        val title=pendingMovie ?: return
        val target=bridge ?: return
        pendingMovie=null
        target.invokeMethod("movie",title,object:MethodChannel.Result {
            override fun success(value:Any?) {
                if(!alive) return
                movieBusy=false
                if(value is String && value.isEmpty()) {
                    overlay?.reaction("happy");overlay?.phase("idle")
                    overlay?.add(false,"फ़िल्म का प्लेयर खुल गया।");prompt=Prompt.WAKE;schedule(350)
                } else ask(Prompt.COMMAND,(value as? String)?.takeIf{it.isNotBlank()} ?: "फ़िल्म नहीं खुल पाई।")
            }
            override fun error(code:String,message:String?,details:Any?) { movieBusy=false;if(alive)ask(Prompt.COMMAND,"फ़िल्म नहीं खुल पाई।") }
            override fun notImplemented() { movieBusy=false;if(alive)ask(Prompt.COMMAND,"AnimePlex फिर से खोलो।") }
        })
    }
    private fun catalog(action:String,title:String) {
        if(movieBusy || catalogBusy) return
        val target=bridge ?: run { ask(Prompt.COMMAND,"AnimePlex खोलो, फिर मैं ढूँढूँगी।");return }
        catalogBusy=true;overlay?.phase("searching")
        target.invokeMethod("catalog",mapOf("action" to action,"title" to title),object:MethodChannel.Result {
            override fun success(value:Any?) { catalogBusy=false;if(alive) ask(Prompt.COMMAND,(value as? String)?.takeIf{it.isNotBlank()} ?: "अभी कोई नतीजा नहीं मिला।") }
            override fun error(code:String,message:String?,details:Any?) { catalogBusy=false;if(alive)ask(Prompt.COMMAND,"अभी जानकारी नहीं मिल पाई।") }
            override fun notImplemented() { catalogBusy=false;if(alive)ask(Prompt.COMMAND,"AnimePlex फिर से खोलो।") }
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
        microphone.shutdownNow(); network.shutdownNow(); stopAudio(); recognizer?.destroy()
        overlay?.close(); overlay=null
        super.onDestroy()
    }
}
