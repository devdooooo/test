package com.devdooooo.hunt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcOnlyTest {
    @Test fun 처음부터_없다가_뜸() {
        val pc = PcOnly(emptyList())
        assertFalse(pc.isNew(emptyList()))
        assertTrue(pc.isNew(listOf(1021f)))
    }

    @Test fun 예전_두_줄에_새_줄이_뜸() {
        val pc = PcOnly(listOf(994f, 1021f))
        assertTrue(pc.isNew(listOf(967f, 994f, 1021f)))
        assertFalse(pc.isNew(listOf(967f, 994f, 1021f)))
    }

    @Test fun 예전_줄이_그대로() {
        val pc = PcOnly(listOf(994f, 1021f))
        assertFalse(pc.isNew(listOf(994f, 1021f)))
        assertFalse(pc.isNew(listOf(1021f, 994f)))
    }

    @Test fun 예전_줄이_위로_밀리기만_함() {
        val pc = PcOnly(listOf(994f, 1021f))
        assertFalse(pc.isNew(listOf(967f, 994f)))
        assertFalse(pc.isNew(listOf(940f, 967f)))
        assertFalse(pc.isNew(listOf(940f)))
    }

    @Test fun 밀린_뒤_새_줄이_뜸() {
        val pc = PcOnly(listOf(994f, 1021f))
        assertFalse(pc.isNew(listOf(967f, 994f)))
        assertTrue(pc.isNew(listOf(940f, 1021f)))
    }

    @Test fun 빈_목록_뒤_예전_줄이_다시_보임() {
        val pc = PcOnly(listOf(994f, 1021f))
        assertFalse(pc.isNew(emptyList()))
        assertFalse(pc.isNew(listOf(994f, 1021f)))
    }

    @Test fun 윗줄만_잠깐_안_읽힘() {
        val pc = PcOnly(listOf(994f, 1021f))
        assertFalse(pc.isNew(listOf(1021f)))
        assertFalse(pc.isNew(listOf(994f, 1021f)))
        assertTrue(pc.isNew(listOf(967f, 994f, 1021f)))
    }

    @Test fun 맨_아래_줄_판정() {
        assertFalse(PcOnly.atBottom(emptyList()))
        assertFalse(PcOnly.atBottom(listOf(967f, 994f)))
        assertFalse(PcOnly.atBottom(listOf(1004f)))
        assertTrue(PcOnly.atBottom(listOf(1005f)))
        assertTrue(PcOnly.atBottom(listOf(940f, 967f, 994f, 1021f)))
    }

    @Test fun 아래로_6을_넘게_움직여야_새_줄() {
        val pc = PcOnly(listOf(994f))
        assertFalse(pc.isNew(listOf(1000f)))
        assertTrue(pc.isNew(listOf(1007f)))
    }

    @Test fun 네_줄이_그대로면_새_줄로_판정하지_않음() {
        val tops = listOf(940f, 967f, 994f, 1021f)
        val pc = PcOnly(tops)
        assertFalse(pc.isNew(tops))
        assertTrue(PcOnly.atBottom(tops))
    }
}
