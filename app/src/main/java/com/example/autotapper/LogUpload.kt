package com.example.autotapper

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.net.HttpURLConnection
import java.net.URL

/**
 * [버그 리포트 보내기] → 로그 관리 서버(Apps Script, 턴사냥·요정사냥과 같은 서버)로 글자 기록만 보냄.
 * 이미지·영상은 보내지 않음. 서버는 7일만 보관하고, 관리자가 읽어서 분석함.
 * 서버 주소는 GitHub turnhunt 브랜치 license/logserver.txt 에서 받음 (앱을 다시 안 만들어도 바꿀 수 있게).
 */
object LogUpload {
    private const val SERVER_FILE = "https://raw.githubusercontent.com/devdooooo/test/turnhunt/license/logserver.txt"

    private fun serverUrl(): String = runCatching {
        val c = URL(SERVER_FILE).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false
        val u = if (c.responseCode == 200) c.inputStream.bufferedReader().readLines().map { it.trim() }.firstOrNull { it.startsWith("https://") } ?: "" else ""
        c.disconnect(); u
    }.getOrDefault("")

    /** 기기 구분용 짧은 코드 (ANDROID_ID 앞 8자리) */
    @SuppressLint("HardwareIds")
    fun deviceCode(ctx: Context): String =
        (Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown").take(8).uppercase()

    private fun version(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    /** 보낼 글자: 앱·버전·기기 + 설정 요약 + 리포트 요약 + 최근 동작 기록 */
    fun text(ctx: Context): String {
        val p = Prefs(ctx)
        return buildString {
            append("두두 오토클릭커 버그 리포트 · v${version(ctx)} · ${deviceCode(ctx)}\n")
            append("오토클릭 ${p.autoEnabled} · 알림감지 ${p.notiEnabled} · HP이벤트 ${p.colorEnabled} · 디버프 ${p.debuffEnabled} · 경험치기록 ${p.expRecord}\n")
            append("HP 이벤트: " + Rules.hpEvents(ctx).joinToString(" · ") { "${it.pct}%→${PKey.of(it.key)?.label ?: "키 없음"}${if (it.on) "" else "(꺼짐)"}" } + "\n")
            append("찾은 키: " + KeyMap.all(ctx).entries.joinToString(" ") { "${it.key.label}(${it.value.first},${it.value.second})" } + "\n")
            append("마지막 HP 판독: ${p.lastColor.replace('\n', ' ')}\n마지막 경험치: ${p.lastExp}\n")
            append("\n===== 나의 리포트 =====\n").append(Report.summary(ctx)).append('\n')
            append("\n===== 동작 기록 (최근) =====\n").append(ALog.tail(3000))
        }
    }

    /** 백그라운드에서 보냄. done(성공, 안내 글) 은 백그라운드 스레드에서 불림 */
    fun send(ctx: Context, note: String, done: (Boolean, String) -> Unit) {
        Thread {
            val url = serverUrl()
            if (url.isEmpty()) { done(false, "로그 서버가 아직 준비되지 않았어요"); return@Thread }
            val body = org.json.JSONObject()
                .put("app", "autotapper").put("v", version(ctx)).put("code", deviceCode(ctx))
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
            ALog.i(if (ok) "📤 버그 리포트 보냄 (${body.size / 1024}KB)" else "📤 버그 리포트 보내기 실패")
            done(ok, if (ok) "보냈어요. 관리자가 확인할게요 (7일 보관)" else "보내기 실패 — 인터넷 연결을 확인해 주세요")
        }.start()
    }
}
