"use strict";
const test=require("node:test"),assert=require("node:assert/strict"),fs=require("node:fs"),path=require("node:path");
const root=path.resolve(__dirname,"../.."),kt=path.join(root,"android/app/src/main/kotlin/com/spyou/watch_app"),cpp=path.join(root,"android/app/src/main/cpp");
test("native stream uses incremental model frames and persistent codec",()=>{
 const s=fs.readFileSync(path.join(cpp,"yuki_hima_jni.cpp"),"utf8").split("Java_com_spyou_watch_1app_YukiHimaNative_nativeStream")[1];
 assert.match(s,/m\.generate\(ids/);assert.match(s,/m\.decode_chunk\(st\.get\(\)/);assert.match(s,/emitted\?8:4/);assert.match(s,/CallBooleanMethod\(sink,pcm,arr\)/);
});
test("native PCM bypasses temporary WAV and respects cancellation",()=>{
 const s=fs.readFileSync(path.join(kt,"YukiHimaSpeech.kt"),"utf8");
 const b=s.slice(s.indexOf("private fun dispatchNative"),s.indexOf("private fun playNext"));
 assert.match(b,/AudioTrack\.MODE_STREAM/);assert.match(b,/nativeStream\(/);assert.match(b,/WRITE_NON_BLOCKING/);assert.match(b,/r\.cancelled/);assert.doesNotMatch(b,/File\.createTempFile|MediaPlayer|nativeRender\(/);
});

test("model reply has one speech session and separate PCM consumer",()=>{
 const service=fs.readFileSync(path.join(kt,"YukiService.kt"),"utf8");
 const speech=fs.readFileSync(path.join(kt,"YukiHimaSpeech.kt"),"utf8");
 assert.ok(service.includes("speechSegments=if(!modelSelected"));
 assert.ok(speech.includes("LinkedBlockingQueue<ShortArray>"));
 assert.ok(speech.includes("count>=sampleRate*2L"));
 assert.ok(speech.includes("generating.set(false)"));
 assert.ok(speech.includes("YukiPcmPlayback"));
});
