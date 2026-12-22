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
    /** HP 이벤트별 준비 상태 (이벤트 % → 준비됨). 없으면 준비됨 */
    private val hpArmed = HashMap<Int, Boolean>()
    private var lastHpTap = 0L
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
        ALog.init(this)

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
        if (Util.isRed(r, g, b)) return C.RED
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
        val hpEvents = if (p.colorEnabled) Rules.hpEvents(this).filter { it.on } else emptyList()
        val now0 = SystemClock.uptimeMillis()
        val wantDebuff = !debuffBusy && now0 - lastDebuff >= p.debuffInterval.coerceAtLeast(100) &&
            (Debuff.testActive(now0) || (p.running && p.debuffEnabled)) && Util.isLandscape(this)
        val wantExp = !expBusy && p.running && p.expRecord && now0 - lastExpRead >= ExpTracker.READ_EVERY && Util.isLandscape(this)
        val wantKeys = KeyMap.requestAt in 1..now0 && !KeyMap.busy && Util.isLandscape(this)
        if (hpEvents.isEmpty() && !wantDebuff && !wantExp && !wantKeys) return
        val img = reader?.acquireLatestImage() ?: return  // 화면 변화가 없으면 새 프레임이 없음
        try {
            if (wantDebuff) runCatching { startDebuff(img, p) }
            if (wantExp) runCatching { startExp(img) }
            if (wantKeys) runCatching { startKeys(img) }
            val plane = img.planes[0]
            val buf = plane.buffer
            val t = SystemClock.uptimeMillis()
            val lines = mutableListOf<String>()

            // HP바 판독 → 이벤트(사용자가 정한 % 이하)마다 그 키를 한 번 누름. 그 %보다 10% 더 회복하면 다시 준비.
            // 한 번에 여러 이벤트가 걸리면(예: 90% → 40%) 가장 낮은 % 이벤트 하나만 누르고, 그보다 높은 이벤트는 같이 준비 해제
            if (hpEvents.isNotEmpty() && Util.isLandscape(this)) {
                val pct = HpBarReader.read(buf, img.width, img.height, plane.rowStride, plane.pixelStride, t)
                if (pct == null) lines += "HP바: 못 찾음 (게임 화면 아래 HP바가 보이는지 확인)"
                else {
                    lines += "HP $pct% · 이벤트 " + hpEvents.sortedByDescending { it.pct }.joinToString(" · ") { "${it.pct}%→${PKey.of(it.key)?.label ?: "키 없음"}" }
                    for (e in hpEvents) if (pct > e.pct + 10) hpArmed[e.pct] = true
                    val due = hpEvents.filter { pct <= it.pct && hpArmed[it.pct] != false }.minByOrNull { it.pct }
                    if (p.running && due != null && t - lastHpTap >= p.colorCooldown) {
                        lastHpTap = t
                        hpEvents.filter { pct <= it.pct }.forEach { hpArmed[it.pct] = false }
                        val xy = KeyMap.resolve(this, due.key, -1, -1, "HP ${due.pct}% 이벤트")
                        if (xy != null) {
                            TapService.instance?.triggerTaps(listOf(xy))
                            ALog.i("❤ HP $pct% ≤ ${due.pct}% → ${PKey.of(due.key)?.label} 터치")
                        }
                    }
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

    // ---------- 리포트용 경험치 판독 (별도 스레드, 30초마다) ----------
    private val expExec = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var expBusy = false
    private var lastExpRead = 0L
    private var expMiss = 0

    private fun startExp(img: android.media.Image) {
        val plane = img.planes[0]
        val rowPx = plane.rowStride / plane.pixelStride
        val w = img.width; val hgt = img.height
        val bmp = android.graphics.Bitmap.createBitmap(rowPx, hgt, android.graphics.Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        bmp.copyPixelsFromBuffer(plane.buffer)
        plane.buffer.rewind()
        expBusy = true
        lastExpRead = SystemClock.uptimeMillis()
        expExec.execute {
            try {
                val e = ExpReader.read(this, bmp, w, hgt)
                val p = Prefs(this)
                if (e != null) {
                    expMiss = 0
                    p.lastExp = e.text()
                    if (p.running) ExpTracker.onRead(this, e)
                } else if (++expMiss == 3) {
                    p.lastExp = "못 읽음 (화면 왼쪽 아래 레벨·경험치 숫자가 보이는지 확인)"
                    ALog.i("📈 경험치 3번 연속 못 읽음")
                }
            } catch (_: Throwable) {
            } finally { bmp.recycle(); expBusy = false }
        }
    }

    // ---------- 키 자동 찾기 (키설정 [키 자동 찾기] → 다음 화면에서 한 번) ----------
    private fun startKeys(img: android.media.Image) {
        val plane = img.planes[0]
        val rowPx = plane.rowStride / plane.pixelStride
        val w = img.width; val hgt = img.height
        val bmp = android.graphics.Bitmap.createBitmap(rowPx, hgt, android.graphics.Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        bmp.copyPixelsFromBuffer(plane.buffer)
        plane.buffer.rewind()
        KeyMap.busy = true
        KeyMap.requestAt = 0L
        expExec.execute {
            try {
                val found = KeyMap.locate(this, bmp, w, hgt)
                val msg = when {
                    found == null -> "키 찾기 준비 실패 (OpenCV)"
                    found.size < 3 -> "버튼을 ${found.size}개만 찾아서 저장하지 않았어요 — 퍼플 버튼이 다 보이는 게임 화면에서 다시 해 주세요"
                    else -> "버튼 ${found.size}개를 찾아 저장했어요: " + found.keys.joinToString(" ") { it.label }
                }
                ALog.i("🔍 $msg")
                mainH.post { android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show() }
            } catch (_: Throwable) {
            } finally { bmp.recycle(); KeyMap.busy = false }
        }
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
        val areas = Debuff.areas(this).withIndex().filter { p.debuffAreaOn(it.index) }.map { Debuff.rectOf(it.value) }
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
        val list = Debuff.list(this)
        if (Debuff.testActive(now)) {
            toastOnce("디버프 일치율 (지금 / 기준)\n" + Debuff.TYPES.indices.joinToString(" · ") {
                val t = list.getOrNull(it)?.thr ?: Debuff.DEFAULT_THR[it]
                "${Debuff.TYPES[it].second} ${(sc[it] * 100).toInt()}/$t%${if (sc[it] * 100 >= t) " ✓" else ""}"
            })
            return
        }
        if (!p.running || !p.debuffEnabled) return
        for (i in sc.indices) {
            val d = list.getOrNull(i) ?: continue
            if (d.on && sc[i] * 100 >= d.thr) debuffHits[i]++ else debuffHits[i] = 0
            // 2번 연속으로 보여야 발동 (순간 오인식 방지), 계속 걸려 있으면 재실행 대기마다 다시 발동
            if (debuffHits[i] >= 2 && now - debuffFired[i] >= p.debuffCooldown) {
                debuffFired[i] = now
                val xy = KeyMap.resolve(this, d.pkey, d.x, d.y, "디버프 ${d.name}") ?: continue
                TapService.instance?.triggerRepeat(xy.first, xy.second, d.times, d.delayMs)
                ALog.i("🌀 디버프 ${d.name} ${(sc[i] * 100).toInt()}% → ${PKey.of(d.pkey)?.label ?: "위치"} ×${d.times}")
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
