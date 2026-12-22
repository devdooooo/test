package com.devdooooo.hunt

import android.content.Context
import android.widget.Toast

/**
 * 짧은 안내. 매크로가 게임 위에서 동작 중이면 토스트 대신 로그창에 한 줄로 남김 —
 * 토스트는 화면 아래 가운데에 떠서 ATS 아이콘·남은시간을 가려 'ATS 꺼짐'으로 잘못 읽힘 (12/23 Doo, rec_1223_030516).
 * 멈춰 있거나 퍼플이 앞에 없을 때(설정 화면 등)는 토스트. 앱의 안내는 모두 여기로만 띄울 것
 */
object Notice {
    private var last: Toast? = null

    fun show(ctx: Context, msg: String, long: Boolean = false) {
        val svc = TapService.instance
        if (svc != null && svc.hunter.running && !svc.front.hidesBar) { svc.logRow(msg); return }
        clear()
        last = Toast.makeText(ctx, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).also { it.show() }
    }

    /** 떠 있는 토스트를 바로 지움 (매크로가 화면을 읽기 전에) */
    fun clear() { last?.cancel(); last = null }
}
