package com.devdooooo.hunt

import android.content.Context
import java.io.File

/** 화면 색. 기본 = 녹색 (턴사냥 아이콘). 흰 글자를 얹는 [accent]는 아이콘보다 진하게 (대비 4.5 이상) */
class Theme(
    val accent: Int = 0xFF1E8A4C.toInt(), val dark: Int = 0xFF0E4A28.toInt(), val soft: Int = 0xFFE4F3EA.toInt(),
    val bg: Int = 0xFFF1F5F2.toInt(), val text: Int = 0xFF13261B.toInt(), val sub: Int = 0xFF5F6F66.toInt(),
    val line: Int = 0xFFE3EBE6.toInt(), val field: Int = 0xFFF3F7F4.toInt(), val track: Int = 0xFF9FD8B5.toInt()
)

/**
 * 공통 코드(common)가 앱마다 다르게 써야 하는 값. 앱 폴더의 App.kt 가 채움.
 * 여기 값이 바뀌면 이미 설치한 사람에게 영향이 가는 것은 ⚠ 로 표시 — 바꾸지 말 것.
 */
interface AppSpec {
    /** ⚠ 기기코드·릴리즈 태그·로그 서버 앱 이름·저장 파일 이름에 쓰임. 바뀌면 인증이 풀리고 업데이트가 끊김 */
    val id: String
    /** ⚠ 접근성 서비스. 이름이 바뀌면 사용자가 켜 둔 접근성이 꺼짐 */
    val service: Class<out TapService>
    /** ⚠ 릴리즈의 APK 파일 이름(확장자 빼고)이자 다운로드·동영상 폴더 이름 */
    val folder: String

    /** 화면에 보이는 앱 이름 (두두 턴사냥) */
    val title: String
    /** 하는 일 (턴사냥) */
    val hunt: String
    val titleObj: String get() = withObjectParticle(title)
    val huntObj: String get() = withObjectParticle(hunt)

    private fun withObjectParticle(name: String): String {
        val last = name.last()
        return name + if (last in '가'..'힣' && (last - '가') % 28 != 0) "을" else "를"
    }
    /** 한 바퀴를 세는 말 (턴, 사이클) */
    val unit: String
    /** 플로팅 바 아이콘 색 — 두 앱을 색으로 구분 (녹화·종료·끄기는 빨강 그대로) */
    val barColor: Int
    /** 설정·인증·기록 화면의 색 */
    val theme: Theme get() = Theme()
    /** 함께 켜져 있으면 바가 두 개로 보이는 다른 앱 */
    val otherId: String
    val otherHunt: String

    // ---- 두 앱의 동작이 일부러 또는 아직 다른 부분 ----
    /** 인증 서버 요청 뒤에 붙이는 앱 구분 */
    val serverTag: String get() = ""
    /** 서버가 관리자가 아니라고 하면 켜 두었던 관리자 모드도 끔 */
    val clearAdminWhenRevoked: Boolean get() = false
    /** 관리자 확인 시각이 미래여도 봐주는 시간 (폰 시계 자동 보정) */
    val adminClockSlackMs: Long get() = 0L
    /** 녹화를 허용한 뒤 첫 화면이 들어오면 바로 시작 (false = 0.8초 뒤 시작) */
    val startOnFirstFrame: Boolean get() = false
    /** 사냥 기록에 월간 합계 */
    val monthlyReport: Boolean get() = false
    /** 사냥 기록 창에 관리자용 [최근 녹화 보내기] */
    val reportSendsVideo: Boolean get() = false
    /** 기록이 없을 때 안내 (…을/를 한 번 돌고) */
    val emptyReportHunt: String get() = hunt

    /** 화면을 볼 수 없을 때 누를 귀환 버튼. 묶음마다 정해 둔 첫 버튼을 한 번씩 누름 */
    val homeKeys: List<List<Spot>> get() = emptyList()

    /** 문제 신고에 같이 보내는 활동 기록 */
    fun recentEvents(ctx: Context): String = ""
    fun failures(ctx: Context, from: Long): List<Failure> = emptyList()
    /** 사냥 기록에 넣는 [from] 이후 활동 횟수 한 줄 (null = 안 넣음) */
    fun activityCounts(ctx: Context, from: Long): String? = null
    /** 녹화를 공유할 때 같이 보낼 기록 파일 (null = 녹화만 보냄) */
    fun recordingLogs(ctx: Context, video: File): List<File>? = null
    /** 위치 편집: 공통에 없는 묶음의 안내 글 */
    fun groupHelp(g: Group): String? = null

    /** 프로필로 공유할 설정 */
    val profileItems: List<ProfItem> get() = emptyList()

    /** 내 프로필에만 저장할 버튼 설정. null은 켜기·끄기 */
    val profileButtons: Map<String, IntRange?> get() = emptyMap()

    /** 사냥 중 실시간 리포트 창 */
    val liveReport: Boolean get() = false

    val liveWait: String get() = "사냥이 시작되면 설정 창이 열려요"

    /** 사냥 중 바꿀 수 있는 설정 */
    fun liveItems(p: Prefs): List<LiveItem> = emptyList()
}
