package com.roomarchive.server.ui

import android.content.Context
import android.content.Intent
import com.roomarchive.server.I18n
import com.roomarchive.server.Tools
import com.roomarchive.server.Telemetry
import com.roomarchive.server.Usage

/**
 * Compose 与 Java 功能注册表（Tools.ALL，当前 81 项）之间的唯一桥。
 * 收藏直接读写 Tools 的 SharedPreferences，和旧收藏页共用同一份数据。
 */
data class ToolItem(
    val id: String,
    val name: String,
    val desc: String,
    val section: String,
    val color: Int,
    val hot: Boolean,
    val icon: String,
    val activity: Class<*>?,
    val group: String = "",
    val rank: Int = Int.MAX_VALUE
)

object ToolRepo {

    val all: List<ToolItem> = Tools.ALL.map { t ->
        ToolItem(
            id = t.id,
            name = t.name,
            desc = t.desc ?: "",
            section = t.section ?: "",
            color = t.color,
            hot = t.hot,
            icon = t.icon ?: t.id,
            activity = t.activity,
            group = Tools.groupOf(t.id),
            rank = Tools.rankOf(t.id)
        )
    }.sortedBy { it.rank }

    /** 板块顺序与标签（工具栏→工具，系统功能→系统） */
    val sections: List<Pair<String, String>> = listOf(
        Tools.SEC_ENT to "娱乐",
        Tools.SEC_TOOL to "工具",
        Tools.SEC_SYS to "系统"
    )

    fun byId(id: String?): ToolItem? = all.firstOrNull { it.id == id }

    /** P0 诊断日志里存的是中文模块名，这里映射回首页可点击的工具。 */
    fun byLabel(label: String?): ToolItem? {
        val id = when (label) {
            "无线调试" -> "wldbg"
            "安装器" -> "installer"
            "内置特权" -> "privcore"
            "终端" -> "term"
            "玩机指令" -> "playcmd"
            "图标隐身" -> "iconhide"
            "网盘解析" -> "netdisk"
            "浏览器" -> "browser"
            "下载中心" -> "download"
            "本地 AI" -> "localai"
            "录屏" -> "screenrec"
            "自动点击" -> "autoclick"
            "虚拟麦克风" -> "voicechanger"
            "服务器" -> "server"
            "应用备份" -> "backup"
            "备份与恢复" -> "databk"
            "空间清理" -> "clean"
            "使用台账" -> "usage"
            "隐私检查" -> "privacy"
            "世界大战" -> "worldwar"
            "3D 枪战" -> "fps"
            else -> null
        }
        return byId(id)
    }

    fun ofSection(section: String): List<ToolItem> = all.filter { it.section == section }

    /** 首页 2×2 常用大卡：按用户实际高频使用排，不再固定旧的四项 */
    val quick: List<ToolItem> = listOf("netdisk", "worldwar", "fps", "cube")
        .mapNotNull { byId(it) }
        .ifEmpty { all.take(4) }

    /** 全部服务：先放固定高频，再补充剩余热门，保证首屏不是一排游戏。 */
    val hotIds = listOf("netdisk", "download", "worldwar", "fps", "cube", "image", "video", "wldbg")

    fun hot(): List<ToolItem> {
        val pinned = hotIds.mapNotNull { byId(it) }
        val rest = all.filter { it.hot && it.id !in hotIds }
        return (pinned + rest).distinctBy { it.id }
    }

    /**
     * 搜索：中文名 / 描述 / 板块，加上 id、分组、以及英文词条。
     * 5.6.51：英文界面下输入 "cube" "battery" "wireless" 也要能搜到对应功能，
     * 所以除了原文，还拿 I18n 翻出来的英文名、英文描述、英文分组一起比。
     */
    fun search(q: String): List<ToolItem> {
        val k0 = q.trim()
        if (k0.isEmpty()) return emptyList()
        // 5.6.65：空格分词，每个词都要命中才算——「备份 恢复」直接出「备份与恢复」
        val tokens = k0.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val scored = all.mapNotNull { t ->
            var best = Int.MAX_VALUE
            for (tk in tokens) {
                val sc = scoreOf(t, tk)
                if (sc <= 0) return@mapNotNull null
                if (sc < best) best = sc
            }
            if (best == Int.MAX_VALUE) null else t to best
        }
        return scored
            .sortedWith(compareByDescending<Pair<ToolItem, Int>> { it.second }.thenBy { it.first.rank })
            .map { it.first }
    }

