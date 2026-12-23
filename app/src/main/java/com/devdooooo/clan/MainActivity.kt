package com.devdooooo.clan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.TimePicker
import java.util.UUID
import kotlin.concurrent.thread

/** 설정 화면. 값을 바꾸면 바로 저장되고 화면을 다시 그림 */
class MainActivity : Activity() {
    private lateinit var st: Store
    private lateinit var root: LinearLayout
    private var note = ""
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        st = Store(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(16), px(16), px(40)) }
        val sc = ScrollView(this).apply { setBackgroundColor(App.BG); addView(root); isFillViewport = true }
        sc.setOnApplyWindowInsetsListener { v, i ->
            if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()).let { v.setPadding(it.left, it.top, it.right, it.bottom) }
            i
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        setContentView(sc)
        draw()
    }

    override fun onResume() { super.onResume(); draw(); if (st.server.isNotEmpty()) refresh() }

    /** 서버에서 인증 상태와 달 목록 새로 받기 */
    private fun refresh() {
        if (busy) return
        busy = true; note = "확인 중…"; draw()
        thread {
            val err = Server(this).check()
            runOnUiThread { busy = false; note = err ?: ""; if (!isDestroyed) draw() }
        }
    }

    private fun a11y() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains("$packageName/") == true
    private fun noti() = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    // ---------- 화면 ----------
    private fun draw() {
        root.removeAllViews()
        root.addView(text("${App.TITLE}  v${Server.version(this)}", 22f, App.DARK, true))
        val run = TapService.instance?.runner?.running == true
        root.addView(text(if (run) "● 동작 중" else "퍼플 게임 화면의 바에서 [시작]을 눌러 주세요", 14f, if (run) App.OK else App.SUB), lp(4))
        if (!a11y() || !noti()) card("처음 설정") { it.addView(SetupGuide(this, ::guide).apply { show(a11y(), noti(), st.guide) }) }
        card("인증", ::license)
        card("분배금 지급", ::pay)
        card("카오개 지급", ::kaoga)
        card("혈맹 알림", ::alerts)
        card("후원 기록", ::gives)
        card("메시지", ::messages)
        card("이름으로 확인", ::lookup)
        card("최근 기록") { c ->
            val n = Outbox.size(this)
            if (n > 0) c.addView(text("시트에 보내지 못한 기록 ${n}개", 13f, App.BAD, true))
            c.addView(text(Recent.list().take(12).joinToString("\n").ifEmpty { "아직 없음" }, 13f, App.SUB))
            c.addView(button("새 버전 확인", false) { update() }, lp(10))
        }
    }

    private fun license(c: LinearLayout) {
        val ok = st.state == "허용" && st.server.isNotEmpty()
        c.addView(text(when {
            note.isNotEmpty() -> note
            st.server.isEmpty() -> "서버 주소를 넣어 주세요"
            ok -> "✓ 인증됨" + (if (st.expiry.length == 8) " · ${st.expiry.take(4)}.${st.expiry.substring(4, 6)}.${st.expiry.drop(6)}까지" else "") + if (st.admin) " · 관리자" else ""
            st.state == "대기" -> "승인 대기 · 관리자가 시트에서 '허용'으로 바꾸면 쓸 수 있어요"
            else -> "인증 ${st.state}"
        }, 15f, if (ok && note.isEmpty()) App.OK else App.BAD, true))
        c.addView(row("기기코드", Util.code(this)), lp(8))
        c.addView(row("서버 주소", if (st.server.isEmpty()) "없음" else "저장됨"), lp(4))
        c.addView(buttons("코드 복사" to {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("기기코드", Util.code(this)))
        }, "주소 넣기" to {
            ask("서버 주소", "", "https://script.google.com/macros/s/…/exec", 300) { s ->
                val u = Server.pick(s)
                if (u == null) { note = "주소가 맞지 않아요 (…/exec 로 끝나야 해요)"; draw() } else { st.server = u; st.state = ""; st.admin = false; refresh() }
            }
        }, "다시 확인" to { refresh() }), lp(10))
    }

    private fun pay(c: LinearLayout) {
        locked(c)
        val left = st.months.filter { it.tab in st.picked }
        c.addView(toggle("분배금 지급", st.payOn && st.admin) { on ->
            when {
                !on -> { st.payOn = false; draw() }
                !st.admin -> tell("관리자 기기에서만 켤 수 있어요.\n시트 '사용자' 탭의 관리자 칸을 체크해 주세요.")
                left.isEmpty() -> tell("지급할 달을 먼저 골라 주세요.")
                else -> AlertDialog.Builder(this).setTitle("분배금 지급을 켤까요?")
                    .setMessage(left.sortedBy { it.tab.length }.joinToString("\n") { "${name(it)} · ${it.people}명 · ${money(it.sum)}" } + "\n\n모두 ${left.sumOf { it.people }}명 · ${money(left.sumOf { it.sum })} 아데나")
                    .setPositiveButton("켜기") { _, _ -> st.payOn = true }.setNegativeButton("취소", null).setOnDismissListener { draw() }.show()
            }
        })
        c.addView(text("지급할 달", 13f, App.SUB, true), lp(8))
        if (st.months.isEmpty()) c.addView(text("인증하면 시트의 달 목록이 나와요", 14f, App.SUB), lp(4))
        for (m in st.months) {
            c.addView(CheckBox(this).apply {
                text = "${name(m)}  ·  ${if (m.people == 0) "모두 지급" else "남은 ${m.people}명 · ${money(m.sum)}"}" + if (m.noName > 0) "\n이름 확인 필요 ${m.noName}명" else ""
                textSize = 15f; setTextColor(App.TEXT); buttonTintList = ColorStateList.valueOf(App.ACCENT); minHeight = px(48)
                isChecked = m.tab in st.picked; isEnabled = st.admin
                setOnClickListener {
                    // 고른 달이 바뀌면 다시 확인하고 켜도록 꺼 둠
                    st.picked = if (isChecked) st.picked + m.tab else st.picked - m.tab
                    st.payOn = false
                    draw()
                }
            })
        }
        c.addView(text("여러 달이면 오래된 달부터 교환 한 번에 한 달씩 줘요", 13f, App.SUB), lp(4))
        c.addView(edit("한 번에 최대", money(st.maxOnce)) { askNumber("한 번에 최대 (아데나)", st.maxOnce) { st.maxOnce = it } }, lp(8))
        c.addView(edit("하루 최대", money(st.maxDay)) { askNumber("하루 최대 (아데나)", st.maxDay) { st.maxDay = it } })
        c.addView(button("새로고침", false) { refresh() }, lp(8))
    }

    private fun kaoga(c: LinearLayout) {
        locked(c)
        c.addView(toggle("카오개 지급", st.kaogaOn) { st.kaogaOn = it; draw() })
        c.addView(edit("한 번에 줄 개수", "${st.kaogaPer}개") { st.kaogaPer = if (st.kaogaPer == 1) 2 else 1; draw() })
        c.addView(text("사람마다 받을 개수는 시트 '카오개' 탭에 적어 주세요. 분배금이 있으면 분배금부터 줘요", 13f, App.SUB), lp(4))
    }

    private fun alerts(c: LinearLayout) {
        c.addView(toggle("알림 보내기", st.alertsOn) { st.alertsOn = it; draw() })
        for (a in st.alerts) c.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, px(8), px(8), px(8))
                addView(text(a.whenText(), 14f, App.ACCENT, true)); addView(text(a.message(), 15f, App.TEXT))
                setOnClickListener { editAlert(a) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(switch(a.on) { on -> st.alerts = st.alerts.map { if (it.id == a.id) it.copy(on = on) else it } })
        })
        c.addView(button("+ 추가", false) { editAlert(null) }, lp(8))
    }

    private fun gives(c: LinearLayout) {
        c.addView(toggle("후원 저장", st.giveOn) { st.giveOn = it; draw() })
        c.addView(text("채팅창에 아래 말이 모두 든 줄이 새로 뜨면 시트에 그대로 저장해요", 13f, App.SUB))
        c.addView(edit("찾을 말", st.giveWords) { ask("찾을 말 (쉼표로 구분)", st.giveWords, "", 60) { if (it.isNotBlank()) st.giveWords = it; draw() } }, lp(4))
    }

    private fun messages(c: LinearLayout) {
        fun one(label: String, v: String, save: (String) -> Unit) = c.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, px(7), 0, px(7))
            addView(text(label, 13f, App.SUB)); addView(text("${v.ifEmpty { "없음" }}  ›", 15f, App.TEXT))
            setOnClickListener { ask(label, v, "", Alert.MAX) { save(it.trim()); draw() } }
        })
        one("분배금 지급", st.msgPaid) { st.msgPaid = it }
        one("카오개 지급", st.msgKaoga) { st.msgKaoga = it }
        one("이미 받음", st.msgAlready) { st.msgAlready = it }
        one("이미 받음 · 덧붙일 말", st.msgExtra) { st.msgExtra = it }
        c.addView(toggle("대상이 아니면 답하기", st.replyNone) { st.replyNone = it; draw() })
        if (st.replyNone) one("대상 아님", st.msgNone) { st.msgNone = it }
        c.addView(text("{대상자} {월} {금액} {개수} 는 자동으로 바뀌어요", 13f, App.SUB), lp(4))
    }

    private fun lookup(c: LinearLayout) {
        c.addView(text("이름을 넣으면 무엇을 줄지 미리 보여 줘요. 시트는 바뀌지 않아요", 13f, App.SUB))
        c.addView(button("이름 넣기", false) {
            ask("게임 이름", "", "", 20) { s ->
                thread {
                    val r = runCatching { Server(this).look(s.trim(), st.admin && st.picked.isNotEmpty(), true).text() }.getOrElse { it.message ?: "연결할 수 없어요" }
                    runOnUiThread { if (!isDestroyed) tell("${s.trim()}\n$r" + if (st.picked.isEmpty()) "\n\n(지급할 달을 고르지 않아 카오개만 봤어요)" else "") }
                }
            }
        }, lp(8))
    }

    private fun locked(c: LinearLayout) {
        if (!TradeScreen.READY) c.addView(text("준비 중 · 켜 두어도 아직 지급하지 않아요", 13f, App.BAD, true).apply {
            setPadding(px(10), px(8), px(10), px(8)); background = shape(App.SOFT, 10)
        })
    }

    private fun name(m: Month) = m.tab.removeSuffix(" 분배")

    // ---------- 알림 고치기 ----------
    private fun editAlert(a: Alert?) {
        var daily = a?.daily ?: true
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(22), px(10), px(22), 0) }
        val words = field(a?.text ?: "", "예: 8시 보탐 대기입니다", Alert.MAX); box.addView(words)
        box.addView(text("맨 앞에 @ 가 붙어 혈맹 채팅으로 가요", 12f, App.SUB))
        val clock = TimePicker(android.view.ContextThemeWrapper(this, android.R.style.Theme_Holo_Light_Dialog)).apply { setIs24HourView(true); hour = a?.hour ?: 20; minute = a?.min ?: 30 }
        val every = field((a?.every?.takeIf { it > 0 } ?: 60).toString(), "", 4).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val everyRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(every, LinearLayout.LayoutParams(px(90), LinearLayout.LayoutParams.WRAP_CONTENT)); addView(text("분마다", 16f, App.TEXT)) }
        lateinit var kind: TextView
        fun show() { kind.text = if (daily) "매일 정한 시각  ⇄" else "몇 분마다  ⇄"; clock.visibility = if (daily) View.VISIBLE else View.GONE; everyRow.visibility = if (daily) View.GONE else View.VISIBLE }
        kind = button("", false) { daily = !daily; show() }
        box.addView(kind, lp(10)); box.addView(clock); box.addView(everyRow, lp(8)); show()
        val d = AlertDialog.Builder(this).setTitle(if (a == null) "알림 추가" else "알림 고치기").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("저장", null).setNegativeButton("취소", null)
        if (a != null) d.setNeutralButton("삭제") { _, _ -> st.alerts = st.alerts.filter { it.id != a.id }; draw() }
        d.show().apply {
            getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val min = every.text.toString().toIntOrNull() ?: 0
                if (words.text.isBlank()) { words.error = "글을 적어 주세요"; return@setOnClickListener }
                if (!daily && min !in 1..1440) { every.error = "1~1440"; return@setOnClickListener }
                val n = Alert(a?.id ?: UUID.randomUUID().toString(), a?.on ?: true, words.text.toString().trim(), daily, clock.hour, clock.minute, min)
                st.alerts = if (a == null) st.alerts + n else st.alerts.map { if (it.id == n.id) n else it }
                dismiss(); draw()
            }
        }
    }

    // ---------- 처음 설정·업데이트 ----------
    private fun guide(n: Int) {
        st.guide = SetupGuide.after(st.guide, n, Build.VERSION.SDK_INT)
        when (n) {
            2 -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            4 -> if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            else -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { super.onRequestPermissionsResult(requestCode, permissions, grantResults); draw() }

    private fun update() {
        thread {
            val v = Updater.latestCode()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                when {
                    v == null -> tell("새 버전을 확인하지 못했어요.")
                    v <= Updater.currentCode(this) -> tell("최신 버전이에요.")
                    !Updater.canInstall(this) -> Updater.openInstallPermission(this)
                    else -> thread { val f = Updater.download(this) {}; runOnUiThread { if (f == null) tell("내려받지 못했어요.") else Updater.install(this, f) } }
                }
            }
        }
    }

    // ---------- 부품 ----------
    private fun px(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = px(r).toFloat() }
    private fun lp(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(top) }
    private fun text(s: String, size: Float, c: Int, bold: Boolean = false) = TextView(this).apply { text = s; textSize = size; setTextColor(c); if (bold) typeface = Typeface.DEFAULT_BOLD; setLineSpacing(0f, 1.15f) }
    private fun card(title: String, fill: (LinearLayout) -> Unit) = root.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(px(16), px(14), px(16), px(14)); background = shape(Color.WHITE, 16).apply { setStroke(px(1), App.LINE) }
        addView(text(title, 17f, App.DARK, true).apply { setPadding(0, 0, 0, px(8)) }); fill(this)
    }, lp(14))
    private fun button(s: String, filled: Boolean, f: () -> Unit) = text(s, 15f, if (filled) Color.WHITE else App.ACCENT, true).apply {
        gravity = Gravity.CENTER; setPadding(px(10), px(12), px(10), px(12)); background = shape(if (filled) App.ACCENT else App.SOFT, 12); setOnClickListener { f() }
    }
    private fun buttons(vararg b: Pair<String, () -> Unit>) = LinearLayout(this).apply {
        b.forEachIndexed { i, (s, f) -> addView(button(s, false, f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = px(6) }) }
    }
    private fun row(k: String, v: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(text(k, 14f, App.SUB), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)); addView(text(v, 15f, App.TEXT, true))
    }
    private fun edit(k: String, v: String, f: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(46); setOnClickListener { f() }
        addView(text(k, 14f, App.SUB), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
        addView(text("$v  ›", 15f, App.TEXT).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 3f))
    }
    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private fun switch(on: Boolean, f: (Boolean) -> Unit) = Switch(this).apply {
        isChecked = on; minHeight = px(48); minWidth = px(56)
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(App.ACCENT, 0xFFBDB3B5.toInt()))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(0xFFD9959E.toInt(), 0xFFD9D2D3.toInt()))
        setOnClickListener { f(isChecked) }
    }
    private fun toggle(s: String, on: Boolean, f: (Boolean) -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(text(s, 16f, App.TEXT, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(text(if (on) "ON" else "OFF", 14f, if (on) App.ACCENT else App.SUB, true)); addView(switch(on, f))
    }
    private fun field(v: String, hint: String, max: Int) = EditText(this).apply { setText(v); this.hint = hint; textSize = 16f; filters = arrayOf(InputFilter.LengthFilter(max)); setSelection(length()) }
    private fun tell(s: String) { AlertDialog.Builder(this).setMessage(s).setPositiveButton("확인", null).setOnDismissListener { if (!isDestroyed) draw() }.show() }
    private fun ask(title: String, v: String, hint: String, max: Int, number: Boolean = false, f: (String) -> Unit) {
        val e = field(v, hint, max).apply { if (number) inputType = InputType.TYPE_CLASS_NUMBER }
        val box = LinearLayout(this).apply { setPadding(px(22), px(8), px(22), 0); addView(e, lp(0)) }
        AlertDialog.Builder(this).setTitle(title).setView(box).setPositiveButton("저장") { _, _ -> f(e.text.toString()) }.setNegativeButton("취소", null).show()
    }
    private fun askNumber(title: String, v: Long, f: (Long) -> Unit) = ask(title, v.toString(), "", 11, true) { s -> s.toLongOrNull()?.takeIf { it > 0 }?.let(f); draw() }
}
