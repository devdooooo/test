package com.devdooooo.hunt

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.ViewGroup
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/** 와이파이 안내: 홈 맨 위에 늘 한 줄, 와이파이 여부를 Net 이 맞게 봄 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class WifiNoticeTest {
    private fun transport(t: Int) {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val s = Shadows.shadowOf(cm)
        val cm2 = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm2.activeNetwork!!
        val cap = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(cap).addTransportType(t)
        s.setNetworkCapabilities(net, cap)
    }

    @Test fun noticeAlwaysAtTop() {
        offline()
        val g = SettingsPage(); g.tab(0)
        val home = g.card("인증").parent as ViewGroup
        // 맨 위 칸(0번은 인증 필요할 때 한 줄, 그다음이 와이파이 안내) 안에 와이파이 문구가 보임
        check(g.texts(home).any { it.contains("안정적인 와이파이") && it.contains("5G") })
    }

    @Test fun netSeesWifiVsCellular() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        transport(NetworkCapabilities.TRANSPORT_CELLULAR)
        check(!Net.onWifi(app))
        transport(NetworkCapabilities.TRANSPORT_WIFI)
        check(Net.onWifi(app))
    }
}
