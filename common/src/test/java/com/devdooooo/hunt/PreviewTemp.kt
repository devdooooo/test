package com.devdooooo.hunt
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class PreviewTemp {
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Test fun shot() {
        offline(); val s = org.robolectric.Robolectric.buildService(App.service).create().get()
        TapService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(s); org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val gl = Class.forName("android.view.WindowManagerGlobal"); val i = gl.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST") val vs = gl.getDeclaredField("mViews").apply { isAccessible = true }.get(i) as List<android.view.View>
        val bar = vs.last() as android.view.ViewGroup
        val v = (bar.getChildAt(1) as android.view.ViewGroup).getChildAt(0)
        val u = android.view.View.MeasureSpec.makeMeasureSpec(0, 0); v.measure(u, u); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2A2A2A.toInt()) }
        v.draw(android.graphics.Canvas(b)); val o = java.io.ByteArrayOutputStream()
        b.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, o)
        java.util.Base64.getEncoder().encodeToString(o.toByteArray()).chunked(3000).forEach { println("IMG|bar|$it") }
    }
    @Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Test fun pages() {
        val g = SettingsPage()
        fun pic(v: android.view.View, n: String) {
            v.viewTreeObserver.dispatchOnPreDraw()
            val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(App.theme.bg) }
            v.draw(android.graphics.Canvas(b)); val o = java.io.ByteArrayOutputStream()
            android.graphics.Bitmap.createScaledBitmap(b, 768, v.height * 768 / v.width, true).compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, o)
            java.util.Base64.getEncoder().encodeToString(o.toByteArray()).chunked(3000).forEach { println("IMG|$n|$it") }
        }
        g.tab(1); pic(g.card("퍼플 버튼").parent as android.view.View, "keys")
        g.tab(2); val c = g.card("자동 구매"); g.fold(c, "자동 구매"); if (Prefs(g.app).javaClass.methods.any { it.name == "stPlace" }) g.tap(c, "물건 ARROW")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(); pic(c, "buy")
    }
}
