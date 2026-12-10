package com.spyou.watch_app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Bounded microphone capture. Only an explicitly opened conversation uses cloud STT. */
internal object YukiSpeechCapture {
    private const val rate = 16000
    @SuppressLint("MissingPermission")
    fun record(active: () -> Boolean): ByteArray? {
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        require(minimum > 0) { "Microphone unavailable" }
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,rate,
            AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(minimum,rate))
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED)
            recorder.startRecording()
            val pcm = ByteArrayOutputStream()
            val block = ShortArray(320)
            var frames = 0
            var voiced = 0
            var quiet = 0
            var heard = false
            var firstVoiceFrame = -1
            var lastVoiceFrame = -1
            var noise = 120.0
            while (active() && frames < 500) {
                val n = recorder.read(block,0,block.size)
                if (n <= 0) throw java.io.IOException("Microphone read failed")
                frames++
                var sum = 0.0
                val bytes=ByteBuffer.allocate(n*2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) { val v=block[i].toDouble(); sum+=v*v; bytes.putShort(block[i]) }
                pcm.write(bytes.array())
                val rms=sqrt(sum/n)
                if (!heard && rms < 350) noise=noise*.95+rms*.05
                if (rms > maxOf(210.0,noise*2.5)) {
                    if(firstVoiceFrame<0) firstVoiceFrame=frames
                    lastVoiceFrame=frames
                    voiced++; quiet=0
                    if(voiced>=10) heard=true
                } else quiet++
                if (!heard && quiet>12) { voiced=0; firstVoiceFrame=-1; lastVoiceFrame=-1 }
                if (heard && quiet>=60) break
                if (!heard && frames>=300) break
            }
            if (!active() || !heard) return null
            val all=pcm.toByteArray()
            val start=((firstVoiceFrame-16).coerceAtLeast(0)*640).coerceAtMost(all.size)
            val end=((lastVoiceFrame+14)*640).coerceAtMost(all.size)
            if(end-start<6400) return null
            val raw=all.copyOfRange(start,end)
            val header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII)); header.putInt(raw.size+36)
            header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); header.putInt(16)
            header.putShort(1); header.putShort(1); header.putInt(rate); header.putInt(rate*2)
            header.putShort(2); header.putShort(16); header.put("data".toByteArray(Charsets.US_ASCII)); header.putInt(raw.size)
            return header.array()+raw
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}
