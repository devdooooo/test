package com.devdooooo.clan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

/** 구글 시트 서버 (server/clan-server.gs). 모두 백그라운드 스레드에서 부름 */
class Server(ctx: Context) : Desk {
    private val st = Store(ctx)

    private fun call(body: JSONObject): JSONObject {
        val base = st.server
        if (!valid(base)) throw IOException("서버 주소 없음")
        body.put("code", Util.code(st.app)).put("key", Util.key(st.app)).put("v", version(st.app))
        val c = URL(base).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 10_000; c.readTimeout = 25_000
            // 구글은 결과를 다른 주소로 넘겨줌 → 직접 따라가 GET 으로 받음
            c.instanceFollowRedirects = false
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode in 300..399) {
                val to = URL(URL(base), c.getHeaderField("Location") ?: throw IOException("응답 없음"))
                if (to.protocol != "https" || !(to.host == "script.google.com" || to.host.endsWith(".googleusercontent.com"))) throw IOException("서버 주소를 확인해 주세요")
                val g = to.openConnection() as HttpURLConnection
                g.connectTimeout = 10_000; g.readTimeout = 25_000
                try { return JSONObject(g.inputStream.bufferedReader().readText()) } finally { g.disconnect() }
            }
            return JSONObject(c.inputStream.bufferedReader().readText())
        } catch (e: org.json.JSONException) {
            throw IOException("서버 배포 설정을 확인해 주세요")
        } finally { c.disconnect() }
    }

    /** 인증 상태와 지급할 달 목록 새로 받기. 실패하면 이유 */
    fun check(): String? = try {
        val j = call(JSONObject().put("op", "check"))
        if (!j.has("state")) throw IOException(j.optString("msg", "서버 오류"))
        st.state = j.getString("state"); st.expiry = j.optString("expiry"); st.admin = j.optBoolean("admin")
        j.optJSONArray("months")?.let { a ->
            st.months = List(a.length()) { a.getJSONObject(it).run { Month(getString("tab"), getInt("people"), getDouble("sum").toLong(), getInt("noName")) } }
            // 시트에서 사라진 달은 고른 목록에서도 뺌
            st.picked = st.picked.filter { p -> st.months.any { it.tab == p } }.toSet()
        }
        okAt = android.os.SystemClock.elapsedRealtime()
        null
    } catch (e: Exception) { e.message ?: "서버에 연결할 수 없어요" }

    private fun rules(o: JSONObject, pay: Boolean, kaoga: Boolean) = o.put("months", JSONArray(st.picked.toList())).put("pay", pay)
        .put("kaoga", kaoga).put("per", st.kaogaPer).put("maxOnce", st.maxOnce).put("maxDay", st.maxDay)

    private fun decision(j: JSONObject): Decision {
        if (!j.optBoolean("ok")) throw IOException(j.optString("msg", "서버 오류"))
        val d = j.getJSONObject("d")
        val type = d.getString("type"); val n = d.optDouble("n", 0.0)
        if (type == "pay" && (n <= 0 || n != Math.floor(n))) throw IOException("금액 오류")
        return Decision(type, d.optString("kind"), d.optString("tab"), d.optString("month"), n.toLong(), d.optString("name"), d.optString("why"))
    }

    override fun find(name: String) = look(name, st.paying, st.kaogaOn)
    fun look(name: String, pay: Boolean, kaoga: Boolean) = decision(call(rules(JSONObject().put("op", "find").put("name", name), pay, kaoga)))

    override fun reserve(id: String, name: String, d: Decision) = decision(call(
        rules(JSONObject().put("op", "reserve").put("id", id).put("name", name).put("kind", d.kind).put("tab", d.tab).put("n", d.n), st.paying, st.kaogaOn)))

    override fun finish(id: String, name: String, kind: String, result: String, why: String) {
        val r = when (result) { "done" -> "지급"; "cancel" -> "취소"; else -> "확인필요" }
        Recent.add("$name $kind $r${if (why.isEmpty()) "" else " · $why"}")
        Outbox.add(st.app, JSONObject().put("op", "finish").put("id", id).put("name", name).put("kind", kind).put("result", result).put("why", why))
    }

    internal fun send(o: JSONObject): Boolean {
        val j = call(o)
        if (j.has("auth")) throw IOException("인증 필요")
        if (j.optString("msg") == "busy") throw IOException("busy")
        return j.optBoolean("ok")
    }

    companion object {
        /** 마지막으로 서버 확인에 성공한 시각 (0 = 없음) */
        @Volatile var okAt = 0L
        fun valid(u: String) = Regex("https://script\\.google\\.com/macros/s/[A-Za-z0-9_-]+/exec").matches(u)
        fun version(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
        /** 붙여넣은 글에서 주소만 */
        fun pick(s: String) = Regex("https://script\\.google\\.com/macros/s/[A-Za-z0-9_-]+/exec").find(s)?.value
    }
}

/** 시트에 보낼 기록. 인터넷이 끊기면 폰에 모아 뒀다가 순서대로 보냄 */
object Outbox {
    private val io = Executors.newSingleThreadExecutor()
    private var list: ArrayList<JSONObject>? = null
    private fun file(ctx: Context) = File(ctx.filesDir, "outbox.json")

    private fun load(ctx: Context): ArrayList<JSONObject> = list ?: ArrayList<JSONObject>().also { l ->
        runCatching { val a = JSONArray(file(ctx).readText()); for (i in 0 until a.length()) l += a.getJSONObject(i) }
        list = l
    }
    private fun save(ctx: Context) {
        val tmp = File(ctx.filesDir, "outbox.tmp")
        tmp.outputStream().use { it.write(JSONArray(list!!).toString().toByteArray()); it.fd.sync() }
        tmp.renameTo(file(ctx))
    }

    fun size(ctx: Context) = synchronized(this) { load(ctx).size }

    @Synchronized fun add(ctx: Context, o: JSONObject) {
        load(ctx) += o
        runCatching { save(ctx) }
        flush(ctx)
    }

    fun log(ctx: Context, name: String, func: String, result: String, text: String) {
        Recent.add(listOf(name, func, result, text).filter { it.isNotEmpty() }.joinToString(" · "))
        add(ctx, JSONObject().put("item", JSONObject().put("id", UUID.randomUUID().toString()).put("at", System.currentTimeMillis())
            .put("name", name).put("func", func).put("result", result).put("text", text)))
    }

    fun flush(ctx: Context) { val app = ctx.applicationContext; io.execute { runCatching { drain(app) } } }

    private fun drain(ctx: Context) {
        while (true) {
            val batch = synchronized(this) {
                val l = load(ctx)
                if (l.isEmpty()) return
                if (l[0].has("item")) l.takeWhile { it.has("item") }.take(30) else listOf(l[0])
            }
            val o = if (batch[0].has("item")) JSONObject().put("op", "log").put("items", JSONArray(batch.map { it.getJSONObject("item") })) else JSONObject(batch[0].toString())
            val ok = Server(ctx).send(o)   // 연결이 안 되면 예외 → 그대로 두고 다음에
            synchronized(this) { repeat(batch.size) { load(ctx).removeAt(0) }; save(ctx) }
            if (!ok) Recent.add("시트 저장 거절: ${o.optString("name")} ${o.optString("result")}")
        }
    }
}
