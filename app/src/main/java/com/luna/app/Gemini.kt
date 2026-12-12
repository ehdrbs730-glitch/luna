package com.luna.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class NoKeyException : Exception("NO_KEY")

object Gemini {
    class Turn(val role: String, val text: String)

    private val slowOnly = java.util.Collections.synchronizedSet(HashSet<String>())
    private val backups = listOf("gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-flash-latest")

    /** 설정한 모델이 막히면(종료, 혼잡, 한도) 다른 모델로 자동으로 넘어간다. */
    fun generate(ctx: Context, turns: List<Turn>, system: String, json: Boolean = false): String {
        val pr = Prefs(ctx)
        if (pr.apiKey.isBlank()) throw NoKeyException()
        val models = (listOf(pr.model) + backups).distinct()
        var last: Exception = RuntimeException("no model")
        for (m in models) {
            for (attempt in 0..1) {
                try {
                    return call(pr.apiKey, m, turns, system, json)
                } catch (e: Exception) {
                    val msg = e.message ?: ""
                    // 사용자에게는 가장 쓸모 있는 이유를 알려 준다 (한도 초과·키 거절이 '모델 없음'보다 먼저)
                    val lm = last.message ?: ""
                    if (!(lm.startsWith("HTTP 429") || lm.startsWith("HTTP 403")) || msg.startsWith("HTTP 429")) last = e
                    val retryable = msg.startsWith("HTTP 503") || msg.startsWith("HTTP 500")
                    // 키가 틀린 경우만 바로 멈추고, 그 밖의 거절(모델 종료, 설정 불일치, 한도)은 다음 모델로 넘어간다
                    val nextModel = !badKey(msg) && (retryable || msg.startsWith("HTTP 4"))
                    if (!(retryable && attempt == 0)) Store.log(ctx, "⚠️ 제미나이 $m · " + msg.replace(Regex("\\s+"), " ").take(160))
                    if (retryable && attempt == 0) { try { Thread.sleep(700) } catch (x: Exception) { }; continue }
                    if (!nextModel) throw e
                    break
                }
            }
        }
        throw last
    }

    private fun call(apiKey: String, model: String, turns: List<Turn>, system: String, json: Boolean): String {
        val body = JSONObject()
        body.put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        val contents = JSONArray()
        for (t in turns) {
            contents.put(JSONObject().put("role", t.role).put("parts", JSONArray().put(JSONObject().put("text", t.text))))
        }
        body.put("contents", contents)
        val gc = JSONObject().put("temperature", if (json) 0.1 else 0.6)
        if (json) gc.put("responseMimeType", "application/json")
        // 빠른 응답: 깊은 생각 단계를 끈다. 이 설정을 못 받는 모델이면 빼고 다시 보낸다.
        val fast = !slowOnly.contains(model)
        if (fast) gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        body.put("generationConfig", gc)

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 8000
        c.readTimeout = if (json) 20000 else 40000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.setRequestProperty("x-goog-api-key", apiKey)
        c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val txt = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        if (code == 400 && fast && !badKey(txt)) {
            // 생각 끄기 설정을 빼고 다시 보낸다. 그래도 안 되면 다른 이유이므로 기억하지 않는다.
            slowOnly.add(model)
            try { return call(apiKey, model, turns, system, json) } catch (e: Exception) { slowOnly.remove(model); throw e }
        }
        if (code !in 200..299) throw RuntimeException("HTTP $code ${txt.take(200)}")
        val parts = JSONObject(txt).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: throw RuntimeException("EMPTY 대답이 비어 있어요")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (!p.optBoolean("thought", false)) sb.append(p.optString("text"))
        }
        return sb.toString().trim()
    }

    fun badKey(msg: String) = msg.contains("API key", true) || msg.contains("API_KEY") || msg.contains("HTTP 401")

    /** JSON 값이 null이면 "null"이라는 글자 대신 빈 문자열을 준다. */
    fun str(o: JSONObject, k: String): String {
        if (o.isNull(k)) return ""
        val v = o.optString(k).trim()
        return if (v == "null" || v == "없음") "" else v
    }

    /** 응답에서 JSON 객체 부분만 꺼낸다. */
    fun jsonOf(raw: String): JSONObject? {
        val a = raw.indexOf('{')
        val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try { JSONObject(raw.substring(a, b + 1)) } catch (e: Exception) { null }
    }
}
