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
        /**
         * 다시 연결해도 화면이 안 와서 이 공유로는 더 볼 수 없음 → 사용자에게 화면 공유를 새로 허용받아야 함.
         * 새 화면이 다시 들어오면 저절로 풀림
         */
        @Volatile var broken = false
            internal set
        /** 이번 화면 공유를 시작한 시각 */
        @Volatile private var startedAt = 0L
        /** 굳은 뒤 다시 연결한 횟수 (화면이 살아나면 0) */
        @Volatile var relinks = 0
            private set
        @Volatile private var relinkNow = false
        /** 8초를 기다리지 않고 바로 다시 연결 (처음부터 셈) */
        fun relink() { relinks = 0; relinkNow = true }
        /** 새 화면이 안 들어온 시간 (ms). 방금 시작한 공유는 시작한 때부터 */
        fun idleMs() = SystemClock.uptimeMillis() - maxOf(frameAt, startedAt)
        /** 앱이 스스로 끄는 이유 (끊긴 이유 기록용). null = 밖에서 끊음 */
        @Volatile private var closing: String? = null

        /** 화면 공유를 끔 */
        fun end(ctx: android.content.Context, why: String) {
            closing = why
            active = false; broken = false
            ctx.stopService(Intent(ctx, CaptureService::class.java))
        }

        /** 끊긴 채 남아 있는 공유를 정리 → 이어서 화면 공유 허용 창이 다시 뜸 */
        fun endIfBroken(ctx: android.content.Context) {
            if (active && broken) { end(ctx, "굳은 공유 정리"); Notice.show(ctx, "화면 공유가 끊겨 있었어요. 다시 허용해 주세요", long = true) }
        }
        private val zones = ZoneMemory()
        private var keptAt = 0L
        val hpFeed = HpFeed()
        val hpTrail = HpTrail()
        @Volatile var hpFast = false
    }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val captureLock = Any()
    @Volatile private var stopping = false
    private var held: android.media.Image? = null
    private var heldAt = 0L
    private var heldHp: Int? = null
    private var heldCovered = false
    private var fullAt = 0L

    private fun closeHeld() {
        val img = held
        held = null
        heldAt = 0L
        heldHp = null
        heldCovered = false
        img?.close()
    }

    private var curW = 0
    private var curH = 0
    private val relink = Relink()
    /** 마지막으로 정상으로 들어온 화면이 새까맸는지 */
    private var wasBlank = false
    private var markedAt = 0L
    private var trimAt = -10_000L
    private var ended = false

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val now = SystemClock.elapsedRealtime()
        if (now - trimAt < 10_000L) return
        trimAt = now
        MemLog.note(this, "시스템 알림 $level")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        RecentExit.remove(this)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Controller.exit(this)
            return START_NOT_STICKY
        }
        startFg()
        if (RecentExit.closed) {
            stopSelf()
            return START_NOT_STICKY
        }

        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null || projection != null) return START_NOT_STICKY

        thread = HandlerThread("capture").apply { start() }
        h = Handler(thread.looper)

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data).apply {
            registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { noteEnd("안드로이드가 중지"); stopSelf() }
                override fun onCapturedContentVisibilityChanged(isVisible: Boolean) { DLog.i("📡 공유하는 화면 ${if (isVisible) "보임" else "안 보임"}") }
                override fun onCapturedContentResize(width: Int, height: Int) { DLog.i("📡 공유하는 화면 크기 ${width}x$height") }
            }, h)
        }
        closing = null; broken = false
        frameAt = 0L; startedAt = SystemClock.uptimeMillis(); relinks = 0; relinkNow = false   // 지난 공유의 시각을 이어받지 않음
        ShareLog.started(this)
        markedAt = SystemClock.uptimeMillis()
        trimAt = -10_000L
        MemLog.reset()
        MemLog.note(this, "시작")
        setupDisplay()
        active = true
        h.post(loop)
        if (startAfterReady) {
            startAfterReady = false
            if (!App.startOnFirstFrame) Handler(Looper.getMainLooper()).postDelayed({ if (!stopping) Controller.start(this) }, 800)
            // 첫 화면이 들어오면 바로 시작 (예전: 0.8초 고정). 5초 안에 안 들어와도 시작 (실행 쪽에서 화면을 못 읽으면 멈춤)
            else { val hh = Handler(Looper.getMainLooper()); val t0 = android.os.SystemClock.uptimeMillis()
            val waitFirst = object : Runnable {
                override fun run() {
                    if (stopping || RecentExit.closed) return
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
        val newReader = ImageReader.newInstance(curW, curH, PixelFormat.RGBA_8888, 3)
        closeHeld()
        val old = reader
        reader = newReader
        val dpi = Util.densityDpi(this)
        if (vd == null) {
            vd = projection?.createVirtualDisplay(
                "turnhunt", curW, curH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface, object : VirtualDisplay.Callback() {
                    override fun onPaused() { DLog.i("📡 화면 복사 쉼") }
                    override fun onResumed() { DLog.i("📡 화면 복사 다시 시작") }
                    override fun onStopped() { DLog.i("📡 화면 복사 끝남") }
                }, h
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
     * 다른 화면 공유(PC 화면 창 등)가 끊길 때 우리 쪽 화면까지 같이 굳는 일이 있었음 (태블릿 12/23).
     * AOSP(14~) 코드로는 다른 화면 복사가 끝날 때 우리 화면 복사 정보까지 지워지는데(ContentRecordingController),
     * 그러면 여기서 되살릴 수 없고 같은 허용으로 화면을 새로 만드는 것도 막혀 있음 → 두 번 해 보고 안 되면 [broken].
     * 다른 이유로 굳은 것은 살아날 수 있어 다시 연결은 그대로 해 봄
     */
    private fun relinkIfStuck() {
        val v = vd ?: return
        // 화면이 꺼져 있으면 새 화면이 없는 게 정상 → 켜진 뒤부터 다시 셈
        if (!getSystemService(android.os.PowerManager::class.java).isInteractive) { relink.reset(SystemClock.uptimeMillis()); return }
        val now = SystemClock.uptimeMillis()
        val due = if (relinkNow) { relinkNow = false; relink.force(now) } else relink.due(now, frameAt)
        relinks = relink.tries
        if (relink.broken != broken) {
            broken = relink.broken
            DLog.i(if (broken) "📡 다시 연결해도 화면이 안 들어옴 → 화면 공유가 끊긴 것으로 봄 (새로 허용해야 함)" else "📡 화면이 다시 들어옴")
        }
        if (!due) return
        DLog.i("📡 새 화면이 안 들어옴 → 화면 다시 연결 (${relink.tries}번째)")
        // 껐다가 바로 켜면 시스템이 꺼진 걸 모르고 굳은 화면을 그대로 이어 줌 (v0.47.1 태블릿: 0.01초 간격, 4번 다 실패)
        // → 잠깐 꺼 둔 뒤 켜서 화면 복사를 처음부터 다시 시작하게 함
        closeHeld()
        v.surface = null
        val stuck = reader
        h.postDelayed({
            synchronized(captureLock) {
                // 그사이 화면이 돌아가 새로 연결했으면 그대로 둠
                if (!stopping && vd === v && reader === stuck) {
                    try {
                        val newReader = ImageReader.newInstance(curW, curH, PixelFormat.RGBA_8888, 3)
                        closeHeld()
                        try {
                            v.surface = newReader.surface
                            reader = newReader
                        } catch (e: Exception) {
                            newReader.close()
                            throw e
                        }
                        stuck?.close()
                    } catch (e: Exception) {
                        DLog.i("  화면 다시 연결 실패: $e")
                    }
                }
            }
        }, Relink.OFF)
    }

    private fun fullInterval() = if (fast()) 50L else if (Recorder.on) 100L else 250L

    /** HP만 읽은 그림은 다음 전체 판독까지 보관 */
    private fun captureOnce(full: Boolean) {
        if (full) {
            setupDisplay()
            relinkIfStuck()
        }

        val fresh = reader?.acquireLatestImage()
        if (fresh != null) {
            val at = SystemClock.uptimeMillis()
            closeHeld()
            held = fresh
            heldAt = at
            heldCovered = ReportActivity.covering()
            if (hpFast && fresh.width > fresh.height && !heldCovered) {
                try {
                    val hp = Screen.hp(fresh, Prefs(this))
                    val grey = Screen.greyHp
                    heldHp = hp
                    if (hpFast && !ReportActivity.covering()) {
                        hpTrail.add(at, hp, grey)
                        hpFeed.add(at, hp, grey)
                    }
                } catch (_: Exception) { }
            }
        }

        if (!full) return
        val img = held ?: return
        val at = heldAt
        try {
            val blank = isBlank(img)
            if (relink.fresh(at)) {
                frameAt = at
                wasBlank = blank
            } else relink.seen(at, blank && !wasBlank)

            // 가려진 동안 받은 그림도 게임 판독에 쓰지 않음
            val next = if (heldCovered || ReportActivity.covering()) reading
            else if (img.width > img.height) {
                val pr = Prefs(this)
                val r = Screen.read(img, pr, heldHp)
                val z = ZoneReader.read(this, img, pr)
                val name = PlaceReader.read(this, img)
                val zr = zones.feed(z, name, at)
                r.copy(
                    zone = zr.zone, place = name?.place,
                    townCombat = zr.townCombat, zoneSeen = zones.seen, at = at,
                    otherPlace = PlaceReader.otherName
                )
            } else null

            img.planes[0].let {
                Cuts.feed(it.buffer, it.rowStride, it.pixelStride, img.width, img.height)
            }
            keepFrame(img, Recorder.on || fast() || (next?.hp == 0 && Cuts.live()))
            reading = next
            if (Recorder.on && TapService.instance?.front?.skipsRecording != true) {
                synchronized(lock) { bmp?.let { Recorder.onFrame(it, bmpW) } }
            }
        } finally {
            closeHeld()
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            synchronized(captureLock) {
                if (stopping) return
                val started = SystemClock.uptimeMillis()
                val full = fullAt == 0L || started - fullAt >= fullInterval()
                if (full) fullAt = started
                try {
                    captureOnce(full)
                    if (full) {
                        aliveAt = SystemClock.uptimeMillis()
                        if (aliveAt - markedAt > 60_000L) {
                            markedAt = aliveAt
                            ShareLog.alive(this@CaptureService)
                            MemLog.note(this@CaptureService, "1분")
                        }
                    }
                } catch (_: Exception) {
                    if (full) runCatching { closeHeld() }
                }
                if (!stopping) {
                    val now = SystemClock.uptimeMillis()
                    val nextFull = fullAt + fullInterval()
                    val next = if (hpFast) minOf(started + 70L, nextFull) else nextFull
                    h.postDelayed(this, (next - now).coerceAtLeast(1L))
                }
            }
        }
    }

    /** 화면이 통째로 새까만지 (띄엄띄엄 봄) */
    private fun isBlank(img: android.media.Image): Boolean {
        val plane = img.planes[0]; val buf = plane.buffer
        for (j in 1..12) for (i in 1..16) {
            val o = (img.height * j / 13) * plane.rowStride + (img.width * i / 17) * plane.pixelStride
            if (o + 2 >= buf.capacity()) continue
            for (k in 0..2) if ((buf.get(o + k).toInt() and 0xff) > 12) return false
        }
        return true
    }

    /** 끊긴 이유를 한 번만 기록 */
    @Synchronized private fun noteEnd(how: String) {
        if (ended || projection == null) return
        ended = true
        ShareLog.ended(this, how, closing)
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
        noteEnd(if (closing != null) "앱이 끔" else "화면 감지 서비스가 꺼짐")
        stopping = true
        if (::h.isInitialized) runCatching { h.removeCallbacksAndMessages(null) }
        synchronized(captureLock) {
            if (::h.isInitialized) runCatching {
                h.removeCallbacksAndMessages(null)
                h.post { Recorder.close() }
            }
            runCatching { closeHeld() }
            synchronized(lock) { bmp?.recycle(); bmp = null }
            active = false; broken = false
            reading = null
            hpFast = false
            hpFeed.clear()
            vd?.release(); vd = null
            reader?.close(); reader = null
            projection?.stop(); projection = null
        }
        if (::thread.isInitialized) thread.quitSafely()
        super.onDestroy()
    }
}

/**
 * 화면이 굳었는지 보고 다시 연결할 때를 정함.
 * 연결이 살아 있으면 멈춘 화면이라도 다시 연결할 때 한 장은 들어옴 → 두 번 이어서 한 장도 안 오면 [broken]
 */
class Relink {
    private var at = 0L
    var tries = 0
        private set
    /** 다시 연결했는데 화면이 한 장도 안 온 횟수 (이어서) */
    private var misses = 0
    /** 마지막 다시 연결 뒤에 화면이 들어왔는지 */
    private var answered = false
    val broken get() = misses >= MISS

    /** 화면이 꺼져 있는 동안: 지금부터 다시 셈. 끊긴 것으로 본 뒤에는 새 화면이 와야 풀림 */
    fun reset(now: Long) { at = now; if (!broken) { tries = 0; misses = 0 } }

    /** 새 화면이 [WAIT] 동안 없으면 true. 계속 안 되면(원래 안 움직이는 화면일 수 있음) 드물게 */
    fun due(now: Long, frameAt: Long): Boolean {
        if (at == 0L) at = now
        if (frameAt > at) { tries = 0; misses = 0 }
        val wait = when {
            tries == 0 -> WAIT
            broken -> SLOW
            !answered -> RETRY
            tries < 3 -> WAIT
            else -> SLOW
        }
        if (now - maxOf(frameAt, at) < wait) return false
        if (tries > 0) misses = if (answered) 0 else misses + 1
        at = now; tries++; answered = false
        return true
    }

    /** 기다리지 않고 지금 첫 번째로 다시 연결 */
    fun force(now: Long): Boolean { at = now; tries = 1; misses = 0; answered = false; return true }

    /** 다시 연결한 직후 들어온 화면. [lost] = 전에는 보이던 화면이 새까맣게 옴 → 빈 화면이라 들어온 것으로 안 침 */
    fun seen(now: Long, lost: Boolean) { if (now - at >= OFF && !lost) answered = true }

    /** 다시 연결하면 멈춘 화면도 한 장은 들어오므로, 그 직후의 화면은 '움직임'으로 치지 않음 (연결 끊김 30초 감시를 속이지 않게) */
    fun fresh(now: Long) = tries == 0 || now - at > SETTLE

    companion object {
        const val WAIT = 8_000L; const val RETRY = 5_000L; const val SLOW = 30_000L
        const val OFF = 1_000L; const val SETTLE = OFF + 1_500L; const val MISS = 2
    }
}
