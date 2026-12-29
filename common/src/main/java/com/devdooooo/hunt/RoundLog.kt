package com.devdooooo.hunt

import android.content.Context
import org.json.JSONObject

/**
 * 요약 로그: 한 판에 JSON 한 줄, 멈출 때도 한 줄. 지우지 않고 계속 보관 (한 줄 약 0.2KB).
 * 원본 로그(log.txt)는 [DLog]가 최근 50판만 보관함.
 */
object RoundLog {
    private fun base(ctx: Context, kind: String) = JSONObject()
        .put("t", System.currentTimeMillis())
        .put("v", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "")
        .put("kind", kind)

    private fun exp(e: Report.Exp?) = e?.let { JSONObject().put("level", it.level ?: JSONObject.NULL).put("pct", it.pct) } ?: JSONObject.NULL

    fun turn(ctx: Context, n: Int, turnMs: Long, huntMs: Long, gain: Double?, from: Report.Exp?, to: Report.Exp?) {
        runCatching {
            DLog.summary(base(ctx, "turn").put("n", n).put("turnMs", turnMs).put("huntMs", huntMs)
                .put("gain", gain ?: JSONObject.NULL).put("from", exp(from)).put("to", exp(to))
                .put("screen", ScreenShape.text(ctx)).toString())
            DLog.roundEnd(n)
        }
    }

    fun stop(ctx: Context, msg: String, done: Boolean) {
        runCatching {
            DLog.summary(base(ctx, if (done) "done" else "stop").put("why", if (done) "완료" else StopWhy.of(msg).title)
                .put("msg", msg).put("screen", ScreenShape.text(ctx)).toString())
        }
    }
}
