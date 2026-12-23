package com.devdooooo.hunt

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** 지금 인터넷이 와이파이인지 확인 (퍼플은 화면을 인터넷으로 받아 보여 주므로, 느린 연결이면 잘못 읽을 수 있음) */
object Net {
    /** 와이파이로 연결돼 있으면 true. 모바일 데이터·연결 없음·알 수 없음이면 false */
    fun onWifi(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val n = cm.activeNetwork ?: return false
        val cap = cm.getNetworkCapabilities(n) ?: return false
        cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)
}
