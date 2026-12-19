package com.example.autotapper

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import kotlin.math.abs

/**
 * 2. 화면 색 감지: 지정 좌표 색이 빨강 -> 회색으로 바뀌면 지정 좌표 터치.
 * 화면 캡처(MediaProjection)를 쓰기 때문에 포그라운드 서비스 + 상단 알림이 필요.
 */
class CaptureService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "stop"
        private const val CH = "autotapper"
        @Volatile var active = false
        /** 감시 지점별 최근 색 (편집 중 색 칩 표시용) — index → 0xRRGGBB */
        val latest = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    }

    private enum class C { RED, GRAY, OTHER }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var curW = 0
    private var curH = 0
    private val redSeen = HashMap<Int, Boolean>()
    private val miss = HashMap<Int, Int>()
    private val lastFired = HashMap<Int, Long>()
    private var lastUiWrite = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Controller.exit(this)
            return START_NOT_STICKY
        }
        startFg()

        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null || projection != null) return START_NOT_STICKY

        thread = HandlerThread("capture").apply { start() }
        h = Handler(thread.looper)

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data).apply {
            registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, h)
        }
        setupDisplay()
        active = true
        h.post(loop)
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, "두두 오토클릭커", NotificationManager.IMPORTANCE_LOW))
        }
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("두두 오토클릭커 실행 중")
            .setContentText("색 감지 동작 중 · 볼륨 다운 = 일시정지")
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "종료", stopPi).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    /** 캡처 화면 생성. 화면 회전(가로/세로)으로 해상도가 바뀌면 다시 맞춤 */
    private fun setupDisplay() {
        val size = Util.screenSize(this)
        if (size.x == curW && size.y == curH && vd != null) return
        curW = size.x; curH = size.y
        val newReader = ImageReader.newInstance(curW, curH, PixelFormat.RGBA_8888, 2)
        val old = reader
        reader = newReader
        val dpi = Util.densityDpi(this)
        if (vd == null) {
            vd = projection?.createVirtualDisplay(
                "autotapper", curW, curH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface, null, h
            )
        } else {
            vd?.surface = newReader.surface
            vd?.resize(curW, curH, dpi)
        }
        old?.close()
    }

    private fun classify(r: Int, g: Int, b: Int): C {
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
        // 빨강: 리니지 HP바는 어두운 빨강(≈115,30,10)이라 기준을 낮게 잡음
        if (r >= 70 && r - maxOf(g, b) >= 50) return C.RED
        val avg = (r + g + b) / 3
        if (mx - mn <= 30 && avg in 40..230) return C.GRAY  // HP 빈칸 회색 ≈(116,107,112)
        return C.OTHER
    }

    private val loop = object : Runnable {
        override fun run() {
            val p = Prefs(this@CaptureService)
            try {
                setupDisplay()
                check(p)
            } catch (_: Exception) { }
            h.postDelayed(this, p.colorInterval.coerceAtLeast(50))
        }
    }

    private fun check(p: Prefs) {
        val rules = Rules.watch(this)
        val now0 = SystemClock.uptimeMillis()
        val wantOcr = now0 < Search.ocrUntil && !ocrBusy && now0 - lastOcr >= 120 &&
            (Search.testActive(now0) || (p.running && p.searchEnabled))
        val wantDebuff = !debuffBusy && now0 - lastDebuff >= p.debuffInterval.coerceAtLeast(100) &&
            (Debuff.testActive(now0) || (p.running && p.debuffEnabled)) && Search.isLandscape(this)
        if (rules.isEmpty() && !wantOcr && !wantDebuff) return
        val img = reader?.acquireLatestImage() ?: return  // 화면 변화가 없으면 새 프레임이 없음
        try {
            if (wantOcr) runCatching { startOcr(img, p) }
            if (wantDebuff) runCatching { startDebuff(img, p) }
            val plane = img.planes[0]
            val buf = plane.buffer
            val t = SystemClock.uptimeMillis()
            val lines = mutableListOf<String>()

            rules.forEachIndexed { i, r ->
                if (r.x !in 0 until img.width || r.y !in 0 until img.height) {
                    lines += "W${i + 1}: 화면 밖"; return@forEachIndexed
                }
                val off = r.y * plane.rowStride + r.x * plane.pixelStride
                val rr = buf.get(off).toInt() and 0xff
                val gg = buf.get(off + 1).toInt() and 0xff
                val bb = buf.get(off + 2).toInt() and 0xff
                latest[i] = (rr shl 16) or (gg shl 8) or bb

                // 판정: 빨강 계열인지만 봄. 빨강이었다가 빨강이 아니게 되면(2프레임 연속) C 터치
                val red = rr >= 70 && rr - maxOf(gg, bb) >= 50
                if (red) { redSeen[i] = true; miss[i] = 0 } else miss[i] = (miss[i] ?: 0) + 1
                lines += "W${i + 1}${if (r.on) "" else " OFF"}: ${Rules.rgb(latest[i]!!)} → ${if (red) "빨강 ✓" else "빨강 아님"}"

                if (p.running && p.colorEnabled && r.on && redSeen[i] == true && miss[i] == 2 &&
                    t - (lastFired[i] ?: 0L) >= p.colorCooldown) {
                    lastFired[i] = t
                    redSeen[i] = false   // 다시 빨강이 된 뒤에만 다음 감지
                    TapService.instance?.triggerTaps(listOf(r.tx.toFloat() to r.ty.toFloat()))
                }
            }

            if (t - lastUiWrite > 1000) {
                p.lastColor = lines.joinToString("\n")
                lastUiWrite = t
            }
        } finally {
            img.close()
        }
    }

    // ---------- 6. 텍스트 검색: 한국어 OCR ----------
    private val recognizer by lazy {
        com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions.Builder().build()
        )
    }
    @Volatile private var ocrBusy = false
    private var lastOcr = 0L
    private var lastTestToast = 0L

    /** 검색 영역만 잘라서 OCR (작은 글자를 위해 1.5배 확대). 색 감시와 별도로 비동기 실행 */
    private fun startOcr(img: android.media.Image, p: Prefs) {
        val r = Search.rect(this, Search.cfg(this), p)
        if (!r.intersect(0, 0, img.width, img.height)) return
        if (r.width() < 20 || r.height() < 20) return
        val plane = img.planes[0]
        val rowPx = plane.rowStride / plane.pixelStride
        val full = android.graphics.Bitmap.createBitmap(rowPx, img.height, android.graphics.Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        full.copyPixelsFromBuffer(plane.buffer)
        val crop = android.graphics.Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height())
        full.recycle()
        val scaled = android.graphics.Bitmap.createScaledBitmap(crop, (r.width() * 1.5f).toInt(), (r.height() * 1.5f).toInt(), true)
        if (scaled != crop) crop.recycle()

        ocrBusy = true
        lastOcr = SystemClock.uptimeMillis()
        recognizer.process(com.google.mlkit.vision.common.InputImage.fromBitmap(scaled, 0))
            .addOnSuccessListener { onText(it.text, p) }
            .addOnCompleteListener { ocrBusy = false; scaled.recycle() }
    }

    private fun onText(text: String, p: Prefs) {
        val flat = text.replace(Regex("\\s"), "")
        val keys = Search.keywords(p)
        val hit = keys.firstOrNull { flat.contains(it) }
        val now = SystemClock.uptimeMillis()
        if (Search.testActive(now)) {
            if (now - lastTestToast > 1500 && (flat.isNotEmpty() || hit != null)) {
                lastTestToast = now
                val shown = text.replace('\n', ' ').take(60)
                android.widget.Toast.makeText(this,
                    if (hit != null) "검색 테스트: '$hit' 발견! (실제 실행이면 T 터치)\n인식: $shown"
                    else "검색 테스트 인식: $shown", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (hit == null || !p.running || !p.searchEnabled) return
        if (now - Search.lastTele < p.searchCooldownMs) return
        val c = Search.cfg(this)
        TapService.instance?.teleport(c.tx, c.ty)
    }

    // ---------- 7. 디버프 감지 (별도 스레드에서 이미지 비교 → 색감지를 늦추지 않음) ----------
    private val debuffExec = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var debuffBusy = false
    private var lastDebuff = 0L
    private val debuffHits = IntArray(Debuff.TYPES.size)
    private val debuffFired = LongArray(Debuff.TYPES.size)
    private var lastDebuffToast = 0L
    private val mainH = Handler(android.os.Looper.getMainLooper())

    private fun startDebuff(img: android.media.Image, p: Prefs) {
        val plane = img.planes[0]
        val rowPx = plane.rowStride / plane.pixelStride
        val areas = Debuff.areas(this).map { Debuff.rectOf(it) }
            .filter { it.intersect(0, 0, img.width, img.height) && it.width() >= 20 && it.height() >= 20 }
        if (areas.isEmpty()) return
        // 두 영역을 모두 덮는 높이까지만 복사 (버퍼 앞부분 = 화면 위쪽)
        val needH = areas.maxOf { it.bottom }.coerceAtMost(img.height)
        val bmp = android.graphics.Bitmap.createBitmap(rowPx, needH, android.graphics.Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        bmp.copyPixelsFromBuffer(plane.buffer)
        plane.buffer.rewind()
        debuffBusy = true
        lastDebuff = SystemClock.uptimeMillis()
        debuffExec.execute {
            try {
                if (!Debuff.init(this)) { mainH.post { toastOnce("디버프 감지 준비 실패 (OpenCV)") }; return@execute }
                val rgba = org.opencv.core.Mat(); org.opencv.android.Utils.bitmapToMat(bmp, rgba)
                // 영역마다 비교해서 디버프별로 가장 높은 일치율
                val sc = DoubleArray(Debuff.TYPES.size) { -1.0 }
                for (r in areas) {
                    val part = org.opencv.core.Mat()
                    org.opencv.imgproc.Imgproc.cvtColor(
                        org.opencv.core.Mat(rgba, org.opencv.core.Rect(r.left, r.top, r.width(), r.height())), part,
                        org.opencv.imgproc.Imgproc.COLOR_RGBA2RGB)
                    Debuff.scores(part).forEachIndexed { i, v -> if (v > sc[i]) sc[i] = v }
                    part.release()
                }
                rgba.release()
                mainH.post { onDebuff(sc, p) }
            } catch (_: Throwable) {
            } finally { bmp.recycle(); debuffBusy = false }
        }
    }

    private fun toastOnce(s: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastDebuffToast > 1500) { lastDebuffToast = now; android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show() }
    }

    private fun onDebuff(sc: DoubleArray, p: Prefs) {
        val now = SystemClock.uptimeMillis()
        val thr = p.debuffThreshold / 100.0
        if (Debuff.testActive(now)) {
            toastOnce("디버프 일치율 (기준 ${p.debuffThreshold}%)\n" + Debuff.TYPES.indices.joinToString(" · ") {
                "${Debuff.TYPES[it].second} ${(sc[it] * 100).toInt()}%${if (sc[it] >= thr) " ✓" else ""}"
            })
            return
        }
        if (!p.running || !p.debuffEnabled) return
        val list = Debuff.list(this)
        for (i in sc.indices) {
            val d = list.getOrNull(i) ?: continue
            if (d.on && sc[i] >= thr) debuffHits[i]++ else debuffHits[i] = 0
            // 2번 연속으로 보여야 발동 (순간 오인식 방지), 계속 걸려 있으면 재실행 대기마다 다시 발동
            if (debuffHits[i] >= 2 && now - debuffFired[i] >= p.debuffCooldown) {
                debuffFired[i] = now
                TapService.instance?.triggerRepeat(d.x.toFloat(), d.y.toFloat(), d.times, d.delayMs)
                break   // 한 번에 하나씩
            }
        }
    }

    override fun onDestroy() {
        active = false
        if (::h.isInitialized) h.removeCallbacksAndMessages(null)
        vd?.release(); vd = null
        reader?.close(); reader = null
        projection?.stop(); projection = null
        if (::thread.isInitialized) thread.quitSafely()
        super.onDestroy()
    }
}
