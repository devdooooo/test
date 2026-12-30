package com.devdooooo.hunt

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** 접힌 상자와 조건에 따라 숨겨진 숫자 칸까지 조사한다. */
fun huntViews(v: View): List<View> = listOf(v) + if (v is ViewGroup) {
    (0 until v.childCount).flatMap { huntViews(v.getChildAt(it)) }
} else emptyList()

fun SettingsPage.huntTabBar(): ViewGroup {
    val content = a.window.decorView.findViewById<ViewGroup>(android.R.id.content)
    return (content.getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup
}

fun SettingsPage.huntOpen(name: String): Boolean {
    val state = card(name).getChildAt(0).contentDescription?.toString()
    check(state == "$name, 펼쳐짐" || state == "$name, 접힘") { "$name 머리줄 확인 필요" }
    return state == "$name, 펼쳐짐"
}

/** 이미 펼친 상자를 다시 접지 않는다. 큰 칸부터 차례로 연다. */
fun SettingsPage.openHunt(name: String): ViewGroup {
    val box = card(name)
    check(box.isShown) { "$name 상위 칸이 접혀 있어요." }
    if (!huntOpen(name)) fold(box, name)
    check(huntOpen(name)) { "$name 펼치기 실패" }
    return box
}

fun SettingsPage.huntSwitch(box: View, name: String): Switch =
    all(box).filterIsInstance<Switch>().single { it.contentDescription == name }

fun SettingsPage.huntRoot(): ViewGroup =
    card("사냥터 선택").parent as ViewGroup

fun SettingsPage.checkHuntFields(numbers: List<String>, switches: List<String>) {
    val views = huntViews(huntRoot())
    val fields = views.filterIsInstance<EditText>().filter {
        (it.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER
    }
    val actualNumbers = fields.mapNotNull { it.contentDescription?.toString() }
    val actualSwitches = views.filterIsInstance<Switch>()
        .mapNotNull { it.contentDescription?.toString() }
    val commonNumbers = listOf(
        "출발 MP", "텔레포트 HP", "1초 안에 줄어든 HP", "연속 알림 무시",
        "사냥 시간", "귀환 HP", "사망 후 대기", "말하는 두루마리 이동 대기",
        "구매 기준", "채울 개수"
    )
    val commonSwitches = listOf(
        "HP가 낮으면 텔레포트", "공격 알림이 오면 텔레포트",
        "사냥 시간", "사망 후 재개", "비상 귀환 후 재개",
        "문제 생기면 귀환 후 재개", "다시 접속",
        "정지 시 진동", "정지 시 알림음", "퍼플에서만 플로팅 바 표시"
    )
    val missingNumbers = (commonNumbers + numbers).filterNot { it in actualNumbers }
    val missingSwitches = (commonSwitches + switches).filterNot { it in actualSwitches }
    check(missingNumbers.isEmpty() && missingSwitches.isEmpty()) {
        "빠진 숫자 칸 $missingNumbers, 빠진 스위치 $missingSwitches"
    }
}

/** 꺼진 상태에서도 펼침은 유지하고 숫자 칸 대신 안내를 보여 준다. */
fun SettingsPage.checkOffFields(name: String, field: String, enabled: () -> Boolean) {
    openHunt("사냥 중")
    val c = openHunt(name)
    val sw = huntSwitch(c, name)
    val message = "켜면 자세한 값을 정할 수 있어요."
    fun fields() = all(c).filterIsInstance<EditText>()
    check(!sw.isChecked && !enabled())
    check(fields().isEmpty() && message in texts(c))
    sw.performClick()
    ShadowLooper.idleMainLooper()
    check(sw.isChecked && enabled() && huntOpen(name))
    check(fields().any { it.contentDescription == field })
    check(message !in texts(c))
    sw.performClick()
    ShadowLooper.idleMainLooper()
    check(!sw.isChecked && !enabled())
    check(fields().isEmpty() && message in texts(c))
}

/** 다른 경고가 있어도 대상 경고의 증가와 해제를 따로 확인한다. */
fun SettingsPage.checkMissingKey(
    name: String,
    keyName: String,
    spot: Spot,
    replacement: Key
) {
    val p = Prefs(app)
    val group = openHunt("사냥 중")
    val c = card(name)
    val sw = huntSwitch(c, name)
    val message = "⚠ $keyName 키 없음 · 눌러서 정하기"
    fun badgeCount(): Int {
        val badge = texts(group.getChildAt(0)).singleOrNull { it.startsWith("⚠ ") }
        return badge?.removePrefix("⚠ ")?.toInt() ?: 0
    }
    check(p.key(spot) == Key.NONE && !sw.isChecked)
    val before = badgeCount()
    check(message !in texts(c))
    sw.performClick()
    ShadowLooper.idleMainLooper()
    check(sw.isChecked && badgeCount() == before + 1)
    check(message in texts(c))
    fold(group, "사냥 중")
    check(texts(group).any { it == "⚠ ${before + 1}" })
    openHunt("사냥 중")
    tap(c, message)
    check(card("퍼플 버튼").isShown)
    check(!group.isShown)
    p.setKey(spot, replacement)
    check(Prefs(app).key(spot) == replacement)
    tab(2)
    check(group.isShown)
    check(message !in texts(c))
    check(badgeCount() == before)
}

/** 小수점 입력과 밀리초 저장은 두 앱에서 같은 규칙을 쓴다. */
fun SettingsPage.checkSeconds(name: String, range: IntRange, read: () -> Int) {
    val box = openHunt("고급")
    val field = all(box).filterIsInstance<EditText>()
        .single { it.contentDescription == name }
    check((field.inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0)
    fun enter(raw: String, expected: Int) {
        type(box, name, raw)
        ShadowLooper.idleMainLooper()
        check(read() == expected) { "$name 입력 $raw, 기대 $expected, 실제 ${read()}" }
    }
    enter("1.5", 1500)
    enter("", 1500)
    enter("1.", 1500)
    enter("0.001", range.first)
    enter("", range.first)
    enter("99", range.last)
    enter("", range.last)
    enter("1.234", 1234)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class HuntPageTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun secondsConversion() {
        for ((ms, sec) in listOf(
            1000 to "1", 1500 to "1.5", 1234 to "1.234", 300 to "0.3"
        )) {
            check(msToSec(ms) == sec) { "$ms 변환 결과 ${msToSec(ms)}" }
            check(secToMs(sec) == ms) { "$sec 변환 결과 ${secToMs(sec)}" }
        }
        for (raw in listOf("1.", "", ".", "abc")) {
            check(secToMs(raw) == null) { "$raw 입력을 저장하면 안 돼요." }
        }
    }

    @Test fun openingDoesNotChangeSettings() {
        offline()
        val cfg = app.getSharedPreferences("cfg", 0)
        val p = Prefs(app)
        p.huntLoopOn = true
        p.huntLoopMin = 37
        p.hpReturn = 43
        p.teleHpDrop = 17
        p.attackQuietSec = 29
        p.vibrate = false
        p.talkWait = 1234
        fun settings() = cfg.all.filterKeys {
            it != "lastTab" && it != "lastUsedAt" && !it.startsWith("hs_") && !it.startsWith("open_")
        }.toMap()
        val before = settings()
        val g = SettingsPage()
        g.tab(2)
        ShadowLooper.idleMainLooper()
        val after = settings()
        val changed = (before.keys + after.keys).filter { before[it] != after[it] }
        check(before == after) { "열기만 했는데 바뀐 설정 이름 $changed" }
    }

    @Test fun sectionsStartClosedAndRememberOpening() {
        val names = listOf(
            "사냥터 선택", "사냥 준비", "사냥 중", "귀환 조건",
            "문제 생겼을 때", "종료 · 알림", "고급"
        )
        val g = SettingsPage()
        g.tab(2)
        val root = g.huntRoot()
        val boxes = (0 until root.childCount).map { root.getChildAt(it) }
            .filterIsInstance<ViewGroup>().filter {
                it.childCount > 0 && it.getChildAt(0).contentDescription
                    ?.toString()?.substringAfterLast(", ") in listOf("접힘", "펼쳐짐")
            }
        check(boxes.size == names.size) { "큰 칸 ${boxes.size}개" }
        for ((index, name) in names.withIndex()) {
            val box = boxes[index]
            check(box === g.card(name)) { "${index + 1}번째 칸은 $name" }
            check(box.getChildAt(0).contentDescription == "$name, 접힘")
            check(box.getChildAt(1).visibility == View.VISIBLE)
            check(box.getChildAt(2).visibility == View.GONE)
            val header = g.texts(box.getChildAt(0))
            check(name in header && "펼치기 ▼" in header)
            if (index < 6) check(header.first() == (index + 1).toString())
            else check(header.first() == "고급")
        }
        val opened = g.openHunt("사냥 준비")
        check(opened.getChildAt(1).visibility == View.GONE)
        check(opened.getChildAt(2).visibility == View.VISIBLE)
        check(Prefs(app).isOpen("hs_prepare", false))
        val again = SettingsPage()
        again.tab(2)
        for (name in names) {
            check(again.huntOpen(name) == (name == "사냥 준비")) { name }
        }
        check(again.card("사냥 준비").getChildAt(2).visibility == View.VISIBLE)
        check(again.card("출발 전 회복").isShown)
    }
}
