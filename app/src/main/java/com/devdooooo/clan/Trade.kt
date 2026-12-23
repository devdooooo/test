package com.devdooooo.clan

/**
 * 실제 게임 교환 화면을 읽고 누르는 곳.
 * 교환 창 화면 자료를 아직 못 받아서 위치와 글자를 모름 → [ui] 가 null 인 동안은 교환을 받지도, 아무것도 주지도 않음.
 * 자료를 받으면 [TradeUi] 를 만들어 여기에 연결.
 */
object TradeScreen {
    fun ui(svc: TapService): TradeUi? = null
    /** 화면 연결이 끝났는지 */
    const val READY = false
}
