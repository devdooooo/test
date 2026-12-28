package com.devdooooo.hunt

import android.app.Service
import android.content.Context
import android.content.Intent

// 캡처 전에도 최근 앱 제거를 받는다. 홈 전환과 화면 회전에는 반응하지 않는다.
class RecentTaskService : Service() {
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    override fun onTaskRemoved(rootIntent: Intent?) {
        RecentExit.remove(this)
        stopSelf()
    }
}

internal object RecentExit {
    @Volatile var closed = false
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("recent_task", Context.MODE_PRIVATE)

    fun restore(ctx: Context) {
        closed = prefs(ctx).getBoolean("closed", false)
    }

    fun open(ctx: Context) {
        if (closed || prefs(ctx).getBoolean("closed", false)) {
            closed = false
            prefs(ctx).edit().putBoolean("closed", false).apply()
            TapService.instance?.resumeOverlay()
        }
        ctx.startService(Intent(ctx, RecentTaskService::class.java))
    }

    fun remove(ctx: Context) {
        if (closed) return
        closed = true
        Recorder.discard()
        CaptureService.startAfterReady = false
        prefs(ctx).edit().putBoolean("closed", true).apply()
        Controller.exit(ctx)
        TapService.instance?.suspendOverlay()
    }
}
