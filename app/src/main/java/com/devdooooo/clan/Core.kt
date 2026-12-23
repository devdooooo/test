package com.devdooooo.clan

import java.util.Calendar

// 폰 없이 시험할 수 있는 규칙만 모아 둔 파일 (안드로이드 코드를 부르지 않음)

/** 서버가 정한 '이 사람에게 무엇을 줄지'. type: pay / already / none / unsure */
data class Decision(
    val type: String, val kind: String = "", val tab: String = "", val month: String = "",
    val n: Long = 0, val name: String = "", val why: String = ""
) {
    fun text() = when (type) {
        "pay" -> if (kind == PAY) "$month 분배금 ${money(n)} 아데나" else "카오개 ${n}개"
        "already" -> if (kind == PAY) "이미 받음 · $month 분배금" else "이미 받음 · 카오개"
        "none" -> "대상이 아님"
        else -> "지급 안 함 · $why"
    }
    companion object { const val PAY = "분배금"; const val KAOGA = "카오개" }
}

/** 시트 서버. 인터넷이 안 되면 예외를 던짐 → 지급하지 않음 */
interface Desk {
    fun find(name: String): Decision
    /** 주기 직전에 '지급중'으로 적음 */
    fun reserve(id: String, name: String, d: Decision): Decision
    /** result: done / cancel / check. 인터넷이 끊겨도 모아 뒀다가 꼭 보냄 (예외 없음) */
    fun finish(id: String, name: String, kind: String, result: String, why: String)
}

/** 교환 창에서 읽은 것 */
data class Offer(val partner: String, val adena: Long, val item: String, val count: Long)

enum class TradeEnd { DONE, CANCELED, UNKNOWN }

/** 게임 교환 화면. 실제 화면 자료를 받은 뒤 [TradeScreen] 에서 채움 */
interface TradeUi {
    /** 교환을 건 사람 이름. 요청이 없으면 null, 있는데 못 읽으면 "" */
    fun requester(): String?
    fun accept(): Boolean
    fun decline()
    fun putAdena(n: Long): Boolean
    fun putKaoga(n: Long): Boolean
    /** 교환 창에 올라간 내 것과 상대 이름. 못 읽으면 null */
    fun offer(): Offer?
    /** 확인을 끝까지 누름. 누르기 시작한 뒤에는 되돌릴 수 없는 것으로 봄 */
    fun confirm()
    fun result(): TradeEnd
    fun cancel()
}

/** 아직 끝나지 않은 지급. 앱이 꺼져도 남아서 다음에 켤 때 정리함 */
interface Journal {
    fun put(id: String, name: String, kind: String)
    /** 확인을 누르기 직전 */
    fun armed()
    fun clear()
}

/** 메시지 틀. 서버에 혈맹별로 저장됨 */
class Words(
    val paid: String, val kaoga: String, val already: String, val extra: String,
    /** 비어 있으면 대상이 아닌 사람에게 답하지 않음 */
    val none: String
)

/** 문구 안에서 자동으로 바뀌는 자리. token 은 저장할 때만 쓰고 화면에는 색깔 이름표로 보임 */
enum class Tag(val label: String, val token: String, val sample: String) {
    NAME("이름", "[이름]", "홍길동"), MONTH("몇 월", "[몇월]", "12월"), ADENA("금액", "[금액]", "1,050,000"), COUNT("개수", "[개수]", "2");
    companion object {
        private val any = Regex(values().joinToString("|") { Regex.escape(it.token) })
        /** 글을 보통 글과 이름표로 나눔 */
        fun split(s: String): List<Pair<String, Tag?>> {
            val out = ArrayList<Pair<String, Tag?>>(); var at = 0
            for (m in any.findAll(s)) {
                if (m.range.first > at) out += s.substring(at, m.range.first) to null
                out += m.value to values().first { it.token == m.value }; at = m.range.last + 1
            }
            if (at < s.length) out += s.substring(at) to null
            return out
        }
    }
}

