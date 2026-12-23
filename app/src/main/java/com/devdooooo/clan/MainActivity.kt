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

/** 설정 화면. 관리 시트에서 허용된 기기만 열림. 값을 바꾸면 바로 저장되고 화면을 다시 그림 */
class MainActivity : Activity() {
    private lateinit var st: Store
    private lateinit var root: LinearLayout
    /** 인증을 확인해 화면을 열었는지 */
    private var opened = false
    private var checking = false
    private var gate: AlertDialog? = null
    private var monthNote = ""
    private var loading = false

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
        // 방금 확인했으면(화면만 다시 만들어진 경우) 바로 엶
        opened = st.allowed && fresh(Server.okAt, 10)
    }

    override fun onResume() {
        super.onResume()
        if (gate != null) return
        draw()
        if (!opened || !fresh(Server.okAt, 10)) check() else if (!fresh(Server.monthsAt, 1)) loadMonths()
    }
    override fun onDestroy() { gate?.dismiss(); super.onDestroy() }

    private fun fresh(at: Long, min: Int) = at > 0 && android.os.SystemClock.elapsedRealtime() - at < min * 60_000L

    /** 인증 확인. 허용이 아니면 기기코드 창만 띄우고, 닫으면 앱도 꺼짐 */
    private fun check() {
        if (checking) return
        checking = true
        thread {
            val err = Server(this).check()
            runOnUiThread {
                checking = false
                if (isDestroyed) return@runOnUiThread
                when {
                    err != null -> if (!opened) block("서버에 연결하지 못했어요", "$err\n\n앱을 다시 열어 주세요.", false)
                    !st.allowed -> needAuth()
                    else -> { opened = true; TapService.instance?.showBar(); draw(); loadMonths() }
                }
            }
        }
    }

    internal fun needAuth() {
        opened = false
        TapService.instance?.run { stop("인증 ${st.state}"); hideBar() }
        val (title, body) = when (st.state) {
            "만료" -> "사용 기간이 끝났어요" to "관리자에게 기기코드를 보내 연장해 주세요."
            "혈맹 없음" -> "혈맹이 아직 정해지지 않았어요" to "관리자에게 기기코드를 보내 혈맹을 등록해 주세요."
            "기기키 다름" -> "기기 정보가 바뀌었어요" to "관리자에게 기기코드를 보내 다시 인증받아 주세요."
            else -> "기기 인증이 필요해요" to "관리자에게 기기코드를 보내 인증을 받아 주세요."
        }
        block(title, "기기코드\n${Util.code(this)}\n\n$body\n인증되면 앱을 다시 열어 주세요.", true)
    }

    private fun block(title: String, body: String, code: Boolean) {
        root.removeAllViews()
        val d = AlertDialog.Builder(this).setTitle(title).setMessage(android.text.SpannableString(body).apply {
            // 기기코드는 크고 굵게
            val at = body.indexOf(Util.code(this@MainActivity))
            if (at >= 0) for (s in listOf(android.text.style.RelativeSizeSpan(1.5f), android.text.style.StyleSpan(Typeface.BOLD))) setSpan(s, at, at + Util.code(this@MainActivity).length, 0)
        }).setCancelable(false).setPositiveButton("종료") { _, _ -> finishAndRemoveTask() }
        if (code) d.setNeutralButton("코드 복사", null)
        gate = d.show().apply {
            // 복사는 창을 닫지 않음
            getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("기기코드", Util.code(this@MainActivity)))
                (it as TextView).text = "복사됨"
            }
        }
    }

    private fun loadMonths() {
        if (loading) return
        loading = true; draw()
        thread {
            val err = Server(this).loadMonths()
            runOnUiThread { loading = false; monthNote = err ?: ""; if (!isDestroyed && opened) draw() }
        }
    }

    private fun a11y() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains("$packageName/") == true
    private fun noti() = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    // ---------- 화면 ----------
    private fun draw() {
        root.removeAllViews()
        root.addView(text("${App.TITLE}  v${Server.version(this)}", 22f, App.DARK, true))
        if (!opened) { root.addView(text("인증 확인 중…", 15f, App.SUB), lp(10)); return }
        root.addView(text(listOf(st.clan, st.role, if (st.expiry.length == 8) "${st.expiry.take(4)}.${st.expiry.substring(4, 6)}.${st.expiry.drop(6)}까지" else "").filter { it.isNotEmpty() }.joinToString(" · "), 15f, App.ACCENT, true), lp(4))
        val run = TapService.instance?.runner?.running == true
        root.addView(text(if (run) "● 동작 중" else "퍼플 게임 화면의 바에서 [시작]을 눌러 주세요", 14f, if (run) App.OK else App.SUB), lp(4))
        if (!a11y() || !noti()) card("처음 설정") { it.addView(SetupGuide(this, ::guide).apply { show(a11y(), noti(), st.guide) }) }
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
            c.addView(text("지금까지의 기록은 혈맹 분배 시트의 '지급기록'과 '후원' 탭에 있어요", 13f, App.SUB), lp(6))
            c.addView(row("기기코드", Util.code(this)), lp(10))
            c.addView(button("새 버전 확인", false) { update() }, lp(10))
        }
    }

    private fun pay(c: LinearLayout) {
        locked(c)
        val left = st.months.filter { it.tab in st.picked }
        c.addView(text("지급할 달", 13f, App.SUB, true), lp(8))
        when {
            loading && st.months.isEmpty() -> c.addView(text("달 목록을 불러오는 중…", 14f, App.SUB), lp(4))
            monthNote.isNotEmpty() -> c.addView(text("달 목록을 불러오지 못했어요\n$monthNote", 14f, App.BAD), lp(4))
            st.months.isEmpty() -> c.addView(text("분배 시트에 '26/12월 분배' 같은 이름의 탭이 없어요", 14f, App.BAD), lp(4))
        }
        for (m in st.months) {
            c.addView(CheckBox(this).apply {
                text = "${name(m)}  ·  ${if (m.people == 0) "모두 지급" else "남은 ${m.people}명 · ${money(m.sum)}"}" + if (m.noName > 0) "\n이름 확인 필요 ${m.noName}명" else ""
                textSize = 15f; setTextColor(App.TEXT); buttonTintList = ColorStateList.valueOf(App.ACCENT); minHeight = px(48)
                isChecked = m.tab in st.picked
                setOnClickListener {
                    // 고른 달이 바뀌면 다시 확인하고 켜도록 꺼 둠
                    st.picked = if (isChecked) st.picked + m.tab else st.picked - m.tab
                    st.payOn = false
                    draw()
                }
            })
        }
        c.addView(button(if (loading) "불러오는 중…" else "달 목록 새로고침", false) { loadMonths() }, lp(4))
        c.addView(toggle("분배금 지급", st.payOn) { on ->
            when {
                !on -> { st.payOn = false; draw() }
                left.isEmpty() -> tell("지급할 달을 먼저 골라 주세요.")
                else -> AlertDialog.Builder(this).setTitle("분배금 지급을 켤까요?")
                    .setMessage(left.sortedBy { it.tab.length }.joinToString("\n") { "${name(it)} · ${it.people}명 · ${money(it.sum)}" } + "\n\n모두 ${left.sumOf { it.people }}명 · ${money(left.sumOf { it.sum })} 아데나")
                    .setPositiveButton("켜기") { _, _ -> st.payOn = true }.setNegativeButton("취소", null).setOnDismissListener { draw() }.show()
            }
        })
        c.addView(text("여러 달이면 오래된 달부터 교환 한 번에 한 달씩 줘요", 13f, App.SUB), lp(4))
        c.addView(edit("한 번에 최대", money(st.maxOnce)) { askNumber("한 번에 최대 (아데나)", st.maxOnce) { st.maxOnce = it } }, lp(8))
        c.addView(edit("하루 최대", money(st.maxDay)) { askNumber("하루 최대 (아데나)", st.maxDay) { st.maxDay = it } })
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
        c.addView(text("채팅창에 후원 메시지가 새로 뜨면 분배 시트 '후원' 탭에 그대로 저장해요", 13f, App.SUB))
        c.addView(edit("찾을 말", st.word("give")) {
            ask("찾을 말 (쉼표로 구분)", st.word("give"), "", Alert.MAX, back = if ("give" in st.ownWords) ({ save("give", null) }) else null) { save("give", it.trim()) }
        }, lp(4))
    }

    private fun messages(c: LinearLayout) {
        for (w in Word.values()) c.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, px(7), 0, px(7))
            val v = st.word(w.key)
            addView(text(w.label + if (w.key in st.ownWords) "  · 고침" else "", 13f, App.SUB))
            addView(text("", 15f, if (v.isEmpty()) App.SUB else App.TEXT).apply { text = android.text.TextUtils.concat(if (v.isEmpty()) w.empty else example(v), "  ›") })
            setOnClickListener { WordEditor(this@MainActivity).show(w, v, w.key in st.ownWords) { save(w.key, it) } }
        })
        c.addView(text("홍길동·12월 같은 색 글자는 받는 사람에 맞게 바뀌어요. 같은 혈맹의 군주·부군주가 함께 써요", 13f, App.SUB), lp(4))
    }

    /** 문구를 서버에 저장. 저장된 뒤에만 화면이 바뀜. null = 기본으로 */
    private fun save(k: String, v: String?) {
        thread { val err = Server(this).setWord(k, v); runOnUiThread { if (!isDestroyed) { if (err != null) tell("저장하지 못했어요\n$err") else draw() } } }
    }

    private fun lookup(c: LinearLayout) {
        c.addView(text("이름을 넣으면 무엇을 줄지 미리 보여 줘요. 시트는 바뀌지 않아요", 13f, App.SUB))
        c.addView(button("이름 넣기", false) {
            ask("게임 이름", "", "", 20) { s ->
                thread {
                    val r = runCatching { Server(this).look(s.trim(), st.picked.isNotEmpty(), true).text() }.getOrElse { it.message ?: "연결할 수 없어요" }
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
    private fun ask(title: String, v: String, hint: String, max: Int, number: Boolean = false, back: (() -> Unit)? = null, f: (String) -> Unit) {
        val e = field(v, hint, max).apply { if (number) inputType = InputType.TYPE_CLASS_NUMBER }
        val box = LinearLayout(this).apply { setPadding(px(22), px(8), px(22), 0); addView(e, lp(0)) }
        AlertDialog.Builder(this).setTitle(title).setView(box).setPositiveButton("저장") { _, _ -> f(e.text.toString()) }.setNegativeButton("취소", null)
            .apply { if (back != null) setNeutralButton("기본으로") { _, _ -> back() } }.show()
    }
    private fun askNumber(title: String, v: Long, f: (Long) -> Unit) = ask(title, v.toString(), "", 11, true) { s -> s.toLongOrNull()?.takeIf { it > 0 }?.let(f); draw() }
}
