package com.devdooooo.hunt

import org.junit.Assert.*
import org.junit.Test

class OracleLabelTest {
    private fun sample(name: Boolean, parts: Int): ByteArray {
        val frame = ByteArray(300 * 200)
        fun draw(rows: LongArray, x: Int, y: Int) {
            for (i in rows.indices) for (j in 0..63) {
                if ((rows[i] shl j) < 0) frame[(y + i) * 300 + x + j] = 210.toByte()
            }
        }
        if (name) draw(OracleLabel.name, 118, 69)
        if (parts >= 1) draw(OracleLabel.left, 54, 92)
        if (parts >= 2) draw(OracleLabel.middle, 118, 92)
        if (parts >= 3) draw(OracleLabel.right, 182, 92)
        return frame
    }

    @Test fun partiallyCoveredTitle() {
        for (parts in 2..3) {
            val hit = OracleLabel.find(sample(true, parts), 300, 200)!!
            assertEquals(150, hit.x)
            assertEquals(146, hit.y)
        }
    }

    @Test fun rejectsIncompleteLabels() {
        assertNull(OracleLabel.find(sample(false, 3), 300, 200))
        assertNull(OracleLabel.find(sample(true, 0), 300, 200))
        assertNull(OracleLabel.find(sample(true, 1), 300, 200))
        assertNull(OracleLabel.find(ByteArray(300 * 200) { -1 }, 300, 200))
    }

    @Test fun rejectsMisalignedTitle() {
        val frame = sample(true, 0)
        val title = sample(false, 3)
        title.copyInto(frame, 105 * 300, 92 * 300, 113 * 300)
        assertNull(OracleLabel.find(frame, 300, 200))
    }
}
