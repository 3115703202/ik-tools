package com.roomarchive.server.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.roomarchive.server.I18n

/**
 * Compose 里的文案入口。
 *
 * 主界面是 Compose，之前那套「遍历 View 树替换 TextView」根本碰不到它，
 * 所以切英文只有底部导航变了、内容还是中文。这里把中文原文当 key，
 * 通过 I18n.t 取当前语言：中文时原样返回，英文时查 assets/i18n_en.json。
 *
 * 读一次 LangTick.version 是为了建立重组依赖：切换语言时只 bump 版本号，
 * 所有用到 tr() 的文案自己刷新，不用再重建 Activity（之前那步会闪退）。
 */
@Composable
fun tr(zh: String): String {
    val tick = LangTick.version
    val ctx = LocalContext.current
    // 5.6.68：这里绝不允许抛异常。tr() 在每个页面上被调用几十次，组合期抛一次就是整页闪退。
    return remember(zh, tick) {
        try {
            I18n.tr(ctx.applicationContext, zh)
        } catch (t: Throwable) {
            zh
        }
    }
}

/** 非 Composable 场景（数据准备、Toast、日志）用。 */
fun tr(ctx: Context, zh: String): String = I18n.tr(ctx, zh)

/**
 * 带变量的文案：中文 key 里用 {n} 占位，英文词条也用 {n}。
 * 例：trf("共 {n} 项", 86) -> "86 items"
 */
@Composable
fun trf(zh: String, vararg args: Any?): String {
    var s = tr(zh)
    for (a in args) s = s.replaceFirst("{n}", a?.toString() ?: "")
    return s
}

/** 非 Composable 版本。 */
fun trf(ctx: Context, zh: String, vararg args: Any?): String {
    var s = tr(ctx, zh)
    for (a in args) s = s.replaceFirst("{n}", a?.toString() ?: "")
    return s
}

/** 工具卡标题：中文原样，英文查词典。 */
@Composable
fun ToolItem.enName(): String = tr(name)

/** 工具卡描述。 */
@Composable
fun ToolItem.enDesc(): String = tr(desc)

/** 板块标签（娱乐 / 工具 / 系统）。 */
@Composable
fun ToolItem.enSection(): String = tr(section)
