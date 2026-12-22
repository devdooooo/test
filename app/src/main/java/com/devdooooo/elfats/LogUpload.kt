package com.devdooooo.elfats

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * 일반 사용자 [최근 기록 보내기] → 로그 관리 서버(Apps Script, license/log-server.gs)로 글자 로그만 보냄.
 * 이미지·영상은 보내지 않음. 서버는 7일만 보관하고, 관리자(Claude)가 읽어서 분석함.
 * 서버 주소는 GitHub license/logserver.txt 에서 받음 (앱을 다시 안 만들어도 바꿀 수 있게).
 */
object LogUpload {
    private const val SERVER_FILE = "https://raw.githubusercontent.com/devdooooo/test/turnhunt/license/logserver.txt"

    private fun serverUrl(): String = runCatching {
        val c = URL(SERVER_FILE).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false
        val u = if (c.responseCode == 200) c.inputStream.bufferedReader().readLines().map { it.trim() }.firstOrNull { it.startsWith("https://") } ?: "" else ""
        c.disconnect(); u
    }.getOrDefault("")

    /** 보낼 글자: 앱·버전·기기 + 활동 기록 + 최근 디버그 로그 */
    fun text(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        val ev = EventLog.text(ctx, limit = 400)
        return buildString {
            append("두두 요정사냥 최근 기록 · v$v · ${License.deviceCode(ctx)}\n")
            if (ev.isNotBlank()) append("\n===== 활동 기록 =====\n").append(ev).append('\n')
            append("\n===== 디버그 로그 (최근) =====\n").append(DLog.tail(4000))
        }
    }

    /** 백그라운드에서 보냄. done(성공, 안내 글) 은 백그라운드 스레드에서 불림 */
    fun send(ctx: Context, note: String, done: (Boolean, String) -> Unit) {
        Thread {
            val url = serverUrl()
            if (url.isEmpty()) { done(false, "로그 서버가 아직 준비되지 않았어요"); return@Thread }
            val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
            val body = org.json.JSONObject()
                .put("app", "elfats").put("v", v).put("code", License.deviceCode(ctx))
                .put("note", note.take(500)).put("log", text(ctx).takeLast(390_000))
                .toString().toByteArray(Charsets.UTF_8)
            val ok = runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.instanceFollowRedirects = false
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body) }
                val rc = c.responseCode   // Apps Script 는 처리 후 302(결과 주소로 이동)를 돌려줌
                c.disconnect()
                rc == 200 || rc == 302
            }.getOrDefault(false)
            DLog.i(if (ok) "📤 최근 기록 서버로 보냄 (${body.size / 1024}KB)" else "📤 최근 기록 보내기 실패")
            done(ok, if (ok) "보냈어요. 관리자가 확인할게요 (7일 보관)" else "보내기 실패 — 인터넷 연결을 확인해 주세요")
        }.start()
    }
}