/** 앱에서 고칠 수 있는 문구. samples 의 첫째가 기본, empty = 비었을 때 보여 줄 말 */
enum class Word(val key: String, val label: String, val tags: List<Tag>, val empty: String, val samples: List<String>) {
    PAID("paid", "분배금을 준 뒤", listOf(Tag.NAME, Tag.MONTH, Tag.ADENA), "아무 말도 하지 않아요",
        listOf("[이름]님 [몇월] 고생 많으셨습니다", "[이름]님 [몇월] 분배금 [금액] 아데나 드렸습니다", "[이름]님 [몇월] 분배금 지급했습니다. 감사합니다")),
    KAOGA("kaoga", "카오개를 준 뒤", listOf(Tag.NAME, Tag.COUNT), "아무 말도 하지 않아요",
        listOf("[이름]님 카오개 [개수]개 드렸습니다", "[이름]님 카오개 [개수]개 받으세요. 감사합니다", "[이름]님 카오개 지급했습니다")),
    ALREADY("already", "이미 받은 사람에게", listOf(Tag.NAME, Tag.MONTH), "아무 말도 하지 않아요",
        listOf("[이름]님은 이미 분배금을 받으셨습니다", "[이름]님 [몇월] 분배금은 이미 드렸습니다", "[이름]님은 지급이 끝났습니다")),
    EXTRA("extra", "이미 받은 사람에게 덧붙일 말", listOf(Tag.NAME), "덧붙이지 않아요", listOf("", "궁금한 점은 군주에게 물어봐 주세요", "다음 분배 때 뵙겠습니다")),
    NONE("none", "대상이 아닌 사람에게", listOf(Tag.NAME), "답하지 않아요", listOf("", "[이름]님은 이번 지급 대상이 아닙니다", "[이름]님은 명단에 없습니다. 군주에게 물어봐 주세요"))
}

/** 이름표를 실제 값으로 채우기 */
fun fill(t: String, name: String, d: Decision) = Tag.split(t).joinToString("") { (s, tag) ->
    when (tag) { Tag.NAME -> name; Tag.MONTH -> d.month; Tag.ADENA -> money(d.n); Tag.COUNT -> d.n.toString(); null -> s }
}.replace(Regex("\\s+"), " ").trim()

fun money(n: Long): String = String.format(java.util.Locale.US, "%,d", n)
fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC).filterNot { it.isWhitespace() }.lowercase()

/**
 * 공통 교환 순서. 분배금과 카오개가 같이 씀.
 * 이름을 두 번 읽어 같을 때만 → 시트 확인 → '지급중' 기록 → 넣기 → 다시 읽어 확인 → 확인 누름 → 결과 기록 → 메시지.
 * 확인을 누르기 전에 하나라도 다르면 취소, 누른 뒤 결과를 모르면 '확인필요'로 남기고 다시 주지 않음.
 */
