package com.devdooooo.clan

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.TimeUnit

/** 투명 화면: 화면 읽기 허용만 받고 닫힘 */
class ProjectionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        startActivityForResult((getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent(), 1)
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) startForegroundService(Intent(this, CaptureService::class.java).putExtra("code", resultCode).putExtra("data", data))
        else Recent.add("화면 읽기를 허용해야 시작할 수 있어요")
        finish()
    }
}

/** 게임 화면을 1초에 한두 번 복사해 둠 */
class CaptureService : Service() {
    companion object {
        @Volatile var active = false
        private val lock = Any()
        private var bmp: Bitmap? = null
        private var width = 0
        /** 새 화면마다 늘어남 */
        @Volatile var seq = 0L

        /** 화면 일부를 [scale]배로 키워 복사. 좌표는 실제 화면 px */
        fun crop(l: Int, t: Int, r: Int, b: Int, scale: Float): Bitmap? = synchronized(lock) {
            val s = bmp ?: return null
            if (width <= s.height || l < 0 || t < 0 || r > width || b > s.height || r <= l || b <= t) return null
            val c = Bitmap.createBitmap(s, l, t, r - l, b - t)
            Bitmap.createScaledBitmap(c, ((r - l) * scale).toInt(), ((b - t) * scale).toInt(), true)
        }
    }

    private val thread = HandlerThread("capture")
    private lateinit var h: Handler
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var w = 0; private var hh = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("run", App.TITLE, NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "run").setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("${App.TITLE} 화면 읽는 중").setContentText("볼륨 다운 = 정지")
            .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(1, n)

        @Suppress("DEPRECATION") val data: Intent? = intent?.getParcelableExtra("data")
        if (data == null || projection != null) return START_NOT_STICKY
        thread.start(); h = Handler(thread.looper)
        projection = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(intent.getIntExtra("code", 0), data).apply {
            registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, h)
        }
        display()
        active = true
        h.post(loop)
        Handler(mainLooper).postDelayed({ TapService.instance?.start() }, 800)
        return START_NOT_STICKY
    }

    /** 화면이 돌아가면 크기를 다시 맞춤 */
    private fun display() {
        val s = Util.screenSize(this)
        if (s.x == w && s.y == hh && vd != null) return
        w = s.x; hh = s.y
        val old = reader; val r = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2).also { reader = it }
        val dpi = resources.displayMetrics.densityDpi
        if (vd == null) vd = projection?.createVirtualDisplay("clan", w, hh, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h)
        else { vd?.surface = r.surface; vd?.resize(w, hh, dpi) }
        old?.close()
    }

    private val loop = object : Runnable {
        override fun run() {
            runCatching {
                display()
                reader?.acquireLatestImage()?.use { img ->
                    val p = img.planes[0]; val row = p.rowStride / p.pixelStride
                    val rows = minOf(img.height, p.buffer.capacity() / p.rowStride)
                    if (rows > 0) synchronized(lock) {
                        val b = bmp?.takeIf { it.width == row && it.height == rows } ?: Bitmap.createBitmap(row, rows, Bitmap.Config.ARGB_8888).also { bmp = it }
                        b.copyPixelsFromBuffer(p.buffer); width = img.width; seq++
                    }
                }
            }
            h.postDelayed(this, 600)
        }
    }

    override fun onDestroy() {
        active = false
        if (::h.isInitialized) h.removeCallbacksAndMessages(null)
        vd?.release(); reader?.close(); projection?.stop()
        thread.quitSafely()
        synchronized(lock) { bmp = null }
        TapService.instance?.let { s -> s.h.post { if (s.runner.needsScreen()) s.stop("화면 읽기가 꺼짐") } }
        super.onDestroy()
    }
}

/** 화면 글자 읽기 (폰 안에서만 처리) */
object Ocr {
    private val client: TextRecognizer by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    class Line(val text: String, val y: Int)

    /** 위에서 아래로 읽은 줄과 세로 가운데 */
    fun lines(b: Bitmap): List<Line> = Tasks.await(client.process(InputImage.fromBitmap(b, 0)), 10, TimeUnit.SECONDS)
        .textBlocks.flatMap { it.lines }.filter { it.boundingBox != null }
        .sortedBy { it.boundingBox!!.top }
        .fold(ArrayList<ArrayList<com.google.mlkit.vision.text.Text.Line>>()) { rows, l ->
            // 한 줄이 여러 조각으로 읽히면 이어 붙임
            val last = rows.lastOrNull()
            if (last != null && l.boundingBox!!.centerY() < last[0].boundingBox!!.bottom) last += l else rows += arrayListOf(l)
            rows
        }.map { r -> Line(r.sortedBy { it.boundingBox!!.left }.joinToString(" ") { it.text }, r[0].boundingBox!!.centerY()) }
}
