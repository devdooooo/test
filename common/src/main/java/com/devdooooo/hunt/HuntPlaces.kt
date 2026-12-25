package com.devdooooo.hunt

/** ATS 사냥터 목록. 두 앱 공통 */
object HuntPlaces {
    /** 일반 '버림받은 자들의 땅'(0번)은 이 레벨부터 못 들어감 (게임 안내문: 30레벨 이상, 50레벨 이상은 입장 불가) */
    const val LAND_MAX_LEVEL = 50
    /** [level] 캐릭터가 일그러짐의 [place]번 사냥터에 못 들어가는지. 레벨을 모르면(0) 막지 않음 */
    fun blocked(place: Int, level: Int) = place == 0 && level >= LAND_MAX_LEVEL
    /** 공간의 일그러짐 대화 › 고를 줄. 그림자 신전은 '그림자 신전' 흰 제목 아래 노란 줄 순서(1·2·3번째)로 고름 */
    val PORTAL = listOf(
        "버림받은 자들의 땅",
        "버림받은 자들의 땅:심연",
        "그림자 신전 1층",
        "그림자 신전 2층",
        "그림자 신전:심연"
    )
    /** PC방 오라클에서 갈 곳: 이름, 목록 줄 이미지, 그다음 층 선택 창에서 누를 층 (0 = 층 창이 없는 곳) */
    class PcPlace(val name: String, val tpl: String, val floor: Int = 0)
    /** PC방 오라클 'ATS 가능 사냥터' (노란 글씨) */
    val PC = listOf(
        PcPlace("버림받은 자들의 땅", "ORA_LAND"),
        PcPlace("버림받은 자들의 땅:심연", "ORA_ABYSS"),
        PcPlace("그림자 신전 1층", "ORA_SHADOW", 1),
        PcPlace("그림자 신전 2층", "ORA_SHADOW", 2),
        PcPlace("그림자 신전:심연", "ORA_SHADOW_ABYSS")
    )
}
