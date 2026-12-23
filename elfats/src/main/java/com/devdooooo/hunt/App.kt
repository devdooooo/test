package com.devdooooo.hunt

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 두두 요정사냥 — 공통 코드에 넘기는 값 (설명은 AppSpec) */
object App : AppSpec {
    override val id = "elfats"
    override val service = com.devdooooo.elfats.TapService::class.java
    override val folder = "ElfATS"
    override val title = "두두 요정사냥"
    override val hunt = "요정사냥"
    override val unit = "사이클"
    override val barColor = 0xFF4DABF7.toInt()   // 파랑 (Doo 12/22)
    /** 아이콘의 하늘색(#0EA5E9) 계열 (Doo 12/23) */
    override val theme = Theme(accent = 0xFF0876BE.toInt(), dark = 0xFF07456F.toInt(), soft = 0xFFE0F2FE.toInt(),
        bg = 0xFFF0F6FA.toInt(), text = 0xFF10222F.toInt(), sub = 0xFF556672.toInt(), line = 0xFFDDE8F0.toInt(), field = 0xFFF2F8FC.toInt(), track = 0xFF8ECDF3.toInt())
    override val otherId = "turnhunt"
    override val otherHunt = "턴사냥"

    override val serverTag = "&app=elfats"
    override val adminClockSlackMs = 300_000L
    override val monthlyReport = true
    override val reportSendsVideo = true
    override val emptyReportHunt = "사냥"

    override fun recentEvents(ctx: Context) = EventLog.text(ctx, limit = 400)

    override fun activityCounts(ctx: Context, from: Long): String {
        val c = EventLog.counts(ctx, from)
        fun n(vararg k: EventLog.Kind) = k.sumOf { c[it] ?: 0 }
        return "회피 ${n(EventLog.Kind.AVOID)} · 맞고 텔포 ${n(EventLog.Kind.HIT)} · 구매 ${n(EventLog.Kind.BUY)} · 판매 ${n(EventLog.Kind.SELL)} · 실패 ${n(EventLog.Kind.FAIL)}"
    }

    /** 녹화 한 편에 맞는 기록 조각: 그 시간의 활동 기록 + 디버그 로그 + 저장된 화면 jpg */
    override fun recordingLogs(ctx: Context, video: File): List<File> {
        val end = video.lastModified()
        // 녹화 시작 = 파일 이름 rec_MMdd_HHmmss (올해로 맞춤), 못 읽으면 끝에서 20분 전
        val start = runCatching {
            val st = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA)
            val y = SimpleDateFormat("yyyy", Locale.KOREA).format(Date(end))
            st.parse(y + video.name.removePrefix("rec_").removeSuffix(".mp4"))!!.time
        }.getOrDefault(end - Recorder.MAX_MS)
        val from = start - 30_000; val to = end + 5_000
        return runCatching {
            val out = StringBuilder()
            out.append("$title 녹화 기록 — ${video.name}\n")
            out.append("앱 ${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()} · 녹화 ${DLog.stamp(from)} ~ ${DLog.stamp(to)}\n")
            out.append("화면 ${Util.screenSize(ctx).let { "${it.x}x${it.y}" }}\n\n")
            out.append("===== 활동 기록 =====\n")
            EventLog.all(ctx).filter { it.t in from..to }.forEach { out.append("${DLog.stamp(it.t)} ${it.k.icon} ${it.m}\n") }
            out.append("\n===== 디버그 로그 =====\n").append(DLog.linesBetween(from, to))
            val d = File(ctx.applicationContext.filesDir, "log").apply { mkdirs() }
            val txt = File(d, "${video.name.removeSuffix(".mp4")}_log.txt")
            runCatching { txt.writeText(out.toString()) }
            listOf(txt) + DLog.shotsBetween(from, to, 8)
        }.getOrDefault(emptyList())
    }

    override fun groupHelp(g: Group) = if (g == Group.SHOP)
        "마을 정리(판매·구매): 상점 NPC → 판매/구매 탭 → 물건 줄 → 확인 순서로 눌러요. 물건 줄은 탭해서 켜기 (켠 것만 사고 팔아요)" else null
}
