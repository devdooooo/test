package com.devdooooo.hunt

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** 사냥 설정의 큰 칸, 세부 상자, 한 줄 숫자 (두 앱 공통) */
abstract class HuntPage : SettingsActivity() {
    private val updates = ArrayList<() -> Unit>()
    private val groups = ArrayList<Section>()
    private var updatingHunt = false
    /** 앱마다 더 고칠 안내 */
    protected open fun afterRefresh() {}
    protected abstract fun goToKey(spot: Spot)

    protected class Warning(
        val message: String,
        val action: String = "정하기",
        val click: () -> Unit
    )

    protected class Power(
        val read: () -> Boolean,
        val write: (Boolean) -> Unit
    )

    protected fun power(read: () -> Boolean, write: (Boolean) -> Unit) =
        Power(read, write)

    protected fun watchHunt(update: () -> Unit) {
        updates.add(update)
        update()
    }

    /** 퍼플 버튼 탭에서 키를 바꾸고 돌아오면 ⚠와 요약을 새로 고침 */
    override fun onTab(i: Int) { if (i == 2) refreshHunt() }

    protected fun refreshHunt() {
        if (updatingHunt) return
        updatingHunt = true
        try {
            updates.forEach { it() }
            groups.forEach { it.update() }
            afterRefresh()
        } finally {
            updatingHunt = false
        }
    }

