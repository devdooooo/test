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
    }

    private enum class C { RED, GRAY, OTHER }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var curW = 0
    private var curH = 0
    private var prev = C.OTHER
    private var lastFired = 0L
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
            nm.createNotificationChannel(NotificationChannel(CH, "AutoTapper", NotificationManager.IMPORTANCE_LOW))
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
            .setContentTitle("AutoTapper 실행 중")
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
        val pt = Util.parsePoint(p.colorPoint) ?: return
        val img = reader?.acquireLatestImage() ?: return  // 화면 변화가 없으면 새 프레임이 없음
        try {
            if (pt.x !in 0 until img.width || pt.y !in 0 until img.height) return
            val plane = img.planes[0]
            val buf = plane.buffer
            val off = pt.y * plane.rowStride + pt.x * plane.pixelStride
            val r = buf.get(off).toInt() and 0xff
            val g = buf.get(off + 1).toInt() and 0xff
            val b = buf.get(off + 2).toInt() and 0xff
            val now = classify(r, g, b)

            val t = SystemClock.uptimeMillis()
            if (t - lastUiWrite > 1000) {
                p.lastColor = "RGB($r,$g,$b) → ${when (now) { C.RED -> "빨강"; C.GRAY -> "회색"; else -> "기타" }}"
                lastUiWrite = t
            }

            if (p.running && p.colorEnabled && prev == C.RED && now == C.GRAY && t - lastFired >= p.colorCooldown) {
                lastFired = t
                TapService.instance?.triggerTaps(Util.parseTaps(p.colorTaps))
            }
            if (now != C.OTHER) prev = now  // 중간 색(전환 중)은 무시
        } finally {
            img.close()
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
