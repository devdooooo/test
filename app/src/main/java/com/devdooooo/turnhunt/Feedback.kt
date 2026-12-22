package com.devdooooo.turnhunt

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 개선용 자동 보내기 (관리자만): 10턴마다 한 턴을 녹화 → 녹화 + 기록을 GitHub 'turnhunt-fb' 릴리즈에 올림.
 * Claude가 그 파일을 받아 보고 개선함. 토큰은 관리자가 설정에 직접 넣은 것만 씀 (앱에 들어 있지 않음).
 */
object Feedback {
    private const val REPO = "devdooooo/test"
    private const val TAG = "turnhunt-latest"   // 새 릴리즈를 만들 수 없어 앱 다운로드 릴리즈에 함께 올림 (fb_ 로 시작)
    @Volatile var lastResult: String = ""

    fun upload(ctx: Context, video: File?, turn: Int) {
        val p = Prefs(ctx)
        val token = p.fbToken.trim()
        if (token.isEmpty()) { lastResult = "토큰 없음"; return }
        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.KOREA).format(Date())
        val base = "fb_${stamp}_t$turn"
        if (!Prefs(ctx).admin) return   // 관리자만
        try {
            val id = releaseId(token) ?: run { lastResult = "릴리즈를 못 찾음"; DLog.i("  📤 개선 보내기 실패 — 릴리즈 없음"); return }
            val log = File(ctx.cacheDir, "$base.txt")
            DLog.files().firstOrNull { it.name.endsWith(".txt") }?.copyTo(log, overwrite = true)
            var ok = 0
            if (video != null && video.exists() && put(token, id, "$base.mp4", video, "video/mp4")) ok++
            if (log.exists() && put(token, id, "$base.txt", log, "text/plain")) ok++
            log.delete()
            lastResult = "$stamp · ${ok}개 보냄"
            DLog.i("  📤 개선 보내기: $base (${ok}개)")
            if (ok > 0) p.fbSent = p.fbSent + 1
        } catch (e: Exception) {
            lastResult = "실패: ${e.message}"
            DLog.i("  📤 개선 보내기 실패: ${e.message}")
        }
    }

    private fun releaseId(token: String): Long? {
        val c = URL("https://api.github.com/repos/$REPO/releases/tags/$TAG").openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 15000; c.readTimeout = 15000
        return try {
            if (c.responseCode != 200) null
            else Regex("\"id\"\\s*:\\s*(\\d+)").find(c.inputStream.bufferedReader().readText())?.groupValues?.get(1)?.toLong()
        } finally { c.disconnect() }
    }

    private fun put(token: String, id: Long, name: String, f: File, type: String): Boolean {
        val u = URL("https://uploads.github.com/repos/$REPO/releases/$id/assets?name=" + URLEncoder.encode(name, "UTF-8"))
        val c = u.openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", type)
        c.setFixedLengthStreamingMode(f.length())
        c.connectTimeout = 20000; c.readTimeout = 120000
        return try {
            f.inputStream().use { i -> c.outputStream.use { o -> i.copyTo(o, 64 * 1024) } }
            val code = c.responseCode
            if (code !in 200..299) DLog.i("  📤 $name 올리기 실패 HTTP $code")
            code in 200..299
        } finally { c.disconnect() }
    }
}
