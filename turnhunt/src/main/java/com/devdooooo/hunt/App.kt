package com.devdooooo.hunt

/** 두두 턴사냥 — 공통 코드에 넘기는 값 (설명은 AppSpec) */
object App : AppSpec {
    override val id = "turnhunt"
    override val service = com.devdooooo.turnhunt.TapService::class.java
    override val folder = "TurnHunt"
    override val title = "두두 턴사냥"
    override val hunt = "턴사냥"
    override val unit = "턴"
    override val barColor = 0xFF51CF66.toInt()   // 녹색 (Doo 12/22)
    override val otherId = "elfats"
    override val otherHunt = "요정사냥"

    override val clearAdminWhenRevoked = true
    override val startOnFirstFrame = true
    override val homeKeys = listOf(listOf(Spot.BER, Spot.RETURN), listOf(Spot.INN_KEY))
}