    /**
     * 单关键词打分（原 search 的打分表，拆出来给分词复用）。
     * 中文名 / 英文名 / 拼音 / id / 分组 / 板块 / 描述依次递减，完全同名最高。
     */
    private fun scoreOf(t: ToolItem, kl: String): Int {
        fun hit(s0: String) = s0.lowercase().contains(kl)
        return when {
            t.id.equals(kl, true) -> 130
            t.name.equals(kl, true) || I18n.t(t.name).equals(kl, true) -> 120
            t.name.startsWith(kl, true) || I18n.t(t.name).startsWith(kl, true) -> 95
            Tools.pinyinOf(t.id).lowercase().split(" ").any { it.isNotEmpty() && it.startsWith(kl) } -> 80
            Tools.pinyinOf(t.id).lowercase().contains(kl) -> 70
            hit(t.name) || hit(I18n.t(t.name)) -> 60
            hit(t.id) -> 55
            t.group.isNotEmpty() && (t.group.contains(kl, true) || I18n.t(t.group).contains(kl, true)) -> 52
            sectionLabel(t.section).contains(kl, true) ||
                I18n.t(sectionLabel(t.section)).contains(kl, true) ||
                t.section.contains(kl, true) -> 50
            hit(t.group) || hit(I18n.t(t.group)) -> 45
            hit(t.desc) || hit(I18n.t(t.desc)) -> 30
            else -> 0
        }
    }

    fun sectionLabel(section: String): String =
        sections.firstOrNull { it.first == section }?.second ?: section

    fun isFav(c: Context, id: String): Boolean = Tools.isFav(c, id)

    fun toggleFav(c: Context, id: String): Boolean {
        val now = !Tools.isFav(c, id)
        Tools.setFav(c, id, now)
        return now
    }

    /**
     * 5.6.61：真的按收藏先后排——用 Tools.favTs 的记录倒序；
     * 老版本收的没有时间戳（0），排在后面并保持工具表内顺序。
     */
    fun favorites(c: Context): List<ToolItem> {
        val set = Tools.favSet(c)
        return all.filter { set.contains(it.id) }
            .sortedWith(
                compareByDescending<ToolItem> { Tools.favTs(c, it.id) }
                    .thenBy { it.rank }
            )
    }

    /** 5.6.57：最近打开过、且确实存在的工具，最新在前 */
    fun recent(c: Context, n: Int = 6): List<ToolItem> =
        Usage.recent(c).mapNotNull { byId(it) }.take(n)

    /**
     * 首页「常用工具」的 2×2：先用最近打开的，凑不满就补累计最常打开的，
     * 还是没有记录就回落到写死的四项，保证首装不是空白。
     */
    fun quickOf(c: Context): List<ToolItem> {
        // 5.6.64：自己钉住的排最前，剩下的才按最近 / 累计 / 默认补
        val pins = pins(c)
        val rec = recent(c, 4)
        val top = Usage.topAll(c, 8).mapNotNull { byId(it) }
        return (pins + rec + top + quick).distinctBy { it.id }.take(4)
    }

    /** 钉在首页 2×2 的工具，按钉的顺序 */
    fun pins(c: Context): List<ToolItem> = Tools.homePins(c).mapNotNull { byId(it) }

    fun isPinned(c: Context, id: String): Boolean = Tools.isPinned(c, id)

    fun togglePin(c: Context, id: String): Boolean = Tools.togglePin(c, id)

    /** 游戏库：娱乐板块里的游戏类功能 */
    val gameIds = listOf("fps", "gobang", "arcade", "jump", "naWa", "snake", "g2048", "tetris", "duo")
    fun games(): List<ToolItem> = gameIds.mapNotNull { byId(it) }

    /**
     * 首页「全部服务」：本月最常用的排在前面，剩下的用热门补。
     * 网盘解析仍然钉在第一位——它是被挤掉过入口的那个。
     */
    fun serviceTop(c: Context, n: Int = 8): List<ToolItem> {
        val used = Usage.topMonth(c, 12).mapNotNull { byId(it) }
        return (listOfNotNull(byId("netdisk")) + used + hot()).distinctBy { it.id }.take(n)
    }

    /** 打开旧功能页（Java Activity），失败不闪退 */
    fun launch(c: Context, t: ToolItem): Boolean {
        val cls = t.activity ?: return false
        return try {
            // 本地台账先记，避免上报被关掉时首页「常用」失去依据
            Usage.open(c, t.id)
            Telemetry.event(c, t.id, "open")
            Telemetry.ping(c, t.id)
            val i = Intent(c, cls)
            if (c !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            c.startActivity(i)
            true
        } catch (e: Throwable) {
            false
        }
    }
}
