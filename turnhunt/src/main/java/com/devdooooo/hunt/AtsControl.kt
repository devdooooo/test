package com.devdooooo.hunt

import android.app.AlertDialog
import android.content.Intent
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import kotlinx.coroutines.*

internal class AtsControl(private val svc: TapService) : AtsPort {
    private var job: Job? = null
    private var confirm: AlertDialog? = null
    private lateinit var map: Layout.M

    fun cancel() {
        confirm?.dismiss()
        job?.cancel()
    }

    fun open() {
        if (job != null || confirm != null || !svc.idleOnGame() || svc.purpleKeys.running) return
        if (!License.canRun(svc)) {
            Notice.show(svc, License.statusText(svc), long = true)
            return
        }
        CaptureService.endIfBroken(svc)
        if (!CaptureService.active) {
            CaptureService.startAfterReady = false
            svc.startActivity(Intent(svc, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Notice.show(svc, "화면 공유를 허용한 뒤 [턴 설정]을 다시 눌러 주세요", long = true)
            return
        }
        val dialog = AlertDialog.Builder(svc, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("ATS 턴 설정")
            .setMessage("버프 18칸과 공격 순차·조건을 비우고 쉴드, 아머, 헤이스트와 턴 언데드를 저장해요. 회복·기능 아이템은 유지해요.\nATS를 끄고 창을 닫은 뒤 진행하세요. 저장 후 조건을 직접 확인해 주세요.")
            .setNegativeButton("취소", null)
            .setPositiveButton("설정 시작") { _, _ -> start() }.create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        dialog.setOnDismissListener { confirm = null }
        confirm = dialog
        dialog.show()
    }

    private fun start() {
        if (job != null || !svc.idleOnGame()) return
        val wm = svc.getSystemService(WindowManager::class.java)
        val stop = Button(svc).apply { text = "턴 설정 중지"; setOnClickListener { cancel() } }
        val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, android.graphics.PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        wm.addView(stop, lp)
        svc.setBarHidden(true)
        job = CoroutineScope(Dispatchers.Main).launch {
            val setup = AtsSetup(this@AtsControl)
            val message = try {
                delay(400)
                withTimeout(90000) { setup.run() }
                "저장 버튼을 눌렀어요. 시간 1초와 마법 조건을 확인한 뒤 직접 시작하세요."
            } catch (e: Exception) {
                val why = if (e is CancellationException) "턴 설정 중지" else e.message
                "$why · " + if (setup.buffSaved) "버프 저장 요청 완료. 전투 설정을 확인하세요." else "저장 전이에요. 변경한 칸을 확인하세요."
            } finally {
                runCatching { wm.removeView(stop) }
                svc.setBarHidden(false)
                job = null
            }
            svc.logRow(message)
            Notice.show(svc, message, long = true)
        }
    }

    private suspend fun guard() {
        currentCoroutineContext().ensureActive()
        check(!svc.hunter.running && !svc.purpleKeys.running && svc.canTapNow() && CaptureService.active &&
            svc.rootInActiveWindow?.packageName?.toString()?.startsWith("com.ncsoft.") == true &&
            SystemClock.uptimeMillis() - CaptureService.frameAt < 1200) { "게임 전면 또는 화면 공유 확인 필요" }
    }

    override suspend fun read(): AtsReader.View {
        val before = CaptureService.seq
        CaptureService.wantAt = SystemClock.uptimeMillis()
        withTimeout(2000) { while (CaptureService.seq == before) delay(40) }
        guard()
        val frame = withContext(Dispatchers.Default) { Vision.atsFrame(svc) } ?: error("화면 판독 실패")
        map = frame.second
        return withContext(Dispatchers.Default) { AtsReader.read(frame.first) }
    }

    private fun x(value: Int) = map.x((Layout.CGX + value).toFloat())
    private fun y(value: Int) = map.y(value.toFloat())

    override suspend fun tap(x: Int, y: Int, twice: Boolean) {
        guard()
        if (twice) svc.doubleTap(x(x), y(y)) else svc.tap(x(x), y(y))
        delay(if (twice) 260 else 100)
    }

    override suspend fun drag(x: Int, y: Int, to: Pair<Int, Int>) {
        guard()
        svc.swipeHold(x(x), y(y), x(to.first), y(to.second), 470, 140)
        delay(670)
    }

    override suspend fun number() {
        withTimeout(3000) { while (svc.editField() == null) delay(80) }
        guard()
        check(svc.inputText("1")) { "1초 입력 실패" }
        delay(200)
        guard()
        check(svc.editField()?.text?.toString() == "1") { "1초 입력값 확인 실패" }
        svc.submitText()
        delay(500)
        if (svc.editField() != null) { guard(); svc.hideKeyboard() }
    }
}
