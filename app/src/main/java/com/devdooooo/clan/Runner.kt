package com.devdooooo.clan

import java.util.UUID

/** 시작부터 정지까지 도는 순서: 교환 → 알림 → 후원 기록. 한 번에 하나씩이라 교환 중에는 알림이 기다림 */
class Runner(private val svc: TapService) {
    private val st = Store(svc)
    private val server = Server(svc)
    private val gives = GiveReader()
    private var thread: Thread? = null
    @Volatile var status = ""; private set
    val running get() = thread != null

    /** 화면 읽기가 필요한 기능이 켜져 있는지 */
    fun needsScreen() = st.giveOn || (TradeScreen.READY && (st.paying || st.kaogaOn))
    fun anyOn() = st.giveOn || st.kaogaOn || st.paying || (st.alertsOn && st.alerts.any { it.on })

    fun start() {
        if (thread != null) return
        thread = Thread({ loop() }, "clan-run").apply { isDaemon = true; start() }
    }

    fun stop() { val t = thread; thread = null; t?.interrupt() }

    private fun set(s: String) { if (status != s) { status = s; svc.h.post { svc.refresh() } } }

    private fun loop() {
        val me = Thread.currentThread()
        try {
            settle()
            gives.reset()
            val trade = TradeScreen.ui(svc)?.let { ui ->
                TradeFlow(ui, server, st, { st.words() }, ::say, { n, f, r, x -> Outbox.log(svc, n, f, r, x) },
                    { UUID.randomUUID().toString() }, { System.currentTimeMillis() }, { Thread.sleep(it) })
            }
            val t0 = System.currentTimeMillis()
            var checkedAt = android.os.SystemClock.elapsedRealtime(); var flushAt = 0L; var seq = -1L
            while (thread === me) {
                Thread.sleep(500)
                val e = android.os.SystemClock.elapsedRealtime()
                if (e - flushAt > 15_000) { flushAt = e; Outbox.flush(svc) }
                // 30분마다 인증 다시 확인 (차단·만료되면 멈춤)
                if (e - checkedAt > 30 * 60_000) {
                    checkedAt = e
                    if (server.check() == null && !st.allowed) { svc.h.post { svc.stop("인증 ${st.state}"); svc.hideBar() }; return }
                }
                if (!svc.inGame()) { set("퍼플 화면을 기다리는 중"); continue }
                set("동작 중")
                if (trade != null && (st.paying || st.kaogaOn) && trade.step()) continue
                alerts(t0)
                if (st.giveOn && CaptureService.seq != seq) { seq = CaptureService.seq; give() }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (thread === me) svc.h.post { svc.stop("오류 ${e.javaClass.simpleName}") }
        }
    }

    /** 지난번에 앱이 꺼져 끝나지 않은 지급 정리. 확인을 누른 뒤였으면 확인필요 */
    private fun settle() {
        val j = st.unfinished() ?: return
        server.finish(j.optString("id"), j.optString("name"), j.optString("kind"), if (j.optBoolean("armed")) "check" else "cancel", "앱이 꺼짐")
        st.clear()
    }

    private fun alerts(t0: Long) {
        if (!st.alertsOn) return
        for (a in st.alerts) {
            val now = System.currentTimeMillis()
            if (!AlertClock.due(a, now, t0, st.sentAt(a.id))) continue
            st.setSent(a.id, now)
            val ok = say(a.message()) || run { Thread.sleep(3000); say(a.message()) }
            Outbox.log(svc, "", "알림", if (ok) "보냄" else "실패", a.message())
        }
    }

    private fun give() {
        val m = Layout.of(Util.screenSize(svc))
        val b = CaptureService.crop(m.x(Layout.CHAT_L).toInt(), m.y(Layout.CHAT_T).toInt(), m.x(Layout.CHAT_R).toInt(), m.y(Layout.CHAT_B).toInt(), ChatRows.SCALE / m.s) ?: return
        val lines = try { Ocr.lines(b) } catch (e: InterruptedException) { throw e } catch (e: Exception) { return }
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val rows = lines.map { GiveReader.Row(it.text, ChatRows.system(px, b.width, ChatRows.at(it.y))) }
        // 사람이 똑같이 따라 친 글일 수 있으면 후원 탭에 넣지 않고 로그에만 남김
        for (g in gives.read(rows, st.giveList())) if (g.sure) Outbox.log(svc, "", "후원", "저장", g.text) else Outbox.log(svc, "", "후원 확인", "확인필요", g.text)
    }

    /** 채팅 입력줄을 눌러 글을 넣고 보냄. 보낸 것이 확인되면 true */
    private fun say(text: String): Boolean {
        if (!svc.inGame()) return false
        val m = Layout.of(Util.screenSize(svc))
        if (svc.field() == null) svc.tap(m.x(Layout.CHAT_X), m.y(Layout.CHAT_Y))
        if (!wait(4000) { svc.field() != null }) return false
        Thread.sleep(200)   // 입력칸이 열린 직후 넣으면 글자가 씹힘
        if (!svc.type(text)) { svc.back(); return false }
        if (!wait(2000) { svc.field()?.text?.toString()?.contains(text) == true }) { svc.back(); return false }
        svc.submit()
        if (wait(3000) { svc.field().let { it == null || it.text?.toString()?.contains(text) != true } }) { if (svc.field() != null) svc.back(); return true }
        svc.back()
        return false
    }

    private fun wait(ms: Long, ok: () -> Boolean): Boolean {
        val end = android.os.SystemClock.uptimeMillis() + ms
        while (!ok()) { if (android.os.SystemClock.uptimeMillis() > end) return false; Thread.sleep(100) }
        return true
    }
}
