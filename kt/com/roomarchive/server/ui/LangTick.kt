package com.roomarchive.server.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * 语言切换的 Compose 可观察状态。
 *
 * 之前切中英文是靠 `Activity.recreate()` 整页重建生效，但这一步是在 Compose 的点击回调里
 * 同步做的：Compose 宿主被当场销毁，当前帧的事件分发还没走完，就会在下一帧访问已经拆掉的
 * composition，直接闪退（就是「切英文回首页秒退」那条）。
 *
 * 现在语言只改一个版本号：tr() 读它建立依赖，一 bump 所有文案自动重组，
 * 根本不需要重建 Activity，也就没有那段危险的时间窗。Java 老页面仍按各自的 epoch 重建。
 */
object LangTick {
    var version by mutableIntStateOf(0)
        private set

    /** 语言变了就调一次，Compose 侧所有用到 tr() 的地方会重新取值。 */
    fun bump() {
        version++
    }
}
