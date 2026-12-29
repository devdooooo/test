package com.devdooooo.hunt

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

/**
 * 재접속할 캐릭터 이름. 이 기기에만 둔다.
 * 설정(cfg)에 넣지 않고 백업에서 빠지는 폴더에 저장한다. 로그, 알림, 프로필 공유에 쓰지 않는다.
 */
internal object RejoinName {
    const val MAX = 20
    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "rejoin_name")

    fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC).filterNot { it.isWhitespace() }

    fun get(ctx: Context): String = runCatching { norm(file(ctx).readText()) }.getOrDefault("")

    fun set(ctx: Context, name: String) {
        val v = norm(name).take(MAX)
        runCatching { if (v.isEmpty()) file(ctx).delete() else file(ctx).writeText(v) }
    }

    /** click: 누를 수 있는 칸 */
    class Box(val left: Int, val top: Int, val right: Int, val bottom: Int, val click: Boolean = false) {
        val height get() = bottom - top
        val cx get() = (left + right) / 2
        val cy get() = (top + bottom) / 2
    }

    /** 이름을 감싸는 칸들 중 누를 수 있는 가장 바깥 칸이 카드. 목록 끝에 닿은 카드는 잘렸을 수 있어 null */
    fun cardBox(name: Box, parents: List<Box>, list: Box): Box? = parents
        .takeWhile { it.height < list.height * 0.95 }
        .lastOrNull { it.click }
        ?.takeIf { it.height >= name.height * 5 && it.top > list.top && it.bottom < list.bottom }

    class Found(val readable: Boolean, val cards: List<RejoinCard>)

    private const val NAME_ID = "com.ncsoft.community:id/tv_name"

    /**
     * 퍼플 목록에서 이름이 똑같은 카드. 좌표는 절반 크기 화면 기준.
     * 퍼플은 목록을 겹쳐 그려서 위에서부터 훑으면 카드가 하나도 안 나온다 (12/29 태블릿). 이름 칸을 바로 찾아 바깥으로 올라간다.
     */
    fun find(svc: TapService, name: String): Found = runCatching {
        svc.purpleRoots { roots -> pick(roots.flatMap { it.findAccessibilityNodeInfosByViewId(NAME_ID).orEmpty() }, name) }
    }.getOrElse { Found(false, emptyList()) }

    private fun box(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom, n.isClickable) }

    fun pick(nodes: List<AccessibilityNodeInfo>, name: String): Found {
        val cards = mutableListOf<RejoinCard>()
        var texts = 0
        for (n in nodes) {
            val text = n.text?.toString()
            if (!n.isVisibleToUser || text.isNullOrBlank()) continue
            val parents = mutableListOf<Box>()
            var up = n.parent
            while (up != null && !up.isScrollable && parents.size < 20) { parents += box(up); up = up.parent }
            if (up == null || !up.isScrollable) continue
            texts++
            if (norm(text) != name) continue
            val b = box(n); val list = box(up)
            val card = cardBox(b, parents, list)
            cards += RejoinCard(1.0, b.left / 2, b.cy / 2, list.height / 4,
                card?.let { RejoinPlan.Hit(it.cx.toFloat(), it.cy.toFloat()) }, named = true)
        }
        return Found(texts > 0, cards)
    }
}

/** 화면을 채운 퍼플 창들의 맨 위 노드. 그림 틀까지 보이도록 읽는 동안만 옵션을 켬 */
internal fun <T> TapService.purpleRoots(use: (List<AccessibilityNodeInfo>) -> T): T {
    val info = serviceInfo
    val all = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
    val had = info != null && info.flags and all != 0
    if (info != null && !had) { info.flags = info.flags or all; serviceInfo = info }
    try {
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val scr = Util.screenSize(this); val b = Rect()
        // 다른 화면 위에 작게 뜬 게임(PIP)은 빼고 화면을 채운 창만
        return use(windows.filter { it.getBoundsInScreen(b); b.width() >= scr.x * 0.9f && b.height() >= scr.y * 0.9f }
            .mapNotNull { it.root }.filter { it.packageName?.startsWith("com.ncsoft.") == true })
    } finally {
        if (info != null && !had) { info.flags = info.flags and all.inv(); serviceInfo = info }
    }
}
