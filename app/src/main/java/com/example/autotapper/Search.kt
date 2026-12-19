package com.example.autotapper

import android.content.Context
import org.json.JSONObject

/** 캐릭터 중심 S(x1,y1) 기준 검색, 키워드를 찾으면 T(tx,ty) 터치 (x2,y2 는 예전 값, 사용 안 함) */
data class SearchCfg(var x1: Int, var y1: Int, var x2: Int, var y2: Int, var tx: Int, var ty: Int)

/**
 * 6. 텍스트 검색 텔레포트
 *  - 캐릭터 중심 타원(가로 42%·세로 56%)을 안쪽→바깥 8바퀴로 빽빽하게 원 스와이프 (한 바퀴씩, 남는 틈에만)
 *  - 가로 화면일 때만 동작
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
        // 기본값: 퍼플 가로 화면 게임 필드 가운데(캐릭터 위치)
        val s = Util.screenSize(ctx)
        val w = maxOf(s.x, s.y); val h = minOf(s.x, s.y)
        return SearchCfg((w * 0.508).toInt(), (h * 0.39).toInt(), 0, 0, (w * 0.86).toInt(), (h * 0.90).toInt())
    }

    fun save(ctx: Context, c: SearchCfg) {
        val o = JSONObject().put("x1", c.x1).put("y1", c.y1).put("x2", c.x2).put("y2", c.y2).put("tx", c.tx).put("ty", c.ty)
        ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString(K, o.toString()).apply()
    }

    fun isLandscape(ctx: Context): Boolean = Util.screenSize(ctx).let { it.x > it.y }

    /** 검색 타원 반지름: 지름 = 화면 가로 W%, 세로 H%. 화면 밖으로 안 나가게 줄임 */
    fun radii(ctx: Context, c: SearchCfg, p: Prefs): Pair<Int, Int> {
        val s = Util.screenSize(ctx)
        var rx = (s.x * p.searchRangeW / 200.0).toInt()
        var ry = (s.y * p.searchRangeH / 200.0).toInt()
        rx = minOf(rx, c.x1 - 2, s.x - 2 - c.x1).coerceAtLeast(10)
        ry = minOf(ry, c.y1 - 2, s.y - 2 - c.y1).coerceAtLeast(10)
        return rx to ry
    }

    /** 검색(=OCR) 범위 사각형 */
    fun rect(ctx: Context, c: SearchCfg, p: Prefs): android.graphics.Rect {
        val (rx, ry) = radii(ctx, c, p)
        return android.graphics.Rect(c.x1 - rx, c.y1 - ry, c.x1 + rx, c.y1 + ry)
    }
}
