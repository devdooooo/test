package com.devdooooo.hunt

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.text.InputFilter
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * 설정 화면의 두 앱 공통 부분: 헤더·탭, 카드·버튼·숫자 칸 모양, 인증·상태·업데이트·처음 설정·문제 신고.
 * 카드의 내용과 순서는 앱 폴더의 MainActivity 가 정함.
 */
abstract class SettingsActivity : Activity() {
    /** 아래 탭: 아이콘 글자, 이름 */
    protected abstract val tabs: List<Pair<String, String>>
    /** 헤더의 앱 이름 아래 한 줄 */
    protected abstract val subtitle: String
    /** 상태 카드의 플로팅 바 줄 */
    protected abstract fun barShownText(): String
    protected abstract val barHiddenText: String
    /** 화면의 상태 글을 새로 고칠 때 앱 전용 글도 */
    protected open fun onRefresh() {}
    /** [플로팅 바]를 누른 뒤 안내 */
    protected open fun barReopenedText() = "화면 위쪽 가운데에 띄웠어요"

    // ---- 색 (앱 아이콘과 같은 계열, AppSpec.theme) ----
    protected val BG = App.theme.bg                // 바탕
    protected val CARD = Color.WHITE
    protected val TEXT = App.theme.text            // 본문
    protected val SUB = App.theme.sub              // 보조 글자
    protected val LINE = App.theme.line            // 구분선
    protected val ACCENT = App.theme.accent        // 주 색
    protected val ACCENT_DARK = App.theme.dark
    protected val ACCENT_SOFT = App.theme.soft     // 연한 주 색
    protected val FIELD = App.theme.field          // 입력칸
    protected val OK = App.theme.accent
    protected val DANGER = 0xFFD93636.toInt()
    protected lateinit var p: Prefs
    protected val ui = Handler(Looper.getMainLooper())
    protected lateinit var root: LinearLayout
    protected lateinit var statusText: TextView
    protected lateinit var spotText: TextView
    protected lateinit var logText: TextView
    protected lateinit var licText: TextView
    private lateinit var licTop: TextView
    protected lateinit var updateBtn: TextView
    private lateinit var checkBtn: TextView
    protected var updating = false
    private val updatePrefs by lazy { getSharedPreferences("update", MODE_PRIVATE) }
    private val updateListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "latestCode" || key == "latestName") {
            if (!isFinishing && !isDestroyed && !updating && ::updateBtn.isInitialized) {
                showSavedUpdate()
            }
        }
    }
    protected val dp get() = resources.displayMetrics.density
    protected lateinit var pages: Array<LinearLayout>
    protected var selectTab: (Int) -> Unit = {}

    /** 이 화면을 만들 때까지 반영된 실시간 저장 횟수 */
    private var liveSaveCount = LivePanel.saveCount

    override fun onResume() {
        super.onResume()
        RecentExit.open(this)
        val latest = LivePanel.saveCount
        if (liveSaveCount != latest) {
            liveSaveCount = latest
            recreate()
            return
        }
        profileNotice?.let { profileNotice = null; Notice.show(this, it) }
        OtherBar.use(this)
        if (!isA11yOn()) setupFold.show(true)   // 아직 할 설정이 있으면 접어 두었어도 보이게
        refresh()
        // 설치 화면에서 돌아왔는데 버전이 그대로면 → 설치가 안 된 것 → 권한 바로가기 안내
        if (installAt > 0 && System.currentTimeMillis() - installAt > 2500) {
            val code = installCode; installAt = 0
            if (Updater.currentCode(this) < code) installHelp("v${Updater.nameOf(this, code)} 설치가 끝나지 않았어요")
        }
        if (!updating) {
            showSavedUpdate()
            val now = System.currentTimeMillis()
            val last = updatePrefs.getLong("lastAutoCheck", 0L)
            if (last == 0L || now < last || now - last >= 60 * 60_000L) {
                checkUpdate(install = false, automatic = true)
            }
        }
    }

    protected fun refresh() {
        val a11y = isA11yOn()
        if (a11y) p.setupStep = 3   // 한 번 켰으면 제한은 풀린 것 → 나중에 꺼져도 다시 켜기만 하면 됨
        setupGuide.show(a11y, notiOn(), p.setupStep)
        permList.show(permissions(a11y))
        // 설정 화면에서 돌아왔으면 다음에 할 단계가 보이게
        if (setupOpened) { setupOpened = false; setupGuide.post { setupGuide.current?.let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height)) } } }
        val lines = mutableListOf<String>()
        lines += if (a11y) "✓ 접근성 켜짐" else "✗ 접근성 꺼짐 · 처음 설정 ${SetupGuide.step(false, false, p.setupStep)}번을 해 주세요"
        if (a11y) lines += if (TapService.instance?.overlayShown == true) barShownText() else barHiddenText
        val miss = p.missing()
        lines += if (miss.isEmpty()) "✓ 버튼 설정 완료" else "✗ 버튼 설정 필요: " + miss.joinToString(", ")
        if (p.lastStop.isNotEmpty()) lines += "마지막 정지: ${StopWhy.notice(p.lastStop).takeIf { !p.lastStop.contains("완료") } ?: p.lastStop}"
        statusText.text = lines.joinToString("\n")
        statusText.setTextColor(if (a11y && miss.isEmpty()) OK else DANGER)

        spotText.text = Spot.values().filter { it.tpl != null || it.optional }.joinToString("\n") { s ->
            val st = when {
                s.optional -> if (p.isOn(s)) "켜짐" else "꺼짐"
                Vision.hasUser(this, s.tpl!!) -> "★ 등록한 이미지"
                else -> "기본 이미지"
            }
            "  ${s.label} · $st"
        }
        keyButtons.forEach { (sp, tv) -> tv.text = keyText(sp) }
        logText.text = DLog.sizeText()
        attackState?.text = attackText()
        if (p.attackTele && AttackNoti.allowed(this)) AttackNoti.rebind(this)   // 업데이트 뒤 끊겼을 수 있음
        onRefresh()
        folds.forEach { it.update() }
        showLicense()
        Thread {
            License.checkOnline(this)
            ui.post {
                if (isFinishing || isDestroyed) return@post
                showLicense()
                // 서버 확인 결과 관리자 권한이 바뀌었으면 화면을 다시 그림 (관리자 칸 숨기기·보이기)
                if (p.admin != adminShown) { DLog.init(this); recreate() }
            }
        }.start()
    }

    /** 인증 상태. 카드는 홈 맨 아래라서, 인증이 안 됐거나 만료됐으면 맨 위에도 한 줄 (Doo 12/23) */
    private fun showLicense() {
        val ok = License.isLicensed(this); val can = License.canRun(this)
        licText.text = License.statusText(this) + "\n기기코드 " + License.deviceCode(this)
        licText.setTextColor(if (ok) OK else if (can) SUB else DANGER)
        licTop.visibility = if (ok) android.view.View.GONE else android.view.View.VISIBLE
        licTop.text = License.statusText(this) + "\n인증하러 가기 ▼"
        licTop.setTextColor(if (can) ACCENT_DARK else DANGER)
        licFold.update()
    }

    /** 지금 화면을 그릴 때 관리자였는지 */
    protected var adminShown = false

    protected val keyButtons = LinkedHashMap<Spot, TextView>()

    /** 행동의 키를 보여 주는 글 */
    protected open fun keyText(sp: Spot): String = p.key(sp).label

    /** 행동의 키 고르기 */
    protected open fun pickKey(sp: Spot) = pickKeyFrom(sp) { p.setKey(sp, it) }

    protected fun pickKeyFrom(sp: Spot, save: (Key) -> Unit) {
        val opts = Key.values()
        val dialog = ThemeWindow(this, R.drawable.win_keyboard, sp.label)
        dialog.keyGrid(opts.map { it.label }, keyText(sp)) { i ->
            save(opts[i])
            if (opts[i] == Key.POS) Notice.show(this, "게임 화면의 플로팅 바 [위치]에서 마커를 옮겨 주세요", long = true)
            refresh()
        }
        dialog.buttons(left = "닫기")
        showProfileWindow(dialog)
    }

    protected fun keyRow(parent: LinearLayout, sp: Spot) {
        if (parent.childCount > 0) divider(parent)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(4), 0, px(4)) }
        row.addView(TextView(this).apply { text = sp.label + if (sp.required) " *" else ""; textSize = 14f; setTextColor(TEXT) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        // 사냥 설정의 고르기 버튼(segment)과 같은 모양 — 큰 버튼, 둥근 모서리 12, 테두리, 굵은 글씨 (Doo 12/23)
        val tv = TextView(this).apply {
            text = keyText(sp); textSize = 15.5f; setTextColor(ACCENT_DARK); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            background = GradientDrawable().apply { setColor(FIELD); cornerRadius = 12 * dp; setStroke(px(1), LINE) }
            setPadding(px(10), px(8), px(10), px(8))
            setOnClickListener { pickKey(sp) }
        }
        keyButtons[sp] = tv
        row.addView(tv, LinearLayout.LayoutParams(px(132), px(46)).apply { leftMargin = px(8) })
        parent.addView(row)
    }

    protected fun isA11yOn(): Boolean {
        val want = ComponentName(this, App.service).flattenToString()
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { it.equals(want, ignoreCase = true) }
    }

    protected lateinit var setupGuide: SetupGuide
    private lateinit var permList: PermissionList

    /** 지금 권한 상태. '제한된 설정 허용'은 앱이 읽을 수 없어 켜짐·꺼짐으로 말하지 않음 */
    private fun permissions(a11y: Boolean) = listOfNotNull(
        PermissionList.Item("접근성", "필수 · 화면 누르기", PermissionList.state(a11y, need = true)) { openSetup(if (p.setupStep <= 1) 1 else 3) },
        if (Build.VERSION.SDK_INT >= 33) PermissionList.Item("제한된 설정 허용", "앱 정보의 오른쪽 위 ⋮ 에서 확인", PermissionList.State.UNKNOWN) { openSetup(2) } else null,
        PermissionList.Item("알림", "사냥이 멈추면 알림", PermissionList.state(notiOn(), need = true)) { openSetup(4) },
        PermissionList.Item("알림 접근", if (p.attackTele) "필요 · 공격 알림이 오면 텔레포트" else "선택 · 공격 알림이 오면 텔레포트", PermissionList.state(AttackNoti.allowed(this), need = p.attackTele)) { openNotiAccess() },
        PermissionList.Item("앱 설치 허용", "선택 · 앱 안에서 업데이트", PermissionList.state(Updater.canInstall(this), need = false)) {
            runCatching { Updater.openInstallPermission(this) }.onFailure { Notice.show(this, "그 화면을 열 수 없어요. 설정에서 직접 찾아 주세요", long = true) }
        },
    )
    private var setupOpened = false

    private fun notiOn() = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()

    /** 처음 설정 [n번] 버튼 */
    private fun openSetup(n: Int) {
        p.setupStep = SetupGuide.after(p.setupStep, n, Build.VERSION.SDK_INT); setupOpened = true
        if (n == 4) { askNotification(); return }
        runCatching {
            startActivity(if (n == 2) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                else Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }.onFailure { Notice.show(this, "그 화면을 열 수 없어요. 설정에서 직접 찾아 주세요", long = true) }
    }

    protected fun askNotification() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)
            // 이미 거부된 상태면 팝업이 안 뜨므로 잠시 뒤 앱 알림 설정으로
            ui.postDelayed({
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !isFinishing)
                    openNotiSettings()
            }, 1500)
        } else {
            if (notiOn()) Notice.show(this, "알림 권한이 이미 허용돼 있어요")
            openNotiSettings()
        }
    }

    protected fun openNotiSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    protected var installAt = 0L
    protected var installCode = 0L

    /** 업데이트 설치가 안 될 때: 권한·차단 설정으로 바로 가는 목록 */
    protected fun installHelp(reason: String?) {
        val items = arrayOf(
            "① '이 출처의 앱 설치' 허용 (${App.title})" + if (Updater.canInstall(this)) "  ✓ 허용됨" else "  ⚠ 꺼져 있음",
            "② 보안 위험 자동 차단 끄기 (삼성: 보안 및 개인정보 보호)",
            "③ 앱 정보 · 권한 (${App.title})",
            "④ 브라우저로 직접 받기 (다운로드 후 파일 눌러 설치)",
            "⑤ 다시 받아서 설치",
        )
        val dialog = ThemeWindow(this, R.drawable.win_build, "설치가 안 될 때", reason.orEmpty())
        items.forEachIndexed { i, item ->
            dialog.option(item) {
                runCatching {
                    when (i) {
                        0 -> Updater.openInstallPermission(this)
                        1 -> startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        2 -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        3 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.APK)))
                        else -> checkUpdate(install = true, forceCheck = true)
                    }
                }.onFailure { Notice.show(this, "그 화면을 열 수 없어요. 설정에서 직접 찾아 주세요", long = true) }
            }
        }
        dialog.buttons(left = "닫기")
        showProfileWindow(dialog)
    }

    protected var newCode = 0L

    protected fun showNew(code: Long) {
        newCode = code
        updateBtn.text = "⬆ v${Updater.nameOf(this, code)} 업데이트"
        updateBtn.setTextColor(Color.WHITE)
        updateBtn.background = GradientDrawable().apply { setColor(DANGER); cornerRadius = 14 * dp }
    }

    protected fun showLatest(cur: Long) {
        newCode = 0L
        updateBtn.text = "✓ 최신 버전 v${Updater.currentName(this)}"
        updateBtn.setTextColor(ACCENT)
        updateBtn.background = GradientDrawable().apply { setColor(ACCENT_SOFT); cornerRadius = 14 * dp }
    }

    /** 마지막으로 성공한 확인 결과를 표시 */
    private fun showSavedUpdate() {
        val cur = Updater.currentCode(this)
        val code = updatePrefs.getLong("latestCode", 0L)
        when {
            code > cur -> {
                Updater.latestName = updatePrefs.getString("latestName", null)
                showNew(code)
            }
            code > 0L -> showLatest(cur)
            else -> {
                newCode = 0L
                updateBtn.text = "현재 버전 v${Updater.currentName(this)}"
                updateBtn.setTextColor(ACCENT)
                updateBtn.background = GradientDrawable().apply { setColor(ACCENT_SOFT); cornerRadius = 14 * dp }
            }
        }
    }

    private fun startUpdate(code: Long) {
        if (updating || isFinishing || isDestroyed) return
        if (!Updater.canInstall(this)) {
            Notice.show(this, "'이 출처의 앱 설치'를 허용한 뒤 다시 눌러 주세요", long = true)
            Updater.openInstallPermission(this)
            return
        }
        updating = true
        download(code)
    }

    /** 자동 확인은 조용히, 직접 확인은 결과 안내. 설치 도움말에서만 확인 뒤 바로 설치 */
    protected fun checkUpdate(install: Boolean, automatic: Boolean = false, forceCheck: Boolean = false) {
        if (updating || isFinishing || isDestroyed) return
        if (install && !forceCheck && newCode > 0L) {
            startUpdate(newCode)
            return
        }

        updating = true
        val prefs = updatePrefs
        if (automatic) {
            // 실패해도 한 시간 동안 다시 확인하지 않음
            prefs.edit().putLong("lastAutoCheck", System.currentTimeMillis()).apply()
        } else {
            checkBtn.text = "확인 중…"
        }

        Thread {
            val release = Updater.latestRelease()
            if (release != null) {
                val edit = prefs.edit()
                    .putLong("latestCode", release.code)
                    .putString("latestName", release.name)
                if (!automatic) edit.putLong("lastAutoCheck", System.currentTimeMillis())
                edit.apply()
            }
            ui.post {
                updating = false
                if (isFinishing || isDestroyed) return@post
                checkBtn.text = "버전 확인"
                showSavedUpdate()
                if (automatic) return@post

                when {
                    release == null -> Notice.show(this,
                        "버전을 확인하지 못했어요. 인터넷을 확인하고 잠시 뒤 다시 눌러 주세요", long = true)
                    release.code <= Updater.currentCode(this) ->
                        Notice.show(this, "최신 버전이에요 (v${Updater.currentName(this)})")
                    install && forceCheck -> startUpdate(release.code)
                    else -> {
                        val name = Updater.nameOf(this, release.code)
                        Notice.show(this, "새 버전 v${name}이 있어요. 빨간 버튼을 누르면 업데이트해요", long = true)
                    }
                }
            }
        }.start()
    }

    protected fun download(code: Long) {
        updateBtn.text = "v${Updater.nameOf(this, code)} 받는 중… 0%"
        Thread {
            val f = Updater.download(this) { pct ->
                ui.post {
                    if (!isFinishing && !isDestroyed) {
                        updateBtn.text = "v${Updater.nameOf(this, code)} 받는 중… ${pct}%"
                    }
                }
            }
            ui.post {
                updating = false
                if (isFinishing || isDestroyed) return@post
                if (f == null) { updateBtn.text = "받기 실패 · 다시 시도"; installHelp("새 버전을 받지 못했어요") }
                else {
                    showNew(code)
                    try { Updater.install(this, f); installAt = System.currentTimeMillis(); installCode = code }
                    catch (e: Exception) { installHelp("설치 화면을 열지 못했어요") }
                }
            }
        }.start()
    }

    // ---------- 화면 조각 ----------
    protected fun px(v: Int) = (v * dp).toInt()

    protected fun heading(s: String) = TextView(this).apply {
        text = s; textSize = 24f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD
    }.also { root.addView(it) }

    protected fun sub(s: String) = TextView(this).apply {
        text = s; textSize = 13.5f; setTextColor(SUB); setLineSpacing(0f, 1.3f)
        setPadding(0, px(6), 0, px(4))
    }

    protected fun card(head: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = 18 * dp }
            elevation = 2 * dp
            setPadding(px(18), px(16), px(18), px(16))
        }
        // 제목: 왼쪽 색 막대 + 굵은 글자
        c.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(android.view.View(this@SettingsActivity).apply {
                background = GradientDrawable().apply { setColor(ACCENT); cornerRadius = 3 * dp }
            }, LinearLayout.LayoutParams(px(4), px(18)).apply { rightMargin = px(10) })
            addView(TextView(this@SettingsActivity).apply { text = head; textSize = 16f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD })
        })
        root.addView(c, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(14); leftMargin = px(2); rightMargin = px(2)
        })
        return c
    }

    /** 접고 펼치는 칸의 제목·요약·내용. [summary] = 접혀 있을 때 보이는 지금 값 한 줄 */
    protected inner class Fold(private val key: String, private val def: Boolean, private val head: android.view.View, private val name: String,
                               private val arrow: TextView, private val sum: TextView, val body: LinearLayout, private val summary: () -> String) {
        private var on = p.isOpen(key, def)
        init { val tap = android.view.View.OnClickListener { p.setOpen(key, !on); show(!on) }; head.setOnClickListener(tap); sum.setOnClickListener(tap); show(on) }
        /** 저장하지 않고 펼치거나 접기 */
        fun show(open: Boolean) {
            on = open
            body.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            arrow.text = if (on) "접기 ▲" else "펼치기 ▼"
            head.contentDescription = "$name, " + if (on) "펼쳐짐" else "접힘"
            update()
        }
        fun update() {
            val s = if (on) "" else summary()
            sum.text = s; sum.visibility = if (s.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        }
    }
    private val folds = ArrayList<Fold>()
    /** 가장 마지막에 만든 접는 칸 */
    protected val lastFold get() = folds.last()

    private fun arrowText() = TextView(this).apply { textSize = 13f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD; setPadding(px(8), 0, 0, 0) }
    private fun sumText() = TextView(this).apply {
        textSize = 14f; setTextColor(SUB); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, px(2), 0, px(4))
    }
    private fun foldBody() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    /** 제목을 누르면 접고 펼치는 카드 (Doo 12/23). 돌려주는 칸에 내용을 넣음. 펼친 상태는 기억함 */
    protected fun fold(head: String, open: Boolean = false, summary: () -> String = { "" }): LinearLayout {
        val c = card(head)
        c.setPadding(px(18), px(8), px(18), px(10))
        val row = c.getChildAt(0) as LinearLayout
        row.minimumHeight = px(44)
        (row.getChildAt(1) as TextView).layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        val arrow = arrowText(); row.addView(arrow)
        val sum = sumText(); c.addView(sum)
        val body = foldBody(); c.addView(body)
        folds += Fold(head, open, row, head, arrow, sum, body, summary)
        return body
    }

    /** 카드 안에서 물건 하나를 접고 펼치는 칸 */
    protected fun foldItem(parent: LinearLayout, name: String, key: String, summary: () -> String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(12), px(4), px(12), px(8))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = 14 * dp; setStroke(px(1), LINE) }
        }
        parent.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
        val arrow = arrowText()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(44)
            addView(TextView(this@SettingsActivity).apply { text = name; textSize = 18f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(arrow)
        }
        val sum = sumText(); val body = foldBody()
        box.addView(row); box.addView(sum); box.addView(body)
        folds += Fold(key, false, row, name, arrow, sum, body, summary)
        return body
    }

    protected fun onOff(v: Boolean) = if (v) "켜짐" else "꺼짐"
    /** 접힌 줄에 보이는 개수 유지 값 */
    protected fun keepText(on: Boolean, less: Int, keep: Int) = if (on && less > 0) "$less 미만 → $keep" else "꺼짐"
    /** 여러 물건을 한 줄로 줄여 보일 때: 이름과 채울 개수 */
    protected fun keepShort(name: String, on: Boolean, less: Int, keep: Int) = if (on && less > 0) "$name $keep" else "$name 꺼짐"

    /** 버튼: primary = 주 색 채움(흰 글자), 아니면 연한 색 */
    protected fun button(parent: LinearLayout, label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 14.5f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) Color.WHITE else ACCENT)
        background = GradientDrawable().apply { setColor(if (primary) ACCENT else ACCENT_SOFT); cornerRadius = 14 * dp }
        foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22000000), null,
            GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = 14 * dp })
        setPadding(px(12), px(13), px(12), px(13))
        setOnClickListener { onClick() }
    }.also {
        parent.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })
    }

    /** '퍼플 버튼' 탭의 [퍼플 키 초기화]: 확인 창은 게임 화면에서 뜸 */
    protected fun purpleKeyCard() {
        val c = card("퍼플 키 초기화")
        c.addView(sub("F1~F12, Alt+G, Tab, ESC, ATS를 게임 오른쪽 검은 곳에 놓고, 안 쓰는 버튼은 왼쪽 위로 모아요.\n없는 버튼은 만들고 자리까지 저장해요. 버튼을 지우지는 않아요.\n누른 뒤 퍼플 게임 화면으로 돌아가면 확인 창이 떠요."))
        button(c, "퍼플 키 초기화", primary = true) {
            if (TapService.instance == null) { Notice.show(this, "먼저 접근성에서 ${App.titleObj} 켜 주세요"); return@button }
            PurpleKeyRunner.ask()
            OtherBar.use(this)
            Notice.show(this, "퍼플 게임 화면을 열면 확인 창이 떠요", long = true)
        }
    }

    /** 카드 안 줄 사이 얇은 구분선 */
    protected fun divider(parent: LinearLayout) {
        parent.addView(android.view.View(this).apply { setBackgroundColor(LINE) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(1)).apply { topMargin = px(2); bottomMargin = px(2) })
    }

    protected fun num(parent: LinearLayout, label: String, value: Int, validate: ((Int) -> String?)? = null, save: (Int) -> Unit) {
        if (parent.childCount > 0) divider(parent)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(8), 0, px(8)) }
        row.addView(TextView(this).apply { text = label; textSize = 14f; setTextColor(TEXT); setLineSpacing(0f, 1.15f) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(10) })
        val et = EditText(this).apply {
            setText(value.toString()); textSize = 15f; inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER; setSingleLine(); setTextColor(ACCENT_DARK); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { setColor(FIELD); cornerRadius = 12 * dp; setStroke(px(1), LINE) }
            setPadding(px(8), px(8), px(8), px(8))
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val n = s?.toString()?.toIntOrNull()
                if (validate != null) {
                    et.error = validate(n ?: 0)
                    if (et.error != null) return
                }
                n?.let(save)
            }
        })
        row.addView(et, LinearLayout.LayoutParams(px(84), LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
    }

    /** 큰 버튼을 나란히 놓고 하나 고르기 (고른 것만 색이 채워짐). [selected] = -1 이면 고른 것 없음 */
    protected fun segment(parent: LinearLayout, labels: List<String>, selected: Int, top: Int = 6, pick: (Int) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        labels.forEachIndexed { i, label ->
            val on = i == selected
            row.addView(TextView(this).apply {
                text = if (on) "✓ $label" else label; textSize = 15.5f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (on) Color.WHITE else TEXT); setPadding(px(4), px(4), px(4), px(4))
                // 늘 한 줄: 좁은 폰이나 글자를 키운 폰에서는 글자가 칸에 맞게 작아짐 (Doo 12/23)
                maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(px(9), textSize.toInt().coerceAtLeast(px(10)), 1, android.util.TypedValue.COMPLEX_UNIT_PX)
                background = GradientDrawable().apply { setColor(if (on) ACCENT else FIELD); cornerRadius = 12 * dp; if (!on) setStroke(px(1), LINE) }
                contentDescription = label; isSelected = on
                setOnClickListener { pick(i) }
            }, LinearLayout.LayoutParams(0, px(46), 1f).apply { if (i > 0) leftMargin = px(6) })
        }
        parent.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(top) })
    }

    /** [segment] + 누르면 바로 저장하고 다시 그림 */
    protected fun pickOne(parent: LinearLayout, labels: List<String>, selected: Int, save: (Int) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun draw(cur: Int) { box.removeAllViews(); segment(box, labels, cur, top = 0) { i -> if (i != cur) { save(i); draw(i) } } }
        draw(selected)
        parent.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) })
    }

    /** 카드 안 작은 제목 */
    protected fun title(parent: LinearLayout, s: String) = parent.addView(TextView(this).apply {
        text = s; textSize = 15.5f; setTextColor(ACCENT_DARK); typeface = Typeface.DEFAULT_BOLD; setPadding(0, px(12), 0, px(2))
    })

    /** 두 앱의 사냥터 고르기 글자 (Doo 12/23) */
    protected val AREAS = listOf("일반 · 축순", "PC방 · 오라클")

    /**
     * 물건 개수 유지: [less]개 미만이면 [keep]개까지. 아래에 지금 설정이면 몇 개를 사는지 예를 보여 줌.
     * [floor] = 이 값보다 낮은 '미만'은 이 값으로 봄 (화살: 사냥 중 귀환 기준), [unit] = 한 번에 사는 묶음
     */
    protected fun keepNums(parent: LinearLayout, less: Int, keep: Int, keepMax: Int, floor: Int = 0, unit: Int = 1, warehouse: Boolean = false, save: (Int, Int) -> Unit) {
        var a = less; var b = keep
        val hint = TextView(this).apply { textSize = 14f; setLineSpacing(0f, 1.2f); setPadding(0, px(8), 0, 0) }
        fun show() {
            val lim = maxOf(a, floor)
            val left = lim - 1
            val (msg, bad) = when {
                lim <= 0 -> "구매 기준이 0이면 구매하지 않아요." to true
                b < lim -> "채울 개수를 ${lim}개 이상으로 정해 주세요." to true
                warehouse -> "${left}개 남으면 ${b - left}개 꺼내요." to false
                else -> ((if (floor > a) "사냥 중 귀환 기준에 맞춰 ${floor}개 미만이면 구매해요.\n" else "") +
                    "${left}개 남으면 ${(b - left) / unit * unit}개 구매") to false
            }
            hint.text = msg; hint.setTextColor(if (bad) DANGER else SUB)
        }
        fun line(what: String, value: Int, tail: String, set: (Int) -> Unit) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { text = what; textSize = 15.5f; setTextColor(TEXT) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(EditText(this).apply {
                setText(value.toString()); textSize = 20f; inputType = InputType.TYPE_CLASS_NUMBER; gravity = Gravity.CENTER; setSingleLine()
                filters = arrayOf(android.text.InputFilter.LengthFilter(5)); contentDescription = what
                setTextColor(ACCENT_DARK); typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { setColor(FIELD); cornerRadius = 12 * dp; setStroke(px(2), ACCENT) }
                setPadding(px(6), px(10), px(6), px(10))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { s?.toString()?.toIntOrNull()?.let { set(it); save(a, b); show() } }
                })
            }, LinearLayout.LayoutParams(px(104), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(TextView(this).apply { text = tail; textSize = 15.5f; setTextColor(TEXT); setPadding(px(8), 0, 0, 0); minWidth = (60 * resources.displayMetrics.scaledDensity).toInt() })
            parent.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
        }
        if (warehouse) {
            line("꺼내기 기준", less, "개 미만") { a = it.coerceIn(1, keepMax) }
        } else {
            line("구매 기준", less, "개 미만") { a = it.coerceIn(0, 99999) }
        }
        line("채울 개수", keep, "개") { b = it.coerceIn(1, keepMax) }
        show(); parent.addView(hint)
    }

    protected fun toggle(parent: LinearLayout, label: String, value: Boolean, save: (Boolean) -> Unit) {
        if (parent.childCount > 0) divider(parent)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val sw = Switch(this).apply {
            text = label; textSize = 14f; setTextColor(TEXT); isChecked = value
            setPadding(0, px(10), 0, px(10))
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(ACCENT, 0xFFFFFFFF.toInt()))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf(App.theme.track, 0xFFC9D3CD.toInt()))
            setOnCheckedChangeListener { _, on -> save(on) }
        }
        parent.addView(sw)
    }

    private var attackState: TextView? = null
    private fun attackText() = when {
        !p.attackTele -> "켜면 '알림 접근' 화면이 열려요. ${App.titleObj} 찾아 허용해 주세요."
        AttackNoti.allowed(this) -> "✓ 알림 접근 허용됨. 퍼플 앱의 알림도 켜 두세요."
        else -> "✗ 알림 접근이 꺼져 있어요. 아래 버튼을 눌러 ${App.titleObj} 허용해 주세요."
    }
    private fun openNotiAccess() {
        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { Notice.show(this, "그 화면을 열 수 없어요. 설정에서 '알림 접근'을 찾아 주세요", long = true) }
    }

    /** 다른 기기 접속 후 재접속: 켜고 끄기와 캐릭터 이름 (두 앱 공통) */
    protected fun rejoinRows(c: LinearLayout) {
        toggle(c, "다른 기기가 접속하면 1분 뒤 다시 접속", p.rejoinOn) { p.rejoinOn = it }
        divider(c)
        c.addView(TextView(this).apply { text = "다시 접속할 캐릭터 이름"; textSize = 14f; setTextColor(TEXT); setPadding(0, px(10), 0, px(4)) })
        c.addView(EditText(this).apply {
            setText(RejoinName.get(context)); hint = "비워 두면 단축칸 그림으로 찾아요"; textSize = 15f
            contentDescription = "다시 접속할 캐릭터 이름"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(android.text.InputFilter.LengthFilter(RejoinName.MAX))
            setSingleLine(); setTextColor(ACCENT_DARK); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { setColor(FIELD); cornerRadius = 12 * dp; setStroke(px(1), LINE) }
            setPadding(px(12), px(10), px(12), px(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = RejoinName.set(context, s?.toString().orEmpty())
            })
        })
        c.addView(sub("퍼플 목록에 보이는 캐릭터 이름을 그대로 적어 주세요. 계정 아이디나 비밀번호는 적지 마세요.\n이름은 이 기기에만 저장하고 서버, 로그, 공유 코드로 보내지 않아요."))
    }

    protected fun resumeRows(c: LinearLayout) {
        toggle(c, "비상 귀환 후 사냥 재개", p.urgentResume) { p.urgentResume = it }
        toggle(c, "문제 생기면 귀환 후 재개", p.troubleResume) { p.troubleResume = it }
        c.addView(sub("마을에서 HP·MP, 물품, 퍼플 버튼을 확인한 뒤 다시 사냥해요.\n10분 안에 2번 재개하고 또 문제가 생기면 멈춰요."))
    }

    /** 위험할 때 텔레포트 (두 앱 공통, Doo 12/24) */
    protected fun dangerCard() {
        val c = fold("위험할 때 텔레포트") {
            "HP " + (if (p.hpTele) "${p.hpTelePct}% 이하" else "꺼짐") + (if (p.teleHpDrop > 0) " · 1초에 ${p.teleHpDrop}%" else "") + " · 공격 알림 " + if (p.attackTele && !AttackNoti.allowed(this)) "권한 필요" else onOff(p.attackTele)
        }
        toggle(c, "HP가 낮으면 텔레포트", p.hpTele) { p.hpTele = it }
        num(c, "텔레포트 HP (% 이하)", p.hpTelePct) { p.hpTelePct = it.coerceIn(1, 95) }
        c.addView(sub("한 번 이동한 뒤에는 HP가 10% 넘게 회복하거나 10% 더 줄면 다시 이동해요."))
        num(c, "1초 안에 HP가 줄면 텔레포트\n(%, 0 = 끔)", p.teleHpDrop) { p.teleHpDrop = it.coerceIn(0, 100) }
        c.addView(sub("귀환 HP 이하면 텔레포트하지 않고 귀환해요."))
        toggle(c, "공격 알림이 오면 텔레포트", p.attackTele) {
            p.attackTele = it; attackState?.text = attackText(); permList.show(permissions(isA11yOn()))
            if (it && !AttackNoti.allowed(this)) openNotiAccess()
        }
        c.addView(sub("퍼플의 '캐릭터가 공격받고 있습니다' 알림을 확인해요."))
        attackState = sub(attackText()).also { c.addView(it) }
        button(c, "알림 접근 열기") { openNotiAccess() }
        num(c, "연속 알림 무시 (초)", p.attackQuietSec) { p.attackQuietSec = it.coerceIn(3, 600) }
        c.addView(sub("알림이 이 시간 동안 오지 않아야 다음 알림에 다시 이동해요."))
        if (p.admin) {
            toggle(c, "에틴이 보이면 텔레포트 (시험 중)", p.ettinTele) { p.ettinTele = it }
            c.addView(sub("관리자에게만 보여요. 에틴이 연속 두 번 보이면 이동해요."))
        }
    }

    /** 화면 틀: 위 고정 헤더 + 탭마다 페이지(스크롤) + 아래 탭 바. 돌려주는 값 = 헤더 (관리자 모드 탭에 씀) */
    protected fun buildPages(): LinearLayout {
        p = Prefs(this)
        DLog.init(this)
        window.statusBarColor = ACCENT_DARK
        window.navigationBarColor = Color.WHITE

        // ---- 화면: 위 페이지(스크롤) + 아래 탭 바 ----
        pages = Array(tabs.size) {
            LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(14), px(4), px(14), px(28)) }
        }
        val frame = android.widget.FrameLayout(this)
        val scrolls = pages.map { pg -> ScrollView(this).apply { addView(pg); visibility = android.view.View.GONE } }
        scrolls.forEach { frame.addView(it) }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            elevation = 12 * dp
            setPadding(px(6), px(6), px(6), px(6))
        }
        val tabViews = tabs.mapIndexed { i, (icon, label) ->
            TextView(this).apply {
                // 아이콘은 크게, 이름은 작게
                text = android.text.SpannableString("$icon\n$label").apply {
                    setSpan(android.text.style.RelativeSizeSpan(1.9f), 0, icon.length, 0)
                }
                textSize = 12f; gravity = Gravity.CENTER
                setLineSpacing(0f, 0.95f)
                setPadding(0, px(6), 0, px(8))
                setOnClickListener { selectTab(i) }
            }.also { tabBar.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        selectTab = { i ->
            scrolls.forEachIndexed { k, v -> v.visibility = if (k == i) android.view.View.VISIBLE else android.view.View.GONE }
            tabViews.forEachIndexed { k, v ->
                val on = k == i
                v.setTextColor(if (on) ACCENT else 0xFF8A9890.toInt())
                v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                v.alpha = if (on) 1f else 0.75f
                // 고른 탭은 연한 색 알약 배경
                v.background = if (on) GradientDrawable().apply { setColor(ACCENT_SOFT); cornerRadius = 16 * dp } else null
            }
            p.lastTab = i
        }
        // 맨 위 고정 헤더 (제목 7번 탭 = 관리자 모드)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(ACCENT_DARK, ACCENT))
            setPadding(px(18), px(14), px(18), px(16))
            elevation = 6 * dp
            addView(android.widget.ImageView(this@SettingsActivity).apply { setImageResource(R.mipmap.ic_launcher) },
                LinearLayout.LayoutParams(px(40), px(40)).apply { rightMargin = px(12) })
            addView(LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                // 좁은 화면·큰 글자에서는 제목이 두 줄로 나뉘지 않고 작아짐
                addView(TextView(this@SettingsActivity).apply {
                    text = App.title; textSize = 20f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; maxLines = 1; gravity = Gravity.CENTER_VERTICAL
                    setAutoSizeTextTypeUniformWithConfiguration(px(11), textSize.toInt().coerceAtLeast(px(12)), 1, android.util.TypedValue.COMPLEX_UNIT_PX)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (28 * resources.displayMetrics.scaledDensity).toInt()))
                addView(TextView(this@SettingsActivity).apply { text = "$subtitle · v${Updater.currentName(this@SettingsActivity)}"; textSize = 12f; setTextColor(0xCCFFFFFF.toInt()) })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            // 제목 오른쪽 작은 버튼: 어느 탭에서나 바로 띄움 (Doo 12/25)
            addView(TextView(this@SettingsActivity).apply {
                text = "플로팅 바"; textSize = 13f; maxLines = 1; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                setTextColor(ACCENT_DARK); contentDescription = "플로팅 바 띄우기"
                background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 18 * dp }
                setPadding(px(12), 0, px(12), 0)
                setOnClickListener { reopenBar() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(36)).apply { leftMargin = px(10) })
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(frame.apply { setBackgroundColor(BG) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(tabBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        // 안드로이드 15 화면 끝까지 그리기: 상태바·내비게이션바만큼 띄움 (헤더·탭이 가려지지 않게)
        // 헤더는 상태바 밑까지 색을 채우고 글자만 아래로, 탭 바는 내비게이션 바 위로
        outer.setOnApplyWindowInsetsListener { v, insets ->
            var l = 0; var t = 0; var r = 0; var b = 0
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                l = i.left; t = i.top; r = i.right; b = i.bottom
            } else {
                @Suppress("DEPRECATION")
                run { l = insets.systemWindowInsetLeft; t = insets.systemWindowInsetTop; r = insets.systemWindowInsetRight; b = insets.systemWindowInsetBottom }
            }
            v.setPadding(l, 0, r, 0)
            header.setPadding(px(18), t + px(14), px(18), px(16))
            tabBar.setPadding(px(6), px(6), px(6), b + px(6))
            insets
        }
        setContentView(outer)
        root = pages[0]
        return header
    }

    // ---- 설정 프로필 ----
    internal data class SavedProfile(val id: Int, val name: String, val savedAt: Long, val share: String)

    private var openedProfileWindow: ThemeWindow? = null

    private fun showProfileWindow(dialog: ThemeWindow) {
        if (isFinishing || isDestroyed) return
        openedProfileWindow?.dismiss()
        openedProfileWindow = dialog
        dialog.setOnDismissListener {
            if (openedProfileWindow === dialog) openedProfileWindow = null
        }
        dialog.show()
    }

    override fun onDestroy() {
        openedProfileWindow?.dismiss()
        openedProfileWindow = null
        super.onDestroy()
    }

    /** 자식 화면에서도 같은 창 교체와 종료 처리를 사용 */
    internal fun showSettingsWindow(dialog: ThemeWindow) {
        showProfileWindow(dialog)
    }

    private var profileSending = false
    /** 화면을 다시 그린 뒤 보여 줄 안내 (recreate 하면 지금 화면의 안내는 사라짐) */
    private companion object { var profileNotice: String? = null }

    private fun profileReady(load: Boolean = false): Boolean {
        when {
            profileSending -> Notice.show(this, "잠시만 기다려 주세요")
            load && Profile.busy() -> Notice.show(this, "사냥을 멈춘 뒤 불러와 주세요")
            else -> return true
        }
        return false
    }

    private fun profileCall(op: String, fields: JSONObject = JSONObject(), done: (JSONObject) -> Unit) {
        if (!profileReady()) return
        profileSending = true
        Notice.show(this, "잠시만 기다려 주세요")
        Thread {
            val result = Profile.call(applicationContext, op, fields)
            ui.post {
                profileSending = false
                if (isFinishing || isDestroyed) return@post
                if (result.optBoolean("ok")) done(result)
                else Notice.show(this, result.optString("msg").ifBlank { "프로필을 처리하지 못했어요" }, true)
            }
        }.start()
    }

    internal fun profileConfirmWindow(
        title: String,
        message: String,
        ok: String,
        danger: Boolean = false,
        icon: Int = R.drawable.win_save,
        action: () -> Unit
    ) {
        val dialog = ThemeWindow(this, icon, title)
        dialog.text(message)
        dialog.buttons("취소", ok, danger, action = action)
        showProfileWindow(dialog)
    }

    internal fun profileInputWindow(
        title: String,
        hint: String,
        ok: String,
        code: Boolean = false,
        done: (String) -> Unit
    ) {
        if (isFinishing || isDestroyed) return
        val dialog = ThemeWindow(this, if (code) R.drawable.win_download else R.drawable.win_save, title)
        val input = dialog.input(hint, code).apply {
            inputType = InputType.TYPE_CLASS_TEXT or
                (if (code) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            if (code) imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_FORCE_ASCII
            else filters = arrayOf(InputFilter.LengthFilter(20))
        }
        val error = dialog.errorText()

        fun showError(message: String) {
            error.text = message
            error.visibility = android.view.View.VISIBLE
            error.post {
                if (dialog.isShowing) {
                    error.requestRectangleOnScreen(
                        android.graphics.Rect(0, 0, error.width, error.height),
                        true
                    )
                }
            }
        }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                error.visibility = android.view.View.GONE
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        dialog.buttons("취소", ok, dismissOnClick = false) {
            var value = input.text.toString().trim()
            if (code) {
                value = value.replace("-", "").uppercase(Locale.ROOT)
                if (!value.matches(Regex("[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{8}"))) {
                    showError("공유 코드 8자리를 확인해 주세요")
                    return@buttons
                }
                value = value.take(4) + "-" + value.drop(4)
            } else if (value.isBlank()) {
                showError("이름을 입력해 주세요")
                return@buttons
            }
            dialog.dismiss()
            done(value)
        }
        showProfileWindow(dialog)
        dialog.keyboard(input)
    }

    private fun profileList(done: (List<SavedProfile>) -> Unit) {
        profileCall("profileList") { result ->
            val array = result.optJSONArray("items")
            if (array == null) {
                Notice.show(this, "프로필 목록을 읽지 못했어요")
                return@profileCall
            }
            val items = buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optInt("id")
                    if (id in 1..3) add(SavedProfile(id, obj.optString("name"),
                        obj.optLong("savedAt"), obj.optString("share")))
                }
            }
            done(items)
        }
    }

    private fun profileCode(code: String) {
        if (code.isBlank()) {
            Notice.show(this, "공유 코드를 받지 못했어요")
            return
        }
        profileCodeWindow(code)
    }

    internal fun profileCodeWindow(code: String) {
        val dialog = ThemeWindow(this, R.drawable.win_share, "공유 코드")
        dialog.codeBox(code)
        dialog.text("볼 수 있어요: 사냥·구매·위험 설정\n안 보여요: 버튼 위치, 키설정, 기기코드")
        dialog.buttons("닫기", "복사") {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("공유 코드", code))
            Notice.show(this, "공유 코드를 복사했어요")
        }
        showProfileWindow(dialog)
    }

    private fun profileShare(id: Int, on: Boolean) {
        profileCall("profileShare", JSONObject().put("id", id).put("on", on)) {
            if (on) profileCode(it.optString("share"))
            else Notice.show(this, "공유를 껐어요")
        }
    }

    private fun profileSave(id: Int, name: String) {
        if (!profileReady()) return
        val fields = JSONObject().put("id", id).put("name", name)
            .put("shared", Profile.shared(p)).put("buttons", Profile.buttons(this))
        profileCall("profileSave", fields) { result ->
            val savedId = result.optInt("id")
            val share = result.optString("share")
            if (savedId !in 1..3) {
                Notice.show(this, "저장한 프로필 번호를 확인하지 못했어요")
                return@profileCall
            }
            profileSavedWindow(savedId, name, share)
        }
    }

    internal fun profileSavedWindow(id: Int, name: String, share: String) {
        val dialog = ThemeWindow(this, R.drawable.win_check_circle, "저장했어요")
        dialog.name(name)
        if (share.isNotBlank()) dialog.codeBox(share)
        dialog.buttons("닫기", if (share.isBlank()) "공유 코드 만들기" else "공유 코드 보기") {
            if (share.isBlank()) profileShare(id, true) else profileCode(share)
        }
        showProfileWindow(dialog)
    }

    private fun profileSaveMenu() {
        profileList { profileSaveWindow(it) }
    }

    internal fun profileSaveWindow(items: List<SavedProfile>) {
        val dialog = ThemeWindow(this, R.drawable.win_save, "프로필 저장", "${items.size}/3 사용 중")
        val format = SimpleDateFormat("yyyy.MM.dd", Locale.KOREA)
        for (id in 1..3) {
            val item = items.firstOrNull { it.id == id }
            if (item == null) {
                dialog.choice(
                    "+", "빈 자리", "누르면 지금 설정을 저장해요",
                    empty = true,
                    description = "${id}번 빈 자리, 지금 설정 저장"
                ) {
                    profileInputWindow("새 프로필", "이름을 입력해 주세요 (최대 20자)", "저장") {
                        profileSave(0, it)
                    }
                }
            } else {
                val date = format.format(Date(item.savedAt))
                val sharing = item.share.isNotEmpty()
                dialog.choice(
                    id.toString(), item.name, "$date · 누르면 덮어써요",
                    sharing = sharing,
                    description = "${id}번 ${item.name}, $date 저장" +
                        (if (sharing) ", 공유 중" else "") + ", 덮어쓰기"
                ) {
                    val extra = if (item.share.isEmpty()) "" else "\n공유 코드는 그대로 유지돼요."
                    profileConfirmWindow("프로필 덮어쓰기", "‘${item.name}’에 지금 설정을 덮어쓸까요?$extra", "덮어쓰기") {
                        profileSave(item.id, item.name)
                    }
                }
            }
        }
        dialog.buttons(left = "닫기")
        showProfileWindow(dialog)
    }

    private fun profileFinished(ok: Boolean, message: String) {
        if (ok) {
            profileNotice = message
            recreate()
        } else if (Profile.busy()) {
            Notice.show(this, "사냥을 멈춘 뒤 불러와 주세요")
        } else {
            Notice.show(this, "설정을 저장하지 못했어요. 다시 시도해 주세요")
        }
    }

    private fun profilePreview(result: JSONObject, mine: Boolean) {
        if (!profileReady(load = true)) return
        val shared = result.optJSONObject("shared")
        val buttons = if (mine) result.optJSONObject("buttons") else null
        if (shared == null || (mine && buttons == null)) {
            Notice.show(this, "프로필 내용을 읽지 못했어요")
            return
        }
        val changes = Profile.changes(p, shared)
        val name = result.optString("name")
        profilePreviewWindow(name, changes, mine) {
            if (profileReady(load = true)) {
                profileFinished(Profile.apply(this, shared, buttons), "설정을 불러왔어요")
            }
        }
    }

    internal fun profilePreviewWindow(
        name: String,
        changes: List<Profile.Change>,
        mine: Boolean,
        apply: () -> Unit
    ) {
        val dialog = ThemeWindow(this, R.drawable.win_tune, name, "바뀌는 설정 ${changes.size}개")
        if (!mine && changes.isEmpty()) {
            dialog.text("바뀌는 설정이 없어요.")
            dialog.buttons(right = "확인")
            showProfileWindow(dialog)
            return
        }

        if (changes.isEmpty()) {
            dialog.text("사냥·구매·위험 설정은 지금과 같아요.")
        } else {
            changes.forEachIndexed { index, change ->
                if (index > 0) dialog.divider()
                dialog.change(change)
            }
        }

        val message = if (mine) {
            "버튼 위치와 키설정도 저장할 때로 돌아가요.\n진동, 소리, 퍼플 화면에서만 실행 설정도 함께 불러와요."
        } else {
            "버튼 위치와 키설정은 바뀌지 않아요."
        }
        dialog.text(message, soft = true)
        dialog.buttons("취소", "적용") { apply() }
        showProfileWindow(dialog)
    }

    internal fun profileMenuWindow(item: SavedProfile) {
        val dialog = ThemeWindow(this, R.drawable.win_bookmark, item.name)
        dialog.action("불러오기", primary = true) {
            if (profileReady(load = true)) {
                profileCall("profileGet", JSONObject().put("id", item.id)) {
                    profilePreview(it, true)
                }
            }
        }

        if (item.share.isNotEmpty()) {
            dialog.codeBox(item.share)
            dialog.actions(
                "공유 코드 보기", "공유 끄기",
                first = { profileCode(item.share) },
                second = {
                    profileConfirmWindow(
                        "공유 끄기",
                        "공유를 끄면 지금 코드는 더 이상 쓸 수 없어요. 공유를 끌까요?",
                        "공유 끄기",
                        danger = true,
                        icon = R.drawable.win_link_off
                    ) {
                        profileShare(item.id, false)
                    }
                }
            )
        } else {
            dialog.action("공유 코드 만들기") {
                profileShare(item.id, true)
            }
        }

        dialog.divider(gap = true)
        dialog.action("지우기", danger = true) {
            profileConfirmWindow(
                "프로필 지우기",
                "‘${item.name}’ 프로필을 지울까요? 지우면 되돌릴 수 없어요.",
                "지우기",
                danger = true,
                icon = R.drawable.win_delete
            ) {
                profileCall("profileDelete", JSONObject().put("id", item.id)) {
                    Notice.show(this@SettingsActivity, "프로필을 지웠어요")
                }
            }
        }
        dialog.buttons(left = "닫기")
        showProfileWindow(dialog)
    }

    private fun profileLoadMenu() {
        profileList { items ->
            if (items.isEmpty()) {
                Notice.show(this, "아직 저장한 프로필이 없어요")
                return@profileList
            }
            profileListWindow(items)
        }
    }

    internal fun profileListWindow(items: List<SavedProfile>) {
        val dialog = ThemeWindow(this, R.drawable.win_folder_open, "내 프로필")
        val format = SimpleDateFormat("yyyy.MM.dd", Locale.KOREA)
        for (item in items) {
            val date = format.format(Date(item.savedAt))
            val sharing = item.share.isNotEmpty()
            dialog.choice(
                item.id.toString(), item.name, "$date 저장",
                sharing = sharing,
                arrow = true,
                description = "${item.id}번 ${item.name}, $date 저장" +
                    (if (sharing) ", 공유 중" else "") + ", 프로필 메뉴"
            ) {
                profileMenuWindow(item)
            }
        }
        dialog.buttons(left = "닫기")
        showProfileWindow(dialog)
    }

    protected fun addProfileCard() {
        val body = fold("설정 프로필", open = false) { "저장 · 불러오기 · 공유" }
        body.addView(sub("설정을 3개까지 저장하고 코드로 나눠요."))

        button(body, "프로필 저장", primary = true) {
            if (profileReady()) profileSaveMenu()
        }.apply {
            contentDescription = text
            minHeight = px(48)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        body.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(10) })

        fun loadButton(label: String, gap: Int, action: () -> Unit) {
            button(row, label, onClick = action).apply {
                contentDescription = label
                minHeight = px(48)
                textSize = 14f
                setPadding(px(6), px(12), px(6), px(12))
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
                ).apply { leftMargin = px(gap) }
            }
        }

        loadButton("내 프로필 불러오기", 0) {
            if (profileReady()) profileLoadMenu()
        }
        loadButton("공유 코드로 불러오기", 8) {
            if (!profileReady(load = true)) return@loadButton
            profileInputWindow("공유 코드로 불러오기", "XXXX-XXXX", "불러오기", code = true) { code ->
                if (profileReady(load = true)) {
                    profileCall("profileRead", JSONObject().put("share", code)) {
                        profilePreview(it, false)
                    }
                }
            }
        }

        if (Profile.canUndo(this)) {
            button(body, "↩ 되돌리기") {
                if (!profileReady(load = true)) return@button
                profileConfirmWindow("되돌리기", "마지막으로 불러오기 전 설정으로 돌아가요.", "되돌리기", icon = R.drawable.win_undo) {
                    if (profileReady(load = true)) {
                        profileFinished(Profile.undo(this), "이전 설정으로 돌아왔어요")
                    }
                }
            }.apply {
                contentDescription = text
                minHeight = px(48)
            }
        }
    }

    private lateinit var licCard: LinearLayout
    private lateinit var licFold: Fold
    private lateinit var setupFold: Fold

    /** 홈 탭 맨 아래: 정식 인증. 홈의 다른 카드를 다 넣은 뒤 부름 */
    protected fun addLicenseCard() {
        val body = fold("인증") { License.statusText(this) }
        licFold = lastFold; licCard = body.parent as LinearLayout
        licText = sub("")
        body.addView(licText)
        button(body, "🔑 인증하기", primary = true) { startActivity(Intent(this, LicenseActivity::class.java)) }
    }

    private fun reopenBar() {
        val svc = TapService.instance
        if (svc == null) Notice.show(this, "접근성을 먼저 켜 주세요")
        else { svc.resetOverlay(); Notice.show(this, barReopenedText()); refresh() }
    }

    /** 홈 탭의 공통 카드: 지금 상태(업데이트) · 처음 설정 */
    protected fun addHomeCards() {
        // ---- 인증이 필요할 때만 보이는 한 줄 (누르면 맨 아래 인증 카드로) ----
        licTop = button(root, "") { licFold.show(true); licCard.post { (pages[0].parent as ScrollView).smoothScrollTo(0, licCard.top) } }
        licTop.setLineSpacing(0f, 1.2f)

        // ---- 와이파이 안내 (맨 위, 늘 한 번) ----
        val wifi = card("")
        wifi.addView(sub("📶 와이파이는 선택이에요. 안정적인 와이파이면 더 좋아요.\n인터넷이 느리면 화면이 흐려져 잘못 누를 수 있어요.\n공유기와 가까운 곳에서, 이름 뒤에 5G 가 붙은 와이파이로 연결하면 좋아요 (폰의 5G 데이터와는 달라요)."))

        val stCard = card("상태")
        statusText = sub("")
        stCard.addView(statusText)

        // ---- 버전 표시와 직접 확인 ----
        val updateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        stCard.addView(updateRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(10) })

        updateBtn = button(updateRow, "현재 버전 v${Updater.currentName(this)}") {
            checkUpdate(install = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setPadding(px(6), px(13), px(6), px(13))
            minHeight = px(48)
        }
        checkBtn = button(updateRow, "버전 확인") {
            checkUpdate(install = false)
        }.apply {
            contentDescription = "버전 확인"
            textSize = 13f
            setSingleLine(true)
            setPadding(px(10), px(13), px(10), px(13))
            minHeight = px(48)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT
            ).apply { leftMargin = px(6) }
            addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) {
                    updatePrefs.registerOnSharedPreferenceChangeListener(updateListener)
                    if (!updating && !isFinishing && !isDestroyed) showSavedUpdate()
                }

                override fun onViewDetachedFromWindow(v: android.view.View) {
                    updatePrefs.unregisterOnSharedPreferenceChangeListener(updateListener)
                }
            })
        }
        showSavedUpdate()
        button(stCard, "🔧 설치가 안 될 때") { installHelp(null) }

        // ---- 처음 설정 ----
        val setup = fold("처음 설정", open = !(isA11yOn() && notiOn())) { if (isA11yOn()) (if (notiOn()) "✓ 완료" else "알림 허용이 남았어요") else "설정이 남았어요" }
        setupFold = lastFold
        setupGuide = SetupGuide(this) { openSetup(it) }
        permList = PermissionList(this)
        (setup.parent as LinearLayout).let { it.addView(permList, it.indexOfChild(setup)) }   // 접는 칸 밖이라 접어도 보임
        setup.addView(setupGuide)
        setup.addView(sub("▶ 를 누르고 화면 녹화 창이 나오면 '전체 화면'을 허용해 주세요."))
    }

    internal fun reportWindow(okLabel: String, send: (String) -> Unit) {
        val dialog = ThemeWindow(this, R.drawable.win_report_problem, "문제 신고")
        val et = dialog.input("어떤 문제였나요? (선택)", code = false, multiline = true)
        dialog.buttons("취소", okLabel, dismissOnClick = false) {
            send(et.text.toString())
            dialog.dismiss()
        }
        showProfileWindow(dialog)
    }

    /** 문제 신고 카드 (기록 탭) */
    protected fun addReportCard(okLabel: String) {
        // ---- 문제 신고 (모두) — 로그 관리 서버로 글자 로그만 (이미지·영상 X, 7일 보관) ----
        run {
            val fb = fold("문제 신고", open = true)
            fb.addView(sub("최근 기록(글자)만 관리자에게 보내요. 화면·영상은 보내지 않고, 7일 뒤 지워져요."))
            button(fb, "📤 문제 신고", primary = true) {
                reportWindow(okLabel) { message ->
                    Notice.show(this, "보내는 중…")
                    LogUpload.send(this, message) { _, msg -> ui.post { Notice.show(this, msg, long = true) } }
                }
            }
        }
    }
}
