package com.devdooooo.hunt

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 두두 요정사냥 — 공통 코드에 넘기는 값 (설명은 AppSpec) */
object App : AppSpec {
    override val id = "elfats"
    override val service = com.devdooooo.elfats.TapService::class.java
    override val folder = "ElfATS"
    override val title = "두두 ATS 매니저"
    override val hunt = "ATS 매니저"
    override val unit = "사이클"
    override val barColor = 0xFF4DABF7.toInt()   // 파랑 (Doo 12/22)
    /** 아이콘의 하늘색(#0EA5E9) 계열 (Doo 12/23) */
    override val theme = Theme(accent = 0xFF0876BE.toInt(), dark = 0xFF07456F.toInt(), soft = 0xFFE0F2FE.toInt(),
        bg = 0xFFF0F6FA.toInt(), text = 0xFF10222F.toInt(), sub = 0xFF556672.toInt(), line = 0xFFDDE8F0.toInt(), field = 0xFFF2F8FC.toInt(), track = 0xFF8ECDF3.toInt())
    override val otherId = "turnhunt"
    override val otherHunt = "턴사냥"

    override val serverTag = "&app=elfats"
    override val adminClockSlackMs = 300_000L
    override val monthlyReport = true
    override val liveReport = true
    override val reportSendsVideo = true
    override val emptyReportHunt = "사냥"

    override val profileButtons: Map<String, IntRange?> = buildMap {
        for (s in Stock.values()) {
            put("st_tab_${s.name}", 1..3)
            put("st_slot_${s.name}", 5..12)
        }
        putAll(wareProfileButtons())
    }

