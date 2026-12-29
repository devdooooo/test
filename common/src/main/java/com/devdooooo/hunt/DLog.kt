package com.devdooooo.hunt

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
 * 설정 화면에서 [다운로드] (Download/앱 폴더) 또는 [Claude에게 보내기] (공유)
 */
object DLog {
    /** 원본 로그는 최근 50판만. 한 판이 끝나지 않고 아주 길어질 때만 크기로 자름 */
    internal const val RAW_ROUNDS = 50
    private const val ROUND_MARK = "──── 판 끝"
    private const val MAX_BYTES = 12_000_000L
    private const val MAX_SHOTS = 12
    private val io = Executors.newSingleThreadExecutor()
    private val tf = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.KOREA)
    private val ff = SimpleDateFormat("MMdd_HHmmss", Locale.KOREA)
    @Volatile private var dir: File? = null
    @Volatile var enabled = true
    private var lastShot = 0L

    fun init(ctx: Context) {
        if (dir == null) dir = File(ctx.applicationContext.filesDir, "log").apply { mkdirs() }
        // 일반 사용자도 [최근 기록 보내기]로 보낼 수 있게 항상 쌓음 (관리자는 설정에서 끌 수 있음)
        enabled = Prefs(ctx).let { !it.admin || it.debugLog || it.liveLog }
        if (!scrubbed) { scrubbed = true; io.execute { runCatching { scrubAppNames() } } }
    }

    private var scrubbed = false
    /** 예전 버전이 남긴 다른 앱 이름을 지움 (신고 기록에 사용자가 쓴 앱이 보이지 않게, Doo 12/23) */
    private fun scrubAppNames() {
        val f = logFile()?.takeIf { it.exists() } ?: return
        val old = f.readText(); val new = hideAppNames(old)
        if (new != old) f.writeText(new)
    }

    internal fun hideAppNames(s: String) = s
        .replace(Regex("앞 화면: \\[[^\\]\n]*\\]"), "앞 화면:")
        .replace(Regex("퍼플을 벗어남 \\([^)\n]*\\)"), "퍼플을 벗어남")

    /** 지금까지의 기록이 파일에 적힌 뒤 실행 */
    fun afterWrite(run: () -> Unit) = io.execute { runCatching(run) }

    private fun logFile() = dir?.let { File(it, "log.txt") }

    /** 최근 디버그 로그 [maxLines]줄 (글자만 — 로그 서버로 보낼 때) */
    fun tail(maxLines: Int = 4000): String = runCatching {
        val f = logFile()?.takeIf { it.exists() } ?: return ""
        val lines = ArrayDeque<String>()
        f.forEachLine { lines.addLast(it); if (lines.size > maxLines) lines.removeFirst() }
        lines.joinToString("\n")
    }.getOrDefault("")

    /** 플로팅 바에 보일 기록. 새것이 앞 */
    private val steps = ArrayDeque<String>()
    private val hf = SimpleDateFormat("HH:mm:ss", Locale.KOREA)

    fun step(msg: String) = synchronized(steps) {
        steps.addFirst("${hf.format(Date())} ${msg.replace('\n', ' ')}")
        while (steps.size > 60) steps.removeLast()
    }

    fun recentSteps(): List<String> = synchronized(steps) { steps.toList() }

    /** [from] 바이트부터 뒤만 남김 (첫 줄 끝까지 버림). 메모리에 올리지 않고 옮겨 적음 */
    private fun cutFront(f: File, from: Long) {
        val tmp = File(f.path + ".tmp")
        java.io.RandomAccessFile(f, "r").use { raf ->
            raf.seek(from)
            java.io.BufferedInputStream(java.io.FileInputStream(raf.fd)).use { input ->
                while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break }
                tmp.outputStream().use { out -> out.write("…(앞부분 생략)\n".toByteArray()); input.copyTo(out) }
            }
        }
        if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
    }

    /** 한 판 끝 표시. 표시가 50개를 넘으면 오래된 판을 버림 */
    fun roundEnd(n: Int) {
        i("$ROUND_MARK ${n}판")
        io.execute {
            runCatching {
                val f = logFile()?.takeIf { it.exists() } ?: return@runCatching
                var count = 0
                f.forEachLine { if (ROUND_MARK in it) count++ }
                var drop = count - RAW_ROUNDS
                if (drop <= 0) return@runCatching
                val tmp = File(f.path + ".tmp")
                tmp.bufferedWriter().use { out ->
                    f.forEachLine { line ->
                        if (drop > 0) { if (ROUND_MARK in line) drop-- } else { out.write(line); out.write("\n") }
                    }
                }
                if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
            }
        }
    }

    private const val SUMMARY = "summary.jsonl"

    /** 요약 로그 한 줄. 기록 켜기와 상관없이 쌓고, [기록 지우기]로도 지우지 않음 */
    fun summary(line: String) = io.execute { runCatching { dir?.let { File(it, SUMMARY).appendText(line + "\n") } } }

    fun i(msg: String) {
        if (!enabled) return
        val line = "${tf.format(Date())} $msg\n"
        io.execute {
            runCatching {
                val f = logFile() ?: return@runCatching
                if (f.length() > MAX_BYTES) cutFront(f, f.length() - MAX_BYTES / 2)   // 오래된 앞부분 절반을 버림
                f.appendText(line)
            }
        }
    }

    /** 지금 화면을 jpg 로 저장 (가로 1170 으로 줄임). 같은 이유로 너무 자주 찍지 않게 3초 간격 */
    fun shot(tag: String, force: Boolean = false, always: Boolean = false) {
        if (!enabled && !always) return
        if (TapService.instance?.checkingRejoin == true) return   // 퍼플 목록에 캐릭터 이름이 보임
        val now = System.currentTimeMillis()
        if (!force && now - lastShot < 3000) return
        val copy = synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return@synchronized null
            val w = CaptureService.bmpW.coerceAtMost(b.width)
            if (w <= 0 || b.isRecycled) return@synchronized null
            val cropped = Bitmap.createBitmap(b, 0, 0, w, b.height)
            if (cropped === b) b.copy(Bitmap.Config.ARGB_8888, false) else cropped
        } ?: run {
            i("📷 화면 저장 실패(그림 없음): $tag")
            return
        }
        lastShot = now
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
                // 사망 화면과 일반 화면을 따로 보관
                d.listFiles { f -> f.name.endsWith(".jpg") }
                    ?.groupBy { f ->
                        f.name.endsWith("_dead.jpg") || f.name.endsWith("_hp0.jpg")
                    }
                    ?.values?.forEach { group ->
                        group.sortedByDescending { it.name }
                            .drop(MAX_SHOTS)
                            .forEach { it.delete() }
                    }
            }
        }
    }

    fun files(): List<File> {
        val d = dir ?: return emptyList()
        val txt = listOfNotNull(logFile(), dir?.let { File(it, SUMMARY) }).filter { it.exists() }
        val jpg = d.listFiles { f -> f.name.endsWith(".jpg") }?.sortedByDescending { it.name } ?: emptyList()
        return txt + jpg
    }

    fun sizeText(): String {
        val fs = files()
        val kb = fs.sumOf { it.length() } / 1024
        return "기록 ${logFile()?.takeIf { it.exists() }?.let { it.length() / 1024 } ?: 0}KB · 화면 ${fs.count { it.name.endsWith(".jpg") }}장 (합계 ${kb}KB)"
    }

    fun clear() {
        io.execute { dir?.listFiles()?.forEach { if (it.name != SUMMARY) it.delete() } }
    }

    /** [from]~[to] (System.currentTimeMillis) 사이의 디버그 로그 줄 */
    fun linesBetween(from: Long, to: Long): String {
        // 시각 글자가 'MM-dd HH:mm:ss.SSS'라 글자 비교로 구간을 자름
        val a = tf.format(Date(from)); val b = tf.format(Date(to))
        val out = StringBuilder()
        var inside = false
        runCatching {
            logFile()?.takeIf { it.exists() }?.forEachLine { line ->
                val ts = if (line.length >= 18 && line[2] == '-' && line[5] == ' ') line.substring(0, 18) else null
                if (ts != null) inside = ts >= a && ts <= b
                if (inside) out.append(line).append('\n')
            }
        }
        return out.toString()
    }

    /** 그 사이에 저장된 화면 jpg (파일 이름 MMdd_HHmmss_...), 최근 [max]장 */
    fun shotsBetween(from: Long, to: Long, max: Int): List<File> {
        val a = ff.format(Date(from)); val b = ff.format(Date(to))
        return dir?.listFiles { f -> f.name.endsWith(".jpg") && f.name.take(11).let { it >= a && it <= b } }?.sortedBy { it.name }?.takeLast(max) ?: emptyList()
    }

    /** 로그 줄과 같은 모양의 시각 글자 */
    fun stamp(t: Long): String = tf.format(Date(t))

    /** Download/앱 폴더에 복사. 복사한 파일 수 */
    fun download(ctx: Context): Int {
        val stamp = ff.format(Date())
        var n = 0
        for (f in files()) {
            val outName = when (f.name) { "log.txt" -> "${App.id}_log_$stamp.txt"; SUMMARY -> "${App.id}_summary_$stamp.jsonl"; else -> f.name }
            val mime = if (f.name.endsWith(".jpg")) "image/jpeg" else "text/plain"
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, outName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/${App.folder}")
                    }
                    val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return@runCatching
                    ctx.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
                } else {
                    @Suppress("DEPRECATION")
                    val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), App.folder).apply { mkdirs() }
                    f.copyTo(File(d, outName), overwrite = true)
                }
                n++
            }
        }
        return n
    }

    /** 공유 화면 (Claude 앱 등으로 보내기): 로그 + 최근 화면 6장 */
    fun share(ctx: Context) {
        val fs = files().let { all -> all.filter { !it.name.endsWith(".jpg") } + all.filter { it.name.endsWith(".jpg") }.take(6) }
        if (fs.isEmpty()) return
        val uris = ArrayList(fs.map { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", it) })
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_TEXT, "${App.title} 디버그 기록 · 실패 원인 찾아줘")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "디버그 기록 보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
