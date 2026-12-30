package com.devdooooo.turnhunt

import com.devdooooo.hunt.AtsControl
import com.devdooooo.hunt.BarButton
import com.devdooooo.hunt.BarIcon

/**
 * 턴사냥 접근성 서비스. 내용은 공통(com.devdooooo.hunt.TapService)에 있음.
 * ⚠ 이 클래스 이름은 바꾸지 말 것 — 폰 접근성 설정이 이 이름으로 저장돼 있어, 바뀌면 업데이트한 사용자의 접근성이 꺼짐.
 */
class TapService : com.devdooooo.hunt.TapService() {
    override val statusMinDp = 120
    override val statusMaxDp = 400
    private val ats = AtsControl(this)

    override fun addAppButtons(add: (BarIcon, String, Int, () -> Unit) -> BarButton) {
        add(BarIcon.KEYS, "턴스킬 초기화", 0xFF72EBC3.toInt()) { ats.open() }
    }

    override fun onBarRemoved() { ats.cancel() }

    /** 파란물약은 켰을 때만 버튼이 필요함 */
    override fun needsKey(s: com.devdooooo.hunt.Spot) = s != com.devdooooo.hunt.Spot.BLUE_POTION || com.devdooooo.hunt.Prefs(this).potionOn

    override fun missingKeysText(miss: List<com.devdooooo.hunt.Key>) =
        "\n못 찾음: " + miss.joinToString(" ") { "${it.label}(일치 ${com.devdooooo.hunt.Vision.last[it.tpl] ?: "?"})" } +
            "\n퍼플 버튼 배치에 있는지 확인하거나, 설정에서 그 행동을 '위치 마커'로 바꿔 직접 위치를 정해 주세요"
}
