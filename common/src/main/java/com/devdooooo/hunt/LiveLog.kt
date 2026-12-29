package com.devdooooo.hunt

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * [실시간 로그 전송] (관리자 기기에서 켰을 때만, Doo 12/23): 실패하면 바로 직전 1분 기록 + 화면 1장을 로그 서버로 보냄.
 *  - 성공·직접 누른 정지는 안 보냄. 같은 실패는 1분에 한 번
 *  - 이미지는 앱마다 하루 100장까지 (서버도 같은 제한). 다른 앱이 앞에 있으면 화면은 담지 않음
 *  - 인터넷이 끊기면 files/live 에 모아 뒀다 다시 보냄. 여기서 나는 오류는 사냥에 영향을 주지 않음
 * 서버: license/log-server.gs (글자는 7일, 이미지는 2일 보관). 예전 서버면 글자만 저장됨
 */
object LiveLog {
    private const val SAME_MS = 60_000L
    private const val BEFORE_MS = 60_000L
    private const val IMAGES_PER_DAY = 100
    private const val MAX_WAITING = 40
    private const val MAX_AGE_MS = 2 * 86_400_000L

    private val io = Executors.newSingleThreadScheduledExecutor()
    private val lastSent = HashMap<String, Long>()
    private var retryMs = 60_000L
    @Volatile private var retrying = false

    fun on(ctx: Context) = Prefs(ctx).let { it.liveLog && it.admin }

    /** 실패를 보냄. [crops] = 못 읽은 숫자 부분 (원본 화질) */
    fun fail(ctx: Context, msg: String, crops: List<Bitmap> = emptyList()) {
        runCatching {
            if (!on(ctx)) return
            val now = System.currentTimeMillis()
            // 숫자만 다른 같은 실패는 하나로 봄
            val key = msg.replace(Regex("[0-9]+"), "#").take(60)
            synchronized(lastSent) {
                if (now - (lastSent[key] ?: 0L) < SAME_MS) return
                lastSent[key] = now
            }
            val app = ctx.applicationContext
            val screen = screen()
            // 디버그 기록이 파일에 다 적힌 뒤에 읽음
            try {
                DLog.afterWrite {
                    try {
                        val log = DLog.linesBetween(now - BEFORE_MS, System.currentTimeMillis())
                        io.execute {
                            runCatching { save(app, now, msg, log, screen, crops) }
                            flush(app)
                        }
                    } catch (_: Throwable) {
                        screen?.recycle()
                    }
                }
            } catch (e: Throwable) {
                screen?.recycle()
                throw e
            }
        }
    }

    /** 지금 게임 화면. 다른 앱이 앞에 있거나 녹화가 꺼졌으면 null */
    private fun screen(): Bitmap? {
        val svc = TapService.instance ?: return null
        if (svc.checkingRejoin) return null   // 퍼플 목록에 캐릭터 이름이 보임
        if (!CaptureService.active || svc.front.hidesBar || svc.front.blocksTap()) return null
        return synchronized(CaptureService.lock) {
            CaptureService.bmp?.let { b ->
                val copy = Bitmap.createBitmap(b, 0, 0, CaptureService.bmpW.coerceAtMost(b.width), b.height)
                // 원본과 같은 객체면 캡처 캐시를 보호함
                if (copy === b) b.copy(Bitmap.Config.ARGB_8888, false) else copy
            }
        }
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "live").apply { mkdirs() }

