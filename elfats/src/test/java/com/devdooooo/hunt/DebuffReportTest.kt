package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** 공격 리포트의 디버프: 한 건으로 묶기, 실제로 한 행동과 결과, 공격과 따로 세기 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DebuffReportTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val file get() = File(ctx.filesDir, "attacks.jsonl")
    private val curse = "커스 패럴라이즈"
    private val silence = "사일런스"
    private val decay = "디케이 포션"
    private var now = at(2, 12, 0)
    private val track = DebuffTrack({ now }) { AttackLog.debuff(ctx, it) }

    private fun at(day: Int, hour: Int, minute: Int, second: Int = 0) = Calendar.getInstance().apply {
        clear()
        set(2027, 0, day, hour, minute, second)
    }.timeInMillis

    private fun settle() {
        val done = CountDownLatch(1)
        val w = AttackLog::class.java.getDeclaredField("writer").apply { isAccessible = true }.get(AttackLog) as ExecutorService
        w.execute { done.countDown() }
        check(done.await(5, TimeUnit.SECONDS))
    }
    private fun read(from: Long = 0): AttackSummary { settle(); return AttackLog.read(ctx, from) }
    private fun seen(vararg names: String) = track.seen(names.toList(), "그림자 신전 1층", true)

    /** Hunter 와 같은 순서로 리무브. [see] = 리무브 뒤 차례로 보이는 것 */
    private fun remove(vararg see: List<String>) = runBlocking {
        val s = see.iterator()
        Debuff.remove({ track.remove() }) { s.next().also { track.still(it) }.firstOrNull() }
    }.also { if (it == null) track.gone() else track.stuck() }

    // 30일 정리는 하루 한 번 → 이 시험의 고정된 날짜가 지워지지 않게 이미 한 것으로
    @Before fun clean() {
        AttackLog.clear(ctx)
        settle()
        AttackLog::class.java.getDeclaredField("cleaned").apply { isAccessible = true }.set(AttackLog, System.currentTimeMillis())
    }
    @After fun end() { AttackLog.clear(ctx); settle() }

    @Test fun removed() {
        seen(curse); track.tele()
        check(remove(listOf(curse), emptyList(), emptyList()) == null)
        val hit = read().debuffs.single()
        check(hit.names == listOf(curse) && hit.place == "그림자 신전 1층" && hit.pc && hit.at == now) { hit }
        check(hit.action == "텔레포트 → 리무브" && hit.result == "풀림") { hit }
    }

    @Test fun onlyRealActions() {
        // 텔레포트가 꺼져 있고 리무브 키도 못 눌렀는데 저절로 풀림
        seen(silence); track.gone()
        read().debuffs.single().let { check(it.action == "" && it.result == "풀림") { it } }
        // 바로 귀환 → 마을에서 풀림
        now += 60_000
        seen(silence); track.home(); track.gone()
        read().debuffs.first().let { check(it.action == "귀환" && it.result == "마을에서 풀림") { it } }
    }

    @Test fun failedThenHome() {
        seen(decay); track.tele()
        check(remove(listOf(decay), listOf(decay), listOf(decay)) == decay)
        check(read().debuffs.single().result == "안 풀림")
        track.home()
        check(read().debuffs.single().let { it.action == "텔레포트 → 리무브 → 귀환" && it.result == "안 풀림" })
        track.gone()
        check(read().debuffs.single().result == "마을에서 풀림")
    }

    @Test fun interruptedIsUnknownAndNotCountedTwice() {
        seen(curse); track.tele(); track.remove()   // 여기서 위험 텔레포트로 끊김
        check(read().debuffs.single().result == "결과 모름")
        now += 3000
        seen(curse); track.remove(); track.gone()   // 같은 커스가 아직 걸려 있음
        check(read().debuffs.single().result == "풀림")
        now += 1000
        seen(curse)                                 // 풀린 것을 확인한 뒤 다시 걸림
        check(read().debuffCounts == mapOf(curse to 2))
        now += DebuffTrack.SAME_MS + 1              // 한참 뒤에 보이면 새로 걸린 것
        seen(curse)
        check(read().debuffCounts == mapOf(curse to 3))
        track.end()
        track.home(); track.gone()
        check(read().debuffs.first().let { it.action == "" && it.result == "결과 모름" })
    }

    @Test fun togetherCountedEach() {
        seen(curse)
        remove(listOf(silence, curse), emptyList(), emptyList())
        seen(silence, decay); track.home(); track.gone()
        val r = read()
        check(r.debuffs.size == 2 && r.debuffCounts == mapOf(curse to 1, silence to 2, decay to 1)) { r.debuffCounts }
        check(r.debuffHours == mapOf(12 to 4))
    }

    @Test fun hoursAndMidnight() {
        now = at(2, 23, 59, 59)
        seen(curse); track.tele()
        now = at(3, 0, 0, 2)
        track.remove(); track.gone()
        seen(silence); track.gone()
        now = at(3, 1, 0)
        seen(silence); track.gone()
        check(read().debuffHours == mapOf(23 to 1, 0 to 1, 1 to 1))
        // 걸린 시각의 날짜에만 들어감
        check(read(at(3, 0, 0)).debuffCounts == mapOf(silence to 2))
    }

    @Test fun notMixedWithAttacks() {
        AttackLog.time(ctx, at(2, 12, 0), at(2, 12, 50))
        AttackLog.save(ctx, Attack(now, "HP 급감", 80, 60, false, "가", false, -1))
        val before = read()
        repeat(5) { now += 60_000; seen(curse); track.tele(); track.stuck(); track.home() }
        val after = read()
        check(after.debuffs.size == 5)
        check(after.copy(debuffs = emptyList()) == before) { "$before\n$after" }
        check(after.total == AttackCount(1, 1, 0, 60) && after.peak == 12)
    }

    @Test fun debuffOnly() {
        seen(curse); track.gone()
        val r = read()
        check(r.log.isEmpty() && r.hours.isEmpty() && r.peak == null && r.total == AttackCount(0, 0, 0, null) && r.debuffs.size == 1)
    }

    /** 0.74.0 이 쓴 줄과 깨진 줄, 시작 줄이 없는 줄 */
    @Test fun oldAndBrokenLines() {
        val t = at(2, 9, 0)
        file.writeText("""
            {"t":$t,"why":"HP 급감","before":81,"hp":70,"action":"텔레포트","place":"가","pc":true,"soulMs":5000}
            {"t":$t,"soul":true}
            {"t":$t,"ms":900000}
            {"t":$t,"deb
            {"t":${t + 5},"debuffDid":"gone"}
            {"t":${t + 5},"debuffMore":["사일런스"]}
        """.trimIndent() + "\n")
        val r = read()
        check(r.souls == 1 && r.log.size == 1 && r.debuffs.isEmpty()) { r }
    }

    @Test fun cleared() {
        seen(curse)
        Report.clear(ctx)
        track.tele(); track.gone()
        check(read().debuffs.isEmpty())
    }

    @Test fun trimmedAfter30Days() {
        val t = System.currentTimeMillis()
        now = t - 31 * 86_400_000L
        seen(curse); track.gone()
        now = t
        settle()
        AttackLog::class.java.getDeclaredField("cleaned").apply { isAccessible = true }.set(AttackLog, 0L)
        seen(silence); track.gone()
        check(read().debuffCounts == mapOf(silence to 1))
        check(file.readLines().none { curse in it })
    }

    /** 기록이 실패해도 사냥 쪽으로 예외가 나가지 않음 */
    @Test fun failureIsSilent() {
        val bad = DebuffTrack({ now }) { _: JSONObject -> error("디스크") }
        bad.seen(listOf(curse), "가", false); bad.still(listOf(silence)); bad.tele(); bad.remove(); bad.stuck(); bad.home(); bad.gone(); bad.end()
    }
}
