package com.devdooooo.hunt

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [키보드로 누르기] (Doo 12/25): 퍼플 버튼을 터치하지 않고 F1~F12·Alt+G 를 키보드 입력으로 보냄.
 * 앱은 다른 앱에 키를 보낼 수 없어서, 기기의 [무선 디버깅](안드로이드 11+)에 스스로 연결해 [KeyServer] 를 띄움.
 * 연결은 사냥하는 동안만 두고, 끊기면 부른 쪽(Hunter)이 예전처럼 퍼플 버튼을 터치함. 메인 스레드에서만 부름.
 */
@SuppressLint("StaticFieldLeak")   // applicationContext 만 가짐
object Keyboard {
    val supported get() = Build.VERSION.SDK_INT >= 30

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** 시험에서 바꿔 끼움 */
    internal var sender: KeySender? = null
    private var app: Context? = null
    private var retry: Job? = null
    /** 사냥 중이라 연결을 지켜야 함 */
    private var held = false

    val connected get() = sender?.connected == true
    fun canSend(k: Key) = k.name in KeyServer.CODES

    private fun link(ctx: Context): KeyLink? {
        if (!supported) return null
        app = ctx.applicationContext
        return (sender ?: KeyLink(ctx.applicationContext) { scope.launch { lost() } }.also { sender = it }) as? KeyLink
    }

    /** 사냥 시작: 연결하고, 안 되면 사냥하는 동안 뒤에서 다시 시도. 이미 지키는 중이면 바로 돌아옴 */
    suspend fun hold(ctx: Context): Boolean {
        if (connected || held) { held = true; return connected }
        held = true
        val why = connect(ctx)
        if (why != null) { DLog.i("  키보드 연결 안 됨: $why"); again() }
        return why == null
    }

    /** 사냥 끝: 큰 권한을 쓰는 연결이라 남겨 두지 않음 */
    fun release() { held = false; retry?.cancel(); retry = null; sender?.close() }

    private fun lost() { if (held) { DLog.i("  키보드 연결 끊김 → 퍼플 버튼을 누르며 다시 연결"); again() } }

    private fun again() {
        if (retry?.isActive == true) return
        retry = scope.launch {
            for (wait in generateSequence(5_000L) { (it * 3).coerceAtMost(60_000) }) {
                delay(wait)
                val c = app ?: return@launch
                if (!held) return@launch
                if (connected || connect(c) == null) { DLog.i("  키보드 다시 연결됨"); return@launch }
            }
        }
    }

    /** 연결. 됐으면 null, 아니면 이유 */
    suspend fun connect(ctx: Context): String? {
        val l = link(ctx) ?: return if (connected) null else "안드로이드 11부터 쓸 수 있어요"
        if (l.connected) return null
        val ports = DebugPorts(ctx.applicationContext)
        return try {
            ports.start()
            // 무선 디버깅은 켤 때마다 포트가 바뀌어 매번 찾음
            val port = withTimeoutOrNull(5000) { ports.connect.filterNotNull().first() } ?: return "[무선 디버깅]이 꺼져 있어요"
            l.connect(port)
            null
        } catch (e: TimeoutCancellationException) { "시간이 초과됐어요" }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { DLog.i("  키보드: $e"); "연결하지 못했어요. 처음이면 1번부터 해 주세요" }
        finally { ports.close() }
    }

    /** 키를 [times]번 누름 */
    suspend fun send(k: Key, times: Int = 1): Sent {
        val s = sender ?: return Sent.NO
        for (n in 1..times) {
            if (n > 1) delay(60)
            val r = s.send(k)
            if (r != Sent.OK) return if (n > 1) Sent.MAYBE else r
        }
        return Sent.OK
    }

    // ---------- 처음 한 번: 페어링 ----------
    // 코드 화면을 벗어나면 코드가 사라지므로, 알림의 입력 칸으로 받음 (Shizuku 와 같은 방식)
    private const val CH = "keyboard_pair"
    private const val NOTI = 71
    private const val CODE = "code"
    private var pairing: Job? = null

    /** 알림에서 6자리를 받아 페어링하고 연결해 봄. 결과는 [say] 로 */
    fun pair(ctx: Context, say: (String) -> Unit) {
        val l = link(ctx) ?: return say("안드로이드 11부터 쓸 수 있어요")
        val c = ctx.applicationContext
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "키보드 연결", NotificationManager.IMPORTANCE_HIGH))
        pairing?.cancel()
        pairing = scope.launch {
            val action = "${c.packageName}.PAIR_CODE"
            val ports = DebugPorts(c)
            fun note(text: String, input: Boolean) {
                val b = Notification.Builder(c, CH).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("키보드 연결").setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                // 적은 글자를 시스템이 넣어 줘야 해서 MUTABLE. 우리 앱으로만 가게 지정함
                if (input) b.addAction(Notification.Action.Builder(Icon.createWithResource(c, R.mipmap.ic_launcher), "코드 입력",
                    PendingIntent.getBroadcast(c, 0, Intent(action).setPackage(c.packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    .addRemoteInput(RemoteInput.Builder(CODE).setLabel("숫자 6자리").build()).build())
                nm.notify(NOTI, b.build())
            }
            val rx = object : BroadcastReceiver() {
                private var busy = false
                override fun onReceive(x: Context, i: Intent) {
                    val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence(CODE)?.filter(Char::isDigit)?.toString() ?: return
                    val port = ports.pair.value
                    if (busy) return
                    if (port == null) { note("코드 화면이 닫혔어요. 다시 열어 주세요.", false); return }
                    if (code.length != 6) { note("숫자 6자리를 적어 주세요.", true); return }
                    busy = true
                    this@launch.launch {
                        val why = try { l.pair(port, code); connect(c) }
                            catch (e: TimeoutCancellationException) { "시간이 초과됐어요" }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { DLog.i("  키보드 페어링 실패: $e"); "코드가 맞지 않아요. 새 코드로 다시 해 주세요" }
                        if (!held) release()
                        busy = false
                        note(if (why == null) "✓ 연결됐어요. 앱으로 돌아가 주세요." else "✗ $why", false)
                        say(why ?: OK_TEXT)
                        if (why == null) pairing?.cancel()
                    }
                }
            }
            ContextCompat.registerReceiver(c, rx, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            try {
                ports.start()
                withTimeoutOrNull(5 * 60_000L) { ports.pair.collect { if (it != null) note("화면에 보이는 숫자 6자리를 적고 [전송]을 눌러 주세요.", true) } }
                nm.cancel(NOTI); say("시간이 지나 멈췄어요. 1번부터 다시 해 주세요")
            } finally { ports.close(); runCatching { c.unregisterReceiver(rx) } }
        }
    }

    /** 설정 화면의 [연결 확인]. 사냥 중이 아니면 확인만 하고 끊음 */
    fun check(ctx: Context, say: (String) -> Unit) {
        scope.launch { val why = connect(ctx); if (!held) release(); say(why ?: OK_TEXT) }
    }

    private const val OK_TEXT = "✓ 연결돼요. 사냥을 시작하면 키보드로 눌러요"
}
