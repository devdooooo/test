package com.devdooooo.elfats

import android.content.Intent
import android.view.View
import com.devdooooo.hunt.*

/**
 * 요정사냥 접근성 서비스. 공통(com.devdooooo.hunt.TapService)에 단축키 설정·활동 기록·몬스터 학습 버튼을 더함.
 * ⚠ 이 클래스 이름은 바꾸지 말 것 — 폰 접근성 설정이 이 이름으로 저장돼 있어, 바뀌면 업데이트한 사용자의 접근성이 꺼짐.
 */
class TapService : com.devdooooo.hunt.TapService() {
    override val statusMinDp = 90
    override val statusMaxDp = 150

    private val keySetup by lazy { KeySetup(this) }
    private val learn by lazy { LearnOverlay(this) }
    private var learnBtn: BarButton? = null

    override fun addAppButtons(add: (BarIcon, String, Int, () -> Unit) -> BarButton) {
        // 단축키를 하나씩 물어보고 저장 (사냥은 멈추고)
        add(BarIcon.KEYS, "키설정", App.barColor) {
            if (hunter.running) Controller.pause(this)
            editor.close(); learn.close()
            keySetup.toggle()
        }
        // 몬스터 학습 사진 모으기 (관리자만)
        learnBtn = add(BarIcon.TARGET, "학습", App.barColor) {
            editor.close()
            learn.toggle()
        }
    }

    override fun addEndButtons(add: (BarIcon, String, Int, () -> Unit) -> BarButton) {
        // 활동 기록 (회피·구매·입장·실패)
        add(BarIcon.EYE, "활동", App.barColor) {
            startActivity(Intent(this, EventLogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun onBarRemoved() { learnBtn = null; keySetup.close() }

    override fun closePanels() { super.closePanels(); learn.close(); keySetup.close() }

    override fun refreshPlay() {
        // 관리자가 아니면 녹화·학습 버튼을 숨김 (이미 녹화 중이면 멈출 수 있게 남김)
        val admin = Prefs(this).admin
        if (!admin && Recorder.armed && !Recorder.on) { Recorder.armed = false; refreshRec() }
        super.refreshPlay()
        learnBtn?.visibility = if (admin) View.VISIBLE else View.GONE
    }

    /** 인벤토리 키는 못 찾아도 알리지 않음 */
    override fun needsKey(s: Spot) = s != Spot.INVEN

    override fun onHuntEnded(msg: String, done: Boolean) {
        EventLog.add(this, if (done) EventLog.Kind.INFO else EventLog.Kind.STOP, "${if (done) "완료" else "정지"}: $msg")
        super.onHuntEnded(msg, done)
    }
}
