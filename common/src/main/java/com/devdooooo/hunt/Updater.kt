package com.devdooooo.hunt

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 앱 안에서 업데이트: GitHub 릴리즈(앱id-latest)의 버전을 확인하고 APK를 받아 설치 화면을 띄움.
 * 릴리즈 본문에 "versionCode=숫자" 가 적혀 있음 (빌드 워크플로가 기록).
 */
object Updater {
    val PAGE = "https://github.com/devdooooo/test/releases/tag/${App.id}-latest"
    val API = "https://api.github.com/repos/devdooooo/test/releases/tags/${App.id}-latest"
    val APK = "https://github.com/devdooooo/test/releases/download/${App.id}-latest/${App.folder}.apk"

    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    /** 설치된 버전 이름 (예: 0.90.0 — version.txt) */
    fun currentName(ctx: Context): String = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0.${currentCode(ctx)}"

    /** 마지막으로 확인한 최신 릴리즈의 버전 이름 (릴리즈 본문 "version=0.90.0") */
    @Volatile var latestName: String? = null

    /** 화면에 보일 버전 이름: 설치된 것이면 설치된 이름, 아니면 최신 릴리즈 이름 */
    fun nameOf(ctx: Context, code: Long): String = if (code == currentCode(ctx)) currentName(ctx) else latestName ?: "0.$code"

    internal data class Release(val code: Long, val name: String?)

    /** 릴리즈 본문에 적힌 버전만 읽음 */
    internal fun parseRelease(text: String, api: Boolean = false): Release? {
        val code = Regex("""\bversionCode=(\d+)(?![\w.])""")
            .find(text)?.groupValues?.get(1)?.toLongOrNull()
            ?: if (api) {
                // 옛 이름 v0.89만 허용. v0.90.0은 빌드 번호가 아님
                Regex("""\bv0\.(\d+)(?![.\w])""")
                    .find(text)?.groupValues?.get(1)?.toLongOrNull()
            } else null
        if (code == null || code <= 0L) return null
        val name = Regex("""\bversion=(\d+\.\d+\.\d+)(?![.\w])""")
            .find(text)?.groupValues?.get(1)
        return Release(code, name)
    }

    private class HttpError(val status: Int) : java.io.IOException()

    /** 시험에서는 인터넷 대신 준비한 글을 읽음 */
    @Volatile internal var readText: (String) -> String = { address ->
        val c = URL(address).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = 10000
            c.useCaches = false
            c.setRequestProperty("Accept", if (address == API) "application/vnd.github+json" else "text/html")
            val status = c.responseCode
            if (status !in 200..299) throw HttpError(status)
            c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** 릴리즈 페이지를 먼저 보고, 읽지 못했을 때만 API 사용 */
    internal fun latestRelease(): Release? {
        val errors = mutableListOf<String>()
        for (address in listOf(PAGE, API)) {
            val api = address == API
            val source = if (api) "API" else "페이지"
            try {
                val raw = readText(address)
                val text = if (api) {
                    val js = JSONObject(raw)
                    js.optString("body") + "\n" + js.optString("name")
                } else raw
                val release = parseRelease(text, api)
                if (release != null) {
                    latestName = release.name
                    return release
                }
                errors.add("${source} 버전 없음")
            } catch (e: Exception) {
                val reason = if (e is HttpError) "HTTP ${e.status}" else e.javaClass.simpleName
                errors.add("${source} ${reason}")
            }
        }
        DLog.i("버전 확인 실패 · ${errors.joinToString(" · ")}")
        return null
    }

    /** 최신 릴리즈의 versionCode (확인 실패 시 null). 백그라운드에서 호출 */
    fun latestCode(): Long? = latestRelease()?.code

    /** APK 다운로드 (진행률 0~100 콜백). 백그라운드에서 호출 */
    fun download(ctx: Context, onProgress: (Int) -> Unit): File? = runCatching {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "${App.folder}.apk")
        var url = URL(APK)
        var c: HttpURLConnection
        var hops = 0
        while (true) {   // GitHub → 파일 서버로 넘겨주는 주소 따라가기
            c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000; c.readTimeout = 30000
            val code = c.responseCode
            if (code in 300..399 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
            if (code != 200) return@runCatching null
            break
        }
        val total = c.contentLengthLong
        c.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var done = 0L; var last = -1
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (total > 0) { val pct = (done * 100 / total).toInt(); if (pct != last) { last = pct; onProgress(pct) } }
                }
            }
        }
        out
    }.getOrNull()

    /** "이 출처의 앱 설치" 허용 여부 */
    fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(act: Activity) {
        act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
    }

    /** 설치 화면 띄우기 (설정은 그대로 유지되는 업데이트) */
    fun install(act: Activity, file: File) {
        val uri = FileProvider.getUriForFile(act, "${act.packageName}.files", file)
        act.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
