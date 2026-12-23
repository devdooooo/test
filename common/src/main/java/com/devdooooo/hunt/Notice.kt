package com.devdooooo.hunt

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 짧은 안내. 토스트를 쓰지 않고 플로팅 바의 로그(멈춰 있으면 상태 글)에 남김 — Doo 12/23 "안내토스트는 모두삭제 종료만알림".
 * 토스트는 화면 아래 가운데에 떠서 ATS 아이콘·남은시간을 가려 'ATS 꺼짐'으로 잘못 읽히기도 했음 (rec_1223_030516).
 * 우리 앱의 설정·인증 화면에서는 바가 안 보일 수 있어 그 화면 안 아래쪽에 한 줄로 보여 줌 (게임 위에는 안 뜸).
 */
object Notice {
    private var toast: Toast? = null

    fun show(ctx: Context, msg: String, long: Boolean = false) {
        val svc = TapService.instance
        if (svc != null) svc.notice(msg, if (long) 7000 else 4000) else { DLog.i("  안내: ${msg.replace('\n', ' ')}"); DLog.step(msg) }
        if (ctx is Activity && !ctx.isFinishing) runCatching { inScreen(ctx, msg, if (long) 5000 else 3000) }
    }

    /** 사냥이 끝났다는 알림. 토스트는 여기서만 씀 */
    fun ended(ctx: Context, msg: String) {
        clear()
        TapService.instance?.logRow(msg)
        toast = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).also { it.show() }
    }

    /** 떠 있는 종료 토스트를 바로 지움 (다시 시작할 때 화면을 가리지 않게) */
    fun clear() { toast?.cancel(); toast = null }

    private const val TAG = "두두안내"

    private fun inScreen(a: Activity, msg: String, ms: Long) {
        val root = a.findViewById<FrameLayout>(android.R.id.content) ?: return
        root.findViewWithTag<TextView>(TAG)?.let { root.removeView(it) }
        val dp = a.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val v = TextView(a).apply {
            tag = TAG; text = msg; textSize = 14f; setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply { setColor(0xF0222B26.toInt()); cornerRadius = 14 * dp }
            setPadding(px(16), px(12), px(16), px(12)); elevation = 8 * dp
        }
        root.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { setMargins(px(16), 0, px(16), px(28)) })
        v.postDelayed({ root.removeView(v) }, ms)
    }
}
