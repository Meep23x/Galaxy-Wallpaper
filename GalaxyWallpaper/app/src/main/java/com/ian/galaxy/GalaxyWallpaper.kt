package com.ian.galaxy

import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import kotlin.math.*
import kotlin.random.Random

class GalaxyWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine = GalaxyEngine()

    private class Star(val x: Float, val y: Float, val r: Float, val depth: Float,
                       val color: Int, val phase: Float, val speed: Float)
    private class Ripple(val x: Float, val y: Float, val start: Long)

    inner class GalaxyEngine : Engine(), SensorEventListener {
        private val handler = Handler(Looper.getMainLooper())
        private val frame = Runnable { draw() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val sensors by lazy { getSystemService(SENSOR_SERVICE) as SensorManager }
        private var w = 0f
        private var h = 0f
        private var dp = 1f
        private var nebula: Bitmap? = null
        private var stars = listOf<Star>()
        private val ripples = mutableListOf<Ripple>()
        private var visible = false
        private var tiltX = 0f
        private var tiltY = 0f
        private var baseX = Float.NaN
        private var baseY = 0f
        private var page = 0.5f
        private var downX = 0f
        private var downY = 0f
        private var meteorStart = 0L
        private var nextMeteor = SystemClock.uptimeMillis() + 15000
        private var meteorX = 0f
        private var meteorY = 0f

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            setTouchEventsEnabled(true)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            w = width.toFloat()
            h = height.toFloat()
            dp = resources.displayMetrics.density
            nebula = makeNebula()
            stars = makeStars()
            handler.removeCallbacks(frame)
            if (visible) draw()
        }

        // Centre line of the Milky Way: x as a fraction of width, for a y fraction
        private fun bandX(y: Float) = 0.36f + 0.4f * y * y

        private fun makeNebula(): Bitmap {
            val bw = 360
            val bh = (bw * h / w).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.rgb(5, 4, 18))
            val rnd = java.util.Random(7)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            fun blob(x: Float, y: Float, r: Float, color: Int, alpha: Int) {
                val solid = (color and 0x00FFFFFF) or (alpha shl 24)
                p.shader = RadialGradient(x, y, r, solid, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
                c.drawCircle(x, y, r, p)
            }
            fun cloud(n: Int, color: Int, from: Float, to: Float, spread: Float, size: Float, alpha: Int) {
                repeat(n) {
                    val y = from + rnd.nextFloat() * (to - from)
                    val x = bandX(y) + rnd.nextGaussian().toFloat() * spread
                    blob(x * bw, y * bh, 4 + rnd.nextFloat() * size, color, alpha)
                }
            }
            cloud(220, Color.rgb(35, 45, 160), 0.15f, 1f, 0.16f, 55f, 22)
            cloud(160, Color.rgb(50, 110, 235), 0.25f, 0.75f, 0.12f, 30f, 28)
            cloud(130, Color.rgb(150, 60, 145), 0.2f, 0.9f, 0.08f, 28f, 30)
            cloud(150, Color.rgb(215, 115, 60), 0.72f, 1f, 0.07f, 25f, 40)
            cloud(50, Color.rgb(255, 215, 170), 0.77f, 0.95f, 0.04f, 14f, 50)
            cloud(150, Color.rgb(6, 3, 14), 0.1f, 1f, 0.07f, 14f, 55)  // dust lanes
            blob(0.38f * bw, 0.54f * bh, 45f, Color.rgb(80, 150, 255), 130) // blue cluster
            return bmp
        }

        private fun makeStars(): List<Star> {
            val rnd = java.util.Random(42)
            val colors = intArrayOf(Color.WHITE, Color.WHITE, Color.rgb(160, 190, 255),
                Color.rgb(120, 150, 255), Color.rgb(255, 205, 170), Color.rgb(255, 130, 190))
            return List(1600) { i ->
                var x = rnd.nextFloat()
                var y = rnd.nextFloat()
                if (i % 3 == 0) x = bandX(y) + rnd.nextGaussian().toFloat() * 0.13f
                if (i % 12 == 1) {
                    x = 0.38f + rnd.nextGaussian().toFloat() * 0.05f
                    y = 0.54f + rnd.nextGaussian().toFloat() * 0.025f
                }
                val big = rnd.nextFloat().pow(8)
                Star(x * w, y * h, (0.35f + big * 1.8f) * dp, 0.15f + big * 0.6f + rnd.nextFloat() * 0.25f,
                    colors[rnd.nextInt(colors.size)], rnd.nextFloat() * 6.28f, 0.5f + rnd.nextFloat() * 2f)
            }
        }

        private fun draw() {
            handler.removeCallbacks(frame)
            if (!visible) return
            val canvas = try { surfaceHolder.lockHardwareCanvas() } catch (e: Exception) { null }
            if (canvas != null) {
                try { render(canvas) } finally { surfaceHolder.unlockCanvasAndPost(canvas) }
            }
            handler.postDelayed(frame, if (ripples.isNotEmpty() || meteorStart > 0) 16L else 33L)
        }

        private fun render(c: Canvas) {
            val bmp = nebula ?: return
            val now = SystemClock.uptimeMillis()
            val time = (now % 1_000_000) / 1000f
            val shiftX = tiltX * 14 * dp - (page - 0.5f) * 40 * dp
            val shiftY = tiltY * 14 * dp
            val m = 40 * dp // overscan so edges never show
            paint.color = Color.WHITE
            c.drawBitmap(bmp, null, RectF(-m + shiftX * 0.4f, -m + shiftY * 0.4f,
                w + m + shiftX * 0.4f, h + m + shiftY * 0.4f), paint)

            ripples.removeAll { now - it.start > 1600 }
            for (s in stars) {
                var x = s.x + shiftX * s.depth
                var y = s.y + shiftY * s.depth
                var boost = 0f
                for (rp in ripples) {
                    val age = (now - rp.start) / 1600f
                    val dx = x - rp.x
                    val dy = y - rp.y
                    val d = hypot(dx, dy).coerceAtLeast(1f)
                    val off = (d - age * 420 * dp) / (35 * dp)
                    val k = exp(-off * off) * (1 - age)
                    x += dx / d * k * 28 * dp
                    y += dy / d * k * 28 * dp
                    boost += k
                }
                val twinkle = 0.75f + 0.25f * sin(time * s.speed + s.phase)
                paint.color = s.color
                paint.alpha = (255 * (twinkle + boost).coerceAtMost(1f)).toInt()
                c.drawCircle(x, y, s.r * (1 + boost), paint)
                if (s.r > 1.5f * dp) { // glow on bright stars
                    paint.alpha = paint.alpha / 6
                    c.drawCircle(x, y, s.r * 3.5f, paint)
                }
            }
            drawMeteor(c, now)
        }

        private fun drawMeteor(c: Canvas, now: Long) {
            if (meteorStart == 0L && now >= nextMeteor) {
                meteorStart = now
                meteorX = Random.nextFloat() * w * 0.7f
                meteorY = Random.nextFloat() * h * 0.4f
            }
            if (meteorStart == 0L) return
            val t = (now - meteorStart) / 800f
            if (t >= 1f) {
                meteorStart = 0
                nextMeteor = now + Random.nextLong(40000, 90000)
                return
            }
            val x = meteorX + t * w * 0.5f
            val y = meteorY + t * w * 0.3f
            paint.color = Color.WHITE
            for (i in 0 until 20) {
                paint.alpha = ((1 - i / 20f) * (1 - t) * 255).toInt()
                c.drawCircle(x - i * 5 * dp, y - i * 3 * dp, (1.8f - i * 0.07f) * dp, paint)
            }
        }

        override fun onTouchEvent(e: MotionEvent) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = e.x
                downY = e.y
            } else if (e.actionMasked == MotionEvent.ACTION_UP &&
                    hypot(e.x - downX, e.y - downY) < 12 * dp && e.eventTime - e.downTime < 300) {
                if (ripples.size >= 4) ripples.removeAt(0)
                ripples.add(Ripple(e.x, e.y, SystemClock.uptimeMillis()))
                draw()
            }
        }

        override fun onOffsetsChanged(x: Float, y: Float, xStep: Float, yStep: Float, xPx: Int, yPx: Int) {
            page = if (xStep > 0 && xStep < 1) x else 0.5f
        }

        override fun onSensorChanged(e: SensorEvent) {
            val x = e.values[0]
            val y = e.values[1]
            if (baseX.isNaN()) { baseX = x; baseY = y }
            // Baseline drifts, so however you hold the phone becomes "centre"
            baseX += (x - baseX) * 0.01f
            baseY += (y - baseY) * 0.01f
            tiltX += (((x - baseX) / 4).coerceIn(-1f, 1f) - tiltX) * 0.12f
            tiltY += ((-(y - baseY) / 4).coerceIn(-1f, 1f) - tiltY) * 0.12f
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            if (v) {
                baseX = Float.NaN
                (sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
                    ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))
                    ?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
                draw()
            } else stop()
        }

        private fun stop() {
            handler.removeCallbacks(frame)
            sensors.unregisterListener(this)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            stop()
            super.onSurfaceDestroyed(holder)
        }
    }
}
