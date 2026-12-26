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
import java.util.Locale
import android.view.*
import android.webkit.*
import android.widget.TextView
import io.flutter.plugin.common.MethodChannel
import kotlin.math.roundToInt

class YukiService : Service() {
    companion object {
        var sessionToken: String? = null
        var bridge: MethodChannel? = null
        var privateDownloadBridge: MethodChannel? = null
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

    private val runtime by lazy { YukiRuntime(this) }
    private val runtimeCheck = object : Runnable {
        override fun run() {
            if(!alive) return
            network.execute { runtime.check() }
            ui.postDelayed(this,6*60*60*1000L)
        }
    }
    private val phoneActions by lazy { YukiPhoneActions(this) }
    private val prefs by lazy { getSharedPreferences("yuki", MODE_PRIVATE) }
    private val profile get() = prefs.getString("profile", "")
    private val name get() = prefs.getString("name/" + profile, "Yuki") ?: "Yuki"
    private val ui = Handler(Looper.getMainLooper())
    private val windows by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private var overlay: YukiOverlay? = null
    private var stageOnly = false
    private var stageScope: String? = null
    private var stageMicEnabled = false
    private var stageEpoch=0
    private val network = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var chatting = false
    @Volatile private var captureGeneration = 0
    @Volatile private var capturing = false
    private var conversationTurns = 0
    private var token: String? = sessionToken

    private var overlayScope: String? = null
    private fun tokenOwner(value: String?): String? {
        if (value.isNullOrBlank()) return "local"
        return runCatching {
            val payload = value.split('.')[1]
            val decoded = android.util.Base64.decode(payload, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
            org.json.JSONObject(String(decoded, Charsets.UTF_8)).optString("sub").takeIf { it.isNotBlank() }
        }.getOrNull()
    }
    private fun sessionMatchesScope(): Boolean {
        val owner = tokenOwner(token) ?: return false
        return overlayScope == profile && overlayScope?.substringBefore('/') == owner
    }
    fun updateToken(value: String?) {
        val changed = tokenOwner(token) != tokenOwner(value)
        token = value
        if (changed && !sessionMatchesScope()) {
            cancelCapture()
            stopAudio()
            overlay?.close()
            overlay = null
            overlayScope = null
            stopSelf()
        }
    }
    private var himaSpeech: YukiHimaSpeech? = null
    private var tinySpeech: YukiTinyVocaSpeech? = null
    private var indicSpeech: YukiTinyVocaSpeech? = null
    private var extraSpeech: YukiExtraWebSpeech? = null
    private var modelFailedForUtterance = false
    private fun stopAudio() { stopVoiceInterrupt(); himaSpeech?.cancel(); tinySpeech?.cancel(); indicSpeech?.cancel(); extraSpeech?.cancel(); tts?.stop() }
    internal fun releaseHimaForLab() {
        if (speaking) { stopAudio(); finishSpeech(utterance.toString()) }
        himaSpeech?.close(); himaSpeech = null
        tinySpeech?.close(); tinySpeech = null
        indicSpeech?.close(); indicSpeech=null; extraSpeech?.close(); extraSpeech=null
    }

    private var recognizer: SpeechRecognizer? = null
    private var interruptRecognizer: SpeechRecognizer? = null
    private var speaking = false
    @Volatile private var alive = true
    private var pendingMovie: Map<String,Any?>? = null
    private var movieBusy = false
    private var catalogBusy = false
    private var lastMovie: String? = null
    private var speechSegments: List<Pair<String,String>> = emptyList()
    private var activeSegment = -1
    private val moods = setOf("neutral","happy","sad","angry","love","caring","sleepy","sleep","surprised","laugh","cry","confused","shy","scared","thinking","bored","excited","dance","greeting","goodbye")
    private enum class Prompt { WAKE, COMMAND, TITLE, CONFIRM }
    private var prompt = Prompt.WAKE
    private var expires = 0L
    private val listen = Runnable { listenNow() }
    private var utterance = 0
    private var idleWakeAvailable = false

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
        val stageActive = YukiStageActivity.activeFor(profile.orEmpty()) != null
        val floatingEnabled = prefs.getBoolean("enabled/"+profile,false) && Settings.canDrawOverlays(this)
        stageOnly = stageActive && !floatingEnabled
        if(stageActive)stageScope=profile.orEmpty()
        if (!stageActive && !floatingEnabled) { stopSelf(); return }
        tts = TextToSpeech(this) { status ->
            ui.post {
                if (alive && status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) { ui.post { onSegmentStart(id) } }
                        override fun onDone(id: String?) { ui.post { onSegmentDone(id) } }
                        override fun onError(id: String?) { ui.post { if (id != null) voiceUnavailable(id.substringBefore(":"), "Phone ki voice available nahi hai.") } }
                    })
                }
            }
        }
        runtime.prune()
        reloadModel()
        ui.post(runtimeCheck)
        idleWakeAvailable = onDeviceAvailable()
        schedule(300)
        // Prewarm installed native pack before the first reply, without a new download.
        if (YukiHimaChoice.get(this,profile.orEmpty()) == YukiHimaChoice.TINY) {
            YukiTinyVocaNative.warm(this)
        } else if (YukiHimaNative.installed(this) && YukiHimaChoice.get(this,profile.orEmpty()) in YukiHimaChoice.voices) {
            (himaSpeech ?: YukiHimaSpeech(this).also { himaSpeech=it }).warm()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    fun reloadModel() {
        overlay?.close(); overlay=null
        val uri = prefs.getString("model/" + profile, null)
        // Older downloaded runtime bundles only understand VRM characters.
        val cachedRuntime = if (prefs.getString("modelKind/" + profile, null) == "glb") null else runtime.snapshot()
        val avatar: View = if (uri == null || stageOnly) TextView(this).apply {
            text = "🎙 " + name
            setTextColor(Color.WHITE); setBackgroundColor(0xaa292339.toInt())
            gravity = Gravity.CENTER
        } else WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest) = true
                override fun onPageFinished(v: WebView, url: String) {
                    if(cachedRuntime == null) return
                    fun verify(attempt: Int) {
                        if(!alive || !v.isAttachedToWindow) return
                        v.evaluateJavascript("window.yukiRemoteFailed ? 2 : (window.yukiRuntimeReady ? 1 : 0)") { value ->
                            if(value=="2") {
                                network.execute { runtime.reject(cachedRuntime) }
                            } else if(value!="1" && attempt<8) {
                                ui.postDelayed({ verify(attempt+1) },2000)
                            }
                        }
                    }
                    ui.postDelayed({ verify(0) },1500)
                }
                override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                    val u = req.url
                    if (u.scheme == "https" && u.host == "appassets.androidplatform.net") {
                        try {
                            if (u.path == "/avatar.vrm") return WebResourceResponse("application/octet-stream", null,
                                contentResolver.openInputStream(Uri.parse(uri)))
                            if (u.path == "/remote-bundle.js") {
                                val stream=runtime.open(cachedRuntime,"bundle.js")
                                if(stream!=null) return WebResourceResponse("text/javascript","UTF-8",stream)
                            }
                            val remoteMotion=u.path.orEmpty()
                            if(Regex("^/remote-motions/[a-z0-9-]+[.]vrma$").matches(remoteMotion)) {
                                val name=remoteMotion.removePrefix("/remote-")
                                return WebResourceResponse("model/gltf-binary",null,runtime.open(cachedRuntime,name) ?: assets.open("yuki/"+name))
                            }
                            if (u.path == "/bundle.js" || u.path == "/avatar.js") return WebResourceResponse("text/javascript", "UTF-8", assets.open("yuki" + u.path))
                            if (u.path == "/index.html") return WebResourceResponse("text/html", "UTF-8", assets.open("yuki/avatar.html"))
                            val motionPath = u.path.orEmpty()
                            if (Regex("^/motions/[a-z0-9-]+[.]vrma$").matches(motionPath)) return WebResourceResponse("model/gltf-binary", null, assets.open("yuki" + motionPath))
                        } catch (_: Exception) {}
                    }
                    if (cachedRuntime == null && u.scheme == "https" && u.host == "cdn.jsdelivr.net" &&
                        (u.path.orEmpty().startsWith("/npm/three@0.180.0/") ||
                         u.path == "/npm/@pixiv/three-vrm@3.4.2/lib/three-vrm.module.min.js" ||
                         u.path == "/npm/@pixiv/three-vrm-animation@3.4.2/lib/three-vrm-animation.module.min.js")) return null
                    return WebResourceResponse("text/plain","utf-8", java.io.ByteArrayInputStream(byteArrayOf()))
                }
            }
            loadUrl("https://appassets.androidplatform.net/index.html"+if(cachedRuntime!=null) "?runtime=remote" else "")
        }
        overlayScope = profile.orEmpty()
        overlay = YukiOverlay(this, avatar, name, overlayScope.orEmpty(),
            { beginConversation() }, ::typed, stageOnly)
        if(stageScope!=null)overlay?.setStageOpen(true)

    }

    internal fun stageAvailable(scope:String):Boolean = alive && overlay!=null && overlayScope==scope && sessionMatchesScope() && YukiStageActivity.activeFor(scope)!=null
    internal fun stageEnter(scope:String){
        if(!stageAvailable(scope))return
        stageScope=scope;stageMicEnabled=false;stageEpoch++;ui.removeCallbacks(listen);cancelCapture();stopVoiceInterrupt()
        overlay?.setStageOpen(true)
        YukiStageActivity.phase(scope,if(speaking)"speaking" else if(chatting)"thinking" else "idle")
    }
    internal fun stageExit(scope:String){
        if(stageScope!=scope)return
        stageEpoch++;stageScope=null;stageMicEnabled=false;ui.removeCallbacks(listen);cancelCapture();utterance++;speaking=false;stopAudio();prompt=Prompt.WAKE;conversationTurns=0
        if(stageOnly){stopSelf();return}
        overlay?.phase("idle");overlay?.setStageOpen(false);schedule(350)
    }
    internal fun stageSend(scope:String,words:String):Boolean = stageAvailable(scope) && typed(words)
    internal fun stageMic(scope:String,enable:Boolean){
        if(!stageAvailable(scope))return
        stageScope=scope;stageMicEnabled=enable
        if(enable)beginConversation() else {ui.removeCallbacks(listen);cancelCapture();stopVoiceInterrupt();prompt=Prompt.WAKE;conversationTurns=0;if(!speaking&&!chatting)overlay?.phase("idle")}
    }
    private fun onDeviceAvailable(): Boolean =
        Build.VERSION.SDK_INT >= 31 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)

    private fun schedule(delay: Long) {
        ui.removeCallbacks(listen)
        if (alive && (stageScope==null || stageMicEnabled) && (stageScope!=null || overlay?.isChatOpen()!=true) && !speaking && !capturing && !chatting && !movieBusy && !catalogBusy &&
            (prompt != Prompt.WAKE || idleWakeAvailable)) ui.postDelayed(listen, delay)
    }
    private fun beginConversation() {
        if (!alive || chatting || movieBusy || catalogBusy) return
        if (speaking) { utterance++; speaking = false; stopAudio() }
        ui.removeCallbacks(listen)
        cancelCapture()
        conversationTurns=8
        prompt=Prompt.COMMAND
        expires=SystemClock.elapsedRealtime()+60000
        overlay?.phase("listening")
        ui.postDelayed({ if(alive && !speaking && !chatting && !capturing) listenNow() },200)
    }
    private fun listenNow() {
        if (!alive || (stageScope!=null&&!stageMicEnabled) || speaking || chatting || capturing || movieBusy || catalogBusy) return
        if(stageScope!=null){prompt=Prompt.COMMAND;expires=SystemClock.elapsedRealtime()+60000;startPhoneRecognition(false,0);return}
        if(prompt!=Prompt.WAKE && conversationTurns>0 && SystemClock.elapsedRealtime()<=expires) {
            conversationTurns--
            startPhoneRecognition(false,0)
        } else {
            prompt=Prompt.WAKE
            if(idleWakeAvailable) startPhoneRecognition(true,0)
        }
    }
    private fun startPhoneRecognition(wake:Boolean,attempt:Int) {
        if(!alive || speaking || chatting || capturing || movieBusy || catalogBusy) return
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
            if(!wake) overlay?.add(false,"बात करने के लिए माइक्रोफ़ोन की अनुमति चाहिए।")
            return
        }
        val local=onDeviceAvailable() && attempt<2
        if(wake && !local) { idleWakeAvailable=false; return }
        val first=if(prompt==Prompt.TITLE) "en-IN" else "hi-IN"
        val second=if(first=="hi-IN") "en-IN" else "hi-IN"
        val language=if(attempt%2==0) first else second
        val generation=++captureGeneration
        capturing=true
        if(!wake) overlay?.phase("listening")
        val service=runCatching {
            if(local && Build.VERSION.SDK_INT>=31) SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            else SpeechRecognizer.createSpeechRecognizer(this)
        }.getOrNull()
        if(service==null) {
            phoneRecognitionError(generation,wake,attempt,SpeechRecognizer.ERROR_CLIENT)
            return
        }
        recognizer=service
        service.setRecognitionListener(object:RecognitionListener {
            override fun onReadyForSpeech(params:Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB:Float) {}
            override fun onBufferReceived(buffer:ByteArray?) {}
            override fun onEndOfSpeech() { if(generation==captureGeneration && !wake) overlay?.phase("thinking") }
            override fun onPartialResults(partialResults:Bundle?) {}
            override fun onEvent(eventType:Int,params:Bundle?) {}
            override fun onError(error:Int) { phoneRecognitionError(generation,wake,attempt,error) }
            override fun onResults(results:Bundle?) {
                if(!alive || generation!=captureGeneration || !capturing) return
                val candidates=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val scores=results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                val raw=candidates.firstOrNull()?.trim().orEmpty()
                if(raw.isBlank() || (scores!=null && scores.isNotEmpty() && scores[0]>=0f && scores[0]<.35f)) {
                    phoneRecognitionError(generation,wake,attempt,SpeechRecognizer.ERROR_NO_MATCH);return
                }
                cancelCapture()
                if(!wake) expires=SystemClock.elapsedRealtime()+60000
                // Preserve native Hindi spelling for the AI, but render user speech
                // in Roman script. The Worker normalizes title output as before.
                handleWords(raw,false)
            }
        })
        try {
            service.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE,language)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,5)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,false)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,local)
                if(Build.VERSION.SDK_INT>=34 && !wake) {
                    putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION",true)
                    putStringArrayListExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES",arrayListOf("hi-IN","en-IN"))
                    putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH","balanced")
                    putStringArrayListExtra("android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES",arrayListOf("hi-IN","en-IN"))
                }
            })
            ui.postDelayed({
                if(alive && generation==captureGeneration && capturing)
                    phoneRecognitionError(generation,wake,attempt,SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            },15000)
        } catch(_:Exception) { phoneRecognitionError(generation,wake,attempt,SpeechRecognizer.ERROR_CLIENT) }
    }
    private fun phoneRecognitionError(generation:Int,wake:Boolean,attempt:Int,error:Int) {
        if(!alive || generation!=captureGeneration || !capturing) return
        cancelCapture()
        overlay?.phase("idle")
        if(wake) {
            if(error==SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error==SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                error==SpeechRecognizer.ERROR_CLIENT || error==SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) idleWakeAvailable=false
            else schedule(1800)
            return
        }
        val retry=error==SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error==SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
            error==SpeechRecognizer.ERROR_CLIENT || error==SpeechRecognizer.ERROR_SERVER || error==SpeechRecognizer.ERROR_NETWORK ||
            error==SpeechRecognizer.ERROR_NETWORK_TIMEOUT || error==SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        if(retry && attempt<3) {
            val next=if(attempt<2 && !onDeviceAvailable()) 2 else attempt+1
            ui.postDelayed({ if(alive && !capturing && !speaking && !chatting && prompt!=Prompt.WAKE) startPhoneRecognition(false,next) },400)
            return
        }
        if(error==SpeechRecognizer.ERROR_NO_MATCH || error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            overlay?.add(false,"आवाज़ साफ़ नहीं सुनाई दी। फिर से बोलो।")
            // Wait for a deliberate tap instead of looping on silence.
        } else {
            overlay?.add(false,"फ़ोन की आवाज़ पहचान अभी उपलब्ध नहीं है। फ़ोन में हिंदी या English voice typing चालू करो, या लिखकर बताओ।")
        }
        prompt=Prompt.WAKE;conversationTurns=0;schedule(1200)
    }
    private fun cancelCapture() {
        captureGeneration++
        capturing=false
        val old=recognizer;recognizer=null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }
    private fun stopVoiceInterrupt() {
        val old = interruptRecognizer
        interruptRecognizer = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }

    // On-device only: listen for an explicit name + stop phrase during a reply.
    // Avoid open-ended cloud microphone capture and don't execute partial commands.
    private fun startVoiceInterrupt(id: String?) {
        if(stageScope!=null&&!stageMicEnabled)return
        if (!alive || !speaking || id != utterance.toString() || !onDeviceAvailable() ||
            Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        stopVoiceInterrupt()
        val service = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) }.getOrNull() ?: return
        interruptRecognizer = service
        fun active() = alive && speaking && id == utterance.toString() && interruptRecognizer === service
        fun match(results: Bundle?): Boolean {
            val aliases = mutableListOf(name.lowercase(Locale.ROOT))
            if (name.equals("Yuki",true)) aliases.addAll(listOf("यूकी","युकी","यूकि","यु क़ी"))
            return results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().any { raw ->
                val phrase = raw.lowercase(Locale.ROOT).trim().replace(Regex("[.!?।,]"),"").trim()
                aliases.any { alias -> phrase.startsWith(alias + " ") &&
                    phrase.removePrefix(alias).trim() in setOf("ruko","stop","wait","ruk jao","रुको","रुक जाओ","बस","स्टॉप") }
            }
        }
        fun check(results: Bundle?) {
            if (active() && match(results)) beginConversation()
        }
        service.setRecognitionListener(object: RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) { check(partialResults) }
            override fun onResults(results: Bundle?) { check(results); if (active()) stopVoiceInterrupt() }
            override fun onError(error: Int) { if (active()) stopVoiceInterrupt() }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        runCatching {
            service.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                if (Build.VERSION.SDK_INT >= 34) {
                    putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH","balanced")
                    putStringArrayListExtra("android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES",arrayListOf("hi-IN","en-IN"))
                }
            })
        }.onFailure { stopVoiceInterrupt() }
    }
    private fun finishSpeech(id: String?) {
        if (!alive || id != utterance.toString()) return
        stopVoiceInterrupt(); speechSegments=emptyList(); activeSegment=-1; overlay?.phase("idle"); speaking = false; schedule(350)
    }
    private fun ask(next: Prompt, message: String, emotion: String = "", localOnly: Boolean = false, reactions: org.json.JSONArray? = null, intensity: Double = .75) {
        prompt = next; expires = SystemClock.elapsedRealtime() + 60000
        ui.removeCallbacks(listen); speaking = true; cancelCapture()
        val id = (++utterance).toString()
        val visible=if(message.any { Character.isSurrogate(it) || it in '\u2600'..'\u27ff' }) message else message+" 🙂"
        if(localOnly) overlay?.localReply(visible) else overlay?.add(false,visible)
        val mood = message.lowercase(java.util.Locale.ROOT)
        fun has(vararg words: String) = words.any { mood.contains(it) }
        val reaction = when {
            has("डांस","नाच","dance") -> "dance"
            has("सो रही","सोने जा","good night","sleeping") -> "sleep"
            has("नींद","थक गई","sleepy","yawn") -> "sleepy"
            has("गुस्सा","नाराज़","angry") -> "angry"
            has("प्यार","love you","दिल से") -> "love"
            has("शर्म","shy","embarrassed") -> "shy"
            has("रो रही","आँसू","crying") -> "cry"
            has("डर","scared","भय") -> "scared"
            has("हाहा","हाहाहा","haha","हँसी") -> "laugh"
            has("समझ नहीं","confused","उलझन") -> "confused"
            has("सोच रही","thinking") -> "thinking"
            has("बोर","bored") -> "bored"
            has("अलविदा","bye","फिर मिलेंगे") -> "goodbye"
            has("नमस्ते","hello","हेलो") -> "greeting"
            has("माफ़","दुख","अफ़सोस","नहीं मिल","sad") -> "sad"
            has("सच में","अरे","वाकई","surprised") -> "surprised"
            has("बहुत उत्साहित","excited") -> "excited"
            has("वाह","कमाल","खुशी","बढ़िया","ज़रूर","happy") -> "happy"
            else -> "neutral"
        }
        val selectedMood=emotion.takeIf { it in moods && it!="neutral" } ?: reaction
        overlay?.reaction(selectedMood,intensity)
        overlay?.phase("thinking")
        stopAudio()
        val pieces=mutableListOf<Pair<String,String>>()
        if(reactions!=null) for(i in 0 until minOf(4,reactions.length())){
            val item=reactions.optJSONObject(i)?:continue
            val moodName=item.optString("emotion")
            val spoken=item.optString("text").trim()
            if(moodName in moods&&spoken.isNotBlank()) pieces.add(moodName to spoken)
        }
        fun plain(text:String)=text.replace(Regex("[\\p{So}\\p{Sk}\\uFE0F\\u200D]"),"").replace(Regex("\\s+")," ").trim()
        // One model speech session, not one request per emotional sentence.
        val modelSelected=YukiHimaChoice.get(this,profile.orEmpty()) in YukiHimaChoice.voices
        speechSegments=if(!modelSelected&&pieces.isNotEmpty()&&plain(pieces.joinToString(" "){it.second})==plain(message))pieces else listOf(selectedMood to message)
        activeSegment=0
        modelFailedForUtterance=false
        speakSegment(id,0)
    }
    private fun speakSegment(id:String,index:Int) {
        if (!alive || !speaking || id != utterance.toString() || activeSegment != index) return
        val segment=speechSegments.getOrNull(index) ?: return
        val spoken=segment.second.replace(Regex("[\\p{So}\\p{Sk}\\uFE0F\\u200D]"),"").trim().ifBlank{"हम्म"}
        val selected = YukiHimaChoice.get(this, profile.orEmpty())
        val preset = YukiHimaChoice.voices[selected]
        val extra=YukiExtraVoicePacks.byChoice(selected)
        if(extra!=null && !modelFailedForUtterance) {
            val fail:(String)->Unit={
                if(alive && speaking && id==utterance.toString() && activeSegment==index){
                    modelFailedForUtterance=true
                    overlay?.localReply("Selected voice unavailable — using phone voice.")
                    stopVoiceInterrupt()
                    speakPhone(id,index,spoken,segment.first)
                }
            }
            if(extra.id=="indic"){
                val model=indicSpeech ?: YukiTinyVocaSpeech(this,true).also{indicSpeech=it}
                model.speak(spoken,YukiTinyVocaNative.style(segment.first),{onSegmentStart("$id:$index")},{onSegmentDone("$id:$index")},fail)
            }else{
                val model=extraSpeech ?: YukiExtraWebSpeech(this).also{extraSpeech=it}
                model.speak(extra,YukiExtraVoicePacks.selectedVoice(extra,selected),spoken,segment.first,{onSegmentStart("$id:$index")},{onSegmentDone("$id:$index")},fail)
            }
        } else if (selected == YukiHimaChoice.TINY && !modelFailedForUtterance) {
            val model = tinySpeech ?: YukiTinyVocaSpeech(this).also { tinySpeech = it }
            model.speak(spoken,YukiTinyVocaNative.style(segment.first),
                start={onSegmentStart("$id:$index")},
                done={onSegmentDone("$id:$index")},
                failure={
                    if (alive && speaking && id==utterance.toString() && activeSegment==index) {
                        modelFailedForUtterance=true
                        overlay?.localReply("Tiny Voca unavailable — using phone voice.")
                        stopVoiceInterrupt()
                        speakPhone(id,index,spoken,segment.first)
                    }
                })
        } else if (preset != null && !modelFailedForUtterance && !YukiHimaLabActivity.open) {
            val model = himaSpeech ?: YukiHimaSpeech(this).also { himaSpeech = it }
            model.speak(spoken,preset,
                start={onSegmentStart("$id:$index")},
                done={onSegmentDone("$id:$index")},
                failure={
                    if (alive && speaking && id==utterance.toString() && activeSegment==index) {
                        modelFailedForUtterance=true
                        overlay?.localReply("Model voice unavailable — using phone voice.")
                        stopVoiceInterrupt()
                        speakPhone(id,index,spoken,segment.first)
                    }
                })
        } else speakPhone(id,index,spoken,segment.first)
    }
    private fun speakPhone(id:String,index:Int,spoken:String,mood:String) {
        val engine=tts
        if(!ttsReady || engine==null){voiceUnavailable(id,"Phone ki Hindi TTS voice install karo. Jawab chat mein hai.");return}
        val isHindi=spoken.any { it in '\u0900'..'\u097f' }
        val voice=engine.voices.orEmpty().filter{!it.isNetworkConnectionRequired && "notInstalled" !in it.features}
            .filter{it.locale.language=="hi" || (!isHindi && it.locale.language=="en")}
            .maxByOrNull{it.quality+(if(it.locale.language==(if(isHindi)"hi" else "en"))1000 else 0)+(if(it.locale.country=="IN")100 else 0)}
        if(voice==null || engine.setVoice(voice)!=TextToSpeech.SUCCESS){voiceUnavailable(id,"Offline Hindi voice install karo. Jawab chat mein hai.");return}
        engine.setSpeechRate(when(mood){"sad","sleepy","sleep","caring"->.85f;"happy","excited","laugh"->1.05f;else->.97f})
        engine.setPitch(when(mood){"sad","sleepy","angry"->.92f;"happy","love","excited","surprised"->1.08f;else->1f})
        if(engine.speak(spoken,TextToSpeech.QUEUE_FLUSH,null,"$id:$index")!=TextToSpeech.SUCCESS)voiceUnavailable(id,"Phone ki voice abhi available nahi hai.")
    }
    private fun onSegmentStart(id:String?) {
        val parts=id?.split(":")?:return
        if(parts.firstOrNull()!=utterance.toString()||!alive||!speaking)return
        val index=parts.getOrNull(1)?.toIntOrNull()?:0
        if(index!=activeSegment)return
        val mood=speechSegments.getOrNull(index)?.first?:return
        overlay?.reaction(mood);overlay?.phase("speaking")
        startVoiceInterrupt(utterance.toString())
    }
    private fun onSegmentDone(id:String?) {
        val parts=id?.split(":")?:return
        if(parts.firstOrNull()!=utterance.toString()||!alive||!speaking)return
        val index=parts.getOrNull(1)?.toIntOrNull()?:0
        if(index!=activeSegment)return
        if(index+1>=speechSegments.size){finishSpeech(utterance.toString());return}
        val next=index+1;activeSegment=next
        stopVoiceInterrupt()
        overlay?.phase("thinking")
        speakSegment(utterance.toString(),next)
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
            val json=body.toString()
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
        if(!sessionMatchesScope()) return
        val access=token
        val requestOwner=tokenOwner(access)
        val requestScope=overlayScope
        val requestStageEpoch=stageEpoch
        if(chatting){overlay?.add(false,"एक पल, मैं जवाब दे रही हूँ।");return}
        ui.removeCallbacks(listen)
        cancelCapture()
        overlay?.phase("thinking")
        if(!typed) overlay?.add(true,words)
        val messages=org.json.JSONArray()
        overlay?.history()?.takeLast(23)?.forEach { (user,text) ->
            messages.put(org.json.JSONObject().put("role",if(user) "user" else "assistant").put("content",text.take(4000)))
        }
        // Keep the exact native transcript for the model, not a lossy display
        // transliteration. Prior turns stay in their visible Roman format.
        if(messages.length()>0 && messages.optJSONObject(messages.length()-1)?.optString("role")=="user") {
            messages.remove(messages.length()-1)
        }
        messages.put(org.json.JSONObject().put("role","user").put("content",words))
        chatting=true
        // Load the selected local speech model while the AI reply is being fetched.
        if (YukiHimaChoice.get(this, profile.orEmpty()) == YukiHimaChoice.TINY) {
            YukiTinyVocaNative.warm(this)
        } else if (YukiHimaChoice.get(this, profile.orEmpty()) in YukiHimaChoice.voices && !YukiHimaLabActivity.open) {
            (himaSpeech ?: YukiHimaSpeech(this).also { himaSpeech = it }).warm()
        }
        network.execute {
            val result=runCatching {
                org.json.JSONObject(String(cloud("/chat",org.json.JSONObject().put("clientVersion",3).put("messages",messages),access),Charsets.UTF_8))
            }.getOrElse { org.json.JSONObject().put("action","other").put("reply","अभी जवाब नहीं दे पा रही हूँ। फिर से कोशिश कीजिए।") }
            ui.post {
                chatting=false
                if(!alive || !sessionMatchesScope() || tokenOwner(token)!=requestOwner || overlayScope!=requestScope || requestStageEpoch!=stageEpoch) { schedule(350);return@post }
                val title=result.optString("title").trim().take(120)
                when(result.optString("action")) {
                    "play" -> if(title.isNotBlank()||result.optBoolean("next")) startMovie(title,result.optString("kind","any"),result.optInt("season").takeIf{it>0},result.optInt("episode").takeIf{it>0},result.optBoolean("next")) else ask(Prompt.TITLE,"कौन सा title देखना है? 😊")
                    "ask_title" -> ask(Prompt.TITLE,result.optString("reply","कौन सा title देखना है? 😊"),result.optString("emotion"))
                    "repeat" -> ask(Prompt.COMMAND,result.optString("reply","एक बार फिर बताओगे? 🙂"),result.optString("emotion"))
                    "catalog","recommend" -> catalog(result.optString("action"),title,result.optString("kind","any"),result.optString("genre"))
                    "hindi" -> checkHindi(true,0)
                    else -> ask(Prompt.COMMAND,result.optString("reply","मैं सुन रही हूँ, फिर से बताओगे? 🙂"),result.optString("emotion"),false,result.optJSONArray("reactions"),result.optDouble("intensity",.75))
                }
            }
        }
    }
    private fun typed(words:String):Boolean { if(!sessionMatchesScope())return false; if(chatting || movieBusy || catalogBusy)return false; if(speaking) { utterance++; speaking=false; stopAudio() }; cancelCapture(); ui.removeCallbacks(listen); overlay?.add(true,words); handleWords(words,true);return true }

    private fun handleWords(words:String, typed:Boolean) {
        if(!sessionMatchesScope() || movieBusy || catalogBusy) return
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
        if(!typed) overlay?.add(true,YukiRomanInput.convert(words))
        if (phrase.isEmpty()) { ask(Prompt.COMMAND,"हाँ, मैं सुन रही हूँ। बोलो।"); return }
        val stageMotion = if(stageScope!=null)YukiStageMotion.parse(words) else null
        if(stageMotion!=null && prompt!=Prompt.CONFIRM && prompt!=Prompt.TITLE){
            val scope=stageScope.orEmpty()
            if(YukiStageActivity.motion(scope,stageMotion)) {overlay?.localReply("ठीक है! · $stageMotion");overlay?.phase("idle");schedule(350)}
            else {overlay?.localReply("इस motion के लिए VRM avatar चुनो।");overlay?.phase("idle");schedule(350)}
            return
        }
        if(prompt != Prompt.CONFIRM && prompt != Prompt.TITLE) {
            val original = if(called) words.trim().substringAfter(" ",phrase) else words.trim()
            val deviceReply = runCatching { phoneActions.handle(original) }.getOrElse { "फ़ोन का ये काम अभी नहीं कर पाई।" }
            if(deviceReply != null) { overlay?.forgetLastUser(); ask(Prompt.WAKE,deviceReply,"neutral",true); return }
        }
        if (prompt==Prompt.CONFIRM) {
            if (phrase in setOf("yes","haan","ha","हाँ","हां","यस","जी हाँ")) { stopSelf();return }
            ask(Prompt.COMMAND,"ठीक है।");return
        }
        val animation = when(phrase) {
            "dance", "dance karo", "नाचो", "डांस करो", "डांस" -> "dance"
            "sleep", "so jao", "सो जाओ", "स्लीप" -> "sleep"
            "laugh", "hanso", "हँसो", "हंसो" -> "laugh"
            "smile", "muskurao", "मुस्कुराओ", "smile karo" -> "happy"
            "wave", "wave karo", "हाथ हिलाओ" -> "greeting"
            else -> null
        }
        if(animation != null && prompt != Prompt.TITLE) {
            val reply = when(animation) { "dance" -> "चलो, थोड़ा डांस करती हूँ!"; "sleep" -> "ठीक है, थोड़ा आराम करती हूँ।"; "laugh" -> "हा हा!"; "greeting" -> "हेलो!"; else -> "ज़रूर!" }
            ask(if(animation == "sleep" || animation == "dance") Prompt.WAKE else Prompt.COMMAND,reply,animation); return
        }
        if(phrase in setOf("stop","स्टॉप","बंद हो जाओ")) {
            ask(Prompt.CONFIRM,"क्या मैं सो जाऊँ?");return
        }
        if (phrase in setOf("हिंदी ऑडियो","हिन्दी ऑडियो","hindi audio","ऑडियो हिंदी","hindi audio karo","हिंदी ऑडियो करो")) {
            checkHindi(true,0);return
        }
        if (phrase.length>4000) { ask(Prompt.COMMAND,"Message 4000 characters तक रखो। 🙂");return }
        chat(words,true)
    }
    private fun startMovie(title:String,kind:String="any",season:Int?=null,episode:Int?=null,next:Boolean=false) {
        if(!alive || movieBusy || catalogBusy || (title.isBlank()&&!next)) return
        movieBusy=true
        lastMovie=title
        prompt=Prompt.WAKE
        ui.removeCallbacks(listen);cancelCapture()
        overlay?.collapse()
        overlay?.add(false,"रुको, मैं तुम्हारे लिए ढूँढ रही हूँ। 🔎")
        overlay?.phase("searching")
        pendingMovie=mapOf("title" to title,"kind" to kind,"season" to season,"episode" to episode,"next" to next)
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
        target.invokeMethod("entertainment",title,object:MethodChannel.Result {
            override fun success(value:Any?) {
                if(!alive) return
                movieBusy=false
                if(value is String && value.isEmpty()) {
                    overlay?.reaction("happy");overlay?.phase("idle")
                    overlay?.add(false,"प्लेयर खुल गया। 😊");prompt=Prompt.WAKE;schedule(350)
                } else ask(Prompt.COMMAND,(value as? String)?.takeIf{it.isNotBlank()} ?: "फ़िल्म नहीं खुल पाई।")
            }
            override fun error(code:String,message:String?,details:Any?) { movieBusy=false;if(alive)ask(Prompt.COMMAND,"फ़िल्म नहीं खुल पाई।") }
            override fun notImplemented() { movieBusy=false;if(alive)ask(Prompt.COMMAND,"AnimePlex फिर से खोलो।") }
        })
    }
    private fun catalog(action:String,title:String,kind:String="any",genre:String="") {
        if(movieBusy || catalogBusy) return
        val target=bridge ?: run { ask(Prompt.COMMAND,"AnimePlex खोलो, फिर मैं ढूँढूँगी।");return }
        catalogBusy=true;overlay?.phase("searching")
        target.invokeMethod("catalog",mapOf("action" to action,"title" to title,"kind" to kind,"genre" to genre),object:MethodChannel.Result {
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
    override fun onDestroy() {
        alive = false; cancelCapture(); instance = null; ui.removeCallbacksAndMessages(null)
        network.shutdownNow(); stopAudio(); himaSpeech?.close(); himaSpeech=null; tinySpeech?.close(); tinySpeech=null; indicSpeech?.close(); indicSpeech=null; extraSpeech?.close(); extraSpeech=null; tts?.shutdown(); tts=null; ttsReady=false
        overlay?.close(); overlay=null
        super.onDestroy()
    }
}
