package com.cocbot.companion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * What the user teaches the bot on the phone, with no guessing in the code:
 *  - templates: a small picture of a button (found again by normalized cross-correlation),
 *  - points: a place to touch (a troop in the bar, a place to drop troops),
 *  - rects: an area to read a number from (gold, elixir, dark elixir).
 * Positions are fractions of the picture, so they do not depend on the capture size.
 */
object Templates {
    class Hit(val fx: Float, val fy: Float, val score: Float)

    private class Gray(val w: Int, val h: Int, val v: IntArray)

    private const val AW = 480          // width of the picture the search runs on
    private const val MARGIN = 0.18f    // search area around the taught place (fraction of the picture)

    private var dir: File? = null
    private val tpl = HashMap<String, FloatArray>()
    private val pts = HashMap<String, FloatArray>()
    private val rects = HashMap<String, FloatArray>()
    private val tplGray = HashMap<String, Gray>()
    private var frameGray: Gray? = null
    private val scores = HashMap<String, Float>()
    fun lastScore(name: String): Float = scores[name] ?: -1f
    private var frameKey = 0

    fun init(ctx: Context) {
        if (dir != null) return
        val d = File(ctx.applicationContext.filesDir, "tpl")
        d.mkdirs()
        dir = d
        load()
    }

    private fun indexFile() = File(dir, "index.json")

    private fun load() {
        tpl.clear(); pts.clear(); rects.clear(); tplGray.clear()
        try {
            val f = indexFile()
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            fill(o.optJSONObject("tpl"), tpl)
            fill(o.optJSONObject("pts"), pts)
            fill(o.optJSONObject("rects"), rects)
        } catch (_: Throwable) {
        }
    }

