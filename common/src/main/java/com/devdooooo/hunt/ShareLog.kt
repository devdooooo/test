package com.devdooooo.hunt

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * 화면 공유가 언제, 어떤 상태에서 끊겼는지 기록 (태블릿에서 약 30분마다 권한이 풀리는 원인 찾기, 12/23).
 * 안드로이드는 끊은 이유를 앱에 알려 주지 않아서 그때의 잠금·화면·사냥 상태를 함께 적어 구별함.
 */
object ShareLog {
    enum class Why(val text: String) {
        APP("앱에서 껐어요"),
        LOCKED("화면이 잠긴 상태에서 화면 공유가 끊겼어요"),
        SCREEN_OFF("화면이 꺼진 상태에서 화면 공유가 끊겼어요"),
        SYSTEM("화면이 켜져 있는데 화면 공유가 끊겼어요 (공유 중지를 눌렀거나 다른 앱이 화면 공유를 시작했을 수 있어요)")
    }

    /** 앱이 스스로 끈 것이면 [byApp]에 이유 */
    fun why(byApp: String?, interactive: Boolean, locked: Boolean) = when {
        byApp != null -> Why.APP
        locked -> Why.LOCKED
        !interactive -> Why.SCREEN_OFF
        else -> Why.SYSTEM
    }

    /** 지금 끊긴 이유 (사용자에게 보일 글). 공유 중이거나 앱이 스스로 껐으면 null */
    @Volatile var lastWhy: Why? = null
        private set

    private var startedAt = 0L
    private var offAt = 0L
    private var huntEndAt = 0L
    private var receiver: BroadcastReceiver? = null

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("share", Context.MODE_PRIVATE)
    private fun ago(at: Long) = if (at == 0L) "없음" else "${(SystemClock.elapsedRealtime() - at) / 1000}초 전"

    fun started(ctx: Context) {
        val app = ctx.applicationContext
        checkKilled(app)
        startedAt = SystemClock.elapsedRealtime(); offAt = 0L; lastWhy = null
        sp(app).edit().putLong("on", System.currentTimeMillis()).putLong("alive", System.currentTimeMillis()).apply()
        DLog.i("📡 화면 공유 시작 (안드로이드 ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT}, ${Build.VERSION.INCREMENTAL}) · ${state(app)}")
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_SCREEN_OFF) offAt = SystemClock.elapsedRealtime()
                val what = when (i.action) { Intent.ACTION_SCREEN_OFF -> "화면 꺼짐"; Intent.ACTION_SCREEN_ON -> "화면 켜짐"; else -> "잠금 풀림" }
                DLog.i("📡 $what · ${state(app)}")
            }
        }
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
        // 시스템만 보내는 알림이라 다른 앱에 열어 둘 필요 없음
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(r, f)
        receiver = r
    }

    /** 살아 있다는 표시 (1분에 한 번) — 앱이 통째로 꺼지면 이 시각이 마지막으로 남음 */
    fun alive(ctx: Context) = sp(ctx).edit().putLong("alive", System.currentTimeMillis()).apply()

    fun huntEnded() { huntEndAt = SystemClock.elapsedRealtime() }

    /** 화면 공유가 끝남. 한 번만 부를 것 */
    fun ended(ctx: Context, how: String, byApp: String?) {
        val app = ctx.applicationContext
        val w = why(byApp, interactive(app), locked(app))
        lastWhy = w.takeIf { it != Why.APP }
        DLog.i("📡 화면 공유 끝 [$w] $how${byApp?.let { " ($it)" } ?: ""} · 시작 ${ago(startedAt)} · 화면 꺼짐 ${ago(offAt)} · 사냥 정지 ${ago(huntEndAt)} · ${state(app)}")
        sp(app).edit().remove("on").apply()
        // 화면 꺼짐·잠금 알림이 끊김보다 조금 늦게 올 수 있어 잠시 뒤 상태도 적음
        Handler(Looper.getMainLooper()).postDelayed({
            if (byApp == null) DLog.i("📡 끊기고 2초 뒤 · 화면 꺼짐 ${ago(offAt)} · ${state(app)}")
            if (!CaptureService.active) { receiver?.let { runCatching { app.unregisterReceiver(it) } }; receiver = null }
        }, 2000)
    }

    /** 지난번에 끝 기록 없이 앱이 꺼졌으면(강제 종료·업데이트·메모리 부족) 그 이유를 적고 돌려줌 */
    fun checkKilled(ctx: Context): String? {
        val s = sp(ctx)
        val on = s.getLong("on", 0L)
        if (on == 0L || CaptureService.active) return null
        s.edit().remove("on").apply()
        val why = if (Build.VERSION.SDK_INT >= 30) runCatching {
            ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 3)
                .firstOrNull { it.timestamp >= on }?.let { exit ->
                    buildString {
                        append(exitText(exit.reason))
                        if (exit.pss > 0L) append(" · PSS ${exit.pss / 1024L}MB")
                        if (exit.rss > 0L) append(" · RSS ${exit.rss / 1024L}MB")
                        append(" · ${DLog.stamp(exit.timestamp)}")
                    }
                }
        }.getOrNull() else null
        DLog.i("📡 지난 화면 공유는 앱이 통째로 꺼지면서 끊김 · 시작 ${DLog.stamp(on)} · 마지막 동작 ${DLog.stamp(s.getLong("alive", on))} · 이유 ${why ?: "모름"}")
        return why?.substringBefore(" · ")
    }

    internal fun exitText(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_USER_REQUESTED -> "사용자가 강제 종료·업데이트"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "메모리 부족"
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "앱 오류"
        ApplicationExitInfo.REASON_ANR -> "응답 없음"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "배터리·자원 사용이 많아 시스템이 종료"
        else -> "종료 번호 $reason"
    }

    private fun interactive(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isInteractive
    private fun locked(ctx: Context) = ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun state(ctx: Context): String {
        val svc = TapService.instance
        return "화면 ${if (interactive(ctx)) "켜짐" else "꺼짐"} · 잠금 ${if (locked(ctx)) "예" else "아니오"} · 사냥 ${if (svc?.hunter?.running == true) "중" else "안 함"}" +
            if (svc?.front?.hidesBar == true) " · 다른 앱이 앞" else ""
    }
}