    override val profileItems: List<ProfItem> by lazy {
        buildList {
            addAll(commonProfileItems(500))
            addAll(wareProfileItems())
            add(profNum(Prefs::pcDungeon, "PC방 사냥터", Prefs.PC_DUNGEONS.indices)
                .copy(show = { Prefs.PC_DUNGEONS.getOrNull(it)?.name ?: "$it" }))
            add(profNum(Prefs::portalDungeon, "일그러짐 사냥터", Prefs.PORTAL_DUNGEONS.indices)
                .copy(
                    set = { p, v ->
                        p.portalDungeon = v
                        p.huntAbyss = v == 1
                    },
                    show = { Prefs.PORTAL_DUNGEONS.getOrNull(it) ?: "$it" },
                    allowed = { p, v -> !Prefs.placeBlocked(v, p.lastLevel) }
                ))

            add(profSwitch(Prefs::comboOn, "자동 조합"))
            add(profNum(Prefs::comboKind, "자동 조합 종류", 0..3)
                .copy(show = { Prefs.COMBO_KINDS.getOrNull(it) ?: "$it" }))
            add(profNum(Prefs::comboGoal, "자동 조합 목표", 0..2)
                .copy(show = { ComboGoal.values().getOrNull(it)?.label ?: "$it" }))
            add(profSwitch(Prefs::soulOn, "소울"))
            add(profSwitch(Prefs::healOn, "힐"))
            add(profSwitch(Prefs::partyOn, "어스 파티"))
            add(profSwitch(Prefs::refillOn, "출발 전 회복"))
            add(profSwitch(Prefs::debuffOn, "디버프 감지"))
            add(profSwitch(Prefs::dmgOn, "무기 손상 확인"))
            add(profSwitch(Prefs::townOn, "마을 정리"))
            add(profSwitch(Prefs::eatMeat, "배고프면 고기 먹기"))
            add(profNum(Prefs::arrowMin, "귀환 화살", 0..99999, "발"))
            add(profNum(Prefs::arrowIdleSec, "화살 멈추면 텔레포트", 0..120, "초"))
            add(profNum(Prefs::huntMaxMin, "최대 사냥 시간", 0..600, "분"))
            add(profNum(Prefs::refillHp, "출발 HP", 0..100, "%"))
            add(profNum(Prefs::refillMp, "출발 MP", 0..100, "%"))
            add(profNum(Prefs::refillMin, "출발 전 최대 대기", 1..30, "분"))
            add(profNum(Prefs::mpCombo, "소울 조합", 0..1)
                .copy(show = { if (it == 0) "소울 + 힐 2번" else "소울 + 익힐" }))
            add(profNum(Prefs::soulGhealSec, "소울 후 익힐", 0..30, "초"))
            add(profNum(Prefs::soulHealSec, "소울 후 힐", 0..30, "초"))
            add(profNum(Prefs::soulLowMp, "소울 낮은 MP", 0..100, "%"))
            add(profNum(Prefs::soulLowSec, "낮은 MP 소울 간격", 5..600, "초"))
            add(profNum(Prefs::soulHighMp, "소울 높은 MP", 0..100, "%"))
            add(profNum(Prefs::soulHighSec, "높은 MP 소울 간격", 5..600, "초"))
            add(profNum(Prefs::soulSec, "소울 기본 간격", 5..600, "초"))
            add(profNum(Prefs::soulMinHp, "소울 최소 HP", 0..100, "%"))
            add(profNum(Prefs::healMp, "힐 MP", 0..100, "%"))
            add(profNum(Prefs::healHp, "힐 HP", 0..100, "%"))
            add(profNum(Prefs::healSec, "힐 간격", 1..600, "초"))
            add(profNum(Prefs::debuffMode, "디버프 대처", 0..1)
                .copy(show = { if (it == 0) "바로 귀환" else "텔레포트 후 리무브" }))
            add(profNum(Prefs::debuffWaitMin, "디버프 최대 대기", 1..60, "분"))
            add(profNum(Prefs::dmgSec, "무기 손상 확인 간격", 30..600, "초"))
            add(profNum(Prefs::dmgMin, "수리할 손상도", 1..99))
            add(profNum(Prefs::partyWaitSec, "어스 파티 대기", 5..300, "초"))
            add(profNum(Prefs::buyWaferCnt, "와퍼 구매", 1..9999, "개"))
            add(profNum(Prefs::shopGap, "상점 대기", 300..10000, "ms"))

            add(profSwitch("sellNalppa", "날빠 판매",
                { it.isOn(Spot.SELL_NALPPA) }, { p, v -> p.setOn(Spot.SELL_NALPPA, v) }))
            add(profSwitch("sellMamul", "마물의 기운 판매",
                { it.isOn(Spot.SELL_MAMUL) }, { p, v -> p.setOn(Spot.SELL_MAMUL, v) }))

            for (s in Stock.values()) {
                val max = if (s == Stock.ARROW) 99999 else BIUS_MAX
                val unit = if (s == Stock.ARROW) "발" else "개"
                add(profSwitch("buyOn_${s.name}", "${s.label} 구매",
                    { it.buyOn(s) }, { p, v -> p.setBuyOn(s, v) }))
                add(profNum("st_less_${s.name}", "${s.label} 구매 기준", 0..99999, "$unit 미만",
                    { it.stLess(s) }, { p, v -> p.setStLess(s, v) }))
                add(profNum("st_keep_${s.name}", "${s.label} 유지", 1..max, unit,
                    { it.stKeep(s) }, { p, v -> p.setStKeep(s, v) }))
            }
        }
    }

