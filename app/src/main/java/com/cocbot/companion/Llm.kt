package com.cocbot.companion

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Asks an AI model that can look at a picture. The models are chosen automatically at run time:
 *  - Gemini: the newest "flash" model the key may use (the free tier of Google AI Studio),
 *  - OpenRouter: the free models that accept images, found from OpenRouter's own list (the list changes, so it is read each time).
 * The keys stay on the phone. A picture of the base is sent to the chosen service when the AI is switched on.
 */
object Llm {
    private const val PREFS = "coc_keys"
    @Volatile var lastModel = ""

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun key(ctx: Context, provider: String): String = prefs(ctx).getString(provider, "") ?: ""
    fun setKey(ctx: Context, provider: String, v: String) = prefs(ctx).edit().putString(provider, v.trim()).apply()
    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean("use_llm", false)
    fun setEnabled(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("use_llm", v).apply()

    private fun http(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 45000
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Pair(code, text)
        } finally {
            c.disconnect()
        }
    }

    private fun jpegBase64(bmp: Bitmap): String {
        val o = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 72, o)
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    // ---------------------------------------------------------------- Gemini

    private fun geminiModels(k: String): List<String> {
        val r = http("GET", "https://generativelanguage.googleapis.com/v1beta/models?key=$k&pageSize=200", emptyMap(), null)
        if (r.first != 200) return emptyList()
        val arr = JSONObject(r.second).optJSONArray("models") ?: return emptyList()
        val names = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
            var ok = false
            for (j in 0 until methods.length()) if (methods.getString(j) == "generateContent") ok = true
            if (ok) names.add(m.optString("name").removePrefix("models/"))
        }
        val clean = names.filter {
            it.startsWith("gemini") && !it.contains("preview") && !it.contains("exp") && !it.contains("image") &&
                !it.contains("tts") && !it.contains("thinking") && !it.contains("embedding")
        }.sortedBy { it.length }
        val ordered = ArrayList<String>()
        for (p in listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash", "flash")) {
            for (n in clean) if (n.contains(p) && n !in ordered) ordered.add(n)
        }
        return ordered
    }

    private fun askGemini(ctx: Context, prompt: String, image: Bitmap?): String? {
        val k = key(ctx, "gemini")
        if (k.isEmpty()) return null
        for (m in geminiModels(k).take(4)) {
            val parts = JSONArray().put(JSONObject().put("text", prompt))
            if (image != null) {
                parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", jpegBase64(image))))
            }
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                .put("generationConfig", JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"))
            val r = http("POST", "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent?key=$k", mapOf("Content-Type" to "application/json"), body.toString())
            if (r.first == 200) {
                val t = JSONObject(r.second).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
                    ?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")
                if (!t.isNullOrBlank()) {
                    lastModel = "gemini:$m"
                    return t
                }
            } else {
                BotLog.e("Gemini $m: کد ${r.first}")
                if (r.first == 400 || r.first == 401 || r.first == 403) break
            }
        }
        return null
    }

    // ---------------------------------------------------------------- OpenRouter (free models with image input)

    private fun openRouterFreeVision(): List<String> {
        val r = http("GET", "https://openrouter.ai/api/v1/models", emptyMap(), null)
        if (r.first != 200) return emptyList()
        val arr = JSONObject(r.second).optJSONArray("data") ?: return emptyList()
        val found = ArrayList<Pair<String, Int>>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val id = m.optString("id")
            val pr = m.optJSONObject("pricing")
            val free = pr != null && (pr.optString("prompt") == "0" || pr.optString("prompt") == "0.0") &&
                (pr.optString("completion") == "0" || pr.optString("completion") == "0.0")
            val mods = m.optJSONObject("architecture")?.optJSONArray("input_modalities")
            var image = false
            if (mods != null) for (j in 0 until mods.length()) if (mods.getString(j) == "image") image = true
            if (!free || !image) continue
            var score = m.optInt("context_length", 0) / 1000
            if (id.contains("gemini")) score += 100000
            else if (id.contains("qwen")) score += 50000
            else if (id.contains("llama")) score += 30000
            found.add(Pair(id, score))
        }
        return found.sortedByDescending { it.second }.map { it.first }
    }

    private fun askOpenRouter(ctx: Context, prompt: String, image: Bitmap?): String? {
        val k = key(ctx, "openrouter")
        if (k.isEmpty()) return null
        for (m in openRouterFreeVision().take(4)) {
            val content = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
            if (image != null) {
                content.put(
                    JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + jpegBase64(image)))
                )
            }
            val body = JSONObject().put("model", m).put("temperature", 0.2)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            val r = http(
                "POST", "https://openrouter.ai/api/v1/chat/completions",
                mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $k", "X-Title" to "CocBot"), body.toString()
            )
            if (r.first == 200) {
                val t = JSONObject(r.second).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                if (!t.isNullOrBlank()) {
                    lastModel = "openrouter:$m"
                    return t
                }
            } else {
                BotLog.e("OpenRouter $m: کد ${r.first}")
                if (r.first == 401) break
            }
        }
        return null
    }

    /** The answer of the first model that works (Gemini first, then the free OpenRouter models), or null. */
    fun ask(ctx: Context, prompt: String, image: Bitmap?): String? {
        val g = try { askGemini(ctx, prompt, image) } catch (e: Throwable) { BotLog.e("Gemini: " + (e.message ?: e.javaClass.simpleName)); null }
        if (g != null) return g
        return try { askOpenRouter(ctx, prompt, image) } catch (e: Throwable) { BotLog.e("OpenRouter: " + (e.message ?: e.javaClass.simpleName)); null }
    }

    fun jsonOf(text: String?): JSONObject? {
        if (text == null) return null
        val a = text.indexOf('{')
        val b = text.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try { JSONObject(text.substring(a, b + 1)) } catch (_: Throwable) { null }
    }
}
