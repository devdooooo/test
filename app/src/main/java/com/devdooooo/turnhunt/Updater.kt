package com.devdooooo.turnhunt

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
 * 앱 안에서 업데이트: GitHub 릴리즈(turnhunt-latest)의 버전을 확인하고 APK를 받아 설치 화면을 띄움.
 * 릴리즈 본문에 "versionCode=숫자" 가 적혀 있음 (빌드 워크플로가 기록).
 */
object Updater {
    private const val API = "https://api.github.com/repos/devdooooo/test/releases/tags/turnhunt-latest"
    private const val APK = "https://github.com/devdooooo/test/releases/download/turnhunt-latest/TurnHunt.apk"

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

    /** 최신 릴리즈의 versionCode (확인 실패 시 null). 네트워크라서 백그라운드에서 호출 */
    fun latestCode(): Long? = runCatching {
        val c = URL(API).openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 10000; c.readTimeout = 10000
        val js = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val text = js.optString("body") + " " + js.optString("name")
        latestName = Regex("version=([0-9]+\\.[0-9]+\\.[0-9]+)").find(text)?.groupValues?.get(1)
        Regex("versionCode=(\\d+)").find(text)?.groupValues?.get(1)?.toLong()
            ?: Regex("v0\\.(\\d+)(?![.\\d])").find(text)   // 옛 이름 'v0.89'만 (새 이름 'v0.90.0'은 빌드 번호가 아님)?.groupValues?.get(1)?.toLong()
    }.getOrNull()

    /** APK 다운로드 (진행률 0~100 콜백). 백그라운드에서 호출 */
    fun download(ctx: Context, onProgress: (Int) -> Unit): File? = runCatching {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "TurnHunt.apk")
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