    override fun liveItems(p: Prefs): List<LiveItem> = buildList {
        addAll(commonLiveItems())
        huntTimeItems()
        val stopIndex = size
        add(liveToggle("예약 종료",
            get = { it.stopAt > 0L }, set = { q, on -> q.scheduleStop(on) }
        ).copy(
            group = LiveGroup.FINISH,
            order = 10,
            brief = { d -> if (d[stopIndex] == 1) "예약 종료 켜짐" else null }
        ))
        add(liveNum("종료까지", 10, MAX_STOP_MINUTES, step = 10, unit = "분",
            get = { it.stopMinutes }, set = { q, minutes -> q.changeStopMinutes(minutes) }
        ).copy(group = LiveGroup.FINISH, order = 10, visible = { it[stopIndex] == 1 }, hint = { draft ->
            val minutes = draft[stopIndex + 1]
            val at = if (p.stopAt > 0L && minutes == p.stopMinutes) p.stopAt
                else System.currentTimeMillis() + minutes * 60_000L
            stopTimeLabel(at) + " · 귀환 " + p.stPlace(Stock.RET)
        }))

        val combo = size
        val comboKind = combo + 1
        val resting: (LiveDraft) -> String? = { d ->
            if (d[combo] == 1) "자동 조합이 켜져 있어 쉬는 중" else null
        }
        add(liveToggle("자동 조합",
            get = { it.comboOn }, set = { q, v -> q.comboOn = v }
        ).copy(
            group = LiveGroup.HUNT,
            order = 10,
            hint = { d ->
                if (d[combo] == 1) {
                    val healKey = if (d[comboKind] % 2 == 1) Spot.GHEAL else Spot.HEAL
                    liveKeyHint(p, "자동 조합", Spot.SOUL, healKey)
                } else null
            }
        ))
        add(LiveItem(
            "조합", true, LiveKind.Pick(Prefs.COMBO_KINDS),
            { it.comboKind }, { q, v -> q.comboKind = v },
            group = LiveGroup.HUNT,
            order = 10
        ))
        add(LiveItem(
            "목표", true,
            LiveKind.Pick(ComboGoal.values().map { it.label }) { q, i ->
                Combo.allowed(q.comboTriple, ComboGoal.values()[i])
            },
            { it.comboGoal }, { q, v -> q.comboGoal = v },
            group = LiveGroup.HUNT,
            order = 10,
            visible = { d -> d[combo] == 1 }
        ))

        val heal = size
        val showHeal: (LiveDraft) -> Boolean = { d ->
            d[combo] == 0 && d[heal] == 1
        }
        add(liveToggle("힐",
            get = { it.healOn }, set = { q, v -> q.healOn = v }
        ).copy(
            group = LiveGroup.HUNT,
            order = 30,
            note = resting,
            hint = { d -> if (showHeal(d)) liveKeyHint(p, "힐", Spot.HEAL) else null },
            brief = { d -> if (showHeal(d)) "힐" else null }
        ))
        add(liveNum("힐 HP", 0, 100, unit = "%",
            get = { it.healHp }, set = { q, v -> q.healHp = v }
        ).copy(
            group = LiveGroup.HUNT, order = 30, visible = showHeal,
            lead = "HP", tail = "미만일 때"
        ))
        add(liveNum("힐 MP", 0, 100, unit = "%",
            get = { it.healMp }, set = { q, v -> q.healMp = v }
        ).copy(
            group = LiveGroup.HUNT, order = 30, visible = showHeal,
            lead = "MP", tail = "이상"
        ))
        add(liveNum("힐 간격", 1, 600, unit = "초",
            get = { it.healSec }, set = { q, v -> q.healSec = v }
        ).copy(
            group = LiveGroup.HUNT, order = 30, visible = showHeal,
            lead = "간격"
        ))

        val soul = size
        val showSoul: (LiveDraft) -> Boolean = { d ->
            d[combo] == 0 && d[soul] == 1
        }
        add(liveToggle("소울",
            get = { it.soulOn }, set = { q, v -> q.soulOn = v }
        ).copy(
            group = LiveGroup.HUNT,
            order = 20,
            note = resting,
            hint = { d -> if (showSoul(d)) liveKeyHint(p, "소울", Spot.SOUL) else null },
            brief = { d -> if (showSoul(d)) "소울" else null }
        ))
        add(liveNum("소울 낮은 MP", 0, 100, unit = "%",
            get = { it.soulLowMp }, set = { q, v -> q.soulLowMp = v }
        ).copy(
            group = LiveGroup.HUNT, order = 20, visible = showSoul,
            lead = "MP", tail = "이하일 때"
        ))
        add(liveNum("낮은 MP 소울 간격", 5, 600, unit = "초",
            get = { it.soulLowSec }, set = { q, v -> q.soulLowSec = v }
        ).copy(
            group = LiveGroup.HUNT, order = 20, visible = showSoul,
            lead = "간격"
        ))
        add(liveNum("소울 높은 MP", 0, 100, unit = "%",
            get = { it.soulHighMp }, set = { q, v -> q.soulHighMp = v }
        ).copy(
            group = LiveGroup.HUNT, order = 20, visible = showSoul,
            lead = "MP", tail = "이상일 때"
        ))
        add(liveNum("높은 MP 소울 간격", 5, 600, unit = "초",
            get = { it.soulHighSec }, set = { q, v -> q.soulHighSec = v }
        ).copy(
            group = LiveGroup.HUNT, order = 20, visible = showSoul,
            lead = "간격"
        ))
        add(liveToggle("디버프 감지",
            get = { it.debuffOn }, set = { q, v -> q.debuffOn = v }
        ).copy(group = LiveGroup.HUNT, order = 60))

        val damage = size
        add(liveToggle("무기 손상 확인",
            get = { it.dmgOn }, set = { q, v -> q.dmgOn = v }
        ).copy(
            group = LiveGroup.HUNT,
            order = 70,
            hint = { d ->
                if (d[damage] == 1) liveKeyHint(p, "무기 손상 확인", Spot.WHET) else null
            }
        ))

        val arrowIndex = size
        add(liveNum("귀환 화살", 0, 99999, step = 100, unit = "발", zeroOff = true,
            get = { it.arrowMin }, set = { q, v -> q.arrowMin = v }
        ).copy(
            group = LiveGroup.RETURN,
            order = 40,
            brief = { d -> if (d[arrowIndex] > 0) "화살 ${d[arrowIndex]}" else null }
        ))
        val idle = size
        add(liveNum("화살 멈추면 텔레포트", 0, 120, unit = "초", zeroOff = true,
            get = { it.arrowIdleSec }, set = { q, v -> q.arrowIdleSec = v }
        ).copy(
            group = LiveGroup.HUNT,
            order = 50,
            brief = { d -> if (d[idle] > 0) "텔레포트" else null }
        ))

        val modeIndex = size
        add(LiveItem(
            "던전", false,
            LiveKind.Pick(listOf("일반 · 축순", "PC방 · 오라클")),
            { if (it.pcRoom) 1 else 0 },
            { q, i -> q.pcRoom = i == 1 },
            group = LiveGroup.PLACE
        ))

        // PC방 값을 먼저 저장해야 일반 사냥터 변경의 영향을 받지 않음
        add(LiveItem(
            "사냥터", false,
            LiveKind.Pick(Prefs.PC_DUNGEONS.map { it.name }),
            { it.pcDungeon },
            { q, i -> q.pcDungeon = i },
            group = LiveGroup.PLACE,
            visible = { d -> d[modeIndex] == 1 },
            dependsOn = modeIndex
        ))
        add(LiveItem(
            "사냥터", false,
            LiveKind.Pick(Prefs.PORTAL_DUNGEONS.toList()) { q, i ->
                !Prefs.placeBlocked(i, q.lastLevel)
            },
            { it.portalDungeon },
            { q, i ->
                q.pcDungeon = q.pcDungeon
                q.portalDungeon = i
                q.huntAbyss = i == 1
            },
            group = LiveGroup.PLACE,
            visible = { d -> d[modeIndex] == 0 },
            dependsOn = modeIndex
        ))

        val refill = size
        add(liveToggle("출발 전 회복", now = false,
            get = { it.refillOn }, set = { q, v -> q.refillOn = v }
        ).copy(
            group = LiveGroup.PREPARE,
            order = 10,
            timing = "다음 출발",
            brief = { d -> if (d[refill] == 1) "회복" else null }
        ))
        val party = size
        add(liveToggle("어스 받기", now = false,
            get = { it.partyOn }, set = { q, v -> q.partyOn = v }
        ).copy(
            group = LiveGroup.PREPARE,
            order = 50,
            timing = "다음 출발",
            hint = { d ->
                if (d[party] == 1) liveKeyHint(p, "어스", Spot.PARTY) else null
            }
        ))

        for (s in Stock.values()) {
            val arrow = s == Stock.ARROW
            addLiveBuy(
                name = if (s == Stock.TP) "순간이동" else s.label,
                magic = s == Stock.TP && p.tpMagic,
                keepMax = if (arrow) 99999 else BIUS_MAX,
                getOn = { it.buyOn(s) },
                setOn = { q, v -> q.setBuyOn(s, v) },
                getLess = { it.stLess(s) },
                setLess = { q, v -> q.setStLess(s, v) },
                getKeep = { it.stKeep(s) },
                setKeep = { q, v -> q.setStKeep(s, v) },
                step = if (arrow) 100 else 5,
                floor = { d -> if (arrow) d[arrowIndex] + 1 else 0 }
            )
        }

        add(liveToggle("마을 정리", now = false,
            get = { it.townOn }, set = { q, v -> q.townOn = v }
        ).copy(group = LiveGroup.PREPARE, order = 20, timing = "다음 출발"))
        val ware = size
        add(liveToggle("창고에서 꺼내기", now = false,
            get = { it.wareAny }, set = { q, v -> q.wareAny = v }
        ).copy(group = LiveGroup.PREPARE, order = 40, timing = "다음 출발", hint = { d ->
            if (d[ware] == 1 && p.wareUse().any { p.wareSlot(it) == 0 }) "⚠ 창고 칸을 먼저 골라 주세요" else null
        }))
        add(liveToggle("배고프면 고기 먹기", now = false,
            get = { it.eatMeat }, set = { q, v -> q.eatMeat = v }
        ).copy(group = LiveGroup.PREPARE, order = 30, timing = "다음 출발"))
        add(liveToggle("새해 버프", now = false,
            get = { it.newYearOn }, set = { q, v -> q.newYearOn = v }
        ).copy(group = LiveGroup.PREPARE, order = 60, timing = "다음 출발"))

        addLiveTrouble()
        val limit = size
        add(liveNum("이 시간이 지나면 멈춤", 0, 600, step = 10, unit = "분",
            zeroOff = true,
            get = { it.huntMaxMin }, set = { q, v -> q.huntMaxMin = v }
        ).copy(
            group = LiveGroup.FINISH,
            order = 20,
            brief = { d -> if (d[limit] > 0) "${d[limit]}분 후 종료" else null }
        ))
        addLiveFinish(unit)
    }

