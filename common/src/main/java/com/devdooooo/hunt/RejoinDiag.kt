package com.devdooooo.hunt

import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo

/** 시험용 (hunt에 합치지 말 것). 사냥하지 않을 때 퍼플 목록을 어떻게 읽는지 개수만 적는다. 글자는 적지 않는다 */
internal object RejoinDiag {
    private const val TAG = "DuduDiag"
    private const val P = "com.ncsoft.community:id/"

    fun start(svc: TapService) {
        Thread {
            while (TapService.instance === svc) {
                if (!Prefs(svc).running) runCatching { look(svc) }.onFailure { Log.i(TAG, "오류 ${it.javaClass.name}: ${it.stackTrace.firstOrNull()}") }
                Thread.sleep(3000)
            }
        }.apply { isDaemon = true; start() }
    }

    private fun size(n: AccessibilityNodeInfo, depth: Int = 0): Int =
        if (depth > 60) 1 else 1 + (0 until n.childCount).sumOf { i -> n.getChild(i)?.let { size(it, depth + 1) } ?: 0 }

    private fun ids(r: AccessibilityNodeInfo) = listOf("rv_card", "cl_play_game", "tv_name").joinToString(" ") { id ->
        val ns = r.findAccessibilityNodeInfosByViewId(P + id).orEmpty()
        "$id=${ns.size}(보임 ${ns.count { it.isVisibleToUser }}, 글자 ${ns.count { !it.text.isNullOrBlank() }})"
    }

    private fun look(svc: TapService) {
        val active = svc.rootInActiveWindow
        if (active?.packageName?.startsWith("com.ncsoft.") != true) return
        val b = Rect(); val scr = Util.screenSize(svc)
        Log.i(TAG, "창 " + svc.windows.joinToString(" / ") { w -> w.getBoundsInScreen(b); "${w.type} ${b.width()}x${b.height()} ${w.root?.packageName?.startsWith("com.ncsoft.")}" } + " 화면 ${scr.x}x${scr.y} sdk ${Build.VERSION.SDK_INT} flags ${svc.serviceInfo?.flags}")
        Log.i(TAG, "앞 창 그대로: 노드 ${size(active)} ${ids(active)}")
        svc.purpleRoots { rs -> Log.i(TAG, "purpleRoots ${rs.size}개: " + rs.joinToString(" | ") { "노드 ${size(it)} ${ids(it)}" }) }
        val found = RejoinName.find(svc, RejoinName.get(svc))
        Log.i(TAG, "find readable=${found.readable} cards=${found.cards.size} press=${found.cards.count { it.press != null }}")
    }
}
