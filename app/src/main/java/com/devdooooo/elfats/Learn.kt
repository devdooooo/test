package com.devdooooo.elfats

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 몬스터 학습용 사진 모으기 (플로팅 바 [학습]).
 *  1) 위 패널에서 몬스터(구울·에틴·다이어울프·해골 돌격병·아님)와 동작(공격·이동·정지)을 고름
 *  2) 게임 화면에서 그 몬스터를 탭 → 그 자리 주변(기준 화면 200px 네모)을 잘라 160×160 으로 저장
 *     'files/learn/<몬스터>/<동작>/시각.png'
 *  3) 설정 › 학습 › [내보내기] → zip 으로 다운로드/ElfATS 폴더 + 공유 (Claude에게 보내면 모델 학습)
 * '아님'(배경·다른 몹·플레이어)도 꼭 모아야 오탐이 줄어요.
 */
object Learn {
    enum class Mon(val label: String, val dir: String) {
        GHOUL("구울", "ghoul"), ETTIN("에틴", "ettin"), DIREWOLF("다이어울프", "direwolf"),
        SKELETON("해골 돌격병", "skeleton"), NONE("아님", "none")
    }
    enum class Motion(val label: String, val dir: String) { ATTACK("공격", "attack"), MOVE("이동", "move"), IDLE("정지", "idle") }

    /** 자를 크기 (기준 2340×1080 화면 px) / 저장 크기 */
    private const val CROP_BASE = 200
    private const val OUT = 160

    fun root(ctx: Context) = File(ctx.applicationContext.filesDir, "learn")

    private fun dirOf(ctx: Context, m: Mon, mo: Motion) =
        File(root(ctx), if (m == Mon.NONE) m.dir else "${m.dir}/${mo.dir}").apply { mkdirs() }

    fun count(ctx: Context, m: Mon, mo: Motion?): Int {
        val d = if (m == Mon.NONE || mo == null) File(root(ctx), m.dir) else File(root(ctx), "${m.dir}/${mo.dir}")
        return d.walkTopDown().count { it.isFile && it.name.endsWith(".png") }
    }

    fun summary(ctx: Context): String {
        val sb = StringBuilder()
        var total = 0
        for (m in Mon.values()) {
            if (m == Mon.NONE) { val n = count(ctx, m, null); total += n; sb.append("· ${m.label}: ${n}장\n"); continue }
            val parts = Motion.values().map { mo -> count(ctx, m, mo).also { total += it } }
            sb.append("· ${m.label}: ").append(Motion.values().zip(parts).joinToString(" · ") { (mo, n) -> "${mo.label} $n" }).append('\n')
        }
        sb.append("합계 ${total}장 (몬스터별 동작마다 30장 이상, '아님' 100장 이상 권장)")
        return sb.toString()
    }

    fun clear(ctx: Context) { root(ctx).deleteRecursively() }

    /** 지금 화면에서 (x, y) 둘레를 잘라 저장. 성공하면 true */
    fun saveCrop(ctx: Context, x: Float, y: Float, m: Mon, mo: Motion): Boolean {
        val scr = Util.screenSize(ctx)
        val lay = Layout.ofScreen(scr.x, scr.y)
        val half = (CROP_BASE * lay.s / 2f).toInt().coerceAtLeast(16)
        val crop: Bitmap
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return false
            val w = CaptureService.bmpW.coerceAtMost(b.width)
            // 화면 녹화 해상도가 화면과 다를 수 있음 → 비율 맞춤
            val sx = w / scr.x.coerceAtLeast(1).toFloat(); val sy = b.height / scr.y.coerceAtLeast(1).toFloat()
            val cx = (x * sx).toInt(); val cy = (y * sy).toInt()
            val hw = (half * sx).toInt(); val hh = (half * sy).toInt()
            val x0 = (cx - hw).coerceIn(0, (w - 2 * hw).coerceAtLeast(0)); val y0 = (cy - hh).coerceIn(0, (b.height - 2 * hh).coerceAtLeast(0))
            val cw = (2 * hw).coerceAtMost(w - x0); val ch = (2 * hh).coerceAtMost(b.height - y0)
            if (cw < 8 || ch < 8) return false
            crop = Bitmap.createBitmap(b, x0, y0, cw, ch)
        }
        val out = Bitmap.createScaledBitmap(crop, OUT, OUT, true)
        val name = SimpleDateFormat("MMdd_HHmmss_SSS", Locale.KOREA).format(Date()) + ".png"
        val ok = runCatching { File(dirOf(ctx, m, mo), name).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrDefault(false)
        if (out !== crop) out.recycle()
        crop.recycle()
        DLog.i("학습 사진 ${m.label}/${mo.label} (%.0f,%.0f) → ${if (ok) "저장" else "실패"}".format(x, y))
        return ok
    }

