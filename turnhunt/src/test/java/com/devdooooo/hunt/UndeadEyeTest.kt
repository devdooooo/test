package com.devdooooo.hunt

import android.content.Context
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 턴 언데드 보조: 확률 지도에서 자리 고르기 · 내 캐릭터 크기 5배 안에서 가까운 것부터 · 모델을 못 쓰면 그림 비교로 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UndeadEyeTest {
    private val cols = 83
    private fun map(vararg c: Triple<Int, Int, Float>) = FloatArray(44 * cols).also { m -> c.forEach { (x, y, v) -> m[y * cols + x] = v } }
    private fun hit(x: Float, y: Float) = Hit(x, y, 0.95, x, y)

    @Test fun spotsFromMap() {
        check(UndeadEye.spots(map(), cols).isEmpty())
        check(UndeadEye.spots(map(Triple(10, 10, .89f)), cols).isEmpty())
        // 옆 칸들은 한 마리, 떨어진 것은 따로. 점수 높은 칸이 자리
        val s = UndeadEye.spots(map(Triple(10, 10, .95f), Triple(11, 10, .99f), Triple(11, 12, .92f), Triple(30, 5, .93f)), cols)
        check(s.size == 2 && s[0].x == 11 * 16f + 64 && s[0].y == 10 * 16f + 80 && s[1].x == 30 * 16f + 64) { s.map { it.x to it.y } }
        // 내 캐릭터 자리 (게임 부분 720,390)
        check(UndeadEye.spots(map(Triple(41, 19, .99f)), cols).isEmpty())
    }

    @Test fun nearestWithinFive() {
        check(UndeadEye.RANGE == 540f)
        val a = hit(1170f + 530, 390f); val b = hit(1170f, 390f + 300); val far = hit(1170f + 545, 390f)
        check(UndeadEye.pick(listOf(far), emptyList()) == null)
        check(UndeadEye.pick(listOf(far, a), emptyList()) == a)
        check(UndeadEye.pick(listOf(a, b), emptyList()) == b)
        check(UndeadEye.pick(listOf(a, b), listOf(Triple(b.left + 20, b.top - 30, 0L))) == a)   // 방금 건 자리는 건너뜀
    }

    @Test fun modelIsPacked() {
        val app: Context = RuntimeEnvironment.getApplication()
        check(app.assets.open("model/undead.onnx").use { it.readBytes() }.size > 1_000_000)
    }
}