    private fun save(ctx: Context, at: Long, msg: String, log: String, screen: Bitmap?, crops: List<Bitmap>) {
        val p: Prefs
        val images: JSONArray
        val jpeg: ByteArray?
        try {
            p = Prefs(ctx)
            val day = SimpleDateFormat("yyyyMMdd", Locale.KOREA).format(Date(at)).toInt()
            if (p.liveDay != day) { p.liveDay = day; p.liveImages = 0 }
            images = JSONArray()
            jpeg = screen?.let { jpg(it) }
        } finally {
            screen?.recycle()
        }
        fun add(data: ByteArray) {
            if (p.liveImages >= IMAGES_PER_DAY) return
            images.put(Base64.encodeToString(data, Base64.NO_WRAP)); p.liveImages++
        }
        jpeg?.let { add(it) }
        for (c in crops.take(2)) add(ByteArrayOutputStream().also { c.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
        val v = LogUpload.version(ctx)
        val text = "${App.title} 실시간 실패 기록 · v$v · ${License.deviceCode(ctx)}\n실패: $msg (${DLog.stamp(at)})\n" +
            (if (images.length() == 0) "화면 없음\n" else "") + "\n===== 직전 1분 =====\n$log"
        val j = JSONObject().put("app", App.id).put("v", v).put("code", License.deviceCode(ctx))
            .put("note", "실시간 실패: ${msg.take(300)}").put("log", text.takeLast(200_000)).put("live", true).put("images", images)
        File(dir(ctx), "$at.json").writeText(j.toString())
        val all = waiting(ctx)
        all.dropLast(MAX_WAITING).forEach { it.delete() }
        all.filter { at - (it.nameWithoutExtension.toLongOrNull() ?: 0L) > MAX_AGE_MS }.forEach { it.delete() }
    }

    private fun jpg(b: Bitmap): ByteArray {
        val w = minOf(1560, b.width)
        val s = if (w == b.width) b else Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true)
        return try {
            ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        } finally {
            if (s !== b) s.recycle()
        }
    }

    private fun waiting(ctx: Context) = dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()

    /** 모아 둔 것을 오래된 것부터 보냄. 안 되면 1분, 2분, … 최대 10분 뒤 다시 */
    private fun flush(ctx: Context) {
        if (!on(ctx)) return   // 끄면 보내지 않음
        val list = waiting(ctx)
        if (list.isEmpty()) return
        val url = LogUpload.serverUrl()
        for (f in list) {
            val r = if (url.isEmpty()) null else LogUpload.post(url, f.readBytes())
            if (r == null) {
                note(ctx, "보내기 실패 · 인터넷이 되면 다시 보내요 (${waiting(ctx).size}개 기다리는 중)")
                if (!retrying) {
                    retrying = true
                    io.schedule({ retrying = false; runCatching { flush(ctx) } }, retryMs, TimeUnit.MILLISECONDS)
                    retryMs = (retryMs * 2).coerceAtMost(600_000L)
                }
                return
            }
            f.delete(); retryMs = 60_000L
            note(ctx, when {
                !r.optBoolean("ok") -> "서버가 받지 않았어요 (${r.optString("msg")})"
                !r.has("images") -> "글자만 보냄 · 서버를 새 코드로 다시 배포하면 이미지도 가요"
                else -> "보냄 · 이미지 ${r.optInt("images")}장" + when (r.optString("why")) {
                    "admin" -> " (인증 시트에서 이 기기의 '관리자'가 꺼져 있어요)"; "day" -> " (오늘 이미지 한도)"; "full" -> " (서버 폴더 1GB 넘음)"; "save" -> " (이미지 저장 실패)"; else -> "" }
            })
        }
    }

    private fun note(ctx: Context, s: String) {
        Prefs(ctx).liveLast = "${SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date())} $s"
        DLog.i("📡 실시간 로그: $s")
    }

    /** 앱이 다시 켜졌을 때: 못 보내고 남은 것을 보냄 */
    fun resume(ctx: Context) { val app = ctx.applicationContext; if (on(app)) io.execute { runCatching { flush(app) } } }

    /** 켜기·끄기. 끄면 아직 못 보낸 것은 버림 */
    fun turned(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        Prefs(app).liveLog = on
        DLog.init(app)
        if (!on) io.execute { runCatching { waiting(app).forEach { it.delete() } } }
    }

    /** 관리자 화면에 보일 설명과 마지막 결과 */
    fun statusText(ctx: Context) = "켜 두면 실패했을 때만 직전 1분 기록과 화면 1장을 바로 로그 서버로 보내요. 성공과 직접 누른 정지는 안 보내요." +
        Prefs(ctx).liveLast.let { if (it.isEmpty()) "" else "\n마지막 전송: $it" }
}
