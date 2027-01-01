package com.devdooooo.hunt

/** 두두 턴사냥: 공통 코드에 넘기는 값 (설명은 AppSpec) */
object App : AppSpec {
    override val id = "turnhunt"
    override val service = com.devdooooo.turnhunt.TapService::class.java
    override val folder = "TurnHunt"
    override val title = "두두 턴사냥"
    override val hunt = "턴사냥"
    override val unit = "턴"
    override val liveWait = "사냥하거나 여관에서 MP를 채울 때 설정 창이 열려요"
    override val barColor = 0xFF51CF66.toInt()   // 녹색 (Doo 12/22)
    override val otherId = "elfats"
    override val otherHunt = "ATS 매니저"

    override val clearAdminWhenRevoked = true
    override val startOnFirstFrame = true
    override val homeKeys = listOf(listOf(Spot.BER, Spot.RETURN), listOf(Spot.INN_KEY))

    override val profileButtons: Map<String, IntRange?> = mapOf(
        "slotTab" to (1..3),
        "potionTab" to (1..3),
        "intSetIs2" to null,
        "tpMagic" to null
    )

    override val profileItems: List<ProfItem> by lazy {
        commonProfileItems(1000) + listOf(
            profNum(Prefs::pcDungeon, "PC방 사냥터", 0..4).copy(
                show = { v -> HuntPlaces.PC[v].name }
            ),
            profNum(Prefs::portalDungeon, "일그러짐 사냥터", 0..4).copy(
                show = { v -> HuntPlaces.PORTAL[v] },
                allowed = { p, v -> !HuntPlaces.blocked(v, p.lastLevel) }
            ),
            profNum(Prefs::mpReturn, "귀환 MP", 0..90, "%"),
            profNum(Prefs::berHp, "긴급 귀환 HP", 10..99, "%"),
            profNum(Prefs::mpFull, "출발 MP", 50..100, "%"),
            profNum(Prefs::restMaxMin, "최대 회복 시간", 1..120, "분"),
            profNum(Prefs::teleIdleSec, "MP 안 줄면 텔레포트", 1..60, "초"),
            profNum(Prefs::teleMaxSec, "텔레포트 최대 간격", 0..600, "초"),
            profSwitch(Prefs::turnUndead, "턴 언데드"),
            profNum(Prefs::undeadRing, "턴 언데드 범위", 1..2),
            profNum(Prefs::undeadSpinMs, "턴 언데드 간격", 300..1000, "ms"),
            profSwitch(Prefs::sellNalppa, "날빠 판매"),
            profSwitch(Prefs::sellMamul, "마물의 기운 판매"),
            profNum(Prefs::buffGap, "세트·버프 간격", 300..10000, "ms"),
            profSwitch(Prefs::potionOn, "파란물약"),
            profNum(Prefs::buyGap, "방 대여 후 터치 간격", 300..10000, "ms"),
            profSwitch(Prefs::eatMeat, "배고프면 고기 먹기"),
            profSwitch(Prefs::autoBuy, "축순 구매"),
            profNum(Prefs::scrollMin, "축순 구매 기준", 0..99999, "개 미만"),
            profNum(Prefs::buyCount, "축순 유지", 1..9999, "개"),
            profSwitch(Prefs::tpOn, "순간이동 주문서 구매"),
            profNum(Prefs::tpMin, "순간이동 주문서 구매 기준", 0..99999, "개 미만"),
            profNum(Prefs::tpKeep, "순간이동 주문서 유지", 1..999, "개"),
            profSwitch(Prefs::retOn, "귀환 주문서 구매"),
            profNum(Prefs::retMin, "귀환 주문서 구매 기준", 0..99999, "개 미만"),
            profNum(Prefs::retKeep, "귀환 주문서 유지", 1..999, "개")
        )
    }

