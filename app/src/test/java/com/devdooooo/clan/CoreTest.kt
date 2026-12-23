package com.devdooooo.clan

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class CoreTest {
    private val pay = Decision("pay", "분배금", "26/12월 분배", "12월", 500000, "혈맹가람")
    private val words = Words("[이름]님 [몇월] 고생 많으셨습니다", "[이름]님 카오개 [개수]개 드렸어요", "[이름]님은 이미 받으셨습니다", "추가", "[이름]님은 대상자가 아닙니다")

    private inner class Fake(var d: Decision = pay) : TradeUi, Desk, Journal {
        val did = ArrayList<String>(); val said = ArrayList<String>(); val logs = ArrayList<String>()
        var names = arrayListOf<String?>("혈맹가람", "혈맹가람")
        var offers = arrayListOf<Offer?>(Offer("혈맹가람", 500000, "", 0), Offer("혈맹가람", 500000, "", 0))
        var end = TradeEnd.DONE; var reserved: Decision? = null; var boom = ""; var t = 0L
        private fun d(s: String) { did += s; if (boom == s) throw java.io.IOException(s); if (boom == "!$s") throw InterruptedException() }
        override fun requester() = names.removeFirstOrNull()
        override fun accept(): Boolean { d("accept"); return true }
        override fun decline() { did += "decline" }
        override fun putAdena(n: Long): Boolean { d("adena $n"); return true }
        override fun putKaoga(n: Long): Boolean { d("kaoga $n"); return true }
        override fun offer() = offers.removeFirstOrNull()
        override fun confirm() { d("confirm") }
        override fun result(): TradeEnd { d("result"); return end }
        override fun cancel() { did += "cancel" }
        override fun find(name: String): Decision { d("find"); return this.d }
        override fun reserve(id: String, name: String, d: Decision): Decision { d("reserve"); return reserved ?: d }
        override fun finish(id: String, name: String, kind: String, result: String, why: String) { did += "finish $result" }
        override fun put(id: String, name: String, kind: String) { did += "journal" }
        override fun armed() { did += "armed" }
        override fun clear() { did += "clear" }
        val flow = TradeFlow(this, this, this, { words }, { said += it }, { n, f, r, x -> logs += "$n|$f|$r|$x" }, { "id" }, { t }, {})
        fun run(): Fake { flow.step(); return this }
    }

    @Test fun 정상_지급() {
        val f = Fake().run()
        assertEquals(listOf("find", "journal", "reserve", "accept", "adena 500000", "armed", "confirm", "result", "finish done", "clear"), f.did)
        assertEquals(listOf("혈맹가람님 12월 고생 많으셨습니다"), f.said)
    }

    @Test fun 요청이_없으면_아무것도_안_함() { val f = Fake(); f.names.clear(); assertFalse(f.flow.step()); assertTrue(f.did.isEmpty()) }

    @Test fun 이름이_흔들리면_안_줌() {
        for (n in listOf(arrayListOf<String?>("혈맹가람", "혈맹가랑"), arrayListOf<String?>("", ""))) {
            val f = Fake().apply { names = n }.run(); assertEquals(listOf("decline"), f.did); assertTrue(f.said.isEmpty())
        }
    }

    @Test fun 확인_전에_값이_다르면_취소() {
        val bad = listOf(null, Offer("혈맹가랑", 500000, "", 0), Offer("혈맹가람", 50000, "", 0), Offer("혈맹가람", 500000, "카오개", 1))
        for (o in bad) for (at in 0..1) {
            val f = Fake().apply { offers[at] = o }.run()
            assertFalse("confirm" in f.did); assertTrue("cancel" in f.did && "finish cancel" in f.did); assertTrue(f.said.isEmpty())
        }
    }

    @Test fun 예약이_안_되면_안_줌() {
        for (r in listOf(Decision("unsure", why = "x"), pay.copy(n = 1), pay.copy(tab = "26/11월 분배"), pay.copy(kind = "카오개"))) {
            val f = Fake().apply { reserved = r }.run(); assertFalse("accept" in f.did); assertTrue("finish cancel" in f.did)
        }
        val f = Fake().apply { boom = "reserve" }.run(); assertFalse("accept" in f.did); assertTrue("finish cancel" in f.did)
    }

    @Test fun 확인_뒤에_모르면_확인필요() {
        assertTrue("finish check" in Fake().apply { end = TradeEnd.UNKNOWN }.run().did)
        for (b in listOf("confirm", "result")) Fake().apply { boom = b }.run().let { assertTrue("finish check" in it.did); assertFalse("finish cancel" in it.did); assertTrue(it.said.isEmpty()) }
        assertTrue("finish cancel" in Fake().apply { end = TradeEnd.CANCELED }.run().did)
    }

    @Test fun 정지하면_되돌리고_멈춤() {
        val a = Fake().apply { boom = "!adena 500000" }
        assertThrows(InterruptedException::class.java) { a.run() }; assertTrue("cancel" in a.did && "finish cancel" in a.did)
        val b = Fake().apply { boom = "!result" }
        assertThrows(InterruptedException::class.java) { b.run() }; assertTrue("finish check" in b.did)
    }

    @Test fun 카오개() {
        val d = Decision("pay", "카오개", "", "", 2, "혈맹가람")
        val f = Fake(d).apply { offers = arrayListOf(Offer("혈맹가람", 0, "카오스의 개", 2), null) }.run(); assertFalse("confirm" in f.did)
        val g = Fake(d).apply { offers = arrayListOf(Offer("혈맹가람", 0, "카오개", 2), Offer("혈맹가람", 0, "카오개", 2)) }.run()
        assertTrue("kaoga 2" in g.did && "finish done" in g.did); assertEquals("혈맹가람님 카오개 2개 드렸어요", g.said.single())
    }

    @Test fun 거절_메시지는_1분에_한_번() {
        val f = Fake(Decision("already", "분배금", month = "12월"))
        repeat(3) { f.names = arrayListOf("혈맹가람", "혈맹가람"); f.t = it * 30_000L; f.flow.step() }
        assertEquals(listOf("혈맹가람님은 이미 받으셨습니다 추가", "혈맹가람님은 이미 받으셨습니다 추가"), f.said)
        assertEquals(3, f.logs.size)
        assertEquals("혈맹가람님은 대상자가 아닙니다", Fake(Decision("none")).run().said.single())
        assertTrue(Fake(Decision("unsure", why = "x")).run().said.isEmpty())
        val off = Fake().apply { boom = "find" }.run(); assertEquals(listOf("find", "decline"), off.did)
    }

    private fun at(h: Int, m: Int, day: Int = 23) = Calendar.getInstance().apply { clear(); set(2026, 11, day, h, m, 0) }.timeInMillis

    @Test fun 알림_시각() {
        val d = Alert("a", true, "8시 보탐", true, 20, 30, 0)
        assertFalse(AlertClock.due(d, at(20, 29), 0, null)); assertTrue(AlertClock.due(d, at(20, 30), 0, null))
        assertFalse(AlertClock.due(d, at(20, 31), 0, at(20, 30))); assertFalse(AlertClock.due(d, at(20, 40), 0, null))
        assertTrue(AlertClock.due(d, at(20, 30, 24), 0, at(20, 30))); assertFalse(AlertClock.due(d.copy(on = false), at(20, 30), 0, null))
        val e = d.copy(daily = false, every = 60)
        assertFalse(AlertClock.due(e, at(10, 59), at(10, 0), null)); assertTrue(AlertClock.due(e, at(11, 0), at(10, 0), null))
        assertFalse(AlertClock.due(e, at(11, 30), at(10, 0), at(11, 0))); assertFalse(AlertClock.due(e, at(12, 0), at(11, 50), at(11, 0)))
        assertEquals("@8시 보탐", d.message()); assertEquals("@가", d.copy(text = " @@가").message()); assertEquals(100, d.copy(text = "가".repeat(200)).message().length)
    }

    @Test fun 후원_메시지() {
        val w = listOf("당신에게", "주었습니다"); val r = GiveReader()
        fun read(vararg s: String) = r.read(s.map { GiveReader.Row(it, true) }, w).map { assertTrue(it.sure); it.text }
        val g1 = "혈맹가람이 당신에게 아데나 (1000)를 주었습니다."; val g2 = g1.replace("1000", "2000")
        assertTrue(read("a", g1).isEmpty())                       // 켜기 전 기록
        assertTrue(read("a", g1).isEmpty())
        assertEquals(listOf(g2), read(g1, g2))
        assertEquals(listOf(g2), read(g2, g2))                    // 같은 사람이 같은 금액을 또 줌
        assertTrue(read(g2.replace("혈맹", "헐맹"), g2).isEmpty())  // 한 글자 다르게 읽음
        assertEquals(listOf("긴이름이 당신에게 물건을 주었습니다."), read(g2, "긴이름이 당신에게", "물건을 주었습니다."))
        assertTrue(read("긴이름이 당신에게", "물건을 주었습니다.", "잡담").isEmpty())
        assertTrue(read().isEmpty())
        // 사람이 똑같이 따라 친 글은 확실하지 않은 것으로
        val fake = r.read(listOf(GiveReader.Row("잡담", false), GiveReader.Row("나래: $g1", false)), w)
        assertEquals(listOf(false), fake.map { it.sure })
    }

    @Test fun 채팅_글자색() {
        val w = 1652; val h = 232
        // 기준 화면의 네 줄에 글자 대신 점을 찍음: 연노랑, 흰색, 초록, 빈 줄
        val colors = listOf(0xBFBCA6, 0xC3C0C3, 0xACB8A7, 0x202020)
        val px = IntArray(w * h) { 0xFF101010.toInt() }
        for (row in 0..3) for (y in 0 until 40) for (x in 0 until 600) if ((x / 4 + y / 4) % 2 == 0) px[(20 + row * 54 + y) * w + 10 + x] = 0xFF000000.toInt() or colors[row]
        assertEquals(listOf(true, false, false, false), (0..3).map { ChatRows.system(px, w, it) })
        assertEquals(listOf(0, 1, 2, 3), listOf(41, 95, 149, 205).map { ChatRows.at(it) })
    }

    /** 구글처럼 POST 에 다른 주소로 답하고, 그 주소를 GET 하면 결과를 주는 서버 */
    private fun fake(vararg answers: String, f: (Int, List<String>) -> Unit) {
        val got = java.util.Collections.synchronizedList(ArrayList<String>())
        java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress()).use { ss ->
            kotlin.concurrent.thread(isDaemon = true) {
                for (a in answers) runCatching {
                    ss.accept().use { c ->
                        val r = c.getInputStream().bufferedReader(); val first = r.readLine(); var n = 0
                        while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; if (l.lowercase().startsWith("content-length:")) n = l.substringAfter(":").trim().toInt() }
                        got += first + " " + String(CharArray(n).also { b -> var i = 0; while (i < n) i += r.read(b, i, n - i) })
                        c.getOutputStream().write(a.toByteArray())
                    }
                }
            }
            f(ss.localPort, got)
        }
    }
    private val moved = "HTTP/1.1 302 Found\r\nLocation: /result?x=1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"

    @Test fun 서버_답을_따라가_받음() = fake(moved, "HTTP/1.1 200 OK\r\nContent-Length: 11\r\nConnection: close\r\n\r\n{\"ok\":true}") { port, got ->
        assertEquals("{\"ok\":true}", Http.post(java.net.URL("http://127.0.0.1:$port/exec"), "{\"a\":1}") { it.host == "127.0.0.1" })
        assertEquals(listOf("POST /exec HTTP/1.1 {\"a\":1}", "GET /result?x=1 HTTP/1.1 "), got)
    }

    @Test fun 로그인_화면으로_넘기면_이유를_알림() = fake(moved) { port, _ ->
        val e = runCatching { Http.post(java.net.URL("http://127.0.0.1:$port/exec"), "{}") { false } }.exceptionOrNull()
        assertTrue(e?.message.orEmpty(), "모든 사용자" in e?.message.orEmpty())
    }

    @Test fun 문구의_이름표() {
        val d = Decision("pay", Decision.PAY, "", "12월", 1050000)
        assertEquals("[가]람님 12월 1,050,000", fill("[이름]님  [몇월] [금액]", "[가]람", d)); assertEquals("[금액]님", fill("[이름]님", "[금액]", d))
        for (w in Word.values()) for (s in w.samples) assertTrue(s, s.length <= Alert.MAX && Tag.split(s).mapNotNull { it.second }.all { it in w.tags } && !Regex("[\\[\\]{}]").containsMatchIn(Tag.split(s).filter { it.second == null }.joinToString("") { it.first }))
    }
}
