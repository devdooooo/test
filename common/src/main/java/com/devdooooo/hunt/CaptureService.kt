package com.devdooooo.hunt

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
import android.os.Looper
import android.os.SystemClock

/**
 * 화면 감지: 0.25초마다 화면을 읽어서 존·MP·HP·ATS 상태를 [reading]에 둠.
 * 화면 캡처(MediaProjection)라서 포그라운드 서비스 + 상단 알림이 필요.
 */
class CaptureService : Service() {
    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "stop"
        const val CH = "turnhunt"
        @Volatile var active = false
        /** 최근 판독 값 (화면이 그대로면 새 프레임이 없어서 마지막 값 유지) */
        @Volatile var reading: Reading? = null
        /** 마지막으로 감지 루프가 돈 시각 */
        @Volatile var aliveAt = 0L
        /** 녹화 허용 후 바로 사냥 시작 */
        @Volatile var startAfterReady = false
        /** 최근 화면 그림 (이미지 찾기용) — lock 으로 보호, seq 는 새 프레임마다 증가 */
        val lock = Any()
        var bmp: android.graphics.Bitmap? = null
        var bmpW = 0
        @Volatile var seq = 0L
        /** 이미지 찾기가 화면 그림을 마지막으로 원한 시각 — 사냥 중(안 쓸 때)은 복사를 줄여 배터리 절약 */
        @Volatile var wantAt = 0L
        /** 이 시각(uptime)까지 화면을 자주 읽음 — 포탈 앞처럼 1초가 급한 곳에서만 */
        @Volatile var fastUntil = 0L
        fun fast() = SystemClock.uptimeMillis() < fastUntil
        /** 마지막으로 새 화면(프레임)이 들어온 시각 — 오래 안 오면 화면이 멈춘 것 */
        @Volatile var frameAt = 0L
        private var lastZone = Zone.UNKNOWN
        private var lastZoneAt = 0L
        private var keptAt = 0L
    }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var curW = 0
    private var curH = 0
    private val relink = Relink()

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
        if (startAfterReady) {
            startAfterReady = false
            if (!App.startOnFirstFrame) Handler(Looper.getMainLooper()).postDelayed({ Controller.start(this) }, 800)
            // 첫 화면이 들어오면 바로 시작 (예전: 0.8초 고정). 5초 안에 안 들어와도 시작 (실행 쪽에서 화면을 못 읽으면 멈춤)
            else { val hh = Handler(Looper.getMainLooper()); val t0 = android.os.SystemClock.uptimeMillis()
            val waitFirst = object : Runnable {
                override fun run() {
                    if (frameAt > t0 && bmp != null || android.os.SystemClock.uptimeMillis() - t0 > 5000) Controller.start(this@CaptureService)
                    else hh.postDelayed(this, 100)
                }
            }
            hh.postDelayed(waitFirst, 100) }
        }
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, App.title, NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_rotate)
            .setContentTitle("${App.title} 화면 감지 중")
            .setContentText("볼륨 다운 = 정지")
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

    /** 캡처 화면 생성. 화면 회전으로 해상도가 바뀌면 다시 맞춤 */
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
                "turnhunt", curW, curH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface, null, h
            )
        } else {
            vd?.surface = newReader.surface
            vd?.resize(curW, curH, dpi)
        }
        old?.close()
        reading = null
    }

    /**
     * 새 화면이 한동안 안 들어오면 화면 통로(ImageReader)를 새로 만들어 다시 연결. 화면 허용은 그대로라 다시 묻지 않음.
     * 다른 화면 공유(PC 화면 창 등)가 끊길 때 우리 쪽 화면까지 같이 굳는 일이 있었음 (태블릿 12/23)
     */
    private fun relinkIfStuck() {
        val v = vd ?: return
        if (!getSystemService(android.os.PowerManager::class.java).isInteractive) return
        if (!relink.due(SystemClock.uptimeMillis(), frameAt)) return
        DLog.i("📡 새 화면이 안 들어옴 → 화면 다시 연결 (${relink.tries}번째)")
        // 껐다가 바로 켜면 시스템이 꺼진 걸 모르고 굳은 화면을 그대로 이어 줌 (v0.47.1 태블릿: 0.01초 간격, 4번 다 실패)
        // → 잠깐 꺼 둔 뒤 켜서 화면 복사를 처음부터 다시 시작하게 함
        v.surface = null
        val stuck = reader
        h.postDelayed({
            // 그사이 화면이 돌아가 setupDisplay 가 새로 연결했으면 그대로 둠
            if (vd === v && reader === stuck) {
                val newReader = ImageReader.newInstance(curW, curH, PixelFormat.RGBA_8888, 2)
                v.surface = newReader.surface
                reader = newReader
                stuck?.close()
            }
        }, Relink.OFF)
    }

    private val loop = object : Runnable {
        override fun run() {
            try {
                setupDisplay()
                relinkIfStuck()
                val img = reader?.acquireLatestImage()
                if (img != null) {
                    val at = SystemClock.uptimeMillis()
                    if (relink.fresh(at)) frameAt = at
                    try {
                        // 세로 화면(다른 앱)에서는 판독하지 않음
                        // 리포트 창이 게임을 가리는 동안은 판독을 바꾸지 않음 (가려진 화면을 HP 0 등으로 읽지 않게)
                        reading = if (ReportActivity.covering()) reading else if (img.width > img.height) {
                            val pr = Prefs(this@CaptureService)
                            val r = Screen.read(img, pr)
                            // 존은 글자 모양으로 (색만 보면 눈밭·얼음에서 틀림). 애매하면 '존?'
                            val z = ZoneReader.read(this@CaptureService, img, pr)
                            val t = SystemClock.uptimeMillis()
                            if (z != null) { lastZone = z; lastZoneAt = t }
                            // 한두 장 애매한 건 2초 동안 직전 값으로 (깜빡임 방지)
                            r.copy(zone = z ?: if (t - lastZoneAt < 2000) lastZone else Zone.UNKNOWN)
                        } else null
                        keepFrame(img, Recorder.on || fast())
                        if (Recorder.on && TapService.instance?.front?.skipsRecording != true) synchronized(lock) { bmp?.let { Recorder.onFrame(it, bmpW) } }
                    } finally { img.close() }
                }
                aliveAt = SystemClock.uptimeMillis()
            } catch (_: Exception) { }
            h.postDelayed(this, if (fast()) 50 else if (Recorder.on) 100 else 250)
        }
    }

    /** 이미지 찾기용으로 화면 복사 (줄 끝 여백 포함 폭, 버퍼에 다 들어가는 줄까지만) */
    private fun keepFrame(img: android.media.Image, force: Boolean = false) {
        // 최근 3초 안에 이미지 찾기를 안 썼으면 2초에 한 번만 복사 (녹화 중엔 매번)
        val t = SystemClock.uptimeMillis()
        if (!force && t - wantAt > 3000 && t - keptAt < 2000) return
        keptAt = t
        val plane = img.planes[0]
        val buf = plane.buffer
        val rowPx = plane.rowStride / plane.pixelStride
        val rows = minOf(img.height, buf.capacity() / plane.rowStride)
        if (rows <= 0) return
        synchronized(lock) {
            var b = bmp
            if (b == null || b.width != rowPx || b.height != rows) {
                b?.recycle()
                b = android.graphics.Bitmap.createBitmap(rowPx, rows, android.graphics.Bitmap.Config.ARGB_8888)
                bmp = b
            }
            buf.rewind()
            b!!.copyPixelsFromBuffer(buf)
            buf.rewind()
            bmpW = img.width
            seq++
        }
    }

    override fun onDestroy() {
        if (::h.isInitialized) runCatching { h.removeCallbacksAndMessages(null); h.post { Recorder.close() } }
        synchronized(lock) { bmp?.recycle(); bmp = null }
        active = false
        reading = null
        vd?.release(); vd = null
        reader?.close(); reader = null
        projection?.stop(); projection = null
        if (::thread.isInitialized) thread.quitSafely()
        super.onDestroy()
    }
}

/** 화면이 굳었는지 보고 다시 연결할 때를 정함 */
class Relink {
    private var at = 0L
    var tries = 0
        private set

    /** 새 화면이 [WAIT] 동안 없으면 true. 계속 안 되면(원래 안 움직이는 화면일 수 있음) 드물게 */
    fun due(now: Long, frameAt: Long): Boolean {
        if (at == 0L) at = now
        if (frameAt > at) tries = 0
        if (now - maxOf(frameAt, at) < (if (tries < 3) WAIT else SLOW)) return false
        at = now; tries++
        return true
    }

    /** 다시 연결하면 멈춘 화면도 한 장은 들어오므로, 그 직후의 화면은 '움직임'으로 치지 않음 (연결 끊김 30초 감시를 속이지 않게) */
    fun fresh(now: Long) = tries == 0 || now - at > SETTLE

    companion object { const val WAIT = 8_000L; const val SLOW = 30_000L; const val OFF = 1_000L; const val SETTLE = OFF + 1_500L }
}