class TradeFlow(
    private val ui: TradeUi, private val desk: Desk, private val journal: Journal,
    private val words: () -> Words, private val say: (String) -> Unit,
    private val log: (name: String, func: String, result: String, text: String) -> Unit,
    private val newId: () -> String, private val now: () -> Long, private val pause: (Long) -> Unit
) {
    private val repliedAt = HashMap<String, Long>()

    /** 교환 요청을 하나 처리. 요청이 없으면 false */
    fun step(): Boolean {
        val first = ui.requester() ?: return false
        pause(300)
        val name = ui.requester() ?: return true   // 상대가 바로 취소함
        if (name.isBlank() || norm(name) != norm(first)) { ui.decline(); log("", "교환", "취소", "이름을 못 읽음"); return true }

        val d = try { desk.find(name) } catch (e: InterruptedException) { ui.decline(); throw e } catch (e: Exception) {
            ui.decline(); log(name, "교환", "취소", "시트에 연결 안 됨"); return true
        }
        if (d.type != "pay") { ui.decline(); refuse(name, d); return true }
        pay(name, d)
        return true
    }

    private fun refuse(name: String, d: Decision) {
        log(name, d.kind.ifEmpty { "교환" }, "취소", d.text())
        val w = words()
        val msg = when (d.type) {
            "already" -> listOf(fill(w.already, name, d), fill(w.extra, name, d)).filter { it.isNotEmpty() }.joinToString(" ")
            "none" -> fill(w.none, name, d)
            else -> ""
        }
        // 같은 사람이 계속 걸어도 1분에 한 번만 답함
        val t = now()
        if (msg.isEmpty() || t - (repliedAt[norm(name)] ?: Long.MIN_VALUE / 2) < 60_000) return
        repliedAt[norm(name)] = t
        say(msg)
    }

    private fun pay(name: String, d: Decision) {
        val id = newId()
        var pressed = false
        journal.put(id, name, d.kind)
        fun giveUp(why: String) {
            ui.cancel()
            desk.finish(id, name, d.kind, "cancel", why)
            journal.clear()
        }
        try {
            val r = desk.reserve(id, name, d)
            if (r.type != "pay" || r.kind != d.kind || r.n != d.n || r.tab != d.tab || r.n <= 0) {
                ui.decline(); desk.finish(id, name, d.kind, "cancel", r.why.ifEmpty { "시트 값이 바뀜" }); journal.clear(); return
            }
            if (!ui.accept()) return giveUp("교환 창이 안 열림")
            val put = if (d.kind == Decision.PAY) ui.putAdena(d.n) else ui.putKaoga(d.n)
            if (!put) return giveUp("넣지 못함")
            // 0.3초 사이를 두고 두 번 읽어 이름과 값이 모두 맞을 때만
            if (!matches(name, d, ui.offer())) return giveUp("이름이나 값이 다름")
            pause(300)
            if (!matches(name, d, ui.offer())) return giveUp("이름이나 값이 다름")
            journal.armed()
            pressed = true
            ui.confirm()
            when (ui.result()) {
                TradeEnd.DONE -> desk.finish(id, name, d.kind, "done", "")
                TradeEnd.CANCELED -> { desk.finish(id, name, d.kind, "cancel", "상대가 취소함"); journal.clear(); return }
                TradeEnd.UNKNOWN -> { desk.finish(id, name, d.kind, "check", "결과를 못 읽음"); journal.clear(); return }
            }
            journal.clear()
        } catch (e: Exception) {
            if (pressed) { desk.finish(id, name, d.kind, "check", "확인 뒤 멈춤"); journal.clear() }
            else giveUp(if (e is InterruptedException) "정지함" else "오류")
            if (e is InterruptedException) throw e
            return
        }
        fill(if (d.kind == Decision.PAY) words().paid else words().kaoga, name, d).let { if (it.isNotEmpty()) say(it) }
    }

    private fun matches(name: String, d: Decision, o: Offer?): Boolean {
        if (o == null || norm(o.partner) != norm(name)) return false
        return if (d.kind == Decision.PAY) o.adena == d.n && o.count == 0L
        else o.adena == 0L && o.count == d.n && norm(o.item).contains(norm(Decision.KAOGA))
    }
}

/** 혈맹 알림 하나. daily = 매일 [hour]:[min], 아니면 [every]분마다 */
data class Alert(val id: String, val on: Boolean, val text: String, val daily: Boolean, val hour: Int, val min: Int, val every: Int) {
    fun whenText() = if (daily) "매일 %02d:%02d".format(hour, min) else "${every}분마다"
    /** 맨 앞 @ 는 늘 하나 */
    fun message() = "@" + text.trim().trimStart('@').replace(Regex("\\s+"), " ").take(MAX)
    companion object { const val MAX = 99 }
}

/** 보낼 때가 된 알림 고르기. last = 알림별 마지막으로 보낸 시각 */
object AlertClock {
    /** 매일 알림은 그 시각부터 이만큼까지만 (늦게 켠 앱이 한참 지난 알림을 보내지 않게) */
    const val LATE_MS = 10 * 60_000L

    fun due(a: Alert, now: Long, startedAt: Long, last: Long?): Boolean {
        if (!a.on || a.text.isBlank()) return false
        if (!a.daily) return a.every > 0 && now - maxOf(startedAt, last ?: 0L) >= a.every * 60_000L
        val at = Calendar.getInstance().apply {
            timeInMillis = now; set(Calendar.HOUR_OF_DAY, a.hour); set(Calendar.MINUTE, a.min); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return now - at in 0 until LATE_MS && (last == null || last < at)
    }
}

/** 채팅창에서 새로 올라온 후원 메시지만 골라냄 (새 줄은 아래에 생기고 위로 밀림) */
class GiveReader {
    /** [system] = 게임이 띄운 글(연노랑). 사람이 친 글은 흰색·초록색 */
    class Row(val text: String, val system: Boolean)
    class Give(val text: String, val sure: Boolean)

