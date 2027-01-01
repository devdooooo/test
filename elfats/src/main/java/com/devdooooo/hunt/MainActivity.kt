package com.devdooooo.hunt

import android.Manifest
import android.app.Activity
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
 * 설정 화면: 처음 설정(권한) · 사용 순서 · 사냥 설정 숫자 · 위치 상태 · 업데이트
 * 위치는 게임 화면에서 플로팅 바 [위치] 로 정함.
 */
class MainActivity : ElfHuntPage() {
    private lateinit var placeSection: Section
    private val keyViews = LinkedHashMap<String, LinearLayout>()
    /** 관리자 카드의 실시간 로그 전송 상태 */
    private lateinit var liveText: TextView
    private lateinit var learnText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val header = buildPages()
        adminShown = p.admin
        // 제목을 7번 연속 탭하면 관리자 모드 켜기/끄기 — 서버(시트)가 관리자라고 한 기기만, 아니면 반응 없음
        var taps = 0; var lastTap = 0L
        header.setOnClickListener {
            val t = android.os.SystemClock.uptimeMillis()
            taps = if (t - lastTap < 600) taps + 1 else 1
            lastTap = t
            if (taps >= 7) {
                taps = 0
                if (!License.isAdmin(this)) return@setOnClickListener
                p.admin = !p.admin
                DLog.init(this)
                Notice.show(this, if (p.admin) "관리자 모드 켜짐" else "관리자 모드 꺼짐")
                recreate()
            }
        }
        addHomeCards()

        // ---- 사용 순서 ----
        val guide = fold("사용 순서")
        guide.addView(sub("1. '퍼플 버튼' 탭에서 버튼을 정해요.\n2. 축순 기억 목록 첫 줄에 사냥터를 저장해요.\n   이름이 '##버땅12시'가 아니면 [위치] › 📷 로 등록해요.\n3. 퍼플 게임 화면에서 ▶ 를 눌러요.\n4. 멈출 때는 ■ 또는 볼륨 다운 키를 눌러요.\n\n사냥 순서\n마을 정리 → 입장 → ATS 사냥 → 귀환 → 반복\nATS 시간이 끝나면 말하는 섬 여관에서 멈추고, 사망하면 잠시 뒤 다시 시작해요."))
        addProfileCard()
        addLicenseCard()

        // ===== 탭 2: 퍼플 버튼 =====
        root = pages[1]
        // ---- 퍼플 버튼 ----
        purpleKeyCard()
        val keyCard = card("퍼플 버튼")   // 항목마다 접고 펼침 (Doo 12/24)
        keyCard.addView(sub("항목을 눌러 펼친 뒤 골라요. 고르면 바로 저장돼요.\n쓰지 않으면 '안 씀'을 골라 주세요.\n* 표시는 꼭 필요한 버튼이에요.\n자동 구매 물건의 개수도 여기서 고른 칸을 보고 확인해요."))
        keyCard.addView(sub("게임 화면의 [키설정]에서 하나씩 쉽게 정할 수도 있어요."))
        // 탭 여는 버튼은 고정 (예전에 위치 마커로 정해 둔 것만 보임)
        for (sp in Spot.values().filter { it.isAction && (it !in Spot.TABS || p.key(it) == Key.POS) }) {
            keyItem(keyCard, sp)
            if (sp == Spot.TELE) {
                stockItem(keyCard, Stock.RET, "귀환 주문서 (베르)")
                stockItem(keyCard, Stock.ARROW, "화살")
                stockItem(keyCard, Stock.RED, "체력 회복제")
            }
        }

        // ===== 탭 3: 사냥 설정 =====
        root = pages[2]
        huntPlaceCard()
        val prepare = section("prepare", 2, "사냥 준비") {
            enabledNames(
                p.refillOn to "회복",
                p.townOn to "마을 정리",
                Stock.values().any { p.buyOn(it) } to "구매",
                p.wareAny to "창고",
                p.eatMeat to "고기",
                p.partyOn to "어스",
                p.newYearOn to "새해 버프"
            )
        }
        prepareSettings(prepare)
        stockCard(prepare)
        wareCard(prepare)
        partyAndEvent(prepare)

        val hunting = section("hunting", 3, "사냥 중") {
            enabledNames(
                p.comboOn to "자동 조합",
                (!p.comboOn && p.soulOn) to "소울",
                (!p.comboOn && p.healOn) to "힐",
                (p.hpTele || p.teleHpDrop > 0 || p.attackTele || p.arrowIdleSec > 0 ||
                    (p.admin && p.ettinTele)) to "텔레포트",
                p.debuffOn to "디버프",
                p.dmgOn to "수리"
            )
        }

