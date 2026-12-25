package com.devdooooo.hunt

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 정식 인증 (③ 오프라인 서명 키 + 온라인 차단 명단)
 *  - 체험: 사냥 10바퀴 (귀환까지 1회)
 *  - 기기코드: ANDROID_ID(같은 서명 키면 재설치해도 같음)의 SHA-256 → 'DUDU-XXXX-XXXX'
 *  - 인증키: base64url("v1;기기코드;만료일yyyyMMdd") + "." + base64url(ECDSA P-256 서명 64바이트 r||s)
 *    앱에는 확인용 공개키만. 키는 관리자 전용 인증키 발급 페이지(비밀키는 그 폰 브라우저에만 저장)에서 만듦.
 *  - 차단 명단: GitHub turnhunt 브랜치 license/blocklist.txt (한 줄에 기기코드). 하루 한 번 확인.
 *    받아올 때 서버 시각(Date)을 기억해서 폰 시계를 되돌려도 만료가 늦춰지지 않게.
 */
object License {
    const val TRIAL_TURNS = 10
    private const val PUB = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE6GPzJoMqbrBsRzU8/F0akTM8qDLYluTBvnlPSsusvjrj49yHwbZVOHMhoiru92P6q+MNlHvhdeIU1S9NS2jhXw=="
    private const val BLOCKLIST = "https://raw.githubusercontent.com/devdooooo/test/turnhunt/license/blocklist.txt"
    /** 구글 시트 서버(Apps Script 웹 앱) 주소를 적어 두는 파일 — 주소가 바뀌어도 앱을 다시 빌드할 필요 없음 */
    private const val SERVER_FILE = "https://raw.githubusercontent.com/devdooooo/test/turnhunt/license/server.txt"
    /** 서버에 마지막으로 통과한 뒤 이 시간까지는 서버가 안 돼도 허용 */
    private const val GRACE_MS = 24 * 3_600_000L

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("lic", Context.MODE_PRIVATE)

    fun deviceCode(ctx: Context): String {
        @Suppress("HardwareIds")
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "none"
        val h = MessageDigest.getInstance("SHA-256").digest(("dudu-${App.id}:$id").toByteArray())
        val abc = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   // 헷갈리는 0 O 1 I 뺌
        val sb = StringBuilder()
        var bits = 0L; var n = 0
        for (i in 0 until 5) { bits = (bits shl 8) or (h[i].toLong() and 0xff); n += 8 }
        for (i in 0 until 8) { n -= 5; sb.append(abc[((bits shr n) and 31).toInt()]) }
        return "DUDU-${sb.substring(0, 4)}-${sb.substring(4, 8)}"
    }

    // ---------- 체험 ----------
    fun trialUsed(ctx: Context) = if (hasServer(ctx)) TRIAL_TURNS - sp(ctx).getInt("sTrialLeft", TRIAL_TURNS) else sp(ctx).getInt("trial", 0)
    fun trialLeft(ctx: Context) = (TRIAL_TURNS - trialUsed(ctx)).coerceAtLeast(0)

    /** 턴 하나 끝 — 서버가 있으면 서버가 세고(재설치해도 그대로), 없으면 폰에 저장. 네트워크라 백그라운드에서 */
    fun addTrialTurn(ctx: Context) {
        if (hasServer(ctx)) { serverCall(ctx, "turn"); return }
        if (!isLicensed(ctx)) sp(ctx).edit().putInt("trial", sp(ctx).getInt("trial", 0) + 1).apply()
    }

    /** 요정사냥 실행횟수 기록. 예전 서버는 모르는 op를 check처럼 답함 */
    fun addRun(ctx: Context) {
        if (hasServer(ctx)) serverCall(ctx, "run")
    }

    // ---------- 구글 시트 서버 ----------
    fun serverUrl(ctx: Context): String = sp(ctx).getString("serverUrl", "") ?: ""
    fun hasServer(ctx: Context) = serverUrl(ctx).startsWith("https://")