    /** files/learn 전체를 zip 으로 (cache/learn/…zip). 사진이 없으면 null */
    fun zip(ctx: Context): File? {
        val r = root(ctx)
        val files = r.walkTopDown().filter { it.isFile && it.name.endsWith(".png") }.toList()
        if (files.isEmpty()) return null
        val out = File(File(ctx.cacheDir, "learn").apply { mkdirs(); listFiles()?.forEach { it.delete() } },
            "elfats_learn_${SimpleDateFormat("MMdd_HHmm", Locale.KOREA).format(Date())}.zip")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            for (f in files) {
                z.putNextEntry(ZipEntry(f.relativeTo(r).path))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return out
    }

    /** 다운로드/ElfATS 폴더에 zip 저장 */
    fun download(ctx: Context): Boolean {
        val z = zip(ctx) ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, z.name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ElfATS")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return false
                ctx.contentResolver.openOutputStream(uri)?.use { o -> z.inputStream().use { it.copyTo(o) } }
            } else {
                @Suppress("DEPRECATION")
                val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ElfATS").apply { mkdirs() }
                z.copyTo(File(d, z.name), overwrite = true)
            }
            true
        }.getOrDefault(false)
    }

    /** 공유 (Claude 앱 등) */
    fun share(ctx: Context): Boolean {
        val z = zip(ctx) ?: return false
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", z)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "두두 요정사냥 몬스터 학습 사진 — 학습해줘")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "학습 사진 보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}

/**
 * [학습] 화면: 위 패널(몬스터·동작 고르기·장수·닫기) + 아래 투명 터치판(탭 = 그 자리 저장).
 * 학습 중에는 게임 터치가 막혀요 (몬스터만 탭해서 모으기).
 */
class LearnOverlay(private val svc: TapService) {
    private val h = Handler(Looper.getMainLooper())
    private val wm get() = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var panel: LinearLayout? = null
    private var pad: View? = null
    private var info: TextView? = null
    private var mon = Learn.Mon.GHOUL
    private var motion = Learn.Motion.IDLE
    private val monChips = ArrayList<Pair<Learn.Mon, TextView>>()
    private val moChips = ArrayList<Pair<Learn.Motion, TextView>>()
    val isOpen get() = panel != null

    /** 열려 있는 동안 화면을 자주 복사하게 (잘라낼 화면이 최신이 되도록) */
    private val keepFresh = object : Runnable {
        override fun run() { CaptureService.wantAt = SystemClock.uptimeMillis(); if (isOpen) h.postDelayed(this, 1000) }
    }

    fun toggle() { if (isOpen) close() else open() }

