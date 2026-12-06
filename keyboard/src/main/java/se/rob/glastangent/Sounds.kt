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
    val styles = listOf("Pixel", "Mekanisk klick", "Mekanisk dov", "Bubbla", "Skrivmaskin", "Trä", "Glas", "Retro", "Droppe", "Mjuk", "Kristall", "Pop", "Marimba", "Kalimba", "Bambu", "Laser", "Synth", "Regndroppe", "Penna", "Knäpp")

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
            val f = File(ctx.cacheDir, "snd4_${style}_$kind.wav")
            if (!f.exists()) writeWav(f, synth(style, kind))
            p.load(f.path, 1)
        }
        pool = p; loadedStyle = style
    }

    fun play(ctx: Context, kind: Int, force: Boolean = false) {
        if (!Prefs.sound(ctx) && !force) return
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
        val pitch = if (style == 0) when (kind) { DEL -> 0.86; SPACE -> 0.76; ENTER -> 0.8; else -> 1.0 }
            else when (kind) { DEL -> 0.8; SPACE -> 0.65; ENTER -> 0.75; else -> 1.0 }
        val base = doubleArrayOf(0.028, 0.07, 0.08, 0.09, 0.06, 0.07, 0.16, 0.06, 0.12, 0.05, 0.22, 0.06, 0.18, 0.26, 0.09, 0.10, 0.12, 0.08, 0.06, 0.05)[style.coerceIn(0, 19)]
        val dur = base * (if (kind == SPACE || kind == ENTER) 1.3 else 1.0)
        val n = (SR * dur).toInt()
        val out = DoubleArray(n)
        var lp = 0.0; var lp2 = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SR
            val noise = rnd.nextGaussian()
            out[i] = when (style) {
                1 -> { // clicky mechanical (blue switch): sharp click, then the key bottoming out
                    lp += (noise - lp) * 0.6
                    val click = lp * exp(-t * 320)
                    val bottom = if (t > 0.022) noise * exp(-(t - 0.022) * 220) * 0.45 else 0.0
                    click + bottom + sin(2 * PI * 2100 * pitch * t) * exp(-t * 250) * 0.3
                }
                2 -> { // thocky mechanical: deep, muted bottom-out
                    lp += (noise - lp) * 0.12; lp2 += (lp - lp2) * 0.2
                    lp2 * exp(-t * 70) * 2.2 + sin(2 * PI * 110 * pitch * t) * exp(-t * 45) * 0.8
                }
                3 -> { val f = 420 * pitch + 14000 * t * pitch; sin(2 * PI * f * t) * exp(-t * 55) * 0.8 }   // bubble
                4 -> noise * exp(-t * 400) * 0.8 + sin(2 * PI * 2300 * pitch * t) * exp(-t * 90) * 0.25          // typewriter
                5 -> { // wood block: a few damped partials
                    val f = 820 * pitch
                    (sin(2 * PI * f * t) + 0.5 * sin(2 * PI * f * 2.76 * t) + 0.25 * sin(2 * PI * f * 5.4 * t)) * exp(-t * 95) +
                        noise * exp(-t * 900) * 0.2
                }
                6 -> { // glass: bright inharmonic tink with a long tail
                    val f = 2900 * pitch
                    (sin(2 * PI * f * t) + 0.6 * sin(2 * PI * f * 2.32 * t) + 0.3 * sin(2 * PI * f * 4.25 * t)) * exp(-t * 28)
                }
                7 -> { // retro 8-bit: square blip stepping up
                    val f = (if (t < dur * 0.4) 660.0 else 990.0) * pitch
                    (if (sin(2 * PI * f * t) >= 0) 1.0 else -1.0) * exp(-t * 30) * 0.5
                }
                8 -> { // water drop: falling then rising pitch "plip"
                    val f = 1400 * pitch * (1 - 3.0 * t) + 700 * pitch * 12 * t * t
                    sin(2 * PI * f * t) * exp(-t * 35)
                }
                9 -> { lp += (noise - lp) * 0.08; lp * exp(-t * 160) * 3.0 }                                     // soft muted tap
                10 -> { // crystal: two shimmering high tones
                    val f = 3520 * pitch
                    (sin(2 * PI * f * t) + 0.7 * sin(2 * PI * f * 1.5 * t + 0.3)) * exp(-t * 18) * (1 + 0.2 * sin(2 * PI * 9 * t))
                }
                11 -> { // pop: short body pop
                    val f = 300 * pitch * (1 + 6 * exp(-t * 120))
                    sin(2 * PI * f * t) * exp(-t * 70)
                }
                12 -> { // marimba: warm wooden bar with its 4th harmonic
                    val f = 523 * pitch
                    (sin(2 * PI * f * t) + 0.35 * sin(2 * PI * f * 4 * t) * exp(-t * 40)) * exp(-t * 22)
                }
                13 -> { // kalimba: plucked metal tine, slight shimmer
                    val f = 784 * pitch
                    (sin(2 * PI * f * t) + 0.25 * sin(2 * PI * f * 5.4 * t) * exp(-t * 60)) * exp(-t * 14) + noise * exp(-t * 900) * 0.15
                }
                14 -> { // bamboo: hollow knock
                    lp += (noise - lp) * 0.25
                    sin(2 * PI * 640 * pitch * t) * exp(-t * 55) + lp * exp(-t * 300) * 0.6
                }
                15 -> { val f = (2600 - 22000 * t).coerceAtLeast(250.0) * pitch; sin(2 * PI * f * t) * exp(-t * 26) * 0.8 }   // laser
                16 -> { // synth: soft saw through a closing filter
                    val f = 330 * pitch; val saw = 2 * ((f * t) % 1.0) - 1
                    lp += (saw - lp) * (0.35 * exp(-t * 25) + 0.03); lp * exp(-t * 18)
                }
                17 -> { val f = 1900 * pitch + 9000 * t; sin(2 * PI * f * t) * exp(-t * 60) * 0.9 }                    // raindrop
                18 -> { lp2 += (noise - lp2) * 0.85; (noise - lp2) * exp(-t * 110) * 0.7 }                             // pencil scratch
                19 -> noise * exp(-t * 520) + sin(2 * PI * 1800 * pitch * t) * exp(-t * 160) * 0.35                    // finger snap
                else -> { // Pixel: a tiny, bright, quiet tick
                    lp += (noise - lp) * 0.45
                    val hp = noise - lp
                    hp * exp(-t * 650) * 0.45 + sin(2 * PI * 2900 * pitch * t) * exp(-t * 420) * 0.35 +
                        sin(2 * PI * 1450 * pitch * t) * exp(-t * 360) * 0.18
                }
            }
        }
        for (i in 0 until minOf(40, n)) out[i] *= i / 40.0
        for (i in 0 until minOf(200, n)) out[n - 1 - i] *= i / 200.0
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-6)
        val level = if (style == 0) 0.45 else 0.75      // the Pixel tick is deliberately quiet
        return ShortArray(n) { (out[it] / peak * level * Short.MAX_VALUE).toInt().toShort() }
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