    /**
     * 서버에 물어보기 (op = check | turn | run). 응답: {ok, blocked, expiry:"yyyyMMdd", trialLeft, admin, now}
     * 성공하면 결과와 시각을 저장. 실패하면 false (저장된 결과는 유지 → 24시간 여유)
     */
    fun serverCall(ctx: Context, op: String): Boolean {
        refreshServerUrl(ctx)
        val base = serverUrl(ctx)
        if (!base.startsWith("https://")) return false
        return runCatching {
            val ver = runCatching { Updater.currentCode(ctx) }.getOrDefault(0)
            val u = "$base?op=$op&code=${deviceCode(ctx)}&v=$ver${App.serverTag}"
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 15000; c.instanceFollowRedirects = true
            val body = c.inputStream.bufferedReader().readText()
            c.disconnect()
            val j = org.json.JSONObject(body)
            val e = sp(ctx).edit()
                .putBoolean("sOk", j.optBoolean("ok", false))
                .putBoolean("blocked", j.optBoolean("blocked", false))
                .putString("sExpiry", j.optString("expiry", ""))
                .putInt("sTrialLeft", j.optInt("trialLeft", 0))
                .putBoolean("sAdmin", j.optBoolean("admin", false))
                .putLong("sAt", System.currentTimeMillis())
            val srv = j.optLong("now", 0)
            if (srv > 0) e.putLong("srvTime", maxOf(srv, sp(ctx).getLong("srvTime", 0)))
            e.apply()
            // 시트에서 관리자 체크를 풀면 켜 두었던 관리자 모드도 끔
            if (App.clearAdminWhenRevoked && !j.optBoolean("admin", false)) Prefs(ctx).admin = false
            true
        }.getOrDefault(false)
    }

    /** server.txt 에서 서버 주소 받아오기 (6시간에 한 번) */
    private fun refreshServerUrl(ctx: Context) {
        val s = sp(ctx)
        // 주소가 아직 없으면 매번, 있으면 6시간에 한 번 확인
        if (serverUrl(ctx).isNotEmpty() && System.currentTimeMillis() - s.getLong("urlAt", 0) < 6 * 3_600_000L) return
        runCatching {
            val c = URL(SERVER_FILE).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false
            if (c.responseCode == 200) {
                val url = c.inputStream.bufferedReader().readLines().map { it.trim() }.firstOrNull { it.startsWith("https://") } ?: ""
                s.edit().putString("serverUrl", url).putLong("urlAt", System.currentTimeMillis()).apply()
            }
            c.disconnect()
        }
    }

    /** 관리자 기기인지 — 시트 '관리자' 칸이 체크돼 있다고 서버가 답한 지 24시간 안일 때만 (폰 시계를 되돌린 경우도 아님) */
    fun isAdmin(ctx: Context): Boolean {
        val s = sp(ctx)
        return hasServer(ctx) && s.getBoolean("sAdmin", false) && !isBlocked(ctx) &&
            System.currentTimeMillis() - s.getLong("sAt", 0) in -App.adminClockSlackMs until GRACE_MS
    }

    private fun serverFresh(ctx: Context) = System.currentTimeMillis() - sp(ctx).getLong("sAt", 0) < GRACE_MS
    private fun serverExpiry(ctx: Context) = sp(ctx).getString("sExpiry", "") ?: ""
    /** 서버(시트)에 적힌 만료일로 인증됨 */
    private fun serverLicensed(ctx: Context) = hasServer(ctx) && serverFresh(ctx) && serverExpiry(ctx).length == 8 && expiryEnd(serverExpiry(ctx)) > trustedNow(ctx)

    // ---------- 시간 (폰 시계 되돌리기 방지) ----------
    private fun trustedNow(ctx: Context): Long = maxOf(System.currentTimeMillis(), sp(ctx).getLong("srvTime", 0))

    // ---------- 인증키 ----------
    data class Info(val code: String, val expiry: String)

    /** 키 확인: 서명·기기코드가 맞으면 Info (만료 여부와 별개) */
    fun parse(ctx: Context, key: String): Info? = runCatching {
        val k = key.trim().replace("\n", "").replace(" ", "")
        val dot = k.indexOf('.')
        if (dot <= 0) return null
        val payload = Base64.decode(k.substring(0, dot), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val raw = Base64.decode(k.substring(dot + 1), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        if (raw.size != 64) return null
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(PUB, Base64.DEFAULT)))
        val v = Signature.getInstance("SHA256withECDSA")
        v.initVerify(pub); v.update(payload)
        if (!v.verify(toDer(raw))) return null
        val parts = String(payload).split(';')
        if (parts.size != 3 || parts[0] != "v1") return null
        if (parts[1] != deviceCode(ctx)) return null
        Info(parts[1], parts[2])
    }.getOrNull()