    override fun failures(ctx: Context, from: Long) = EventLog.all(ctx)
        .filter { it.t >= from && (it.k == EventLog.Kind.FAIL ||
            (it.k == EventLog.Kind.STOP && it.m != "정지 (사용자)")) }
        .map { Failure(it.t, it.m) }

    override fun recentEvents(ctx: Context) = EventLog.text(ctx, limit = 400)

    override fun activityCounts(ctx: Context, from: Long): String {
        val c = EventLog.counts(ctx, from)
        fun n(vararg k: EventLog.Kind) = k.sumOf { c[it] ?: 0 }
        return "회피 ${n(EventLog.Kind.AVOID)} · 피격 텔레포트 ${n(EventLog.Kind.HIT)} · 구매 ${n(EventLog.Kind.BUY)} · 판매 ${n(EventLog.Kind.SELL)} · 실패 ${n(EventLog.Kind.FAIL)}"
    }

    /** 녹화 한 편에 맞는 기록 조각: 그 시간의 활동 기록 + 디버그 로그 + 저장된 화면 jpg */
    override fun recordingLogs(ctx: Context, video: File): List<File> {
        val end = video.lastModified()
        // 녹화 시작 = 파일 이름 rec_MMdd_HHmmss (올해로 맞춤), 못 읽으면 끝에서 20분 전
        val start = runCatching {
            val st = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA)
            val y = SimpleDateFormat("yyyy", Locale.KOREA).format(Date(end))
            st.parse(y + video.name.removePrefix("rec_").removeSuffix(".mp4"))!!.time
        }.getOrDefault(end - Recorder.MAX_MS)
        val from = start - 30_000; val to = end + 5_000
        return runCatching {
            val out = StringBuilder()
            out.append("$title 녹화 기록 · ${video.name}\n")
            out.append("앱 ${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()} · 녹화 ${DLog.stamp(from)} ~ ${DLog.stamp(to)}\n")
            out.append("화면 ${Util.screenSize(ctx).let { "${it.x}x${it.y}" }}\n\n")
            out.append("===== 활동 기록 =====\n")
            EventLog.all(ctx).filter { it.t in from..to }.forEach { out.append("${DLog.stamp(it.t)} ${it.k.icon} ${it.m}\n") }
            out.append("\n===== 디버그 로그 =====\n").append(DLog.linesBetween(from, to))
            val d = File(ctx.applicationContext.filesDir, "log").apply { mkdirs() }
            val txt = File(d, "${video.name.removeSuffix(".mp4")}_log.txt")
            runCatching { txt.writeText(out.toString()) }
            listOf(txt) + DLog.shotsBetween(from, to, 8)
        }.getOrDefault(emptyList())
    }

    override fun groupHelp(g: Group) = if (g == Group.SHOP)
        "판매·구매할 물건을 탭해서 켜 주세요" else null
}
