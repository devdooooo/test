package com.devdooooo.hunt

import org.junit.Test

class TeleportStockTest {
    @Test fun refill() {
        val zero = teleportCount(SlotNum.ZERO, Seen(null, emptyMap(), 1))
        val one = teleportCount(SlotNum.NONE, Seen(Icon.TP, emptyMap()))
        check(buyCount(SlotNum.merge(listOf(zero, zero)), 19, 100) == 100)
        check(buyCount(SlotNum.merge(listOf(one, one)), 19, 100) == 99)
    }

    @Test fun rejectOtherIcons() {
        for (icon in listOf(Icon.TELEPORT, Icon.RET, null)) {
            check(!teleportCount(SlotNum.NONE, Seen(icon, emptyMap())).known)
        }
    }
}
