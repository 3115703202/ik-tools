package com.roomarchive.server.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 旧 Java 页返回主界面时带的页签请求。
 *
 * 之前走 `recreate()`：从任何老页面回首页都是整页重建，慢，而且重建期间
 * Compose 的 frame 协程会被取消（切英文回首页秒退就是这条路的产物）。
 * 现在只记一个目标页，IKApp 里用 LaunchedEffect 直接翻过去，宿主不重建。
 */
object TabJump {
    var pending by mutableStateOf<Tab?>(null)
        private set

    fun request(t: Tab) {
        pending = t
    }

    fun consume(): Tab? {
        val t = pending
        pending = null
        return t
    }
}
