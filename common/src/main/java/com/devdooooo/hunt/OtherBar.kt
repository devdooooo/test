package com.devdooooo.hunt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock

/**
 * 턴사냥과 요정사냥의 접근성이 둘 다 켜져 있어도 바가 하나만 보이게 함 (Doo 12/22 "둘개떠").
 *  - 두 앱이 자기 상태를 서로 알림 → 동작 중인 앱의 바만, 둘 다 멈춰 있으면 마지막에 쓴 앱의 바만 보임
 *  - 마지막에 쓴 앱 = 마지막으로 사냥을 시작했거나 앱 화면을 연 앱
 *  - 같은 서명의 앱끼리만 주고받음 (매니페스트의 PERM). 소식이 끊기면 [STALE_MS] 뒤 다시 보임
 */
class OtherBar(private val svc: TapService) {
    companion object {
        const val ACTION = "com.devdooooo.hunt.BAR"
        const val PERM = "com.devdooooo.hunt.permission.BAR"
        private const val SEND_MS = 2000L
        private const val STALE_MS = 6000L
        private val otherPkg = "com.devdooooo.${App.otherId}"

        /** 이 앱을 지금 씀 → 두 앱이 모두 멈춰 있으면 이 앱의 바가 보임 */
        fun use(ctx: Context) {
            Prefs(ctx).lastUsedAt = System.currentTimeMillis()
            TapService.instance?.other?.send()
        }
    }

    // 다른 앱에서 온 마지막 소식
    private var seenAt = 0L
    private var otherOpen = false
    private var otherRunning = false
    private var otherUsedAt = 0L

    private var sentAt = 0L
    private var sentRunning = false
    private var sentOpen = false

    /** 다른 앱의 바가 보여야 해서 이 앱의 바를 숨김 */
    var hidesBar = false; private set

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getStringExtra("from") != App.otherId) return
            onNews(i.getBooleanExtra("open", false), i.getBooleanExtra("running", false), i.getLongExtra("usedAt", 0L))
        }
    }

    fun start() {
        val f = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(receiver, f, PERM, svc.h, Context.RECEIVER_EXPORTED)
        else svc.registerReceiver(receiver, f, PERM, svc.h)
        send()
    }

    /** 서비스가 꺼짐 (바는 이미 닫힘) */
    fun stop() {
        runCatching { svc.unregisterReceiver(receiver) }
        send()
    }

    internal fun onNews(open: Boolean, running: Boolean, usedAt: Long) {
        otherOpen = open; otherRunning = running; otherUsedAt = usedAt
        seenAt = SystemClock.uptimeMillis()
        update()
    }

    /** 상태 글을 새로 고칠 때마다 (0.7초) */
    fun onTick() {
        val t = SystemClock.uptimeMillis()
        val changed = svc.hunter.running != sentRunning || svc.overlayShown != sentOpen
        if (changed) send()
        // 퍼플이 앞에 없으면 두 앱 모두 바를 숨기므로 소식을 쉬고, 마지막 소식을 그대로 둠
        else if (svc.front.hidesBar) { if (hidesBar) seenAt = t }
        else if (t - sentAt >= SEND_MS) send()
        update()
    }

    fun send() {
        sentAt = SystemClock.uptimeMillis()
        sentRunning = svc.hunter.running; sentOpen = svc.overlayShown
        svc.sendBroadcast(Intent(ACTION).setPackage(otherPkg)
            .putExtra("from", App.id).putExtra("open", sentOpen).putExtra("running", sentRunning).putExtra("usedAt", Prefs(svc).lastUsedAt), PERM)
        update()
    }

    private fun update() {
        val mine = Prefs(svc).lastUsedAt
        val hide = otherOpen && SystemClock.uptimeMillis() - seenAt < STALE_MS && !svc.hunter.running &&
            // 시각까지 같으면(둘 다 아직 안 씀) 이름 순서로 하나만
            (otherRunning || otherUsedAt > mine || (otherUsedAt == mine && App.otherId < App.id))
        if (hide == hidesBar) return
        hidesBar = hide
        DLog.i(if (hide) "${App.otherHunt} 바가 보여야 해서 이 앱의 바 숨김" else "이 앱의 바 다시 보임")
        if (hide) svc.closePanels()
        svc.applyVisible()
    }

    /** 다른 앱이 이 기능이 있는 버전인지 (없으면 그 앱의 바가 남음) */
    fun otherSupports() = runCatching {
        svc.packageManager.getPackageInfo(otherPkg, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(PERM) == true
    }.getOrDefault(false)
}