    private var prev: List<String>? = null

    fun reset() { prev = null }

    /** [lines] = 지금 보이는 채팅 줄. 처음 본 화면은 예전 기록이므로 저장하지 않음 */
    fun read(lines: List<Row>, words: List<String>): List<Give> {
        val rows = lines.filter { it.text.isNotBlank() }
        val cur = rows.map { it.text.trim() }
        if (cur.isEmpty()) return emptyList()
        val old = prev
        prev = cur
        if (old == null || words.isEmpty()) return emptyList()
        val from = overlap(old, cur)
        val out = ArrayList<Give>()
        var i = 0
        while (i < cur.size) {
            val one = cur[i]
            val two = if (i + 1 < cur.size) one + " " + cur[i + 1] else null
            if (hit(one, words)) { if (i >= from) out += Give(one, rows[i].system) }
            // 길어서 두 줄로 나뉜 메시지. 뒷줄이 새로 보이면 새 것
            else if (two != null && !hit(cur[i + 1], words) && hit(two, words)) { if (i + 1 >= from) out += Give(two, rows[i].system && rows[i + 1].system); i++ }
            i++
        }
        return out
    }

    private fun hit(s: String, words: List<String>) = norm(s).let { n -> words.all { n.contains(norm(it)) } }

    /** 앞 화면의 끝과 지금 화면의 처음이 겹치는 줄 수 */
    private fun overlap(a: List<String>, b: List<String>): Int {
        for (k in minOf(a.size, b.size) downTo 1) {
            if ((0 until k).all { same(a[a.size - k + it], b[it]) }) return k
        }
        return 0
    }

    /** 같은 줄도 읽을 때마다 한두 글자가 다를 수 있음. 숫자가 다르면 다른 줄 */
    private fun same(a: String, b: String): Boolean {
        val x = norm(a); val y = norm(b)
        if (x == y) return true
        if (x.filter { it.isDigit() } != y.filter { it.isDigit() }) return false
        return distance(x, y) <= maxOf(x.length, y.length) / 6
    }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1); next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }
}

/** 채팅창 네 줄의 글자색 보기. 그림은 채팅 영역을 기준 화면의 [SCALE]배로 자른 것 */
object ChatRows {
    const val SCALE = 2
    private const val TOP = 7; private const val H = 27; private const val COUNT = 4   // 채팅 영역 맨 위에서 첫 줄까지, 줄 높이

    /** 그림의 세로 위치가 몇 번째 줄인지 */
    fun at(y: Int) = ((y.toFloat() / SCALE - TOP) / H).toInt().coerceIn(0, COUNT - 1)

    /** 줄 맨 앞 글자들이 게임이 띄운 글의 연노랑인지. 예전 녹화: 연노랑 파랑/빨강 0.81~0.93, 흰색 0.99 이상, 혈맹 채팅은 초록이 더 밝음 */
    fun system(px: IntArray, w: Int, row: Int): Boolean {
        val y0 = (TOP + row * H + 3) * SCALE; val y1 = minOf((TOP + (row + 1) * H - 3) * SCALE, px.size / w)
        fun bright(p: Int) = maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) > 170
        val x0 = (0 until w).firstOrNull { x -> (y0 until y1).any { bright(px[it * w + x]) } } ?: return false
        val dots = ArrayList<Int>()
        for (y in y0 until y1) for (x in x0 until minOf(w, x0 + 60 * SCALE)) px[y * w + x].let { if (bright(it)) dots += it }
        fun mid(shift: Int) = dots.map { it shr shift and 255 }.sorted()[dots.size / 2].toFloat()
        val r = mid(16); val g = mid(8); val b = mid(0)
        return r > 150 && g / r in 0.94f..1.03f && b / r in 0.70f..0.945f
    }
}
