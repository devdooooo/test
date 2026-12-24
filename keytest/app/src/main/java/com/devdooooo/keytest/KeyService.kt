package com.devdooooo.keytest

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.flyfishxu.kadb.mdns.KadbMdnsAndroid
import com.flyfishxu.kadb.mdns.MdnsEndpoint
import com.flyfishxu.kadb.mdns.MdnsServiceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.NetworkInterface

/** 페어링 코드 받기(알림), 연결, 게임 위에 뜨는 시험 바 */
class KeyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var link: KeyLink
    private lateinit var mdns: KadbMdnsAndroid
    private var multicast: WifiManager.MulticastLock? = null
    private var bar: LinearLayout? = null
    private var barText: TextView? = null
    private var busy = false
    private var pairing = false

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "키 시험", NotificationManager.IMPORTANCE_HIGH))
        link = KeyLink(this) { scope.launch { say("연결이 끊겼어요. 앱에서 [연결]을 눌러 주세요") } }
        multicast = getSystemService(WifiManager::class.java).createMulticastLock("keytest").apply { setReferenceCounted(false); acquire() }
        mdns = KadbMdnsAndroid(this)
        mdns.start()
        scope.launch {
            mdns.state.collect { if (pairing) foreground() }   // 코드 화면이 열리면 알림에 입력 칸이 생김
        }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        foreground()
        when (i?.action) {
            PAIR -> { pairing = true; say("[페어링 코드로 기기 페어링]을 열면 알림에 입력 칸이 생겨요") }
            CODE -> RemoteInput.getResultsFromIntent(i)?.getCharSequence(CODE_KEY)?.let { pair(it.filter(Char::isDigit).toString()) }
            CONNECT -> connect()
            BAR -> showBar()
            STOP -> stopSelf()
            null -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        hideBar(); mdns.close(); multicast?.release(); link.closeNow(); scope.cancel()
        status.value = "꺼짐"
        super.onDestroy()
    }

    /** 같은 와이파이의 다른 기기가 아니라 이 기기가 알린 것만 */
    private fun mine(e: MdnsEndpoint) = runCatching {
        val host = e.host.substringBefore('%')
        NetworkInterface.getNetworkInterfaces().asSequence().flatMap { it.inetAddresses.asSequence() }
            .any { it.hostAddress?.substringBefore('%') == host }
    }.getOrDefault(false)

    private fun pairPort() = mdns.state.value.pairDevices.firstOrNull(::mine)?.port

    private fun pair(code: String) {
        if (busy) return
        val port = pairPort()
        if (code.length != 6 || port == null) { say(if (port == null) "코드 화면이 닫혔어요. 다시 열어 주세요" else "코드는 숫자 6자리예요"); return }
        run("페어링 중…", "페어링 실패") {
            link.pair(port, code)
            pairing = false
            connectNow()
        }
    }

    private fun connect() { if (!busy) run("연결 중…", "연결 실패") { connectNow() } }

    private suspend fun connectNow() {
        say("연결 중…")
        // 무선 디버깅은 켤 때마다 포트가 바뀌어 매번 찾음
        val e = withTimeoutOrNull(10_000) {
            mdns.state.first { s -> s.connectDevices.any { it.serviceType == MdnsServiceType.TLS_CONNECT && mine(it) } }
                .connectDevices.first { it.serviceType == MdnsServiceType.TLS_CONNECT && mine(it) }
        } ?: throw IllegalStateException("[무선 디버깅]이 켜져 있는지 봐 주세요")
        link.connect(e.port)
        say("연결됨")
        if (Settings.canDrawOverlays(this)) showBar()
    }

    private fun run(start: String, fail: String, block: suspend () -> Unit) {
        busy = true; say(start)
        scope.launch {
            try { block() }
            catch (e: CancellationException) { if (e is kotlinx.coroutines.TimeoutCancellationException) say("$fail: 시간 초과") else throw e }
            catch (e: Exception) { Log.w(KeyLink.TAG, fail, e); say("$fail: ${e.message ?: e.javaClass.simpleName}") }
            finally { busy = false; foreground() }
        }
    }

    private fun say(s: String) { Log.i(KeyLink.TAG, s); status.value = s; barText?.text = s; foreground() }

    // ---------- 알림 ----------
    private fun foreground() {
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_key).setContentTitle("두두 키 시험")
            .setContentText(status.value).setOnlyAlertOnce(!(pairing && pairPort() != null)).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (pairing && pairPort() != null && !busy) {
            n.setContentText("화면에 보이는 숫자 6자리를 여기에 적어 주세요")
            // 입력한 글자를 시스템이 넣어 줘야 해서 MUTABLE. 우리 서비스로만 가게 지정돼 있음
            val pi = PendingIntent.getService(this, 1, Intent(this, KeyService::class.java).setAction(CODE), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            n.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_key), "코드 입력", pi)
                .addRemoteInput(RemoteInput.Builder(CODE_KEY).setLabel("숫자 6자리").build()).build())
        }
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n.build())
    }

    // ---------- 시험 바 ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun showBar() {
        if (bar != null) return
        if (!Settings.canDrawOverlays(this)) { say("[다른 앱 위에 표시]를 켜 주세요"); return }
        val wm = getSystemService(WindowManager::class.java)
        // 포커스를 갖지 않아야 키가 바가 아니라 아래의 게임으로 감
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = dp(60); y = dp(40) }
        fun box(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(8).toFloat() }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = box(0xE6202430.toInt()); setPadding(dp(6), dp(4), dp(6), dp(6)) }
        fun button(t: String, w: Int, tap: () -> Unit) = TextView(this).apply {
            text = t; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; background = box(0xFF3949AB.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(w), dp(40)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            setOnClickListener { tap() }
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        barText = TextView(this).apply { text = status.value; textSize = 13f; setTextColor(Color.WHITE); setPadding(dp(6), dp(6), dp(6), dp(6)); maxWidth = dp(260) }
        head.addView(barText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(button("닫기", 52) { hideBar() })
        root.addView(head)
        for (part in Keys.entries.chunked(7)) root.addView(LinearLayout(this).apply {
            for (k in part) addView(button(k.label, if (k.alt) 60 else 46) { press(k) })
        })
        var dx = 0f; var dy = 0f
        barText!!.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { dx = lp.x - e.rawX; dy = lp.y - e.rawY }
            else if (e.action == MotionEvent.ACTION_MOVE) { lp.x = (e.rawX + dx).toInt(); lp.y = (e.rawY + dy).toInt(); wm.updateViewLayout(root, lp) }
            true
        }
        wm.addView(root, lp); bar = root
    }

    private fun hideBar() { bar?.let { getSystemService(WindowManager::class.java).removeView(it) }; bar = null; barText = null }

    private fun press(k: Keys) {
        scope.launch {
            try { val ms = link.send(k); say("${k.label} 보냄 · ${ms}ms") }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { say("${k.label} 못 보냄: ${e.message}") }
        }
    }

    companion object {
        val status = MutableStateFlow("꺼짐")
        const val PAIR = "pair"; const val CONNECT = "connect"; const val BAR = "bar"; const val STOP = "stop"
        private const val CODE = "code"; private const val CODE_KEY = "code"; private const val CH = "keytest"
        fun start(c: Context, action: String) { c.startForegroundService(Intent(c, KeyService::class.java).setAction(action)) }
    }
}
