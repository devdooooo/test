package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class AppNameTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun displayName() {
        assertEquals("두두 ATS 매니저", App.title)
        assertEquals("ATS 매니저", App.hunt)
        assertEquals("두두 ATS 매니저를", App.titleObj)
        assertEquals("ATS 매니저를", App.huntObj)
        assertEquals("턴사냥", App.otherHunt)
        val nameId = app.resources.getIdentifier("app_name", "string", app.packageName)
        assertEquals(App.title, app.getString(nameId))
        assertEquals(App.title, app.applicationInfo.loadLabel(app.packageManager).toString())
    }

    @Test fun identityUnchanged() {
        assertEquals("com.devdooooo.elfats", app.packageName)
        assertEquals("elfats", App.id)
        assertEquals("ElfATS", App.folder)
        assertEquals("com.devdooooo.elfats.TapService", App.service.name)
    }
}