        fun missing(kind: Int): Boolean {
            val heal = if (kind % 2 == 1) Spot.GHEAL else Spot.HEAL
            val names = if (kind == p.comboKind) p.comboMissing()
                else listOf(Spot.SOUL, heal).filter { p.key(it) == Key.NONE }.map { it.label }
            if (names.isEmpty()) return false
            Notice.show(this, "퍼플 버튼에서 ${names.joinToString("·")} 키를 정해 주세요.", long = true)
            return true
        }

        var redrawCombo: () -> Unit = {}
        val comboBox = detail(hunting, "combo", "자동 조합",
            power({ p.comboOn }) { on ->
                if (!on || !missing(p.comboKind)) {
                    p.comboOn = on
                    Notice.show(this, if (on) p.comboGuide()
                        else "자동 조합을 껐어요. 게임 ATS의 트리플도 꺼 주세요.", long = true)
                    redrawCombo()
                }
            },
            "켜면 아래 소울·힐 설정은 쉬고 앱이 HP·MP를 보고 써요. 끄면 원래 설정대로 돌아가요.",
            allowOff = true,
            warning = {
                if (p.comboOn) {
                    val names = p.comboMissing()
                    val spot = listOf(Spot.SOUL, if (p.comboGheal) Spot.GHEAL else Spot.HEAL)
                        .firstOrNull { it.label in names }
                    if (spot != null) Warning("${names.joinToString("·")} 키 없음") {
                        goToKey(spot)
                    } else null
                } else null
            }) { p.comboSummary() }.body

        fun drawCombo() {
            comboBox.removeAllViews()
            val goalText = sub("")
            val tripleText = sub("")
            val arrowText = sub("")
            fun amount(n: Int) = String.format(java.util.Locale.KOREA, "%,d", n)

            fun hints() {
                goalText.text = when (ComboGoal.values()[p.comboGoal]) {
                    ComboGoal.RECOVER -> "MP를 95%까지 채워요."
                    ComboGoal.KEEP -> "출발할 때의 MP를 50~90% 안에서 유지해요."
                    ComboGoal.DRAIN -> "${p.huntLoopMin}분 뒤 MP 5%로 귀환해요. 만피·만엠으로 다시 출발해요."
                }
                tripleText.text = p.comboGuide()
                val arrows = p.comboArrows()
                arrowText.text = when {
                    !p.comboOn -> "자동 조합을 켜면 출발 화살을 계산해요."
                    p.comboPoly == 0 -> "변신을 고르면 출발 화살을 계산해요."
                    !p.loopOnNow && !p.comboDrain -> "시간마다 귀환이 꺼져 있어 출발 화살을 계산할 수 없어요."
                    arrows != null -> {
                        val extra = maxOf(500, p.arrowMin + 200)
                        "출발할 때 화살 ${amount(arrows)}발 (예상 소모 + ${amount(extra)}발). 촐기·와퍼를 쓸 때 기준이에요."
                    }
                    else -> "변신과 사냥 시간을 확인해 주세요."
                }
            }
            comboHints = ::hints

            fun number(label: String, value: Int, save: (Int) -> Unit) {
                sentence(comboBox, label, numberField(label, value) {
                    save(it)
                    hints()
                })
            }

            fun changed() {
                drawCombo()
                refreshHunt()
            }

            title(comboBox, "조합")
            fun chooseKind(n: Int) {
                if (n == p.comboKind) return
                if (p.comboOn && missing(n)) return
                p.comboKind = n
                Notice.show(this, p.comboGuide(), long = true)
                changed()
            }
            segment(comboBox, Prefs.COMBO_KINDS.take(2), p.comboKind) { chooseKind(it) }
            segment(comboBox, Prefs.COMBO_KINDS.drop(2), p.comboKind - 2) { chooseKind(it + 2) }
            if (!p.comboOn) {
                comboHints = {}
                return
            }

            title(comboBox, "목표")
            val goals = ComboGoal.values().filter { Combo.allowed(p.comboTriple, it) }
            segment(comboBox, goals.map { it.label }, goals.indexOfFirst { it.ordinal == p.comboGoal }) { i ->
                if (p.comboGoal != goals[i].ordinal) {
                    p.comboGoal = goals[i].ordinal
                    Notice.show(this, p.comboGuide(), long = true)
                    changed()
                }
            }
            if (!p.comboTriple) comboBox.addView(sub("소진형은 트리플이 있는 조합에서만 고를 수 있어요."))
            comboBox.addView(goalText)
            comboBox.addView(tripleText)
            if (p.comboTriple) {
                number("게임에 넣은 트리플 간격 (초, 0 = 안 적음)", p.comboTripleSec) {
                    p.comboTripleSec = it
                }
            }

            title(comboBox, "변신")
            fun choosePoly(n: Int) {
                if (n == p.comboPoly) return
                p.comboPoly = n
                changed()
            }
            segment(comboBox, Prefs.COMBO_POLYS.take(3), p.comboPoly) { choosePoly(it) }
            segment(comboBox, Prefs.COMBO_POLYS.drop(3), p.comboPoly - 3) { choosePoly(it + 3) }
            if (p.comboPoly == 5) number("공속 × 1000", p.comboRate) { p.comboRate = it }
            comboBox.addView(arrowText)

            title(comboBox, "내 캐릭터 수치")
            number("최대 HP", p.comboMaxHp) { p.comboMaxHp = it }
            number("최대 MP", p.comboMaxMp) { p.comboMaxMp = it }
            number("소울로 쓰는 HP", p.comboSoulHp) { p.comboSoulHp = it }
            number("소울로 얻는 MP", p.comboSoulMp) { p.comboSoulMp = it }
            number("힐 MP", p.comboHealMp) { p.comboHealMp = it }
            number("익힐 MP", p.comboGhealMp) { p.comboGhealMp = it }
            number("트리플 MP", p.comboTripleMp) { p.comboTripleMp = it }
            hints()
        }
        redrawCombo = ::drawCombo
        drawCombo()
        soulAndHeal(hunting)
        dangerSettings(hunting)
        idleSettings(hunting)
        debuffAndRepair(hunting)
        returnSettings()
        troubleSettings()
        stopSettings { parent ->
            stockItem(parent, Stock.RET, "예약 귀환 퀵슬롯 · 귀환 주문서와 공유", "scheduledReturn")
        }
        advancedSettings()
        keyItems += { refreshHunt() }
        refreshHunt()

