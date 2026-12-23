package com.devdooooo.hunt

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 개선용 자동 보내기 (관리자만): 매 판 한 사이클을 녹화 → 녹화와 그때의 기록을 폰 안(files/rec)에만 남김.
 * 공개 GitHub(또는 밖의 어디에도) 올리지 않음 — 녹화에 게임 화면이 들어 있어 밖으로 내보내지 않기 위함 (Doo 12/23).
 * Claude가 보려면 관리자가 [최근 녹화 보기]·[최근 녹화 다운로드]로 직접 건네줌. 최근 5개만 보관.
 */
object Feedback {
    @Volatile var lastResult: String = ""

    /** 녹화 파일은 Recorder 가 이미 폰에 저장함. 그때의 글자 기록만 옆에 같이 남기고 최근 5개만 유지. */
    fun upload(ctx: Context, video: File?, turn: Int) {
        val p = Prefs(ctx)
        if (!p.admin) return
        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.KOREA).format(Date())
        try {
            val dir = Recorder.dir(ctx)
            val base = video?.nameWithoutExtension ?: "fb_${stamp}_t$turn"
            File(dir, "$base.txt").writeText(LogUpload.text(ctx))
            (dir.listFiles { f -> f.name.endsWith(".txt") }?.sortedByDescending { it.name } ?: emptyList())
                .drop(5).forEach { it.delete() }
            p.fbSent = p.fbSent + 1
            lastResult = "$stamp · 폰에 저장"
            DLog.i("  🎥 개선용 녹화·기록을 폰에 저장: $base")
        } catch (e: Exception) {
            lastResult = "실패: ${e.message}"
            DLog.i("  🎥 개선용 저장 실패: ${e.message}")
        }
    }
}
