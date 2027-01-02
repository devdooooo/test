package com.devdooooo.hunt

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.TextView

internal const val GENERAL_NOTE = "특정 오류를 선택하지 않은 문제 신고"

// 상태 변경과 버튼 연결은 메인 스레드에서만 한다.
// [again] = 보낸 뒤 10초가 지나면 다시 보낼 수 있음 (설정 화면: 오류마다 버튼이 있는 것이 아니라 하나뿐)
internal class ReportSend(private val again: Boolean = false) {
    var label = "문제 신고"
        private set
    private var button: java.lang.ref.WeakReference<TextView>? = null

    fun bind(view: TextView, send: ((Boolean) -> Unit) -> Unit) {
        button = java.lang.ref.WeakReference(view)
        view.text = label
        view.setOnClickListener { submit(send) }
    }

    private fun display(value: String) {
        label = value
        button?.get()?.text = value
    }

    fun submit(send: ((Boolean) -> Unit) -> Unit) {
        if (label == "보내는 중" || label == "보냈어요") return
        display("보내는 중")
        var finished = false
        fun finish(ok: Boolean) {
            if (finished) return
            finished = true
            display(if (ok) "보냈어요" else "다시 보내기")
            if (ok && again) Handler(Looper.getMainLooper()).postDelayed({ display("문제 신고") }, 10_000L)
        }
        runCatching { send(::finish) }.onFailure { finish(false) }
    }
}

internal fun uploadReport(ctx: Context, note: String, done: (Boolean) -> Unit) {
    val main = Handler(Looper.getMainLooper())
    LogUpload.send(ctx, note) { ok, _ -> main.post { done(ok) } }
}