    override fun liveItems(p: Prefs): List<LiveItem> = buildList {
        addAll(commonLiveItems())
        huntTimeItems()

        val mp = size
        add(liveNum("귀환 MP", 0, 90, unit = "%",
            get = { it.mpReturn }, set = { q, v -> q.mpReturn = v }
        ).copy(
            group = LiveGroup.RETURN,
            order = 20,
            brief = { d -> if (d[mp] > 0) "MP ${d[mp]}%" else null }
        ))
        add(liveNum("MP 안 줄면 텔레포트", 1, 60, unit = "초",
            get = { it.teleIdleSec }, set = { q, v -> q.teleIdleSec = v }
        ).copy(group = LiveGroup.HUNT, order = 50, brief = { "텔레포트" }))
        add(liveNum("텔레포트 최대 간격", 0, 600, unit = "초", zeroOff = true,
            get = { it.teleMaxSec }, set = { q, v -> q.teleMaxSec = v }
        ).copy(group = LiveGroup.HUNT, order = 60))
        val undead = size
        add(liveToggle("턴 언데드",
            get = { it.turnUndead }, set = { q, v -> q.turnUndead = v }
        ).copy(group = LiveGroup.HUNT, order = 70, hint = { d ->
            if (d[undead] == 1) liveKeyHint(p, "턴 언데드", Spot.TURN_UNDEAD) else null
        }))
        add(LiveItem(
            "턴 언데드 범위", true, LiveKind.Pick(listOf("1범위", "2범위")),
            { it.undeadRing - 1 }, { q, v -> q.undeadRing = v + 1 },
            group = LiveGroup.HUNT, order = 70, lead = "범위",
            visible = { d -> d[undead] == 1 }
        ))
        add(LiveItem(
            "턴 언데드 간격", true,
            LiveKind.Num(300, 1000, step = 100, show = { "${msToSec(it)}초" }),
            { it.undeadSpinMs }, { q, v -> q.undeadSpinMs = v },
            group = LiveGroup.HUNT,
            order = 70,
            lead = "간격",
            visible = { d -> d[undead] == 1 }
        ))

        val modeIndex = size
        add(LiveItem(
            "던전", false,
            LiveKind.Pick(listOf("일반 · 축순", "PC방 · 오라클")),
            { if (it.pcRoom) 1 else 0 },
            { q, i -> q.pcRoom = i == 1 },
            group = LiveGroup.PLACE
        ))
        add(LiveItem(
            "사냥터", false,
            LiveKind.Pick(HuntPlaces.PC.map { it.name }),
            { it.pcDungeon },
            { q, i -> q.pcDungeon = i },
            group = LiveGroup.PLACE,
            visible = { d -> d[modeIndex] == 1 },
            dependsOn = modeIndex
        ))
        add(LiveItem(
            "사냥터", false,
            LiveKind.Pick(HuntPlaces.PORTAL) { q, i -> !HuntPlaces.blocked(i, q.lastLevel) },
            { it.portalDungeon },
            { q, i -> q.portalDungeon = i },
            group = LiveGroup.PLACE,
            visible = { d -> d[modeIndex] == 0 },
            dependsOn = modeIndex
        ))
        val full = size
        add(liveNum("출발 MP", 50, 100, unit = "%", now = false,
            get = { it.mpFull }, set = { q, v -> q.mpFull = v }
        ).copy(
            group = LiveGroup.PREPARE,
            order = 10,
            timing = "다음 출발",
            brief = { d -> "MP ${d[full]}%" }
        ))
        val potion = size
        add(liveToggle("파란물약", now = false,
            get = { it.potionOn }, set = { q, v -> q.potionOn = v }
        ).copy(group = LiveGroup.PREPARE, order = 50, timing = "다음 출발", hint = { d ->
            if (d[potion] == 1) liveKeyHint(p, "파란물약", Spot.BLUE_POTION) else null
        }))
        add(liveToggle("날빠 판매", now = false,
            get = { it.sellNalppa }, set = { q, v -> q.sellNalppa = v }
        ).copy(group = LiveGroup.PREPARE, order = 40, timing = "다음 판매"))

        add(liveToggle("배고프면 고기 먹기", now = false,
            get = { it.eatMeat }, set = { q, v -> q.eatMeat = v }
        ).copy(group = LiveGroup.PREPARE, order = 30, timing = "다음 출발"))
        addLiveBuy(
            name = "축순",
            keepMax = 9999,
            getOn = { it.autoBuy },
            setOn = { q, v -> q.autoBuy = v },
            getLess = { it.scrollMin },
            setLess = { q, v -> q.scrollMin = v },
            getKeep = { it.buyCount },
            setKeep = { q, v -> q.buyCount = v }
        )
        addLiveBuy(
            name = "순간이동",
            keepMax = BIUS_MAX,
            getOn = { it.tpOn },
            setOn = { q, v -> q.tpOn = v },
            getLess = { it.tpMin },
            setLess = { q, v -> q.tpMin = v },
            getKeep = { it.tpKeep },
            setKeep = { q, v -> q.tpKeep = v },
            magic = p.tpMagic
        )
        addLiveBuy(
            name = "귀환 주문서",
            keepMax = BIUS_MAX,
            getOn = { it.retOn },
            setOn = { q, v -> q.retOn = v },
            getLess = { it.retMin },
            setLess = { q, v -> q.retMin = v },
            getKeep = { it.retKeep },
            setKeep = { q, v -> q.retKeep = v }
        )

        addLiveTrouble()
        addLiveFinish(unit)
    }
}