    /** 만료일(yyyyMMdd) 다음날 0시 (한국 시간) */
    private fun expiryEnd(exp: String): Long = runCatching {
        SimpleDateFormat("yyyyMMdd", Locale.KOREA).apply { timeZone = TimeZone.getTimeZone("Asia/Seoul") }.parse(exp)!!.time + 86_400_000L
    }.getOrDefault(0L)

    fun register(ctx: Context, key: String): String? {
        val info = parse(ctx, key) ?: return "인증키가 맞지 않아요 (다른 기기 코드이거나 잘못 복사됨)"
        if (expiryEnd(info.expiry) <= trustedNow(ctx)) return "이미 만료된 인증키예요 (${fmt(info.expiry)})"
        if (isBlocked(ctx)) return "이 기기는 사용이 중지됐어요. 관리자에게 문의해 주세요"
        sp(ctx).edit().putString("key", key.trim()).apply()
        return null
    }

    fun savedInfo(ctx: Context): Info? = sp(ctx).getString("key", null)?.let { parse(ctx, it) }

    fun isBlocked(ctx: Context) = sp(ctx).getBoolean("blocked", false)

    /** 인증키(서명) 또는 시트 만료일로 인증됨 */
    fun isLicensed(ctx: Context): Boolean {
        if (isBlocked(ctx)) return false
        if (serverLicensed(ctx)) return true
        val info = savedInfo(ctx) ?: return false
        return expiryEnd(info.expiry) > trustedNow(ctx)
    }

    /** 만료일 (시트·인증키 중 늦은 것) */
    private fun bestExpiry(ctx: Context): String? = listOfNotNull(
        serverExpiry(ctx).takeIf { it.length == 8 && serverLicensed(ctx) },
        savedInfo(ctx)?.expiry?.takeIf { expiryEnd(it) > trustedNow(ctx) }
    ).maxOrNull()

    fun daysLeft(ctx: Context): Int {
        val exp = bestExpiry(ctx) ?: return 0
        return ((expiryEnd(exp) - trustedNow(ctx)) / 86_400_000L).toInt().coerceAtLeast(0)
    }

    fun fmt(exp: String) = if (exp.length == 8) "${exp.substring(0, 4)}.${exp.substring(4, 6)}.${exp.substring(6, 8)}" else exp

    /** 실행해도 되는지: 인증됨 또는 체험 남음 */
    fun canRun(ctx: Context): Boolean {
        if (isBlocked(ctx)) return false
        if (isLicensed(ctx)) return true
        // 서버가 있으면 최근 24시간 안에 서버 확인을 통과했어야 체험 가능
        if (hasServer(ctx) && !serverFresh(ctx)) return false
        return trialLeft(ctx) > 0
    }

    fun statusText(ctx: Context): String = when {
        isBlocked(ctx) -> "⛔ 사용 중지된 기기예요. 관리자에게 문의해 주세요"
        isLicensed(ctx) -> "✓ 인증됨 · ${fmt(bestExpiry(ctx) ?: "")}까지 (${daysLeft(ctx)}일 남음)"
        hasServer(ctx) && !serverFresh(ctx) -> "📡 인터넷을 연결하고 인증을 확인해 주세요"
        savedInfo(ctx) != null -> "⌛ 인증 만료 (${fmt(savedInfo(ctx)!!.expiry)})"
        trialLeft(ctx) > 0 -> "체험 중 · ${trialLeft(ctx)}${App.unit} 남음 (전체 ${TRIAL_TURNS}${App.unit})"
        else -> "체험 ${TRIAL_TURNS}${App.unit}이 끝났어요. 인증이 필요해요"
    }

    /** 하루 한 번 차단 명단·서버 시각 확인 (백그라운드에서 호출) */
    fun checkOnline(ctx: Context, force: Boolean = false) {
        // 시트 서버가 있으면 서버가 차단·시간까지 알려줌
        refreshServerUrl(ctx)
        if (hasServer(ctx)) { serverCall(ctx, "check"); return }
        val s = sp(ctx)
        val now = System.currentTimeMillis()
        if (!force && now - s.getLong("lastCheck", 0) < 12 * 3_600_000L) return
        runCatching {
            val c = URL(BLOCKLIST).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false
            val code = c.responseCode
            val srv = c.date
            val e = s.edit().putLong("lastCheck", now)
            if (srv > 0) e.putLong("srvTime", maxOf(srv, s.getLong("srvTime", 0)))
            if (code == 200) {
                val list = c.inputStream.bufferedReader().readLines().map { it.trim().uppercase() }
                e.putBoolean("blocked", deviceCode(ctx) in list)
            }
            e.apply()
            c.disconnect()
        }
    }

