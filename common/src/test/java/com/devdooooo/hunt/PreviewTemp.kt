package com.devdooooo.hunt
import android.content.ComponentName
import android.provider.Settings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewTemp {
    private fun shot(name: String, a11y: Boolean, open: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        if (a11y) Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(app, App.service).flattenToString())
        val g = SettingsPage(); g.tab(0)
        val c = g.card("처음 설정")
        if (g.all(c).any { it is SetupGuide } != open) g.fold(c, "처음 설정")
        g.tab(0); c.viewTreeObserver.dispatchOnPreDraw()
        val b = android.graphics.Bitmap.createBitmap(c.width, c.height, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(App.theme.bg) }
        c.draw(android.graphics.Canvas(b)); val o = java.io.ByteArrayOutputStream()
        android.graphics.Bitmap.createScaledBitmap(b, c.width / 2, c.height / 2, true).compress(android.graphics.Bitmap.CompressFormat.PNG, 90, o)
        java.util.Base64.getEncoder().encodeToString(o.toByteArray()).chunked(3000).forEach { println("IMG|$name|$it") }
    }
    @Test fun off() = shot("1_off", a11y = false, open = true)
    @Test fun on() = shot("2_on", a11y = true, open = true)
    @Test fun folded() = shot("3_folded", a11y = true, open = false)
    @Config(qualifiers = "w690dp-h829dp-port-xxhdpi") @Test fun fold() = shot("4_fold", a11y = true, open = true)
    @Config(qualifiers = "w280dp-h653dp-port-xxhdpi") @Test fun narrow() = shot("5_narrow", a11y = true, open = true)
}
