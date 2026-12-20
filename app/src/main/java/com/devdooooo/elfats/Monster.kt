package com.devdooooo.elfats

import android.content.Context

/**
 * 적 몬스터 감지 (구울·에틴·다이어울프·해골 돌격병) — 이미지 학습 방식.
 * 지금은 자리만: [학습]으로 모은 사진으로 모델(assets/model/monster.tflite)을 만들어 넣으면 동작.
 * 모델이 없으면 detect() 는 늘 null → 회피 기능은 꺼진 것과 같음 (맞으면 텔레포트는 따로 동작).
 */
object MonsterEye {
    private const val MODEL = "model/monster.tflite"
    @Volatile private var checked: Boolean? = null

    fun ready(ctx: Context): Boolean = checked ?: runCatching {
        ctx.assets.open(MODEL).close(); true
    }.getOrDefault(false).also { checked = it }

    fun statusText(ctx: Context): String =
        if (ready(ctx)) "✓ 몬스터 학습 모델 있음" else "학습 모델 아직 없음 — [학습]으로 사진을 모아 보내 주세요 (그 전엔 맞으면 텔레포트만 동작)"

    /** 지금 화면에 적 몬스터가 보이면 이름, 없으면 null */
    fun detect(ctx: Context): String? {
        if (!ready(ctx)) return null
        // TODO: 학습 모델 들어오면 여기서 화면을 잘라 판별 (구울·에틴·다이어울프·해골 돌격병, 공격·이동·정지 모두)
        return null
    }
}

/**
 * 디버프 감지 — 아이콘 이미지(assets/tpl/DEBUFF_*.png)가 화면 위쪽 버프 줄에 보이면 이름.
 * 아이콘 이미지가 아직 없으면 늘 null (두두 오토클릭커의 사일런스·커스·디케이 아이콘을 옮겨 넣을 예정).
 */
object Debuff {
    val ICONS = listOf("DEBUFF_SILENCE" to "사일런스", "DEBUFF_CURSE" to "커스 패럴라이즈", "DEBUFF_DECAY" to "디케이 포션", "DEBUFF_POISON" to "독")

    fun detect(ctx: Context): String? {
        for ((tpl, name) in ICONS) if (Vision.find(ctx, tpl) != null) return name
        return null
    }
}
