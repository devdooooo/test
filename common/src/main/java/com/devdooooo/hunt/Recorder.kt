package com.devdooooo.hunt

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 관리자용 화면 녹화 (mp4). 화면 감지에 쓰는 캡처 프레임을 그대로 받아 H.264 로 저장 → 따로 녹화 허용이 필요 없음.
 * 가로 1170 정도로 줄이고 초당 약 10장. 최대 20분이면 자동으로 멈춤. files/rec 에 최근 5개만 보관.
 * 시작·멈춤은 아무 스레드에서 요청하고, 실제 인코딩은 캡처 스레드에서만 함 ([onFrame]).
 */
object Recorder {
    const val MAX_MS = 20 * 60_000L
    private const val KEEP = 5
    @Volatile var on = false; private set
    /** 녹화 켜 둠: 다음 ▶ 실행부터 한 사이클(여관 복귀)까지 자동 녹화 */
    @Volatile var armed = false
    @Volatile private var wantStop = false
    @Volatile var startedAt = 0L; private set
    @Volatile var lastFile: File? = null; private set
    /** 마지막 녹화를 갤러리에 저장했는지 (null = 아직 저장 중) */
    @Volatile var galleryOk: Boolean? = null
    var onChange: (() -> Unit)? = null

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var surface: Surface? = null
    private var track = -1
    private var muxing = false
    private var outW = 0; private var outH = 0
    @Volatile private var file: File? = null
    val currentName: String? get() = file?.name?.removeSuffix(".part")
    private var appCtx: Context? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val info = MediaCodec.BufferInfo()
    private val ff = SimpleDateFormat("MMdd_HHmmss", Locale.KOREA)

    fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "rec").apply { mkdirs() }
    fun files(ctx: Context) = dir(ctx).listFiles { f -> f.name.endsWith(".mp4") }?.sortedByDescending { it.name } ?: emptyList()

    // 사냥 중지 요청보다 먼저 설정해 캡처 종료 시에도 저장을 막는다.
    @Volatile private var discardRequested = false

    @Synchronized fun discard() {
        armed = false
        if (on) {
            discardRequested = true
            wantStop = true
        }
    }

    @Synchronized fun start(ctx: Context) {
        if (on || RecentExit.closed) return
        discardRequested = false
        appCtx = ctx.applicationContext
        wantStop = false
        on = true
        startedAt = SystemClock.uptimeMillis()
        onChange?.invoke()
    }

    fun stop() { if (on) wantStop = true }

    val elapsedSec get() = if (on) ((SystemClock.uptimeMillis() - startedAt) / 1000).toInt() else 0

    /** 캡처 스레드에서 프레임마다 호출 (w = 실제 화면 폭, 그림 줄 끝 여백 제외) */
    fun onFrame(b: Bitmap, w: Int) {
        if (!on) return
        try {
            if (wantStop || SystemClock.uptimeMillis() - startedAt > MAX_MS) { finish(); return }
            if (codec == null && !open(w, b.height)) { on = false; onChange?.invoke(); return }
            val s = surface ?: return
            val c = s.lockHardwareCanvas()
            c.drawBitmap(b, Rect(0, 0, minOf(w, b.width), b.height), Rect(0, 0, outW, outH), paint)
            s.unlockCanvasAndPost(c)
            drain(false)
        } catch (e: Exception) {
            DLog.i("녹화 오류: $e")
            runCatching { finish() }
        }
    }

    private fun open(w: Int, h: Int): Boolean {
        val ctx = appCtx ?: return false
        // 가로 1170 안팎, 16의 배수 (인코더 호환)
        val sc = minOf(1f, 1170f / w)
        outW = ((w * sc).toInt() / 16 * 16).coerceAtLeast(16)
        outH = ((h * sc).toInt() / 16 * 16).coerceAtLeast(16)
        return runCatching {
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 1_200_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 10)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            val cd = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            cd.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = cd.createInputSurface()
            cd.start()
            codec = cd
            val f = File(dir(ctx), "rec_${ff.format(Date())}.mp4")
            val pending = File(f.parentFile, f.name + ".part")
            file = pending
            muxer = MediaMuxer(pending.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            track = -1; muxing = false
            DLog.i("🎥 녹화 시작 ${outW}x${outH} → ${f.name}")
            true
        }.getOrElse {
            DLog.i("녹화 시작 실패: $it")
            val pending = file
            release()
            pending?.delete()
            false
        }
    }

    private fun drain(end: Boolean) {
        val cd = codec ?: return
        val until = SystemClock.uptimeMillis() + if (end) 3000 else 0
        while (true) {
            val i = cd.dequeueOutputBuffer(info, if (end) 10_000 else 0)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!end || SystemClock.uptimeMillis() > until) return }
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val mx = muxer ?: return
                    track = mx.addTrack(cd.outputFormat); mx.start(); muxing = true
                }
                i >= 0 -> {
                    val buf = cd.getOutputBuffer(i)
                    if (buf != null && info.size > 0 && muxing && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        muxer?.writeSampleData(track, buf, info)
                    }
                    cd.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    // 정상 종료한 녹화만 목록에 공개하고 기존 파일은 덮어쓰지 않는다.
    internal fun publish(pending: File, save: Boolean): File? {
        require(pending.name.endsWith(".mp4.part"))
        val target = File(pending.parentFile, pending.name.removeSuffix(".part"))
        if (save && pending.length() > 0 && !target.exists() && pending.renameTo(target)) return target
        pending.delete()
        return null
    }

    private fun finish() {
        val cd = codec
        if (cd != null && !discardRequested) {
            runCatching { cd.signalEndOfInputStream(); drain(true) }
        }
        val pending = file
        val ok = muxing
        release()
        val f = synchronized(this) {
            val saved = pending?.let { publish(it, ok && !discardRequested && !RecentExit.closed) }
            on = false
            wantStop = false
            saved
        }
        galleryOk = null
        if (f != null) {
            lastFile = f
            DLog.i("🎥 녹화 끝 ${f.name} ${f.length() / 1024}KB")
            appCtx?.let { c ->
                // 갤러리(동영상/앱 폴더)에 바로 저장
                Thread {
                    val ok = toGallery(c, f)
                    DLog.i(if (ok) "  🎥 갤러리에 저장: Movies/${App.folder}/${App.id}_${f.name}" else "  🎥 갤러리 저장 실패")
                    galleryOk = ok
                    onChange?.invoke()
                    files(c).drop(KEEP).forEach { it.delete() }
                }.start()
            }
        }
        onChange?.invoke()
    }

    /** 캡처가 끝날 때 (캡처 스레드에서) — 녹화 중이면 저장하고 닫음 */
    fun close() { if (codec != null) runCatching { finish() } else if (on) { on = false; onChange?.invoke() } }

    private fun release() {
        runCatching { codec?.stop() }; runCatching { codec?.release() }; codec = null
        runCatching { surface?.release() }; surface = null
        if (muxing) runCatching { muxer?.stop() }
        runCatching { muxer?.release() }; muxer = null
        muxing = false; track = -1; file = null
    }

    /** 갤러리 동영상으로 저장 (Movies/앱 폴더) */
    fun toGallery(ctx: Context, f: File): Boolean = runCatching {
        val name = "${App.id}_${f.name}"
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/${App.folder}")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val cr = ctx.contentResolver
            val uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: return false
            cr.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } } ?: return false
            cr.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } else {
            @Suppress("DEPRECATION")
            val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), App.folder).apply { mkdirs() }
            val out = File(d, name)
            f.copyTo(out, overwrite = true)
            android.media.MediaScannerConnection.scanFile(ctx, arrayOf(out.absolutePath), arrayOf("video/mp4"), null)
        }
        true
    }.getOrDefault(false)

    /** Download/앱 폴더로 복사 */
    fun download(ctx: Context, f: File): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "${App.id}_${f.name}")
                put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/${App.folder}")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return false
            ctx.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
        } else {
            @Suppress("DEPRECATION")
            val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), App.folder).apply { mkdirs() }
            f.copyTo(File(d, "${App.id}_${f.name}"), overwrite = true)
        }
        true
    }.getOrDefault(false)

    /** 공유 (Claude 앱 등): 녹화, 앱에 따라 그 시간의 기록도 같이 */
    fun share(ctx: Context, f: File) {
        val logs = App.recordingLogs(ctx, f)
        val uris = ArrayList((listOf(f) + logs.orEmpty()).map { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", it) })
        val what = if (logs == null) "녹화" else "녹화 + 기록"
        val i = Intent(if (logs == null) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            if (logs == null) { type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, uris[0]) }
            else { type = "*/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris) }
            putExtra(Intent.EXTRA_TEXT, "${App.title} $what · 확인해줘")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "$what 보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
