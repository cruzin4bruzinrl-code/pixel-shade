package se.rob.pixelpanel

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/**
 * Panel material: Pixel 10 (blurred backdrop, opaque-ish surface-effect tiles), frosted glass
 * (strong blur, milky tiles, hairline edge) or liquid glass (light blur, clear tiles with a
 * specular rim that is bright top-left and bottom-right, like light bending in the edge of a lens).
 */
object Glass {
    const val PIXEL = 0
    const val FROSTED = 1
    const val LIQUID = 2
    val names = listOf("Pixel", "Frosted glass", "Liquid glass")
    val hints = listOf(
        "Som Pixel 10: suddig bakgrund, tydliga plattor",
        "Kraftig oskärpa, mjölkvita plattor och tunn ljus kant",
        "Lätt oskärpa, klara plattor med ljusbrytning i kanten",
    )

    fun style(ctx: Context) = Prefs.panelStyle(ctx)

    /** Blur radius (dp) for the window behind the panel. */
    fun blur(ctx: Context) = when (style(ctx)) {
        FROSTED -> maxOf(Prefs.blurRadius(ctx), 70)
        LIQUID -> 10
        else -> Prefs.blurRadius(ctx)
    }

    /** Scrim alpha over the blur. */
    fun scrimAlpha(ctx: Context, night: Boolean, blur: Boolean, shot: Boolean): Int = when (style(ctx)) {
        FROSTED -> when { blur -> if (night) 150 else 110; shot -> if (night) 160 else 130; else -> 245 }
        LIQUID -> when { blur -> if (night) 80 else 50; shot -> if (night) 90 else 60; else -> 235 }
        else -> when { blur -> if (night) 120 else 140; shot -> if (night) 140 else 160; else -> 245 }
    }

    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rf = RectF()

    /** Draws the glass edge over a shape already filled at [r] with corner [radii] (8 values). */
    fun drawRim(c: Canvas, ctx: Context, r: RectF, radii: FloatArray, active: Boolean = false) {
        val s = style(ctx)
        if (s == PIXEL || r.width() <= 0f || r.height() <= 0f) return
        val d = ctx.resources.displayMetrics.density
        if (s == FROSTED) {
            rimPaint.shader = null
            rimPaint.strokeWidth = 1f * d
            rimPaint.color = Color.WHITE.withAlpha(if (active) 60 else 90)
            stroke(c, r, radii, 0.5f * d)
            return
        }
        // Liquid: inner sheen (light pooling at the top of the lens)
        sheen.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.55f,
            Color.WHITE.withAlpha(if (active) 40 else 56), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        path.reset(); path.addRoundRect(r, radii, Path.Direction.CW)
        c.drawPath(path, sheen)
        // Specular rim: bright top-left, fading in the middle, a softer catch bottom-right
        rimPaint.strokeWidth = 1.5f * d
        rimPaint.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
            intArrayOf(Color.WHITE.withAlpha(230), Color.WHITE.withAlpha(40), Color.WHITE.withAlpha(20), Color.WHITE.withAlpha(150)),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
        stroke(c, r, radii, 0.75f * d)
        // Thin inner refraction line just inside the rim
        rimPaint.strokeWidth = 1f * d
        rimPaint.shader = LinearGradient(r.left, r.bottom, r.right, r.top,
            intArrayOf(Color.WHITE.withAlpha(90), Color.TRANSPARENT, Color.WHITE.withAlpha(60)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        stroke(c, r, radii, 2.5f * d)
        rimPaint.shader = null
    }

    fun drawRim(c: Canvas, ctx: Context, r: RectF, radius: Float, active: Boolean = false) =
        drawRim(c, ctx, r, FloatArray(8) { radius }, active)

    private fun stroke(c: Canvas, r: RectF, radii: FloatArray, inset: Float) {
        rf.set(r); rf.inset(inset, inset)
        path.reset(); path.addRoundRect(rf, FloatArray(8) { maxOf(0f, radii[it] - inset) }, Path.Direction.CW)
        c.drawPath(path, rimPaint)
    }

    /** Foreground for a view whose background is [shape]: draws the rim following its corners. */
    class Rim(private val ctx: Context, private val shape: GradientDrawable) : Drawable() {
        private val r = RectF()
        override fun draw(c: Canvas) {
            if (style(ctx) == PIXEL) return
            r.set(bounds)
            val radii = try { shape.cornerRadii } catch (_: Exception) { null }
                ?: FloatArray(8) { try { shape.cornerRadius } catch (_: Exception) { 0f } }
            drawRim(c, ctx, r, radii)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
