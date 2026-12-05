package se.rob.glastangent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Key sounds synthesised on the phone (no recordings): soft Pixel tick, mechanical clack or
 * bubble pop. Different sounds for letters, delete, space and enter, like Gboard.
 * Silent when the phone is on silent or vibrate.
 */
object Sounds {
    const val KEY = 0; const val DEL = 1; const val SPACE = 2; const val ENTER = 3
    val styles = listOf("Pixel", "Mekanisk", "Bubbla", "Skrivmaskin")

    private var pool: SoundPool? = null
    private var ids = IntArray(4)
    private var loadedStyle = -1

    private fun ensure(ctx: Context) {
        val style = Prefs.soundStyle(ctx)
        if (pool != null && loadedStyle == style) return
        pool?.release()
        val p = SoundPool.Builder().setMaxStreams(6).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
        ids = IntArray(4) { kind ->
            val f = File(ctx.cacheDir, "snd_${style}_$kind.wav")
            if (!f.exists()) writeWav(f, synth(style, kind))
            p.load(f.path, 1)
        }
        pool = p; loadedStyle = style
    }

    fun play(ctx: Context, kind: Int) {
        if (!Prefs.sound(ctx)) return
        val am = ctx.getSystemService(AudioManager::class.java)
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        try {
            ensure(ctx)
            val v = Prefs.soundVolume(ctx) / 100f
            val rate = 1f + (Math.random().toFloat() - 0.5f) * 0.06f   // tiny variation, sounds less robotic
            pool?.play(ids[kind.coerceIn(0, 3)], v, v, 1, 0, rate)
        } catch (_: Exception) { }
    }

    fun preload(ctx: Context) { try { ensure(ctx) } catch (_: Exception) { } }

    private const val SR = 44100

    private fun synth(style: Int, kind: Int): ShortArray {
        val rnd = java.util.Random(31L * style + kind)
        val pitch = when (kind) { DEL -> 0.8; SPACE -> 0.65; ENTER -> 0.75; else -> 1.0 }
        val dur = when (style) { 1 -> 0.07; 2 -> 0.09; 3 -> 0.06; else -> 0.04 } * (if (kind == SPACE || kind == ENTER) 1.3 else 1.0)
        val n = (SR * dur).toInt()
        val out = DoubleArray(n)
        var lp = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SR
            val noise = rnd.nextGaussian()
            out[i] = when (style) {
                1 -> { // mechanical: bright clack + low bottom-out thump
                    lp += (noise - lp) * 0.55
                    val clack = lp * exp(-t * 180) * 0.9
                    val thump = sin(2 * PI * 140 * pitch * t) * exp(-t * 60) * 0.6
                    val second = if (t > 0.018) noise * exp(-(t - 0.018) * 260) * 0.35 else 0.0
                    clack + thump + second
                }
                2 -> { // bubble pop: quick upward sine sweep
                    val f = 420 * pitch + 1400 * t * pitch * 10
                    sin(2 * PI * f * t) * exp(-t * 55) * 0.8
                }
                3 -> { // typewriter: sharp strike with metallic ring
                    val strike = noise * exp(-t * 400)
                    val ring = sin(2 * PI * 2300 * pitch * t) * exp(-t * 90) * 0.25
                    strike * 0.8 + ring
                }
                else -> { // Pixel: soft, short filtered tick
                    lp += (noise - lp) * 0.3
                    lp * exp(-t * 260) * 0.8 + sin(2 * PI * 900 * pitch * t) * exp(-t * 300) * 0.25
                }
            }
        }
        // short fade-in to avoid a click at sample 0, then normalise
        for (i in 0 until minOf(40, n)) out[i] *= i / 40.0
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-6)
        return ShortArray(n) { (out[it] / peak * 0.85 * Short.MAX_VALUE).toInt().toShort() }
    }

    private fun writeWav(f: File, pcm: ShortArray) {
        val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { data.putShort(it) }
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + pcm.size * 2); h.put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(SR); h.putInt(SR * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(pcm.size * 2)
        FileOutputStream(f).use { it.write(h.array()); it.write(data.array()) }
    }
}