    private fun fill(o: JSONObject?, into: HashMap<String, FloatArray>) {
        if (o == null) return
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            val a = o.getJSONArray(k)
            val v = FloatArray(a.length())
            for (i in 0 until a.length()) v[i] = a.getDouble(i).toFloat()
            into[k] = v
        }
    }

    private fun dump(m: HashMap<String, FloatArray>): JSONObject {
        val o = JSONObject()
        for ((k, v) in m) {
            val a = JSONArray()
            for (x in v) a.put(x.toDouble())
            o.put(k, a)
        }
        return o
    }

    @Synchronized
    private fun save() {
        val o = JSONObject()
        o.put("tpl", dump(tpl))
        o.put("pts", dump(pts))
        o.put("rects", dump(rects))
        indexFile().writeText(o.toString())
    }

    @Synchronized
    fun saveTemplate(name: String, frame: Bitmap, x: Float, y: Float, w: Float, h: Float): Boolean {
        val px = (x * frame.width).toInt().coerceIn(0, frame.width - 2)
        val py = (y * frame.height).toInt().coerceIn(0, frame.height - 2)
        val pw = (w * frame.width).toInt().coerceIn(4, frame.width - px)
        val ph = (h * frame.height).toInt().coerceIn(4, frame.height - py)
        val crop = Bitmap.createBitmap(frame, px, py, pw, ph)
        FileOutputStream(File(dir, "$name.png")).use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        tpl[name] = floatArrayOf(x, y, w, h)
        tplGray.remove(name)
        save()
        return true
    }

    @Synchronized
    fun savePoint(name: String, fx: Float, fy: Float) {
        pts[name] = floatArrayOf(fx, fy)
        save()
    }

    @Synchronized
    fun saveRect(name: String, x: Float, y: Float, w: Float, h: Float) {
        rects[name] = floatArrayOf(x, y, w, h)
        save()
    }

    @Synchronized
    fun delete(kind: String, name: String) {
        when (kind) {
            "tpl" -> { tpl.remove(name); tplGray.remove(name); File(dir, "$name.png").delete() }
            "pt" -> pts.remove(name)
            "rect" -> rects.remove(name)
        }
        save()
    }

    fun point(name: String): FloatArray? = pts[name]
    fun rect(name: String): FloatArray? = rects[name]
    fun hasTemplate(name: String): Boolean = tpl.containsKey(name)

    /** What is taught so far, for the screen: "kind:name". */
    fun listAll(): List<String> {
        val out = ArrayList<String>()
        for (k in tpl.keys.sorted()) out.add("tpl:$k")
        for (k in pts.keys.sorted()) out.add("pt:$k")
        for (k in rects.keys.sorted()) out.add("rect:$k")
        return out
    }

    // ---------------------------------------------------------------- matching

    private fun gray(bmp: Bitmap, width: Int): Gray {
        val h = Math.max(4, Math.round(bmp.height * width.toFloat() / bmp.width))
        val s = Bitmap.createScaledBitmap(bmp, width, h, true)
        val px = IntArray(width * h)
        s.getPixels(px, 0, width, 0, 0, width, h)
        if (s !== bmp) s.recycle()
        val v = IntArray(px.size)
        for (i in px.indices) {
            val c = px[i]
            v[i] = (((c shr 16) and 255) * 77 + ((c shr 8) and 255) * 151 + (c and 255) * 28) shr 8
        }
        return Gray(width, h, v)
    }

    private fun templateGray(name: String, scale: Float): Gray? {
        val key = name + "@" + Math.round(scale * 1000)
        tplGray[key]?.let { return it }
        val f = File(dir, "$name.png")
        if (!f.exists()) return null
        val b = BitmapFactory.decodeFile(f.path) ?: return null
        val w = Math.max(4, Math.round(b.width * scale))
        val g = gray(b, w)
        b.recycle()
        tplGray[key] = g
        return g
    }

    /** Normalized cross-correlation of [t] with [img] for top-left positions in the box, on a coarse grid first. */
    private fun search(img: Gray, t: Gray, x0: Int, y0: Int, x1: Int, y1: Int, step: Int, sub: Int): FloatArray {
        var n = 0
        var sT = 0L
        var sT2 = 0L
        var j = 0
        while (j < t.h) {
            var i = 0
            while (i < t.w) {
                val v = t.v[j * t.w + i]
                sT += v
                sT2 += v * v
                n++
                i += sub
            }
            j += sub
        }
        if (n < 4) return floatArrayOf(-1f, 0f, 0f)
        val meanT = sT.toDouble() / n
        val varT = sT2 - n * meanT * meanT
        if (varT < 1e-3) return floatArrayOf(-1f, 0f, 0f)
        var best = -1.0
        var bx = x0
        var by = y0
        var y = y0
        while (y <= y1) {
            var x = x0
            while (x <= x1) {
                var sI = 0L
                var sI2 = 0L
                var sIT = 0L
                var jj = 0
                while (jj < t.h) {
                    val row = (y + jj) * img.w + x
                    val tr = jj * t.w
                    var ii = 0
                    while (ii < t.w) {
                        val a = img.v[row + ii]
                        val b = t.v[tr + ii]
                        sI += a
                        sI2 += a * a
                        sIT += a * b
                        ii += sub
                    }
                    jj += sub
                }
                val cov = sIT - sI * meanT
                val varI = sI2 - sI.toDouble() * sI / n
                val den = Math.sqrt(varI * varT)
                val score = if (den > 1e-6) cov / den else -1.0
                if (score > best) {
                    best = score
                    bx = x
                    by = y
                }
                x += step
            }
            y += step
        }
        return floatArrayOf(best.toFloat(), bx.toFloat(), by.toFloat())
    }

    /**
     * Looks for the taught picture [name] in [frame]. The search is limited to the area around the place where it was
     * taught (the screens of the game do not move); [anywhere] searches the whole picture.
     */
    @Synchronized
    fun find(frame: Bitmap, name: String, thr: Float = 0.8f, anywhere: Boolean = false): Hit? {
        val r = tpl[name] ?: return null
        val key = frame.generationId * 31 + frame.width
        if (frameGray == null || frameKey != key) {
            frameGray = gray(frame, AW)
            frameKey = key
        }
        val img = frameGray!!
        val scale = img.w.toFloat() / frame.width
        val t = templateGray(name, scale) ?: return null
        if (t.w >= img.w || t.h >= img.h) return null
        val maxX = img.w - t.w
        val maxY = img.h - t.h
        val cx = Math.round(r[0] * img.w)
        val cy = Math.round(r[1] * img.h)
        val mx = if (anywhere) img.w else Math.round(MARGIN * img.w)
        val my = if (anywhere) img.h else Math.round(MARGIN * img.h)
        val x0 = (cx - mx).coerceIn(0, maxX)
        val x1 = (cx + mx).coerceIn(0, maxX)
        val y0 = (cy - my).coerceIn(0, maxY)
        val y1 = (cy + my).coerceIn(0, maxY)
        val coarse = search(img, t, x0, y0, x1, y1, 2, 2)
        scores[name] = coarse[0]
        if (coarse[0] < thr - 0.15f) return null
        val bx = coarse[1].toInt()
        val by = coarse[2].toInt()
        val fine = search(img, t, (bx - 2).coerceIn(0, maxX), (by - 2).coerceIn(0, maxY), (bx + 2).coerceIn(0, maxX), (by + 2).coerceIn(0, maxY), 1, 1)
        scores[name] = fine[0]
        if (fine[0] < thr) return null
        return Hit((fine[1] + t.w / 2f) / img.w, (fine[2] + t.h / 2f) / img.h, fine[0])
    }
}
