package com.devdooooo.hunt

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import kotlin.reflect.KMutableProperty1

data class ProfItem(
    val id: String,
    val label: String,
    val range: IntRange,
    val get: (Prefs) -> Int,
    val set: (Prefs, Int) -> Unit,
    val show: (Int) -> String,
    val allowed: (Prefs, Int) -> Boolean = { _, _ -> true }
)

fun profSwitch(id: String, label: String, get: (Prefs) -> Boolean, set: (Prefs, Boolean) -> Unit) =
    ProfItem(id, label, 0..1, { if (get(it)) 1 else 0 },
        { p, v -> set(p, v == 1) }, { if (it == 1) "켜짐" else "꺼짐" })

fun profSwitch(prop: KMutableProperty1<Prefs, Boolean>, label: String) =
    profSwitch(prop.name, label, prop::get, prop::set)

fun profNum(id: String, label: String, range: IntRange, unit: String,
            get: (Prefs) -> Int, set: (Prefs, Int) -> Unit) =
    ProfItem(id, label, range, get, set, { "$it$unit" })

fun profNum(prop: KMutableProperty1<Prefs, Int>, label: String, range: IntRange, unit: String = "") =
    profNum(prop.name, label, range, unit, prop::get, prop::set)

fun commonProfileItems(talkMin: Int) = listOf(
    profSwitch(Prefs::huntLoopOn, "시간마다 귀환"),
    profNum(Prefs::huntLoopMin, "귀환 간격", 1..600, "분"),
    profNum(Prefs::hpReturn, "귀환 HP", 0..80, "%"),
    profSwitch(Prefs::hpTele, "HP 낮으면 텔레포트"),
    profNum(Prefs::hpTelePct, "텔레포트 HP", 1..95, "%"),
    profNum(Prefs::teleHpDrop, "HP 급감", 0..100, "%"),
    profSwitch(Prefs::attackTele, "공격 알림 텔레포트"),
    profNum(Prefs::attackQuietSec, "공격 알림 대기", 3..600, "초"),
    profSwitch(Prefs::deathResume, "사망 후 사냥 재개"),
    profNum(Prefs::deathWaitMin, "사망 후 대기", 0..120, "분"),
    profSwitch(Prefs::rejoinOn, "다른 기기 접속 후 재접속"),
    profSwitch(Prefs::urgentResume, "비상 귀환 후 사냥 재개"),
    profSwitch(Prefs::troubleResume, "문제 생기면 귀환 후 재개"),
    profNum(Prefs::maxTurns, "최대 반복", 0..999, "회"),
    profSwitch(Prefs::retClan, "혈맹 귀환 주문서"),
    profNum(Prefs::talkWait, "두루마리 이동 대기", talkMin..20000, "ms"),
    profSwitch(Prefs::pcRoom, "PC방 던전")
)

object Profile {
    data class Change(val label: String, val from: String, val to: String)

    private val personal = setOf("vibrate", "sound", "purpleOnly")
    private val keyNames = Key.values().map { it.name }.toSet()

    // 허락한 저장 이름과 값 검사 방법만 등록해요.
    private val rules: Map<String, (Any?) -> Any?> by lazy {
        val bool: (Any?) -> Any? = { it as? Boolean }
        val pos: (Any?) -> Any? = { decimal(it, 1.0) }
        buildMap {
            for (s in Spot.values()) {
                put("x_${s.name}", pos)
                put("y_${s.name}", pos)
                put("set_${s.name}", bool)
                put("tab_${s.name}") { integer(it, 1..3) }
                if (s.key != null) put("key_${s.name}") { v ->
                    (v as? String)?.takeIf { it in keyNames }
                }
                if (s.optional) put("on_${s.name}", bool)
            }
            for (k in Key.BUTTONS) {
                put("kx_${k.name}", pos)
                put("ky_${k.name}", pos)
            }
            put("keyScale") { decimal(it, 10.0) }
            put("keyScreen") { v -> (v as? String)?.takeIf { it.length <= 40 } }
            for ((name, range) in App.profileButtons) {
                if (range == null) put(name, bool)
                else put(name) { integer(it, range) }
            }
            for (name in personal) put(name, bool)
        }
    }

    private fun integer(value: Any?, range: IntRange): Int? {
        val n = (value as? Number)?.toDouble() ?: return null
        if (!n.isFinite() || n < range.first || n > range.last) return null
        return n.toInt().takeIf { it.toDouble() == n }
    }

    private fun decimal(value: Any?, max: Double): Float? =
        (value as? Number)?.toDouble()?.takeIf { it.isFinite() && it in 0.0..max }?.toFloat()

