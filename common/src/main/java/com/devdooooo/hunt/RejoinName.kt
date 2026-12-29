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

    class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val height get() = bottom - top
        val cx get() = (left + right) / 2
        val cy get() = (top + bottom) / 2
    }

    /** 이름에서 바깥쪽으로 감싸는 칸들 중 카드 하나. 목록 전체나 화면 밖으로 잘린 카드는 null */
    fun cardBox(name: Box, parents: List<Box>, list: Box): Box? = parents
        .takeWhile { it.height < list.height * 0.95 }
        .lastOrNull()
        ?.takeIf { it.height >= name.height * 5 && it.top > list.top && it.bottom < list.bottom }

    class Found(val readable: Boolean, val cards: List<RejoinCard>)

    /** 퍼플 목록에서 이름이 똑같은 카드. 좌표는 절반 크기 화면 기준 */
    fun find(svc: TapService, name: String): Found = runCatching {
        svc.purpleRoots { roots ->
            val cards = mutableListOf<RejoinCard>()
            var texts = 0
            fun walk(n: AccessibilityNodeInfo, parents: List<Box>, list: Box?) {
                if (!n.isVisibleToUser) return
                val b = Rect().also { n.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) }
                val text = n.text?.toString() ?: n.contentDescription?.toString()
                if (list != null && !text.isNullOrBlank()) {
                    texts++
                    if (norm(text) == name) {
                        val card = cardBox(b, parents, list)
                        val hit = RejoinCard(1.0, b.left / 2, b.cy / 2, list.height / 4,
                            card?.let { RejoinPlan.Hit(it.cx.toFloat(), it.cy.toFloat()) }, named = true)
                        // 같은 카드 안에 이름이 두 번 들어 있으면 하나로 센다
                        val i = cards.indexOfFirst { it.same(hit) }
                        if (i < 0) cards += hit else if (cards[i].press == null) cards[i] = hit
                    }
                }
                val inside = n.isScrollable
                for (i in 0 until n.childCount) n.getChild(i)?.let {
                    walk(it, if (inside) emptyList() else listOf(b) + parents, if (inside) b else list)
                }
            }
            roots.forEach { walk(it, emptyList(), null) }
            Found(texts > 0, cards)
        }
    }.getOrElse { Found(false, emptyList()) }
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