    @SuppressLint("ClickableViewAccessibility")
    fun open() {
        if (isOpen) return
        if (!Util.isLandscape(svc)) { Toast.makeText(svc, "퍼플 게임 화면(가로)에서 눌러 주세요", Toast.LENGTH_SHORT).show(); return }
        if (!CaptureService.active) {
            CaptureService.startAfterReady = false
            svc.startActivity(Intent(svc, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Toast.makeText(svc, "화면 녹화를 허용한 뒤 [학습]을 다시 눌러 주세요", Toast.LENGTH_LONG).show()
            return
        }
        val dp = svc.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        fun flags(touch: Boolean) = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        fun lp(w: Int, hh: Int, g: Int) = WindowManager.LayoutParams(w, hh, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags(true), PixelFormat.TRANSLUCENT).apply {
            gravity = g
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        // 투명 터치판 (전체 화면) — 탭한 곳 저장
        val catcher = View(svc).apply { setBackgroundColor(0x14FFD43B) }
        catcher.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                val loc = IntArray(2); v.getLocationOnScreen(loc)
                val x = e.rawX; val y = e.rawY
                CaptureService.wantAt = SystemClock.uptimeMillis()
                Thread {
                    val ok = Learn.saveCrop(svc, x, y, mon, motion)
                    h.post { flash(x, y, ok); refreshInfo() }
                }.start()
            }
            true
        }
        runCatching { wm.addView(catcher, lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.LEFT)) }
        pad = catcher

        // 위 패널
        val p = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xEE1F2937.toInt()); cornerRadius = 14 * dp }
            setPadding(px(10), px(6), px(10), px(6))
        }
        fun chip(label: String, onClick: () -> Unit) = TextView(svc).apply {
            text = label; textSize = 12f; setTextColor(Color.WHITE)
            setPadding(px(9), px(4), px(9), px(4))
            setOnClickListener { onClick() }
        }
        val row1 = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row1.addView(TextView(svc).apply { text = "🧠 학습"; textSize = 13f; setTextColor(0xFFFFD43B.toInt()); setPadding(0, 0, px(6), 0) })
        monChips.clear(); moChips.clear()
        for (m in Learn.Mon.values()) row1.addView(chip(m.label) { mon = m; paint() }.also { monChips += m to it },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = px(4) })
        row1.addView(chip("✕ 닫기") { close() }.apply { setTextColor(0xFFFF6B6B.toInt()) })
        val row2 = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (mo in Learn.Motion.values()) row2.addView(chip(mo.label) { motion = mo; paint() }.also { moChips += mo to it },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = px(4) })
        info = TextView(svc).apply { textSize = 11f; setTextColor(0xFFD1D5DB.toInt()); setPadding(px(6), 0, 0, 0) }
        row2.addView(info)
        p.addView(row1); p.addView(row2)
        runCatching { wm.addView(p, lp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)) }
        panel = p
        paint()
        h.post(keepFresh)
        Toast.makeText(svc, "몬스터를 고르고 화면에서 그 몬스터를 탭하세요 (탭할 때마다 1장)", Toast.LENGTH_LONG).show()
    }

    private fun paint() {
        val dp = svc.resources.displayMetrics.density
        fun bg(on: Boolean) = GradientDrawable().apply { setColor(if (on) 0xFF1E8A4C.toInt() else 0x33FFFFFF); cornerRadius = 12 * dp }
        monChips.forEach { (m, v) -> v.background = bg(m == mon) }
        moChips.forEach { (mo, v) -> v.background = bg(mo == motion); v.alpha = if (mon == Learn.Mon.NONE) 0.35f else 1f }
        refreshInfo()
    }

    private fun refreshInfo() {
        val n = Learn.count(svc, mon, if (mon == Learn.Mon.NONE) null else motion)
        info?.text = if (mon == Learn.Mon.NONE) "아님(배경·다른 몹) ${n}장" else "${mon.label}·${motion.label} ${n}장"
    }

    /** 탭한 자리에 잠깐 네모 표시 */
    private fun flash(x: Float, y: Float, ok: Boolean) {
        val scr = Util.screenSize(svc)
        val half = (100 * Layout.ofScreen(scr.x, scr.y).s).toInt()
        val v = View(svc).apply {
            background = GradientDrawable().apply { setStroke((3 * svc.resources.displayMetrics.density).toInt(), if (ok) 0xFF2EE66B.toInt() else 0xFFFF5252.toInt()) }
        }
        val lp = WindowManager.LayoutParams(half * 2, half * 2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT; this.x = (x - half).toInt(); this.y = (y - half).toInt()
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        runCatching { wm.addView(v, lp) }
        h.postDelayed({ runCatching { wm.removeView(v) } }, 450)
        if (!ok) Toast.makeText(svc, "저장 실패 — 화면 녹화가 켜져 있는지 확인하세요", Toast.LENGTH_SHORT).show()
    }

    fun close() {
        h.removeCallbacks(keepFresh)
        pad?.let { runCatching { wm.removeView(it) } }
        panel?.let { runCatching { wm.removeView(it) } }
        pad = null; panel = null; info = null
    }
}
