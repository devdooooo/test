package com.example.autotapper

import android.content.Context
import org.json.JSONObject

/** 검색 영역 S1(x1,y1)~S2(x2,y2), 키워드를 찾으면 T(tx,ty) 터치 */
data class SearchCfg(var x1: Int, var y1: Int, var x2: Int, var y2: Int, var tx: Int, var ty: Int)

/**
 * 6. 텍스트 검색 텔레포트
 *  - 영역을 지그재그로 빠르게 스와이프해서 몬스터 이름이 뜨게 함 (한 줄씩, 남는 틈에만)
 *  - 화면 녹화 영상을 한국어 OCR로 읽어 키워드가 보이면 T 터치
 *  - 오토클릭·알림·색감지가 항상 우선 (검색 스와이프는 다른 터치에 양보)
 */
object Search {
    private const val K = "searchCfg"

    // ---- 실행 상태 (TapService / CaptureService 공유) ----
    @Volatile var ocrUntil = 0L        // 이 시각까지 OCR 수행 (스와이프 중 + 잠깐)
    @Volatile var lastTele = 0L        // 마지막 텔레포트 시각
    @Volatile var testUntil = 0L       // 테스트 모드 종료 시각 (텔레포트 대신 인식 결과 표시)

    fun testActive(now: Long) = now < testUntil

    fun keywords(p: Prefs): List<String> =
        p.searchKeywords.split(',', '\n').map { it.replace(" ", "").trim() }.filter { it.isNotEmpty() }

    fun cfg(ctx: Context): SearchCfg {
        val js = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString(K, null)
        if (js != null) return JSONObject(js).run {
            SearchCfg(getInt("x1"), getInt("y1"), getInt("x2"), getInt("y2"), getInt("tx"), getInt("ty"))
        }
        // 기본값: 퍼플 가로 화면의 게임 필드 (UI·채팅창 제외)
        val s = Util.screenSize(ctx)
        val w = maxOf(s.x, s.y); val h = minOf(s.x, s.y)
        return SearchCfg((w * 0.25).toInt(), (h * 0.06).toInt(), (w * 0.93).toInt(), (h * 0.78).toInt(),
            (w * 0.86).toInt(), (h * 0.90).toInt())
    }

    fun save(ctx: Context, c: SearchCfg) {
        val o = JSONObject().put("x1", c.x1).put("y1", c.y1).put("x2", c.x2).put("y2", c.y2).put("tx", c.tx).put("ty", c.ty)
        ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString(K, o.toString()).apply()
    }

    /** 정렬된 영역 (S1/S2 순서가 바뀌어도 동작) */
    fun rect(c: SearchCfg) = android.graphics.Rect(minOf(c.x1, c.x2), minOf(c.y1, c.y2), maxOf(c.x1, c.x2), maxOf(c.y1, c.y2))
}
