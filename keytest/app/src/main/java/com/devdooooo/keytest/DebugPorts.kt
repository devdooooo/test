package com.devdooooo.keytest

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.NetworkInterface

/** 이 기기의 [무선 디버깅]이 지금 쓰는 포트 찾기. 켤 때마다 바뀌어서 기기가 와이파이에 알리는 값을 봄. 메인 스레드에서만 씀 */
class DebugPorts(ctx: Context) {
    private val nsd = ctx.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var open = true
    private val pairFinder = Finder("_adb-tls-pairing._tcp")
    private val connectFinder = Finder("_adb-tls-connect._tcp")

    /** 페어링 코드 화면이 열려 있는 동안의 포트. 없으면 null */
    val pair: StateFlow<Int?> get() = pairFinder.port
    /** 연결 포트. 무선 디버깅이 꺼져 있으면 null */
    val connect: StateFlow<Int?> get() = connectFinder.port

    fun start() { pairFinder.start(); connectFinder.start() }
    fun close() { open = false; pairFinder.stop(); connectFinder.stop(); main.removeCallbacksAndMessages(null) }

    private inner class Finder(val type: String) : NsdManager.DiscoveryListener {
        val port = MutableStateFlow<Int?>(null)
        private var name: String? = null

        fun start() = nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, this)
        fun stop() { runCatching { nsd.stopServiceDiscovery(this) } }

        override fun onServiceFound(s: NsdServiceInfo) { main.post { resolve(s, 20) } }
        override fun onServiceLost(s: NsdServiceInfo) { main.post { if (s.serviceName == name) { name = null; port.value = null } } }
        override fun onDiscoveryStarted(t: String) {}
        override fun onDiscoveryStopped(t: String) {}
        override fun onStartDiscoveryFailed(t: String, code: Int) { Log.w(KeyLink.TAG, "$type 찾기 실패 $code") }
        override fun onStopDiscoveryFailed(t: String, code: Int) {}

        @Suppress("DEPRECATION")   // 새 방식은 안드로이드 14부터라 11부터 되는 것을 씀
        private fun resolve(s: NsdServiceInfo, left: Int) {
            if (!open) return
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onServiceResolved(r: NsdServiceInfo) {
                    main.post { if (open && isMine(r)) { name = r.serviceName; port.value = r.port } }
                }
                override fun onResolveFailed(r: NsdServiceInfo, code: Int) {
                    // 안드로이드 13까지는 한 번에 하나만 돼서 겹치면 잠시 뒤 다시
                    if (code == NsdManager.FAILURE_ALREADY_ACTIVE && left > 0) main.postDelayed({ resolve(s, left - 1) }, 200)
                    else Log.w(KeyLink.TAG, "$type 주소 확인 실패 $code")
                }
            })
        }
    }

    /** 같은 와이파이의 다른 기기가 알린 것은 버림 */
    @Suppress("DEPRECATION")
    private fun isMine(s: NsdServiceInfo) = runCatching { s.host != null && NetworkInterface.getByInetAddress(s.host) != null }.getOrDefault(false)
}
