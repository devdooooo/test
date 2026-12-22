package com.devdooooo.hunt

/**
 * 퍼플(게임)이 앞에 있는지 판별. 판별 방법은 앱마다 달라 앱 폴더의 Front.kt 에 있고, 공통 코드는 이 값만 봄.
 * 콜백은 모두 메인 스레드에서 불림.
 */
abstract class PurpleFront(protected val svc: TapService) {
    /** 다른 앱이 앞에 있어 바를 숨김 */
    abstract val hidesBar: Boolean
    /** 지금 터치하면 다른 앱을 누를 수 있음 */
    abstract fun blocksTap(): Boolean
    /** 볼륨 다운으로 정지하지 않음 (다른 앱에서 소리를 줄이는 중) */
    abstract fun blocksVolumeKey(): Boolean
    /** 뒤로 키를 누르지 않음 */
    open fun blocksBack(): Boolean = false
    /** 녹화에 지금 화면을 담지 않음 */
    open val skipsRecording: Boolean get() = false

    /** 서비스가 켜짐 / 꺼짐 */
    open fun start() {}
    open fun stop() {}
    /** 앞 화면이 바뀌었다고 시스템이 알려 줌 */
    abstract fun onEvent()
    /** 상태 글을 새로 고칠 때마다 (0.7초) */
    open fun onTick() {}
    /** [플로팅 바 다시 띄우기]를 누름 */
    open fun onReset() {}
}