        // ===== 탭 4: 기록 =====
        // 권한 (세 앱 공통): 사용자 = 사냥 기록 · 문제 신고 / 관리자 = 전체 기록 (위 두 개 + 녹화·몬스터 학습·디버그 기록)
        root = pages[3]
        // ---- 사냥 기록 ----
        val rep = fold("사냥 기록", open = true)
        rep.addView(sub("경험치를 1회·시간·일·주·월 단위로 보여 줘요."))
        button(rep, "📊 사냥 기록 보기", primary = true) { startActivity(Intent(this, ReportActivity::class.java)) }
        button(rep, "📝 활동 기록 보기") { startActivity(Intent(this, EventLogActivity::class.java)) }

        addReportCard(okLabel = "보내기")

        // ---- 여기부터 관리자만 (전체 기록) ----
        learnText = sub("")
        if (adminShown) {
        // ---- 녹화 (문제 확인용) ----
        val recCard = fold("🎥 녹화 (문제 확인용)")
        val recs = Recorder.files(this)
        recCard.addView(sub("🎥 녹화: 플로팅 바 [녹화]를 켜 두면(녹화대기) ▶ 실행부터 한 사이클(귀환)까지 자동 녹화 · 한 번에 최대 20분, 최근 5개 보관. 사냥 기록 창에서도 보낼 수 있어요\n" +
            if (recs.isEmpty()) "저장된 녹화 없음" else recs.joinToString("\n") { "· ${it.name} (${it.length() / 1024 / 1024}MB)" }))
        button(recCard, "최근 녹화 + 기록 Claude에게 보내기 (공유)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Notice.show(this, "저장된 녹화가 없어요") else Recorder.share(this, f)
        }
        button(recCard, "최근 녹화 다운로드 (다운로드/ElfATS 폴더)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Notice.show(this, "저장된 녹화가 없어요")
            else Thread {
                val ok = Recorder.download(this, f)
                ui.post { Notice.show(this, if (ok) "다운로드/ElfATS 폴더에 저장했어요" else "저장하지 못했어요", long = true) }
            }.start()
        }
        // ---- 몬스터 학습 ----
        val lc = fold("몬스터 학습 (회피용)")
        lc.addView(sub("플로팅 바 [학습] → 몬스터·동작(공격/이동/정지)을 고르고 화면의 그 몬스터를 탭하면 1장씩 모여요. '아님'(배경·다른 몹)도 꼭 모아 주세요. 다 모으면 [Claude에게 보내기]로 보내 주시면 학습해서 앱에 넣어요.\n화면 녹화 영상(mp4)을 보내 주셔도 돼요."))
        lc.addView(learnText)
        button(lc, "Claude에게 보내기 (zip 공유)") {
            Thread { val ok = Learn.share(this); ui.post { if (!ok) Notice.show(this, "모은 사진이 없어요") } }.start()
        }
        button(lc, "다운로드 (다운로드/ElfATS 폴더에 zip)") {
            Thread { val ok = Learn.download(this); ui.post { Notice.show(this, if (ok) "다운로드/ElfATS 폴더에 저장했어요" else "모은 사진이 없거나 저장 실패", long = true) } }.start()
        }
        var learnArmed = false
        lateinit var learnClr: TextView
        learnClr = button(lc, "모은 사진 모두 지우기") {
            if (!learnArmed) { learnArmed = true; learnClr.text = "한 번 더 누르면 지움" }
            else { Learn.clear(this); learnArmed = false; learnClr.text = "모은 사진 모두 지우기"; refresh() }
        }

        }

