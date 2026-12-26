package com.devdooooo.hunt

import android.app.ActivityManager
import android.content.Context
import android.os.Debug

object MemLog {
    private const val MB = 1024L * 1024L
    private val lock = Any()
    private var generation = 0L
    private var first: Long? = null

    fun reset() {
        synchronized(lock) {
            generation++
            first = null
        }
    }

    fun note(ctx: Context, why: String) {
        runCatching {
            if (!DLog.enabled) return
            val app = ctx.applicationContext
            val session = synchronized(lock) { generation }
            DLog.afterWrite {
                runCatching {
                    if (!DLog.enabled) return@afterWrite
                    val info = Debug.MemoryInfo()
                    Debug.getMemoryInfo(info)
                    val pss = info.totalPss.toLong() / 1024L
                    val rt = Runtime.getRuntime()
                    val used = (rt.totalMemory() - rt.freeMemory()) / MB
                    val max = rt.maxMemory() / MB
                    val native = Debug.getNativeHeapAllocatedSize() / MB
                    val graphics = (info.getMemoryStat("summary.graphics")?.toLongOrNull() ?: 0L) / 1024L
                    val device = ActivityManager.MemoryInfo()
                    val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    am.getMemoryInfo(device)
                    val line = synchronized(lock) {
                        // 지난 공유의 예약 작업이 새 기준값을 덮지 않게 함
                        if (session != generation) return@afterWrite
                        val base = first
                        if (base == null) first = pss
                        text(why, pss, used, max, native, graphics,
                            device.availMem / MB, device.totalMem / MB, base, device.lowMemory)
                    }
                    DLog.i(line)
                }
                Unit
            }
        }
    }

    internal fun text(
        why: String,
        app: Long,
        javaUsed: Long,
        javaMax: Long,
        native: Long,
        graphics: Long,
        avail: Long,
        total: Long,
        start: Long? = null,
        low: Boolean = false
    ): String = buildString {
        append("🧠 메모리($why) 앱 ${app}MB")
        append(" · 자바 $javaUsed/${javaMax}MB")
        append(" · 네이티브 ${native}MB")
        append(" · 그래픽 ${graphics}MB")
        append(" · 기기 여유 $avail/${total}MB")
        if (start != null) {
            val diff = app - start
            append(" · 시작보다 ")
            if (diff >= 0) append('+')
            append("${diff}MB")
        }
        if (low) append(" · 기기 메모리 부족")
    }
}
