package com.devdooooo.hunt
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class PreviewTemp {
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Test fun shot() {
        val g = SettingsPage(); g.tab(1); val v = g.card("퍼플 버튼").parent as android.view.View
        v.viewTreeObserver.dispatchOnPreDraw()
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(App.theme.bg) }
        v.draw(android.graphics.Canvas(b)); val o = java.io.ByteArrayOutputStream()
        android.graphics.Bitmap.createScaledBitmap(b, 768, v.height * 768 / v.width, true).compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o)
        java.util.Base64.getEncoder().encodeToString(o.toByteArray()).chunked(3000).forEach { println("IMG|keys|$it") }
    }
}
