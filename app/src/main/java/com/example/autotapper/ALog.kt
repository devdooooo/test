package com.example.autotapper

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 동작 기록 (글자만): 시작·정지·감지해서 누른 터치·경험치 판독 등.
 * [버그 리포트 보내기]로 로그 관리 서버에 보냄.
 * files/log.txt — 3000줄 넘으면 앞부분을 버림.
 */
object ALog {
    private var file: File? = null
    private val tf = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
    private const val MAX_LINES = 3000
    private var count = -1

    fun init(ctx: Context) { if (file == null) file = File(ctx.applicationContext.filesDir, "log.txt") }

    @Synchronized fun i(msg: String) {
        val f = file ?: return
        runCatching {
            if (count < 0) count = if (f.exists()) f.readLines().size else 0
            f.appendText("${tf.format(Date())} $msg\n")
            if (++count > MAX_LINES + 500) {
                val keep = f.readLines().takeLast(MAX_LINES)
                f.writeText(keep.joinToString("\n", postfix = "\n")); count = keep.size
            }
        }
    }

    /** 최근 [maxLines]줄 */
    @Synchronized fun tail(maxLines: Int): String = runCatching {
        file?.takeIf { it.exists() }?.readLines()?.takeLast(maxLines)?.joinToString("\n") ?: ""
    }.getOrDefault("")
}
