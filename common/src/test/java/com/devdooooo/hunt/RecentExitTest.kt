package com.devdooooo.hunt

import android.content.Context
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecentExitTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Test fun removalStopsPendingStartAndRecordingUntilReopened() {
        RecentExit.open(ctx)
        val service = Robolectric.buildService(RecentTaskService::class.java).create().get()
        CaptureService.startAfterReady = true
        Recorder.armed = true
        Recorder.start(ctx)
        assertTrue(Recorder.on)
        service.onTaskRemoved(Intent(ctx, MainActivity::class.java))
        RecentExit.remove(ctx)
        Recorder.close()
        assertFalse(CaptureService.startAfterReady)
        assertFalse(Recorder.armed)
        assertFalse(Recorder.on)
        assertFalse(Controller.start(ctx))
        Recorder.start(ctx)
        assertFalse(Recorder.on)
        RecentExit.restore(ctx)
        assertTrue(RecentExit.closed)
        RecentExit.open(ctx)
        assertFalse(RecentExit.closed)
        assertFalse(Recorder.on)
    }

    @Test fun removalDuringCaptureSkipsPublication() {
        RecentExit.open(ctx)
        Recorder.start(ctx)
        val pending = File(Recorder.dir(ctx), "running.mp4.part").apply { writeText("frame") }
        val previous = Recorder.lastFile
        // 실제 인코더 없이 출력이 시작된 상태를 재현한다.
        Recorder::class.java.getDeclaredField("file").apply { isAccessible = true }.set(Recorder, pending)
        Recorder::class.java.getDeclaredField("muxing").apply { isAccessible = true }.setBoolean(Recorder, true)
        val capture = Robolectric.buildService(CaptureService::class.java).create().get()
        capture.onTaskRemoved(Intent(ctx, MainActivity::class.java))
        Recorder::class.java.getDeclaredMethod("finish").apply { isAccessible = true }.invoke(Recorder)
        assertFalse(pending.exists())
        assertFalse(File(Recorder.dir(ctx), "running.mp4").exists())
        assertSame(previous, Recorder.lastFile)
        assertFalse(Recorder.on)
        RecentExit.open(ctx)
    }

    @Test fun discardKeepsEarlierVideo() {
        val saved = File(Recorder.dir(ctx), "old.mp4").apply { writeText("old") }
        val pending = File(Recorder.dir(ctx), "new.mp4.part").apply { writeText("new") }
        assertFalse(Recorder.files(ctx).contains(pending))
        assertNull(Recorder.publish(pending, false))
        assertFalse(pending.exists())
        assertFalse(File(Recorder.dir(ctx), "new.mp4").exists())
        assertEquals("old", saved.readText())
    }

    @Test fun normalStopPublishesOnce() {
        val pending = File(Recorder.dir(ctx), "normal.mp4.part").apply { writeText("first") }
        val saved = requireNotNull(Recorder.publish(pending, true))
        assertTrue(Recorder.files(ctx).contains(saved))
        pending.writeText("second")
        assertNull(Recorder.publish(pending, true))
        assertEquals("first", saved.readText())
    }
}