        // ---- 디버그 기록 (관리자만) ----
        logText = sub("")
        if (adminShown) {
        val dbg = fold("전체 기록 (관리자)") { "기록 ${onOff(p.debugLog)}" }
        dbg.addView(sub("사이클마다 단계·터치 좌표·이미지 일치율·MP/HP/존/ATS 판독을 기록하고(녹화를 보낼 때 그 시간 기록이 자동으로 같이 가요), 이미지를 못 찾거나 멈출 때 화면을 저장해요. 문제가 생기면 [Claude에게 보내기]로 공유 → Claude 앱을 골라 보내 주세요."))
        toggle(dbg, "디버그 모드 (5분 사냥 반복 + 녹화)", p.debugRun) { p.debugRun = it }
        dbg.addView(sub("켜 둔 동안만 5분마다 귀환해요. 원래 사냥 시간 설정은 그대로예요. 녹화는 한 판에 약 100MB예요."))
        button(dbg, "디버그 결과 보기") {
            android.app.AlertDialog.Builder(this)
                .setTitle("디버그 결과 · 최근 50판")
                .setMessage(DebugRuns.text(this))
                .setPositiveButton("닫기", null)
                .setNeutralButton("비우기") { _, _ ->
                    android.app.AlertDialog.Builder(this)
                        .setMessage("디버그 결과를 모두 비울까요?")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("비우기") { _, _ ->
                            val ok = DebugRuns.clear(this)
                            android.widget.Toast.makeText(
                                this,
                                if (ok) "결과를 비웠어요." else "결과를 지우지 못했어요.",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }.show()
                }.show()
        }
        toggle(dbg, "기록 켜기", p.debugLog) { p.debugLog = it; DLog.init(this) }
        toggle(dbg, "실시간 로그 전송", p.liveLog) { LiveLog.turned(this, it); liveText.text = LiveLog.statusText(this) }
        liveText = sub(LiveLog.statusText(this)); dbg.addView(liveText)
        dbg.addView(logText)
        button(dbg, "Claude에게 보내기 (공유)") { DLog.share(this) }
        button(dbg, "기록 다운로드 (다운로드/ElfATS 폴더)") {
            Thread {
                val n = DLog.download(this)
                ui.post { Notice.show(this, if (n > 0) "다운로드/ElfATS 폴더에 ${n}개 저장했어요" else "저장할 기록이 없어요", long = true) }
            }.start()
        }
        button(dbg, "기록 지우기") {
            DLog.clear()
            ui.postDelayed({ logText.text = DLog.sizeText() }, 300)
        }
        button(dbg, "관리자 모드 끄기") { p.admin = false; DLog.init(this); recreate() }
        }

        // ===== 탭 5: 이미지 =====
        root = pages[4]
        // ---- 위치 상태 ----
        val sp = fold("이미지 등록 상태", open = true)
        spotText = sub("")
        sp.addView(sub("등록은 게임 화면의 [위치] › 📷 에서 해요."))
        sp.addView(spotText)

        val savedTab = p.lastTab
        selectTab(if (savedTab == 5) 2 else savedTab.coerceIn(0, tabs.size - 1))

        if (p.fieldNotice) {
            val dialog = ThemeWindow(this, R.drawable.win_place, "사냥터 설정이 바뀌었어요")
            dialog.text("'필드'가 없어지고 '일반'으로 바뀌었어요.\n\n1. 축순 기억 목록 첫 줄을 던전 입구로 바꿔 주세요.\n2. 사냥 설정에서 ATS 장소를 확인해 주세요.")
            dialog.buttons(right = "확인", dismissOnClick = false) {
                p.fieldNotice = false
                selectTab(2)
                placeSection.show(true)
                dialog.dismiss()
            }
            showSettingsWindow(dialog)
        }
    }