    private fun cfg(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    private fun backup(ctx: Context) = ctx.getSharedPreferences("profile", Context.MODE_PRIVATE)

    fun shared(p: Prefs) = JSONObject().also { out ->
        for (item in App.profileItems) out.put(item.id, if (item.id == "eatMeat") item.get(p) == 1 else item.get(p))
    }

    fun buttons(ctx: Context): JSONObject {
        val all = cfg(ctx).all
        return JSONObject().also { out ->
            for ((name, check) in rules) {
                val raw = all[name] ?: continue
                val value = check(raw) ?: continue
                if (value.javaClass == raw.javaClass) out.put(name, value)
            }
        }
    }

    private fun accepted(p: Prefs, data: JSONObject) = App.profileItems.mapNotNull { item ->
        val v = (if (item.id == "eatMeat") when (data.opt(item.id)) {
            true -> 1
            false -> 0
            else -> null
        } else if (item.id == "hpReturn") integer(data.opt(item.id), 0..95)?.coerceAtMost(80)
            else integer(data.opt(item.id), item.range)) ?: return@mapNotNull null
        if (item.allowed(p, v)) item to v else null
    }

    fun changes(p: Prefs, shared: JSONObject): List<Change> =
        accepted(p, shared).mapNotNull { (item, v) ->
            val old = item.get(p)
            if (old == v) null else Change(item.label, item.show(old), item.show(v))
        }

    private fun SharedPreferences.Editor.write(name: String, value: Any?) {
        when (value) {
            null -> remove(name)
            is Boolean -> putBoolean(name, value)
            is Int -> putInt(name, value)
            is Float -> putFloat(name, value)
            is String -> putString(name, value)
        }
    }

    private fun applyButtons(ctx: Context, data: JSONObject) {
        val edit = cfg(ctx).edit()
        for ((name, check) in rules) {
            if (!data.has(name)) {
                if (name !in personal) edit.remove(name)
                continue
            }
            val value = check(data.opt(name)) ?: continue
            edit.write(name, value)
        }
        edit.apply()
    }

    // 되돌릴 때는 실제 저장 이름과 기본값 사용 여부까지 복원해요.
    // 서버로 보내는 이름과 저장 이름이 다른 항목도 포함해요.
    private val undoNames: Set<String> by lazy {
        buildSet {
            addAll(rules.keys)
            addAll(App.profileItems.map { it.id })
            addAll(listOf("hpReturn2", "teleHpDrop2"))
            if (App.id == "elfats") {
                addAll(listOf("huntMode", "pcPlace", "huntAbyss", "autoBuy",
                    "soulSec2", "soulLowMp2", "soulLowSec2", "healHp2", "deathResume2"))
            } else {
                addAll(listOf("huntAbyss", "teleIdleSec5"))
            }
        }
    }

    fun busy(): Boolean = TapService.instance?.hunter?.running == true

    @Synchronized
    fun apply(ctx: Context, shared: JSONObject, buttons: JSONObject?): Boolean {
        if (busy()) return false
        val p = Prefs(ctx)
        val values = accepted(p, shared)
        val all = cfg(ctx).all
        val edit = backup(ctx).edit().clear()
        for (name in undoNames) edit.write(name, all[name])
        edit.putBoolean("_ready", true)
        if (!edit.commit() || busy()) return false

        if (buttons != null) applyButtons(ctx, buttons)
        for ((item, v) in values) item.set(p, v)
        return true
    }

    fun canUndo(ctx: Context) = backup(ctx).getBoolean("_ready", false)

    @Synchronized
    fun undo(ctx: Context): Boolean {
        if (busy() || !canUndo(ctx)) return false
        val old = backup(ctx).all
        val edit = cfg(ctx).edit()
        for (name in undoNames) edit.write(name, old[name])
        if (busy() || !edit.commit()) return false
        backup(ctx).edit().clear().apply()
        return true
    }

    fun call(ctx: Context, op: String, fields: JSONObject): JSONObject {
        val failed = JSONObject().put("ok", false).put("msg", "인터넷 연결을 확인해 주세요")
        return runCatching {
            var url = License.serverUrl(ctx)
            if (url.isBlank()) {
                License.checkOnline(ctx, force = true)
                url = License.serverUrl(ctx)
            }
            if (url.isBlank()) return failed
            fields.put("op", op)
                .put("code", License.deviceCode(ctx))
                .put("app", App.id)
                .put("v", LogUpload.version(ctx))
            val result = LogUpload.post(url, fields.toString().toByteArray(Charsets.UTF_8))
                ?: return failed
            if (result.optString("msg").startsWith("서버 오류")) {
                result.put("ok", false).put("msg", "프로필 서버가 아직 준비되지 않았어요")
            }
            result
        }.getOrDefault(failed)
    }
}