    // ECDSA 서명 r||s (64바이트) → DER (자바가 받는 형식)
    private fun toDer(raw: ByteArray): ByteArray {
        fun int(b: ByteArray): ByteArray {
            var i = 0
            while (i < b.size - 1 && b[i] == 0.toByte()) i++
            var v = b.copyOfRange(i, b.size)
            if (v[0].toInt() and 0x80 != 0) v = byteArrayOf(0) + v
            return byteArrayOf(0x02, v.size.toByte()) + v
        }
        val body = int(raw.copyOfRange(0, 32)) + int(raw.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }
}

/** 인증 화면 (팝업): 상태 · 기기코드 복사/보내기 · 인증키 붙여넣기 */
class LicenseActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val accent = App.theme.accent
        val code = License.deviceCode(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(18), px(20), px(14)) }
        root.addView(TextView(this).apply { text = "🔑 인증"; textSize = 19f; typeface = Typeface.DEFAULT_BOLD; setTextColor(accent) })
        val status = TextView(this).apply { textSize = 14f; setTextColor(App.theme.text); setPadding(0, px(8), 0, px(4)) }
        root.addView(status)
        root.addView(TextView(this).apply {
            text = "기기코드를 관리자에게 보내 주세요.\n등록되면 [다시 확인]을 눌러 주세요."
            textSize = 13f; setTextColor(App.theme.sub); setLineSpacing(0f, 1.25f)
        })
        root.addView(TextView(this).apply {
            text = code; textSize = 22f; typeface = Typeface.MONOSPACE; setTextColor(App.theme.dark); gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(App.theme.soft); cornerRadius = 14 * dp }
            setPadding(px(10), px(12), px(10), px(12)); setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(parent: LinearLayout, label: String, filled: Boolean, weight: Boolean, onClick: () -> Unit) = TextView(this).apply {
            text = label; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(if (filled) Color.WHITE else accent)
            background = GradientDrawable().apply { setColor(if (filled) accent else App.theme.soft); cornerRadius = 12 * dp }
            setPadding(px(10), px(11), px(10), px(11))
            setOnClickListener { onClick() }
        }.also {
            parent.addView(it, if (weight) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(px(3), px(8), px(3), 0) }
                else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })
        }
        btn(row, "코드 복사", false, true) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("기기코드", code))
            Notice.show(this, "기기코드를 복사했어요")
        }
        btn(row, "코드 보내기", false, true) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${App.title} 인증 요청\n기기코드: $code")
            }, "기기코드 보내기"))
        }
        root.addView(row)
        fun refresh() { status.text = License.statusText(this) }
        btn(root, "다시 확인", true, false) {
            status.text = "확인 중…"
            Thread { License.checkOnline(this, force = true); runOnUiThread { refresh() } }.start()
        }
        // 인증키 붙여넣기·등록은 접어 둠, 누르면 펼침 (Doo 12/23)
        val keyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
        lateinit var keyBtn: TextView
        fun openKey(on: Boolean) {
            keyBox.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            keyBtn.text = if (on) "인증키 입력 ▲" else "인증키 입력 ▼"
        }
        keyBtn = btn(root, "인증키 입력 ▼", false, false) { openKey(keyBox.visibility != android.view.View.VISIBLE) }
        val et = EditText(this).apply {
            hint = "인증키 붙여넣기"; textSize = 13f; minLines = 2; maxLines = 4
            background = GradientDrawable().apply { setColor(App.theme.field); cornerRadius = 12 * dp; setStroke(px(1), App.theme.line) }
            setPadding(px(12), px(10), px(12), px(10))
        }
        keyBox.addView(et, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })
        btn(keyBox, "등록", true, false) {
            val err = License.register(this, et.text.toString())
            if (err == null) { Notice.show(this, "인증됐어요! ${License.daysLeft(this)}일 사용할 수 있어요", long = true); refresh(); et.setText(""); openKey(false) }
            else Notice.show(this, err, long = true)
        }
        root.addView(keyBox)
        btn(root, "닫기", false, false) { finish() }
        refresh()
        setContentView(android.widget.ScrollView(this).apply { addView(root) })   // 가로 화면·키보드에서도 [등록]까지 보이게
        window.setLayout((resources.displayMetrics.widthPixels * if (resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels) 0.5 else 0.92).toInt(),
            android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        window.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 18 * dp })
        Thread { License.checkOnline(this, force = true); runOnUiThread { refresh() } }.start()
    }
}
