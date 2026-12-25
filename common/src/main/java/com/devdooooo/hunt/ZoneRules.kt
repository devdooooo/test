package com.devdooooo.hunt

/** 실제로 읽은 노멀존에서 3초 이상 머물렀는지 확인 */
class NormalStay(private val limitMs: Long = 3000) {
    private var since: Long? = null

    fun feed(r: Reading?, t: Long): Boolean {
        if (r == null || r.zone != Zone.NORMAL || (r.ats && r.atsTime)) {
            reset()
            return false
        }
        if (!r.zoneSeen) return false
        val start = since ?: t.also { since = it }
        return t - start >= limitMs
    }

    fun reset() {
        since = null
    }
}

/** 이번 화면에서 마을 안 전투존을 실제로 확인 */
fun townFight(r: Reading?) =
    r != null && r.zoneSeen && r.townCombat && r.place?.town == true

class TownFight(private val limitMs: Long = 1000) {
    private var since: Long? = null

    fun feed(r: Reading?, t: Long): Boolean {
        if (r != null && !r.zoneSeen) return false
        if (!townFight(r)) {
            reset()
            return false
        }
        val start = since ?: t.also { since = it }
        return t - start >= limitMs
    }

    fun reset() {
        since = null
    }
}

/** 안전존과 귀환 직후에는 순간이동을 막음 */
class TeleGate {
    private var homeAt: Long? = null

    fun home(t: Long) {
        homeAt = t
    }

    fun allow(r: Reading?, t: Long): Boolean {
        val elapsed = homeAt?.let { t - it }
        if (elapsed != null && elapsed >= 10_000) homeAt = null
        if (r?.zone == Zone.SAFE || r?.place?.town == true) return false
        if (elapsed == null || elapsed >= 10_000) return true
        if (elapsed < 3000) return false
        return r?.zone == Zone.COMBAT || r?.zone == Zone.NORMAL
    }
}

class LeftNormal(
    val safe: Boolean,
    val why: String = "노멀존에 3초 이상 있어 귀환을 눌렀어요"
) : Exception(why)

/** 선택 버튼은 저장된 자리가 있을 때만 확인 */
fun keysToFind(need: Set<Key>, optional: Set<Key>, saved: Set<Key>): Set<Key> =
    need + optional.intersect(saved)
