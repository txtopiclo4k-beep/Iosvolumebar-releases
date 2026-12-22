package com.example.iosvolume

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

class Track(val name: String, val artist: String, val bpm: Int, val root: Double, val prog: IntArray, val minor: Boolean, val c1: Int, val c2: Int)

object Tracks {
    val list = listOf(
        Track("Glass Horizon", "Liquid Beats", 96, 110.0, intArrayOf(0, 8, 3, 10), true, 0xFFFF5E62.toInt(), 0xFF4855FF.toInt()),
        Track("Midnight Drive", "Neon Skyline", 108, 98.0, intArrayOf(0, 5, 7, 5), false, 0xFF30D5C8.toInt(), 0xFF1D2B64.toInt()),
        Track("Soft Focus", "Aurora Lane", 82, 123.47, intArrayOf(0, 5, 8, 7), true, 0xFFFFC371.toInt(), 0xFFFF5F6D.toInt())
    )
}

class Player {
    val rate = 32000
    val durSec = 96
    @Volatile var playing = false
    @Volatile var started = false
    @Volatile var idx = 0
    @Volatile var pos = 0L
    @Volatile var level = 0f
    @Volatile var beat = 0f
    @Volatile var err = ""
    @Volatile private var stopReq = false
    @Volatile private var flushReq = false
    private var thread: Thread? = null
    private val rnd = java.util.Random(7)
    private val ratio = DoubleArray(13) { Math.pow(2.0, it / 12.0) }

    fun track(): Track = Tracks.list[idx]
    fun frac(): Float = (pos.toFloat() / (rate.toFloat() * durSec)).coerceIn(0f, 1f)
    fun elapsed(): Int = (pos / rate).toInt()

    fun play() {
        started = true
        playing = true
        ensure()
    }

    fun pause() { playing = false }

    fun next() {
        idx = (idx + 1) % Tracks.list.size
        pos = 0L
        flushReq = true
        if (!playing) play()
    }

    fun prev() {
        if (elapsed() <= 3) idx = (idx - 1 + Tracks.list.size) % Tracks.list.size
        pos = 0L
        flushReq = true
        if (!playing) play()
    }

    fun seekTo(f: Float) {
        pos = (f.coerceIn(0f, 0.999f) * rate.toLong() * durSec).toLong()
        flushReq = true
    }

    fun release() {
        stopReq = true
        playing = false
    }

    private fun ensure() {
        if (thread != null) return
        stopReq = false
        val t = Thread { loop() }
        t.isDaemon = true
        thread = t
        t.start()
    }

    private fun loop() {
        var at: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val a = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(minBuf, 4096) * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            at = a
            val buf = ShortArray(1024)
            var running = false
            while (!stopReq) {
                if (!playing) {
                    if (running) { a.pause(); running = false }
                    level *= 0.85f
                    beat *= 0.8f
                    Thread.sleep(40)
                    continue
                }
                if (flushReq) {
                    flushReq = false
                    a.pause()
                    a.flush()
                    running = false
                }
                if (!running) { a.play(); running = true }
                gen(Tracks.list[idx], pos, buf)
                a.write(buf, 0, buf.size)
                pos += buf.size
                if (pos >= rate.toLong() * durSec) {
                    idx = (idx + 1) % Tracks.list.size
                    pos = 0L
                }
            }
        } catch (e: Throwable) {
            err = e.javaClass.simpleName + " " + e.message
        } finally {
            try { at?.stop() } catch (e: Throwable) {}
            try { at?.release() } catch (e: Throwable) {}
            thread = null
        }
    }

    private fun gen(tr: Track, p0: Long, out: ShortArray) {
        val beatLen = 60.0 / tr.bpm
        val tp = 2.0 * Math.PI
        val rt = if (tr.minor) 1.189207 else 1.259921
        val arp = if (tr.minor) intArrayOf(0, 3, 7, 12) else intArrayOf(0, 4, 7, 12)
        var sum = 0.0
        var kickEnd = 0.0
        for (i in out.indices) {
            val t = (p0 + i).toDouble() / rate
            val bt = t / beatLen
            val bar = (bt / 4.0).toInt()
            val f0 = tr.root * ratio[tr.prog[bar % tr.prog.size]]
            val fp = f0 * 2.0
            val bf = bt - Math.floor(bt)
            var s = 0.14 * Math.sin(tp * fp * t) + 0.10 * Math.sin(tp * fp * rt * t) + 0.10 * Math.sin(tp * fp * 1.498307 * t)
            s += 0.20 * Math.sin(tp * f0 * 0.5 * t) * (0.55 + 0.45 * Math.exp(-4.0 * bf))
            val e8 = bt * 2.0
            val ei = Math.floor(e8)
            val ef = e8 - ei
            val note = arp[ei.toInt() % 4]
            val fa = fp * 2.0 * ratio[note]
            s += 0.16 * Math.sin(tp * fa * t) * Math.exp(-4.0 * ef)
            s += 0.05 * Math.sin(tp * fa * 2.0 * t) * Math.exp(-7.0 * ef)
            val tau = bf * beatLen
            val kenv = Math.exp(-9.0 * tau)
            s += 0.45 * Math.sin(tp * (50.0 * tau + 110.0 * (1.0 - Math.exp(-30.0 * tau)) / 30.0)) * kenv
            if (ei.toInt() % 2 == 1) {
                val th = ef * beatLen / 2.0
                s += (rnd.nextDouble() * 2.0 - 1.0) * Math.exp(-70.0 * th) * 0.10
            }
            kickEnd = kenv
            val fade = Math.min(1.0, t / 0.3)
            val v = Math.tanh(s * 1.2) * 0.85 * fade
            sum += v * v
            out[i] = (v * 32767.0).toInt().toShort()
        }
        val rms = Math.sqrt(sum / out.size).toFloat()
        level = level * 0.5f + rms * 3.2f * 0.5f
        beat = kickEnd.toFloat()
    }
}