    override val subtitle = "리니지 클래식 ATS 자동 사냥"
    override fun barShownText() = "✓ 플로팅 바 켜짐 (퍼플에서만 표시)"
    override val barHiddenText = "플로팅 바 꺼짐 · 맨 위 [플로팅 바]를 눌러 주세요"
    override fun onRefresh() { learnText.text = Learn.summary(this); keyItems.forEach { it() } }
    override val tabs = listOf("🏠" to "홈", "🎮" to "퍼플 버튼", "⚙️" to "사냥 설정", "📊" to "기록", "🖼️" to "이미지")

    override fun onPause() { super.onPause(); Front.mainOpen = false }
    override fun onResume() { Front.mainOpen = true; super.onResume() }

    /** 사냥터 설정: 사냥터 (일반 / PC방) → ATS 장소 (고른 사냥터에서 갈 수 있는 곳만) */
    private fun huntPlaceCard() {
        placeSection = section("place", 1, "사냥터 선택") {
            AREAS[if (p.pcRoom) 1 else 0] + " · " + if (p.pcRoom) Prefs.PC_DUNGEONS[p.pcDungeon.coerceIn(0, Prefs.PC_DUNGEONS.size - 1)].name
                else Prefs.PORTAL_DUNGEONS[p.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)]
        }
        val box = column(placeSection.body)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        fun place(label: String, on: Boolean, enabled: Boolean = true, pick: () -> Unit) {
            box.addView(android.widget.RadioButton(this).apply {
                text = label; textSize = 16f; isChecked = on
                setTextColor(if (on) ACCENT_DARK else TEXT); typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                buttonTintList = android.content.res.ColorStateList(states, intArrayOf(ACCENT, 0xFF9AA8A0.toInt()))
                setPadding(px(8), px(11), 0, px(11))
                isEnabled = enabled; if (!enabled) alpha = 0.45f
                setOnClickListener { pick() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            divider(box)
        }
        fun render() {
            box.removeAllViews()
            placeSection.update()
            segment(box, AREAS, if (p.pcRoom) 1 else 0) { i -> p.pcRoom = i == 1; render() }
            title(box, "ATS 장소")
            if (p.pcRoom) {
                val cur = p.pcDungeon.coerceIn(0, Prefs.PC_DUNGEONS.size - 1)
                Prefs.PC_DUNGEONS.forEachIndexed { i, d -> place(d.name, i == cur) { p.pcDungeon = i; render() } }
            } else {
                val cur = p.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)
                Prefs.PORTAL_DUNGEONS.forEachIndexed { i, name ->
                    val blocked = Prefs.placeBlocked(i, p.lastLevel)
                    place(if (blocked) "$name (${Prefs.LAND_MAX_LEVEL}레벨부터 못 들어가요)" else name, i == cur, !blocked) {
                        p.pcDungeon = p.pcDungeon   // 아직 안 고른 PC방 장소는 예전 '심연' 값을 따라가므로 먼저 고정
                        p.portalDungeon = i; p.huntAbyss = i == 1
                        render()
                    }
                }
            }
        }
        render()
    }

    /** 물건 개수 유지 (Doo 12/23): 물건 줄을 누르면 펼쳐져서 켜기·미만·채울 개수를 고침. 바꾸면 바로 저장. 칸은 [퍼플 버튼] 탭에서만 정함 (Doo 12/24) */
    private fun stockCard(group: Section) {
        fun label(st: Stock) = KeyItem.values().first { it.stock == st }.label.removeSuffix(" 주문서").removePrefix("체력 ")
        val c = detail(group, "stock", "자동 구매",
            description = "마을에서 개수를 확인하고 부족한 만큼 구매해요.\n물건을 넣어 둔 칸은 '퍼플 버튼' 탭에서 정해요.") {
            if (!p.townOn) "마을 정리가 꺼져 있어 구매하지 않아요"
            else Stock.values().joinToString(" · ") {
                keepShort(label(it), p.buyOn(it), p.stLess(it), p.stKeep(it))
            }
        }.body
        toggle(c, "배고프면 고기 먹기", p.eatMeat) {
            p.eatMeat = it
            refreshHunt()
        }
        c.addView(sub("배고픔이 100%가 아니면 출발 전에 고기 19개를 사서 다 먹어요."))
        val list = column(c)
        var open: Stock? = Stock.values().firstOrNull { p.isOpen("hs_stock_${it.name}", false) }
        fun summary(st: Stock) = if (st == Stock.TP && p.tpMagic) "마법 사용" else keepText(p.buyOn(st), p.stLess(st), p.stKeep(st))
        fun render() {
            list.removeAllViews()
            for (st in Stock.values()) {
                val item = KeyItem.values().first { it.stock == st }
                val isOpen = st == open
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(px(12), px(10), px(12), px(12))
                    background = GradientDrawable().apply { setColor(if (isOpen) ACCENT_SOFT else CARD); cornerRadius = 14 * dp; setStroke(px(if (isOpen) 2 else 1), if (isOpen) ACCENT else LINE) }
                }
                list.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
                // 제목 줄: 그림 · 이름 · 지금 설정
                val sum = TextView(this).apply { text = summary(st); textSize = 14f; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(if (p.buyOn(st)) SUB else DANGER) }
                box.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; contentDescription = "물건 ${st.name}"
                    itemPic(this@MainActivity, item.pic)?.let { b -> addView(android.widget.ImageView(this@MainActivity).apply { setImageBitmap(b) }, LinearLayout.LayoutParams(px(40), px(40)).apply { rightMargin = px(10) }) }
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(TextView(this@MainActivity).apply { text = item.label; textSize = 18f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD })
                        addView(sum)
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(TextView(this@MainActivity).apply { text = if (isOpen) "접기 ▲" else "펼치기 ▼"; textSize = 13f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD })
                    setOnClickListener {
                        open = if (isOpen) null else st
                        Stock.values().forEach { p.setOpen("hs_stock_${it.name}", it == open) }
                        render()
                    }
                })
                if (!isOpen) continue
                if (st == Stock.TP) {
                    segment(box, listOf("주문서", "마법"), if (p.tpMagic) 1 else 0) { i ->
                        p.tpMagic = i == 1
                        render()
                        refreshHunt()
                    }
                    if (p.tpMagic) continue
                }
                toggle(box, "자동 구매", p.buyOn(st)) { on ->
                    p.setBuyOn(st, on)
                    sum.text = summary(st)
                    sum.setTextColor(if (p.buyOn(st)) SUB else DANGER)
                    refreshHunt()
                }
                (box.getChildAt(box.childCount - 1) as Switch).apply {
                    contentDescription = "자동 구매"
                    minimumHeight = px(48)
                }
                if (st == Stock.RET) {
                    title(box, "주문서 종류")
                    segment(box, listOf("귀환", "혈맹 귀환"), if (p.retClan) 1 else 0) { i -> p.retClan = i == 1; render() }
                }
                title(box, "개수")
                val per = if (st == Stock.ARROW) p.arrowPerUnit.coerceAtLeast(1) else 1
                if (st == Stock.ARROW) box.addView(sub("시간 귀환을 켜면 한 판 예상 소모량에 5%와 귀환용 화살을 더해 미리 삽니다. 설정한 구매 목표를 넘지 않아요."))
                keepNums(box, p.stLess(st), p.stKeep(st), if (st == Stock.ARROW) 99999 else BIUS_MAX, floor = if (st == Stock.ARROW) p.arrowMin + 1 else 0, unit = per) { less, keep ->
                    p.setStLess(st, less)
                    p.setStKeep(st, keep)
                    sum.text = summary(st)
                    refreshHunt()
                }
                if (st == Stock.TELE) {
                    title(box, "사는 곳")
                    fun sourceText() = if (p.teleWare) "오렌 창고에서 꺼내요." else "트리아 시장 최저가로 구매해요."
                    val source = sub(sourceText())
                    pickOne(box, listOf("경매장", "창고"), if (p.teleWare) 1 else 0) { i ->
                        p.teleWare = i == 1
                        source.text = sourceText()
                        refreshHunt()
                    }
                    box.addView(source)
                }
            }
        }
        render()
    }

    /** 창고 물건은 개수만 확인하고 사용하지 않음 */
    private fun wareCard(group: Section) {
        fun summary(): String {
            val enabled = WareSlot.values().filter { p.wareOn(it) }
            if (enabled.isEmpty()) {
                return if (p.teleWare && p.buyOn(Stock.TELE)) "꺼짐 · 축순은 창고에서 꺼내요" else "꺼짐"
            }
            val parts = enabled.map { s ->
                "${s.items[p.wareItem(s)].label} ${p.wareKeep(s)}"
            }.toMutableList()
            if (p.teleWare && p.buyOn(Stock.TELE)) parts += "축순 ${p.stKeep(Stock.TELE)}"
            return parts.joinToString(" · ").ifEmpty { "꺼짐" }
        }

        var redraw: () -> Unit = {}
        var expand: () -> Unit = {}
        val ware = detail(group, "ware", "창고에서 꺼내기",
            power({ p.wareAny }) {
                p.wareAny = it
                redraw()
            },
            "마을에서 개수를 보고 모자라면 오렌 창고에서 꺼내요.\n물약은 마시지 않아요.",
            warning = {
                WareSlot.values().firstOrNull { p.wareOn(it) && p.wareSlot(it) == 0 }?.let { slot ->
                    Warning("${slot.label} 칸 없음") { expand() }
                }
            }) { summary() }
        expand = { ware.show(true) }
        val list = column(ware.body)

        fun render() {
            list.removeAllViews()
            for (s in WareSlot.values()) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    contentDescription = "창고 ${s.name}"
                }
                list.addView(box)
                title(box, s.label)
                toggle(box, "꺼내기", p.wareOn(s)) { on ->
                    p.setWareOn(s, on)
                    refreshHunt()
                    box.post { render() }
                }
                (box.getChildAt(box.childCount - 1) as Switch).apply {
                    contentDescription = "꺼내기"
                    minimumHeight = px(48)
                }
                if (!p.wareOn(s)) continue
                pickOne(box, s.items.map { it.label }, p.wareItem(s)) { i ->
                    p.setWareItem(s, i)
                    refreshHunt()
                    box.post { render() }
                }
                title(box, "퀵슬롯 탭")
                segment(box, listOf("F1", "F2", "F3"), p.wareTab(s) - 1) { i ->
                    p.setWareTab(s, i + 1)
                    render()
                    refreshHunt()
                }
                title(box, "단축키")
                val slot = p.wareSlot(s)
                for (start in listOf(5, 9)) {
                    segment(box, (start..start + 3).map { "F$it" }, slot - start) { i ->
                        p.setWareSlot(s, start + i)
                        render()
                        refreshHunt()
                    }
                }
                if (slot == 0) {
                    box.addView(sub("${s.label} 칸을 골라 주세요"))
                } else {
                    val clash = KeyItem.values().firstOrNull { item ->
                        val saved = item.saved(p)
                        !saved.off && saved.tab == p.wareTab(s) && saved.slot == slot
                    }
                    if (clash != null) {
                        box.addView(sub("'${clash.label}' 칸과 겹쳐요").apply {
                            setTextColor(DANGER)
                        })
                    }
                }
                title(box, "개수")
                keepNums(box, p.wareLess(s), p.wareKeep(s), keepMax = 9999, warehouse = true) { less, keep ->
                    p.setWareLess(s, less)
                    p.setWareKeep(s, keep)
                    refreshHunt()
                }
            }
        }
        redraw = ::render
        render()
    }

    // ---------- 퍼플 버튼 탭: 누르는 키와 개수를 세는 칸을 여기 한 곳에서만 정함 (Doo 12/24) ----------
    /** 키를 바꾼 뒤 칸들을 다시 그림 */
    private val keyItems = ArrayList<() -> Unit>()
    /** 펼친 항목 하나 (처음엔 모두 접힘, Doo 12/24) */
    private var openKey: String? = null
    private val TAB_KEYS = setOf(Key.F1, Key.F2, Key.F3)

    override fun goToKey(spot: Spot) {
        val id = spot.name
        openKey = id
        keyItems.forEach { it() }
        selectTab(1)
        val box = keyViews[id] ?: return
        val observer = box.viewTreeObserver
        observer.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (box.viewTreeObserver.isAlive) {
                    box.viewTreeObserver.removeOnGlobalLayoutListener(this)
                }
                if (openKey != id || !box.isShown) return
                box.requestRectangleOnScreen(android.graphics.Rect(0, 0, box.width, box.height), true)
            }
        })
        box.requestLayout()
    }

    /** 그 칸을 이미 쓰는 다른 것 ("'축순'과"). null = 안 겹침 */
    private fun keyClash(item: KeyItem?, tab: Int?, k: Key): String? {
        val slot = k.slot
        if (tab == null || slot == null || item == null) return null
        return item.clash(p, SlotPick(tab, slot))?.let { "'$it'${withMark(it)}" }
    }

    /** 누르는 행동. 같은 물건의 개수도 이 칸에서 셈 */
    private fun keyItem(parent: LinearLayout, sp: Spot) {
        val slotted = sp in Spot.SLOT_TAB
        val def = sp.key!!
        val slots = Key.values().filter { it.slot != null }.chunked(4)
        val etc = Key.values().filter { it.tpl != null && it.slot == null && it !in TAB_KEYS }
        keyBox(parent, sp.name, sp.label + if (sp.required) " *" else "", KeyItem.values().firstOrNull { it.spot == sp },
            now = { (if (slotted) p.tab(sp) else null) to p.key(sp) }, text = { p.placeText(sp) },
            rows = { key ->
                // 탭 여는 버튼(F1~F3)은 그 버튼과 위치 마커만. 퀵슬롯에 넣지 않는 행동(ATS·인벤토리)은 Alt+G·Tab 같은 버튼도
                val main = if (def in TAB_KEYS) listOf(listOf(def)) else if (def != Key.NONE && def.slot == null) listOf(etc) + slots else slots
                // 저장해 둔 키가 목록에 없던 것이면 그것도 보임
                main + listOf((if (key in main.flatten() || key == Key.NONE || key == Key.POS) emptyList() else listOf(key)) + Key.NONE + Key.POS)
            }) { tab, k ->
                val was = p.key(sp)
                if (tab != null) p.setPlace(sp, tab, k) else p.setKey(sp, k)
                if (k == Key.POS && was != Key.POS) Notice.show(this, "게임 화면의 플로팅 바 [위치]에서 마커를 옮겨 주세요", long = true)
            }
    }

    /** 사냥 순서에서 따로 누르는 행동이 없는 물건 (귀환 주문서·화살·체력 회복제): 이 칸을 보고 개수를 셈 */
    private fun stockItem(parent: LinearLayout, st: Stock, label: String, id: String = st.name) = keyBox(parent, id, label, KeyItem.values().first { it.stock == st },
        now = { p.stTab(st) to fKey(p.stSlot(st)) }, text = { p.stPlace(st) }, rows = { Key.values().filter { it.slot != null }.chunked(4) }) { tab, k -> p.setStPlace(st, tab!!, k.slot!!) }

    /** 칸 하나: 접히면 이름과 지금 키만, 누르면 그 항목만 펼쳐져 [퀵슬롯 탭]·[단축키] 큰 버튼으로 바로 저장. 겹치면 먼저 물음 */
    private fun keyBox(parent: LinearLayout, id: String, label: String, item: KeyItem?, now: () -> Pair<Int?, Key>, text: () -> String, rows: (Key) -> List<List<Key>>, store: (Int?, Key) -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; contentDescription = "키 $id"
        }
        keyViews[id] = box
        parent.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
        /** 겹쳐서 아직 저장하지 않은 것 */
        var pending: Pair<Int?, Key>? = null
        var shown: Any? = null
        fun draw() {
            val open = openKey == id
            if (!open) pending = null
            val (tab, key) = pending ?: now()
            val state = listOf(open, pending, tab, key, text())
            if (state == shown) return
            shown = state
            box.removeAllViews()
            // 자동 구매 칸과 같은 모양
            box.setPadding(px(12), px(4), px(12), px(if (open) 12 else 4))
            box.background = GradientDrawable().apply { setColor(if (open) ACCENT_SOFT else CARD); cornerRadius = 14 * dp; setStroke(px(if (open) 2 else 1), if (open) ACCENT else LINE) }
            fun save(t: Int?, k: Key) { store(t, k); pending = null; refresh() }
            fun choose(t: Int?, k: Key) { if (keyClash(item, t, k) == null) save(t, k) else { pending = t to k; draw() } }

            box.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(48)
                contentDescription = "$label 키, " + if (open) "펼쳐짐" else "접힘"
                setOnClickListener {
                    openKey = if (open) null else id; keyItems.forEach { it() }
                    // 위쪽 항목이 접히며 화면이 밀려도 방금 펼친 항목이 다 보이게
                    if (!open) box.post { box.requestRectangleOnScreen(android.graphics.Rect(0, 0, box.width, box.height)) }
                }
                addView(TextView(this@MainActivity).apply { this.text = label; textSize = 18f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(this@MainActivity).apply { this.text = text(); textSize = 14f; setTextColor(SUB); setPadding(px(8), 0, 0, 0) })
                addView(TextView(this@MainActivity).apply { this.text = if (open) "▲" else "▼"; textSize = 13f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD; setPadding(px(10), 0, 0, 0) })
            })
            if (!open) return
            if (tab != null) {
                title(box, "퀵슬롯 탭")
                segment(box, listOf("F1", "F2", "F3"), tab - 1, top = 2) { choose(it + 1, key) }
            }
            title(box, "단축키")
            rows(key).forEachIndexed { i, r -> segment(box, r.map { it.label }, r.indexOf(key), top = if (i == 0) 2 else 6) { choose(tab, r[it]) } }
            if (pending != null) {
                box.addView(TextView(this).apply {
                    this.text = "${keyClash(item, tab, key)} 겹치는 칸이라 저장하지 않았어요. 다시 골라 주세요."
                    textSize = 15f; setTextColor(DANGER); typeface = Typeface.DEFAULT_BOLD; setPadding(0, px(8), 0, 0)
                })
                segment(box, listOf("그대로 저장"), -1) { save(tab, key) }
            }
        }
        draw(); keyItems += ::draw
    }
}
