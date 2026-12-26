package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemLogTest {
    @Test fun `첫 값에는 시작보다 표시가 없다`() {
        val s = MemLog.text("시작", 402, 45, 256, 380, 96, 740, 3700)
        assertEquals(
            "🧠 메모리(시작) 앱 402MB · 자바 45/256MB · 네이티브 380MB · 그래픽 96MB · 기기 여유 740/3700MB",
            s
        )
        assertFalse(s.contains("시작보다"))
        assertFalse(s.contains("기기 메모리 부족"))
    }

    @Test fun `시작보다 늘어난 메모리와 한 줄 모양`() {
        assertEquals(
            "🧠 메모리(1분) 앱 612MB · 자바 45/256MB · 네이티브 380MB · 그래픽 96MB · 기기 여유 740/3700MB · 시작보다 +210MB",
            MemLog.text("1분", 612, 45, 256, 380, 96, 740, 3700, 402)
        )
    }

    @Test fun `메모리가 줄면 음수`() {
        val s = MemLog.text("1분", 390, 45, 256, 300, 96, 740, 3700, 402)
        assertTrue(s.endsWith(" · 시작보다 -12MB"))
    }

    @Test fun `같은 값도 기준이 있으면 표시`() {
        val s = MemLog.text("1분", 402, 45, 256, 300, 96, 740, 3700, 402)
        assertTrue(s.endsWith(" · 시작보다 +0MB"))
    }

    @Test fun `기기 메모리 부족은 맨 뒤에 표시`() {
        val s = MemLog.text("시스템 알림 15", 612, 45, 256, 380, 96, 120, 3700, 402, true)
        assertEquals(
            "🧠 메모리(시스템 알림 15) 앱 612MB · 자바 45/256MB · 네이티브 380MB · 그래픽 96MB · 기기 여유 120/3700MB · 시작보다 +210MB · 기기 메모리 부족",
            s
        )
        assertTrue(MemLog.text("시작", 402, 45, 256, 300, 96, 120, 3700, low = true)
            .endsWith(" · 기기 메모리 부족"))
    }
}