    protected fun column(parent: LinearLayout): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }.also { parent.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    protected fun showWhen(view: View, condition: () -> Boolean) {
        watchHunt {
            view.visibility = if (condition()) View.VISIBLE else View.GONE
        }
    }

    private fun shape(fill: Int, edge: Int, width: Int, radius: Int) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius * dp
            setStroke(px(width), edge)
        }

    private fun label(value: String, size: Float, color: Int) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = Typeface.DEFAULT_BOLD
        }

    private fun summaryView() = TextView(this).apply {
        textSize = 13.5f
        setTextColor(SUB)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, px(2), 0, px(6))
    }

    private fun header(parent: LinearLayout) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(48)
    }.also { parent.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    private fun nameView(row: LinearLayout, name: String, size: Float): TextView {
        val view = label(name, size, TEXT)
        row.addView(view, LinearLayout.LayoutParams(0, -2, 1f))
        return view
    }

    private fun info(row: LinearLayout, name: String, description: String?): TextView? {
        if (description == null) return null
        val view = label("ⓘ", 19f, ACCENT_DARK).apply {
            gravity = Gravity.CENTER
            contentDescription = "$name 설명"
            minimumWidth = px(40)
            minimumHeight = px(40)
            setOnClickListener {
                val dialog = ThemeWindow(this@HuntPage, R.drawable.win_tune, name)
                dialog.text(description)
                dialog.buttons(right = "확인")
                showSettingsWindow(dialog)
            }
        }
        row.addView(view, LinearLayout.LayoutParams(-2, -2))
        return view
    }

    private fun switchView(row: LinearLayout, name: String, power: Power): Switch {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        var syncing = false
        val view = Switch(this).apply {
            text = ""
            contentDescription = name
            minimumWidth = px(48)
            minimumHeight = px(48)
            gravity = Gravity.CENTER
            thumbTintList = ColorStateList(states, intArrayOf(ACCENT, 0xFF9AA8B0.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(ACCENT, 0xFF5A6872.toInt()))
            isChecked = power.read()
            setOnCheckedChangeListener { _, checked ->
                if (!syncing) {
                    power.write(checked)
                    refreshHunt()
                }
            }
        }
        row.addView(view, LinearLayout.LayoutParams(-2, -2))
        watchHunt {
            val checked = power.read()
            if (view.isChecked != checked) {
                syncing = true
                try {
                    view.isChecked = checked
                } finally {
                    syncing = false
                }
            }
        }
        return view
    }

    protected fun switchLine(
        parent: LinearLayout,
        name: String,
        power: Power,
        description: String? = null
    ): Switch {
        val row = header(parent)
        val nameText = nameView(row, name, 14.5f)
        val help = info(row, name, description)
        val sw = switchView(row, name, power)
        watchHunt {
            val opacity = if (power.read()) 1f else 0.45f
            nameText.alpha = opacity
            help?.alpha = opacity
        }
        return sw
    }

    protected fun missingKey(
        spot: Spot,
        name: String,
        needed: Boolean = true
    ): Warning? {
        if (!needed || p.key(spot) != Key.NONE) return null
        return Warning("$name 키 없음") { goToKey(spot) }
    }

    private fun warningText(): TextView = label("", 13.5f, DANGER).apply {
        minimumHeight = px(40)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, px(3), 0, px(5))
    }

    private fun displayWarning(view: TextView, warning: Warning?) {
        view.visibility = if (warning == null) View.GONE else View.VISIBLE
        if (warning == null) {
            view.setOnClickListener(null)
            view.isClickable = false
            return
        }
        val value = "⚠ ${warning.message} · 눌러서 ${warning.action}"
        if (view.text.toString() != value) view.text = value
        view.contentDescription = value
        view.setOnClickListener { warning.click() }
    }

    protected inner class Section(
        private val id: String,
        number: Int?,
        private val name: String,
        private val summary: () -> String
    ) {
        private val key = "hs_$id"
        private val box = column(root)
        private val row = header(box)
        private val nameText: TextView
        private val badge = label("", 13f, DANGER)
        private val arrow = label("", 12.5f, ACCENT)
        private val sum = summaryView()
        private val warnings = ArrayList<() -> List<Warning>>()
        private var open = p.isOpen(key, false)
        private val advanced = number == null
        val body: LinearLayout

        init {
            box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = px(12)
                leftMargin = px(2)
                rightMargin = px(2)
            }
            box.setPadding(px(10), px(6), px(10), px(9))
            box.elevation = 2 * dp
            if (number != null) {
                row.addView(label(number.toString(), 15f, Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    background = shape(ACCENT, ACCENT, 0, 8)
                }, LinearLayout.LayoutParams(px(30), px(30)).apply {
                    rightMargin = px(7)
                })
            }
            nameText = nameView(row, name, 16f)
            badge.setPadding(px(3), 0, px(3), 0)
            row.addView(badge)
            arrow.setPadding(px(4), 0, 0, 0)
            row.addView(arrow)
            box.addView(sum, LinearLayout.LayoutParams(-1, -2))
            body = column(box)
            row.setOnClickListener { show(!open) }
            sum.setOnClickListener { show(!open) }
            groups.add(this)
            paint()
            update()
        }

        fun addWarnings(read: () -> List<Warning>) {
            warnings.add(read)
        }

        fun show(value: Boolean) {
            open = value
            p.setOpen(key, value)
            paint()
            refreshHunt()
        }

        private fun paint() {
            box.background = shape(CARD, if (open) ACCENT else LINE, if (open) 2 else 1, 17)
            nameText.alpha = if (advanced) 0.6f else 1f
            sum.alpha = if (advanced) 0.6f else 1f
            row.contentDescription = "$name, " + if (open) "펼쳐짐" else "접힘"
            arrow.text = if (open) "접기 ▲" else "펼치기 ▼"
            body.visibility = if (open) View.VISIBLE else View.GONE
            sum.visibility = if (open) View.GONE else View.VISIBLE
        }

        fun update() {
            val issues = warnings.flatMap { it() }
            badge.visibility = if (issues.isEmpty()) View.GONE else View.VISIBLE
            badge.text = if (issues.isEmpty()) "" else "⚠ ${issues.size}"
            val prefix = issues.firstOrNull()?.let { "⚠ ${it.message} · " }.orEmpty()
            val value = prefix + summary()
            if (sum.text.toString() != value) sum.text = value
        }
    }

    protected fun section(id: String, number: Int?, name: String, summary: () -> String) =
        Section(id, number, name, summary)

    protected inner class Detail(
        group: Section,
        id: String,
        private val name: String,
        private val power: Power?,
        description: String?,
        private val summary: () -> String,
        private val expandable: Boolean,
        private val allowOff: Boolean,
        private val dim: () -> Boolean,
        private val warning: () -> Warning?,
        private val extraWarning: () -> Warning?,
        private val keepSummary: Boolean
    ) {
        private val key = "hs_$id"
        private val box = column(group.body)
        private val row = header(box)
        private val nameText = nameView(row, name, 15.5f)
        private val help = info(row, name, description)
        private val arrow = label("", 13f, ACCENT)
        private val sum = summaryView()
        private val issue = warningText()
        private val extra = warningText()
        private var painted: Boolean? = null
        private val offText = sub("켜면 자세한 값을 정할 수 있어요.")
        private var open = expandable && p.isOpen(key, false)
        val body: LinearLayout

        init {
            box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = px(8)
            }
            box.setPadding(px(9), px(3), px(9), px(6))
            if (power != null) switchView(row, name, power)
            if (expandable) {
                arrow.setPadding(px(5), 0, 0, 0)
                row.addView(arrow)
                row.setOnClickListener { show(!open) }
                sum.setOnClickListener { show(!open) }
            }
            box.addView(sum, LinearLayout.LayoutParams(-1, -2))
            box.addView(issue, LinearLayout.LayoutParams(-1, -2))
            box.addView(extra, LinearLayout.LayoutParams(-1, -2))
            box.addView(offText, LinearLayout.LayoutParams(-1, -2))
            body = column(box)
            group.addWarnings { listOfNotNull(warning(), extraWarning()) }
            paint()
            watchHunt { update() }
        }

        fun show(value: Boolean) {
            if (!expandable) return
            open = value
            p.setOpen(key, value)
            paint()
            refreshHunt()
        }

        private fun paint() {
            // 꺼진 기능은 펼쳐도 색을 넣지 않아 켜진 것과 구분
            val lit = open && (power?.read() ?: true)
            box.background = shape(
                if (lit) ACCENT_SOFT else CARD,
                if (lit) ACCENT else LINE,
                if (lit) 2 else 1,
                14
            )
            row.contentDescription = "$name, " + if (open) "펼쳐짐" else "접힘"
            arrow.text = if (open) "▲" else "▼"
        }

        private fun update() {
            val enabled = power?.read() ?: true
            if (enabled != painted) { painted = enabled; paint() }
            val opacity = if (!enabled || dim()) 0.45f else 1f
            nameText.alpha = opacity
            help?.alpha = opacity
            sum.alpha = opacity
            val first = warning()
            val second = extraWarning()
            val value = summary()
            if (sum.text.toString() != value) sum.text = value
            sum.visibility = if (first == null || keepSummary) View.VISIBLE else View.GONE
            displayWarning(issue, first)
            displayWarning(extra, second)
            val showBody = open && (enabled || allowOff)
            body.visibility = if (showBody) View.VISIBLE else View.GONE
            offText.visibility = if (open && !enabled && !allowOff) View.VISIBLE else View.GONE
        }
    }

    protected fun detail(
        group: Section,
        id: String,
        name: String,
        power: Power? = null,
        description: String? = null,
        expandable: Boolean = true,
        allowOff: Boolean = false,
        dim: () -> Boolean = { false },
        warning: () -> Warning? = { null },
        extraWarning: () -> Warning? = { null },
        keepSummary: Boolean = false,
        summary: () -> String = { onOff(power?.read() ?: true) }
    ) = Detail(group, id, name, power, description, summary, expandable, allowOff,
        dim, warning, extraWarning, keepSummary)

    protected fun sentence(parent: LinearLayout, vararg parts: Any): WrapRow {
        val row = WrapRow(this).apply {
            setPadding(0, px(5), 0, px(5))
        }
        for (part in parts) {
            when (part) {
                is View -> row.addView(part)
                is String -> {
                    for (word in part.split(" ").filter { it.isNotEmpty() }) {
                        row.addView(TextView(this).apply {
                            text = word
                            textSize = 14f
                            setTextColor(TEXT)
                            gravity = Gravity.CENTER_VERTICAL
                        })
                    }
                }
                else -> error("문장에 넣을 수 없는 항목이에요.")
            }
        }
        parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        return row
    }

    protected fun numberField(
        name: String,
        value: Int,
        decimal: Boolean = false,
        validate: ((Int) -> String?)? = null,
        save: (Int) -> Unit
    ): EditText {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or
                if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
            setSingleLine()
            setText(if (decimal) msToSec(value) else value.toString())
            contentDescription = name
            textSize = 15f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ACCENT_DARK)
            background = shape(Color.WHITE, LINE, 1, 11)
            setPadding(px(4), px(8), px(4), px(8))
            minimumHeight = px(46)
            val sample = if (decimal) "00.000" else "00000"
            val desired = kotlin.math.ceil(paint.measureText(sample).toDouble()).toInt() + px(12)
            layoutParams = ViewGroup.LayoutParams(maxOf(px(64), desired), -2)
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val raw = s?.toString().orEmpty()
                val n = if (decimal) secToMs(raw) else raw.toIntOrNull()
                if (validate != null) {
                    field.error = validate(n ?: 0)
                    if (field.error != null) return
                }
                if (n == null) return
                save(n)
                refreshHunt()
            }
        })
        return field
    }

    protected fun numberLine(
        parent: LinearLayout,
        before: String,
        name: String,
        value: Int,
        after: String,
        range: IntRange,
        save: (Int) -> Unit
    ) = sentence(parent, before, numberField(name, value) {
        save(it.coerceIn(range))
    }, after)

    protected fun choice(
        parent: LinearLayout,
        labels: List<String>,
        selected: Int,
        save: (Int) -> Unit
    ) {
        pickOne(parent, labels, selected) {
            save(it)
            refreshHunt()
        }
    }

    protected fun enabledNames(vararg items: Pair<Boolean, String>) =
        items.filter { it.first }.joinToString(" · ") { it.second }.ifEmpty { "꺼짐" }

    protected fun huntLoopSettings(group: Section) {
        val loop = detail(group, "loop", "사냥 시간",
            power({ p.huntLoopOn }) { p.huntLoopOn = it }) {
            if (p.huntLoopOn) "${p.huntLoopMin}분마다 귀환해서 다시 준비" else "꺼짐"
        }.body
        numberLine(loop, "", "사냥 시간", p.huntLoopMin, "분마다 귀환", 1..600) { p.huntLoopMin = it }
    }

    protected fun alertSettings(group: Section) {
        detail(group, "vibrate", "정지 시 진동",
            power({ p.vibrate }) { p.vibrate = it }, expandable = false)
        detail(group, "sound", "정지 시 알림음",
            power({ p.sound }) { p.sound = it }, expandable = false)
        detail(group, "purple", "퍼플에서만 플로팅 바 표시",
            power({ p.purpleOnly }) { p.purpleOnly = it },
            "퍼플에서 벗어나면 일시정지해요.", expandable = false)
    }

    protected fun dangerSettings(group: Section) {
        val danger = detail(group, "danger", "위험할 때 텔레포트",
            description = "한 번 이동한 뒤에는 HP가 10% 넘게 회복하거나 10% 더 줄면 다시 이동해요.\n귀환 HP 이하면 텔레포트하지 않고 귀환해요.\n퍼플의 '캐릭터가 공격받고 있습니다' 알림을 확인해요.\n알림이 이 시간 동안 오지 않아야 다음 알림에 다시 이동해요." +
                if (p.admin) "\n관리자에게만 보여요. 에틴이 연속 두 번 보이면 이동해요." else "",
            warning = { missingKey(Spot.TELE, "텔레포트", p.hpTele || p.teleHpDrop > 0 || p.attackTele) },
            extraWarning = {
                if (p.attackTele && !AttackNoti.allowed(this)) {
                    Warning("공격 알림 권한 없음", "허용하기") { openNotiAccess() }
                } else null
            },
            keepSummary = true) {
            "HP " + (if (p.hpTele) "${p.hpTelePct}% 이하" else "꺼짐") + (if (p.teleHpDrop > 0) " · 1초에 ${p.teleHpDrop}%" else "") + " · 공격 알림 " + if (p.attackTele && !AttackNoti.allowed(this)) "권한 필요" else onOff(p.attackTele)
        }.body
        switchLine(danger, "HP가 낮으면 텔레포트", power({ p.hpTele }) { p.hpTele = it })
        val hp = numberLine(danger, "HP", "텔레포트 HP", p.hpTelePct, "% 이하일 때", 1..95) { p.hpTelePct = it }
        showWhen(hp) { p.hpTele }
        numberLine(danger, "1초 안에 HP", "1초 안에 줄어든 HP", p.teleHpDrop,
            "% 줄면 텔레포트 (0 = 끔)", 0..100) { p.teleHpDrop = it }
        switchLine(danger, "공격 알림이 오면 텔레포트",
            power({ p.attackTele }) { changeAttackTele(it) })
        val attack = column(danger)
        showWhen(attack) { p.attackTele }
        val state = sub(attackText())
        attack.addView(state)
        watchHunt { state.text = attackText() }
        button(attack, "알림 접근 열기") { openNotiAccess() }
        numberLine(attack, "알림이", "연속 알림 무시", p.attackQuietSec,
            "초 동안 없어야 다시 이동", 3..600) { p.attackQuietSec = it }
        if (p.admin) {
            switchLine(danger, "에틴이 보이면 텔레포트 (시험 중)",
                power({ p.ettinTele }) { p.ettinTele = it })
        }
    }

    protected fun troubleSettings() {
        val group = section("trouble", 5, "문제 생겼을 때") {
            listOfNotNull(
                if (p.urgentResume) "비상 귀환 후 재개" else null,
                if (p.troubleResume) "문제 해결 후 재개" else null,
                if (p.deathResume) "사망 ${p.deathWaitMin}분 뒤 재개" else "사망하면 멈춤",
                if (p.rejoinOn) "다시 접속" else null
            ).joinToString(" · ")
        }
        val death = detail(group, "death", "사망 후 재개",
            power({ p.deathResume }) { p.deathResume = it },
            "사망 후 사냥 재개를 끄면 마을로 돌아온 뒤 알리고 멈춰요.") {
            if (p.deathResume) "${p.deathWaitMin}분 뒤 다시 사냥" else "꺼짐 · 마을에서 알리고 멈춰요"
        }.body
        numberLine(death, "사망 후", "사망 후 대기", p.deathWaitMin, "분 기다리기", 0..120) { p.deathWaitMin = it }

        val resumeInfo = "마을에서 HP·MP, 물품, 퍼플 버튼을 확인한 뒤 다시 사냥해요.\n10분 안에 2번 재개하고 또 문제가 생기면 멈춰요."
        detail(group, "urgent", "비상 귀환 후 재개",
            power({ p.urgentResume }) { p.urgentResume = it }, resumeInfo, expandable = false)
        detail(group, "trouble_resume", "문제 생기면 귀환 후 재개",
            power({ p.troubleResume }) { p.troubleResume = it }, resumeInfo, expandable = false)
        val rejoin = detail(group, "rejoin", "다시 접속",
            power({ p.rejoinOn }) { p.rejoinOn = it },
            "퍼플 목록에 보이는 캐릭터 이름을 그대로 적어 주세요. 계정 아이디나 비밀번호는 적지 마세요.\n이름은 이 기기에만 저장하고 서버, 로그, 공유 코드로 보내지 않아요.") {
            if (p.rejoinOn) "다른 기기가 접속하면 1분 뒤 다시 접속" else "꺼짐"
        }.body
        rejoinNameField(rejoin)
        rejoin.addView(sub("비밀번호는 적지 마세요."))
    }
}
