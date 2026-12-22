package com.devdooooo.elfats

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 디버그 기록: 실패 원인을 찾기 위한 로그 + 화면 캡처.
 *  - files/log/log.txt : 시간 · 단계 · 터치 좌표 · 이미지 일치율 · 판독값(존/MP/HP/ATS)
 *  - files/log 폴더의 jpg : 이미지를 못 찾았을 때 / 멈췄을 때 화면 (최근 12장)
 * 설정 화면에서 [다운로드] (Download/ElfATS 폴더) 또는 [Claude에게 보내기] (공유)
 */
object DLog {
    private const val MAX_BYTES = 1_500_000L
    private const val MAX_SHOTS = 12
    private val io = Executors.newSingleThreadExecutor()
    private val tf = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.KOREA)
    private val ff = SimpleDateFormat("MMdd_HHmmss", Locale.KOREA)
    @Volatile private var dir: File? = null
    @Volatile var enabled = true
    private var lastShot = 0L

    fun init(ctx: Context) {
        if (dir == null) dir = File(ctx.applicationContext.filesDir, "log").apply { mkdirs() }
        // 녹화 리포트에 같이 보내려고 모든 사용자에게 항상 쌓음 (관리자는 설정에서 끌 수 있음)
        enabled = Prefs(ctx).let { !it.admin || it.debugLog }
    }

    private fun logFile() = dir?.let { File(it, "log.txt") }

    /** 최근 디버그 로그 [maxLines]줄 (글자만 — 로그 서버로 보낼 때) */
    fun tail(maxLines: Int = 4000): String = runCatching {
        val f = logFile()?.takeIf { it.exists() } ?: return ""
        val lines = ArrayDeque<String>()
        f.forEachLine { lines.addLast(it); if (lines.size > maxLines) lines.removeFirst() }
        lines.joinToString("\n")
    }.getOrDefault("")

    /** 플로팅 바 로그 칸에 보일 최근 기록 (시:분:초 + 글) */
    private val recentBuf = ArrayDeque<String>()
    private val hf = SimpleDateFormat("HH:mm:ss", Locale.KOREA)

    fun recent(n: Int): List<String> = synchronized(recentBuf) { recentBuf.toList().takeLast(n) }

    fun i(msg: String) {
        synchronized(recentBuf) {
            msg.lines().filter { it.isNotBlank() }.forEach { recentBuf.addLast("${hf.format(Date())} ${it.trimEnd()}") }
            while (recentBuf.size > 60) recentBuf.removeFirst()
        }
        if (!enabled) return
        val line = "${tf.format(Date())} $msg\n"
        io.execute {
            runCatching {
                val f = logFile() ?: return@runCatching
                if (f.length() > MAX_BYTES) {
                    // 오래된 앞부분 절반을 버림
                    val keep = f.readText().takeLast((MAX_BYTES / 2).toInt())
                    f.writeText("…(앞부분 생략)\n" + keep.substringAfter('\n'))
                }
                f.appendText(line)
            }
        }
    }

    /** 지금 화면을 jpg 로 저장 (가로 1170 으로 줄임). 같은 이유로 너무 자주 찍지 않게 3초 간격 */
    fun shot(tag: String, force: Boolean = false) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (!force && now - lastShot < 3000) return
        lastShot = now
        val copy: Bitmap
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return
            val w = CaptureService.bmpW.coerceAtMost(b.width)
            copy = Bitmap.createBitmap(b, 0, 0, w, b.height)
        }
        val name = "${ff.format(Date(now))}_$tag.jpg"
        i("📷 화면 저장: $name")
        io.execute {
            runCatching {
                val d = dir ?: return@runCatching
                val sw = 1170
                val sh = (copy.height * sw / copy.width.toFloat()).toInt()
                val small = Bitmap.createScaledBitmap(copy, sw, sh, true)
                File(d, name).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                if (small !== copy) small.recycle()
                copy.recycle()
                d.listFiles { f -> f.name.endsWith(".jpg") }?.sortedByDescending { it.name }?.drop(MAX_SHOTS)?.forEach { it.delete() }
            }
        }
    }

    /**
     * 녹화 한 편에 맞는 기록 조각을 파일로 만듦: [from]~[to] (System.currentTimeMillis) 사이의 디버그 로그 줄
     * + 활동 기록 + 그 사이에 저장된 화면 jpg. 녹화 공유할 때 같이 보냄.
     */
    fun sliceFor(ctx: Context, name: String, from: Long, to: Long): List<File> {
        val d = dir ?: File(ctx.applicationContext.filesDir, "log").apply { mkdirs() }
        val a = tf.format(Date(from)); val b = tf.format(Date(to))
        val out = StringBuilder()
        out.append("두두 요정사냥 녹화 기록 — $name\n")
        out.append("앱 ${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()} · 녹화 ${tf.format(Date(from))} ~ ${tf.format(Date(to))}\n")
        out.append("화면 ${Util.screenSize(ctx).let { "${it.x}x${it.y}" }}\n\n")
        // 활동 기록
        out.append("===== 활동 기록 =====\n")
        EventLog.all(ctx).filter { it.t in from..to }.forEach { out.append("${tf.format(Date(it.t))} ${it.k.icon} ${it.m}\n") }
        // 디버그 로그 (시각 글자가 'MM-dd HH:mm:ss.SSS'라 글자 비교로 구간을 자름)
        out.append("\n===== 디버그 로그 =====\n")
        var inside = false
        runCatching {
            logFile()?.takeIf { it.exists() }?.forEachLine { line ->
                val ts = if (line.length >= 18 && line[2] == '-' && line[5] == ' ') line.substring(0, 18) else null
                if (ts != null) inside = ts >= a && ts <= b
                if (inside) out.append(line).append('\n')
            }
        }
        val txt = File(d, "${name.removeSuffix(".mp4")}_log.txt")
        runCatching { txt.writeText(out.toString()) }
        // 그 사이 화면 (파일 이름 MMdd_HHmmss_...)
        val fa = ff.format(Date(from)); val fb = ff.format(Date(to))
        val jpg = d.listFiles { f -> f.name.endsWith(".jpg") && f.name.take(11).let { it >= fa && it <= fb } }?.sortedBy { it.name }?.takeLast(8) ?: emptyList()
        return listOf(txt) + jpg
    }

    fun files(): List<File> {
        val d = dir ?: return emptyList()
        val txt = listOfNotNull(logFile()?.takeIf { it.exists() })
        val jpg = d.listFiles { f -> f.name.endsWith(".jpg") }?.sortedByDescending { it.name } ?: emptyList()
        return txt + jpg
    }

    fun sizeText(): String {
        val fs = files()
        val kb = fs.sumOf { it.length() } / 1024
        return "기록 ${logFile()?.takeIf { it.exists() }?.let { it.length() / 1024 } ?: 0}KB · 화면 ${fs.count { it.name.endsWith(".jpg") }}장 (합계 ${kb}KB)"
    }

    fun clear() {
        io.execute { dir?.listFiles()?.forEach { it.delete() } }
    }

    /** Download/ElfATS 폴더에 복사. 복사한 파일 수 */
    fun download(ctx: Context): Int {
        val stamp = ff.format(Date())
        var n = 0
        for (f in files()) {
            val outName = if (f.name == "log.txt") "elfats_log_$stamp.txt" else f.name
            val mime = if (f.name.endsWith(".txt")) "text/plain" else "image/jpeg"
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, outName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ElfATS")
                    }
                    val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return@runCatching
                    ctx.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
                } else {
                    @Suppress("DEPRECATION")
                    val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ElfATS").apply { mkdirs() }
                    f.copyTo(File(d, outName), overwrite = true)
                }
                n++
            }
        }
        return n
    }

    /** 공유 화면 (Claude 앱 등으로 보내기): 로그 + 최근 화면 6장 */
    fun share(ctx: Context) {
        val fs = files().let { all -> all.filter { it.name.endsWith(".txt") } + all.filter { it.name.endsWith(".jpg") }.take(6) }
        if (fs.isEmpty()) return
        val uris = ArrayList(fs.map { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", it) })
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_TEXT, "두두 요정사냥 디버그 기록 — 실패 원인 찾아줘")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "디버그 기록 보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
