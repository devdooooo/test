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
        if (!valid(base)) throw IOException("서버 주소가 없는 시험용 앱이에요")
        body.put("code", Util.code(st.app)).put("key", Util.key(st.app)).put("v", version(st.app))
        val s = try {
            Http.post(URL(base), body.toString()) { it.protocol == "https" && (it.host == "script.google.com" || it.host.endsWith(".googleusercontent.com")) }
        } catch (e: java.net.UnknownHostException) { throw IOException("인터넷 연결을 확인해 주세요")
        } catch (e: java.net.SocketTimeoutException) { throw IOException("서버가 늦게 답하고 있어요. 잠시 뒤 다시 해 주세요") }
        return try { JSONObject(s) } catch (e: org.json.JSONException) { throw IOException("서버 배포 설정을 확인해 주세요") }
    }

    /** 인증 상태와 메시지 문구 새로 받기. 실패하면 이유 */
    fun check(): String? = try {
        val j = call(JSONObject().put("op", "check"))
        if (!j.has("state")) throw IOException(why(j))
        st.state = j.getString("state"); st.expiry = j.optString("expiry")
        if (st.allowed) { st.clan = j.optString("clan"); st.role = j.optString("role"); keepWords(j) }
        okAt = android.os.SystemClock.elapsedRealtime()
        null
    } catch (e: Exception) { e.message ?: "서버에 연결할 수 없어요" }

    /** 지급할 달 목록 새로 받기. 실패하면 이유 */
    fun loadMonths(): String? = try {
        val a = call(JSONObject().put("op", "months")).let { it.optJSONArray("months") ?: throw IOException(why(it)) }
        st.months = List(a.length()) { a.getJSONObject(it).run { Month(getString("tab"), getInt("people"), getDouble("sum").toLong(), getInt("noName")) } }
        // 시트에서 사라진 달은 고른 목록에서도 뺌
        st.picked = st.picked.filter { p -> st.months.any { it.tab == p } }.toSet()
        monthsAt = android.os.SystemClock.elapsedRealtime()
        null
    } catch (e: Exception) { e.message ?: "서버에 연결할 수 없어요" }

    private fun keepWords(j: JSONObject) {
        j.optJSONObject("words")?.let { st.wordJson = it.toString() }
        j.optJSONArray("own")?.let { a -> st.ownWords = List(a.length()) { a.getString(it) }.toSet() }
    }

    /** 문구 저장. text = null 이면 기본으로 되돌림. 실패하면 이유 */
    fun setWord(k: String, text: String?): String? = try {
        val j = call(JSONObject().put("op", "word").put("k", k).apply { if (text != null) put("text", text) })
        if (!j.optBoolean("ok")) throw IOException(why(j))
        keepWords(j); null
    } catch (e: Exception) { e.message ?: "서버에 연결할 수 없어요" }

    private fun why(j: JSONObject) = when (val m = j.optString("msg")) { "" -> "서버 오류"; "busy" -> "서버가 바빠요. 잠시 뒤 다시 해 주세요"; else -> m }

    private fun rules(o: JSONObject, pay: Boolean, kaoga: Boolean) = o.put("months", JSONArray(st.picked.toList())).put("pay", pay)
        .put("kaoga", kaoga).put("per", st.kaogaPer).put("maxOnce", st.maxOnce).put("maxDay", st.maxDay)

    private fun decision(j: JSONObject): Decision {
        if (!j.optBoolean("ok")) throw IOException(why(j))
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
        /** 앱에 고정된 주소. 시험할 때만 비워서 실제 서버에 닿지 않게 함 */
        internal var base = BuildConfig.SERVER
        /** 마지막으로 서버 확인에 성공한 시각 (0 = 없음) */
        @Volatile var okAt = 0L
        /** 마지막으로 달 목록을 받은 시각 (0 = 없음) */
        @Volatile var monthsAt = 0L
        fun valid(u: String) = Regex("https://script\\.google\\.com/macros/s/[A-Za-z0-9_-]+/exec").matches(u)
        fun version(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    }
}

/** 구글 웹 앱에 보내고 받기. 구글은 결과를 다른 주소로 넘겨주므로 직접 따라가 GET 으로 받음 */
object Http {
    fun post(url: URL, body: String, allowed: (URL) -> Boolean): String {
        val c = open(url)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
            var r = c; var hops = 0
            try {
                while (r.responseCode in 300..399) {
                    val to = URL(r.url, r.getHeaderField("Location") ?: throw IOException("서버가 답하지 않았어요"))
                    if (!allowed(to) || hops++ >= 5) throw IOException("서버 배포 설정을 확인해 주세요 (액세스: 모든 사용자)")
                    if (r !== c) r.disconnect()
                    r = open(to)
                }
                if (r.responseCode != 200) throw IOException("서버 오류 ${r.responseCode}")
                return r.inputStream.bufferedReader().readText()
            } finally { if (r !== c) r.disconnect() }
        } finally { c.disconnect() }
    }
    private fun open(u: URL) = (u.openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 40_000; instanceFollowRedirects = false }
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
