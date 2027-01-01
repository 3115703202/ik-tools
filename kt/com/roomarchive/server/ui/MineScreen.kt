@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.roomarchive.server.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.roomarchive.server.AboutActivity
import com.roomarchive.server.AdminBridge
import com.roomarchive.server.Brand
import com.roomarchive.server.FileStore
import com.roomarchive.server.BrowserActivity
import com.roomarchive.server.LinkCheckActivity
import com.roomarchive.server.NoticeCenter
import com.roomarchive.server.SelfCheckActivity
import com.roomarchive.server.ShizukuManager
import com.roomarchive.server.Usage
import com.roomarchive.server.Tools
import com.roomarchive.server.Telemetry
import com.roomarchive.server.ProfileCenterActivity

/** 我的：品牌头（名称 + 版本）+ 公告 / 更新 / 主题 / 关于 / Shizuku / GitHub / 隐私玻璃行 */
@Composable
fun MineScreen(onOpenTool: (ToolItem) -> Unit) {
    val ctx = LocalContext.current
    val entered = rememberEntered()

    var versionName = "?"
    var versionCode = 0
    try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        versionName = pi.versionName ?: "?"
        versionCode = pi.versionCode
    } catch (_: Throwable) {
    }

    var dark by remember { mutableStateOf(Tools.isDark(ctx)) }
    // 5.6.66：主题改成三档，多一个「跟随系统」
    var themeMode by remember { mutableStateOf(Tools.themeMode(ctx)) }
    val setMode: (Int) -> Unit = { mode ->
        Tools.setThemeMode(ctx, mode)
        themeMode = mode
        dark = Tools.isDark(ctx)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            (ctx as? Activity)?.recreate()
        }
    }
    var showNotice by remember { mutableStateOf(false) }
    var devGate by remember { mutableStateOf(false) }
    var devUnlocked by remember { mutableStateOf(false) }
    var devPanel by remember { mutableStateOf(false) }
    // 开关状态必须进 Compose state：之前只写 SharedPreferences，界面不会重组，
    // 点了像没反应，实际下次进来才变，容易被当成“按钮坏了”。
    var statsOn by remember { mutableStateOf(Telemetry.isEnabled(ctx)) }
    val setStats: (Boolean) -> Unit = { on ->
        Telemetry.setEnabled(ctx, on)
        statsOn = on
    }
    val applyDark: (Boolean) -> Unit = { next ->
        Tools.setDark(ctx, next)
        dark = next
        // 主题要连 Java 旧页面一起换肤，仍然得重建；但推到点击回调之后，
        // 不在 Compose 的事件分发栈里同步销毁宿主，避免切主题时闪退。
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            (ctx as? Activity)?.recreate()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Tok.pad)
            .padding(bottom = 8.dp)
    ) {
        // 品牌头：图标块 + 名称 + 版本（PackageManager 读取，不写死）
        Reveal(entered, 0) {
        GlassCard(
            shape = CardShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Tok.pad)
        ) {
            Row(
                Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(Tok.accent, Tok.accentAlt))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("IK", color = Color.White, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.padding(start = 14.dp)) {
                    Text(
                        Brand.name(ctx),
                        fontSize = Tok.fsTitle,
                        fontWeight = FontWeight.Bold,
                        color = Tok.text
                    )
                    // 5.6.63：长按版本号直接复制「5.6.63 / 623」，反馈问题时不用手抄
                    val clip = LocalClipboardManager.current
                    Text(
                        "$versionName / $versionCode",
                        color = Tok.sub,
                        fontSize = Tok.fsSub,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    clip.setText(AnnotatedString("$versionName / $versionCode"))
                                    Toast.makeText(ctx, tr(ctx, "已复制版本号"), Toast.LENGTH_SHORT).show()
                                }
                            )
                    )
                }
            }
        }
        }

        // 5.6.64：本周小结——这周开了几次、动了几个工具、最常用的是哪个
        Reveal(entered, 22) {
            WeeklyCard(onOpenTool)
        }

        // 5.6.60：从没备份过就在最上面提一句——换机、刷机前最容易忘的就是这一步
        val backupTool = remember { ToolRepo.byId("databk") }
        val hasBackup = remember {
            try {
                val d = java.io.File(FileStore.outDir(ctx), "数据备份")
                (d.listFiles() ?: emptyArray()).any { it.isFile && it.name.lowercase().endsWith(".zip") }
            } catch (_: Throwable) {
                true
            }
        }
        if (!hasBackup && backupTool != null) {
            MineRow(
                icon = Icons.Filled.Warning,
                label = tr("还没有备份"),
                delayMs = 30,
                sub = tr("换机前先存一份 · 点这里打开备份与恢复中心"),
                onClick = { onOpenTool(backupTool) }
            )
        }

        // 公告：读 NoticeCenter 本地缓存，文案兜底与旧版一致
        MineRow(
            icon = Icons.Filled.Notifications,
            label = tr("公告"),
            delayMs = 65,
            sub = NoticeCenter.title(ctx).ifEmpty { tr("最新公告与防骗提示") },
            onClick = { showNotice = true }
        )

        // 关于与更新：合并旧「检查更新」「关于」两个重复入口
        MineRow(
            icon = Icons.Filled.Refresh,
            label = tr("关于与更新"),
            delayMs = 115,
            sub = trf("v{n} · 检查更新 / 版本记录 / 官网", versionName),
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, AboutActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 5.6.69 链接体检：CDN 短链会被清理，这里一键探一遍全部对外地址
        MineRow(
            icon = Icons.Filled.Done,
            label = tr("链接体检"),
            delayMs = 140,
            sub = tr("检查官网 / 清单 / 下载 / 镜像地址是否还能用"),
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, LinkCheckActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 5.6.66 主题三档：浅色 / 深色 / 跟随系统。选了「跟随系统」后系统换深色会自动跟。
        MineRow(
            icon = Icons.Filled.Settings,
            label = tr("主题"),
            delayMs = 165,
            sub = when (themeMode) {
                Tools.THEME_SYSTEM -> tr("跟随系统") + " · " + (if (dark) tr("当前深色") else tr("当前浅色"))
                Tools.THEME_DARK -> tr("当前深色")
                else -> tr("当前浅色")
            },
            onClick = {
                val next = when (themeMode) {
                    Tools.THEME_DARK -> Tools.THEME_LIGHT
                    Tools.THEME_LIGHT -> Tools.THEME_SYSTEM
                    else -> Tools.THEME_DARK
                }
                setMode(next)
            },
            right = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        Tools.THEME_LIGHT to tr("浅"),
                        Tools.THEME_DARK to tr("深"),
                        Tools.THEME_SYSTEM to tr("系统")
                    ).forEach { (mode, label) ->
                        val on = themeMode == mode
                        Box(
                            Modifier
                                .padding(start = 6.dp)
                                .clip(RoundedCornerShape(Tok.rPill))
                                .background(if (on) Tok.accent.copy(alpha = 0.85f) else Tok.glass)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { setMode(mode) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                label,
                                fontSize = Tok.fsSub,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                color = if (on) Color.White else Tok.sub
                            )
                        }
                    }
                }
            }
        )

        // 语言：壳层英文（导航 / 桌面分类 / 通用按钮 / 空态），切换后整页重建生效
        var en by remember { mutableStateOf(com.roomarchive.server.I18n.isEn(ctx)) }
        MineRow(
            icon = Icons.Filled.Info,
            label = tr("语言 / Language"),
            delayMs = 175,
            sub = if (en) tr("English (shell) · 点一下切回中文") else tr("中文 · 点一下切英文界面"),
            onClick = {
                val next = !en
                com.roomarchive.server.I18n.setEn(ctx, next)
                en = next
                // 用户主动切语言 = 明确要再试一次，先退出稳定模式（否则动画与模糊一直是关的）
                com.roomarchive.server.SafeMode.clearCalm(ctx)
                // 5.5.114：不 recreate、不重建整棵树，只 bump 语言版本号。
                // 之前三种写法都崩：点击回调里同步 recreate（宿主当场销毁）、
                // 延后一帧 recreate（Recomposer 在 frame 中被取消，堆栈尾是
                // MotionDurationScaleImpl + StandaloneCoroutine{Cancelling}）、
                // key(langTick) 整树换 key（Pager 动画中拆页）。
                // 现在所有 tr() 自己订阅版本号，文案局部重算，页面与滚动位置全保留。
                // 推到下一帧再 bump，避免在点击事件的 Compose 分发栈里触发重组。
                android.os.Handler(android.os.Looper.getMainLooper()).post { LangTick.bump() }
            }
        )

        // 匿名使用统计：只上报工具 ID / 版本 / 时间，不读取已安装应用列表
        MineRow(
            icon = Icons.Filled.Share,
            label = tr("匿名使用统计"),
            delayMs = 185,
            sub = if (statsOn) tr("开启 · 只报工具 ID / 版本") else tr("已关闭 · 不再上报"),
            onClick = { setStats(!statsOn) },
            right = {
                Switch(
                    checked = statsOn,
                    onCheckedChange = { setStats(it) }
                )
            }
        )

        // 个人中心：只放资料 / 反馈 / 插件 / 壁纸，关于与自检统一留在本页
        MineRow(
            icon = Icons.Filled.Person,
            label = tr("个人中心"),
            delayMs = 215,
            sub = tr("资料 · 反馈 · 壁纸 · 插件"),
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, ProfileCenterActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 本机自检：保留旧版的权限/网络/传感器检查
        MineRow(
            icon = Icons.Filled.CheckCircle,
            label = tr("本机自检"),
            delayMs = 265,
            sub = tr("权限 · 网络 · 传感器"),
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, SelfCheckActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 诊断中心（5.6.88）：卡密/稳定性/语言/坏链/快传/虚拟机/存储在**一屏**里，
        // 点「复制全部」就是一份能直接发人的文本——以前这些要开七八个页面才拼得出来。
        MineRow(
            icon = Icons.Filled.List,
            label = tr("诊断中心"),
            delayMs = 268,
            sub = com.roomarchive.server.DiagCenterActivity.quickSummary(ctx),
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, com.roomarchive.server.DiagCenterActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 崩溃记录：把 files/crash/last.txt 里那份堆栈露出来，报 Bug 不用再猜
        // 5.6.81：入口本身就是仪表——有崩溃时直接写「12 分钟前 · 首页 · 英文模式」，
        // 不用点进去才知道到底崩过没有。只在进页面时算一次，不在每帧读文件。
        val crashLine = remember(ctx) { com.roomarchive.server.Stability.recentCrashLine(ctx) }
        MineRow(
            icon = Icons.Filled.Warning,
            label = tr("崩溃记录"),
            delayMs = 275,
            sub = if (crashLine.isEmpty()) tr("暂无崩溃记录 · 可跑英文自检")
                  else tr("最近一次：") + crashLine,
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, com.roomarchive.server.CrashLogActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 总日志：全 App 各模块动作一条总线（DiagLog），可按模块/级别/关键字筛
        MineRow(
            icon = Icons.Filled.Menu,
            label = tr("总日志"),
            delayMs = 280,
            sub = tr("全部模块动作 · 筛选 / 复制 / 导出"),
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, com.roomarchive.server.TotalLogActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 英文漏词自检：把 i18n-miss 诊断记录直接摆成一页，切英文点一圈就能收清单
        MineRow(
            icon = Icons.Filled.Search,
            label = tr("英文漏词自检"),
            delayMs = 282,
            sub = tr("切英文点一圈 · 看还剩哪些原文没词条 · 一键复制 / 导出"),
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, com.roomarchive.server.I18nCheckActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 卡密登录：本体 / 单个插件的授权状态与到期日都在这页看
        MineRow(
            icon = Icons.Filled.Star,
            label = tr("卡密登录"),
            delayMs = 285,
            sub = run {
                val cards = com.roomarchive.server.LicenseStore.all(ctx)
                if (cards.isEmpty()) tr("未激活 · 必须登录卡密才能使用")
                else {
                    val body = com.roomarchive.server.LicenseStore.word(ctx, "")
                    val pn = cards.count { it.kind == com.roomarchive.server.License.KIND_PLUGIN }
                    if (pn > 0) tr("本体：") + body + " · " + pn + tr(" 个插件")
                    else tr("本体：") + body
                }
            },
            onClick = {
                try {
                    ctx.startActivity(Intent(ctx, com.roomarchive.server.LicenseActivity::class.java))
                } catch (_: Throwable) {
                }
            }
        )

        // 开发者入口：复用后台口令，进入后集中打开内置网页
        MineRow(
            icon = Icons.Filled.Build,
            label = tr("开发者入口"),
            delayMs = 245,
            sub = tr("密码进入 · 内置网页 / 测试页"),
            onClick = { if (devUnlocked) devPanel = true else devGate = true }
        )

        // Shizuku 状态：只读展示 + 一键去开启
        ShizukuRow()

        // GitHub 项目页
        MineRow(
            icon = Icons.Filled.ArrowForward,
            label = tr("GitHub 项目页"),
            delayMs = 315,
            sub = "github.com/3115703202/ik-tools",
            onClick = {
                try {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/3115703202/ik-tools"))
                    )
                } catch (_: Throwable) {
                }
            }
        )

        // 隐私说明：现有隐私检查页
        MineRow(
            icon = Icons.Filled.Lock,
            label = tr("隐私说明"),
            delayMs = 365,
            sub = tr("敏感权限 / 悬浮窗 / 无障碍盘点"),
            onClick = {
                ToolRepo.byId("privacy")?.let { ToolRepo.launch(ctx, it) }
            }
        )
    }

    if (showNotice) {
        NoticeDialog("$versionName / $versionCode", onDismiss = { showNotice = false })
    }
    if (devGate) {
        DevGateDialog(
            onClose = { devGate = false },
            onSuccess = {
                devGate = false
                devUnlocked = true
                devPanel = true
            }
        )
    }
    if (devPanel) {
        DevPanelDialog(onClose = { devPanel = false }, onOpenTool = onOpenTool)
    }
}

@Composable
private fun ShizukuRow() {
    val ctx = LocalContext.current
    val connected = try { ShizukuManager.isConnected() } catch (_: Throwable) { false }
    val authorized = try { connected && ShizukuManager.isAuthorized() } catch (_: Throwable) { false }
    val (status, tint) = when {
        authorized -> tr("已授权") to Tok.ok
        connected -> tr("已连接 · 待授权") to Tok.warn
        else -> tr("未运行") to Tok.dim
    }
    MineRow(
        icon = Icons.Filled.CheckCircle,
        label = tr("Shizuku 状态"),
        sub = status,
        tint = tint,
        delayMs = 295,
        onClick = {
            try { ShizukuManager.openShizuku(ctx) } catch (_: Throwable) { }
        },
        right = {
            Text(tr("去开启"),
                color = Tok.accentSoft,
                fontSize = Tok.fsSub,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        try { ShizukuManager.openShizuku(ctx) } catch (_: Throwable) { }
                    }
            )
        }
    )
}

/** 开发者口令弹窗：复用后台口令与失败锁定规则，不在界面展示口令。 */
@Composable
private fun DevGateDialog(onClose: () -> Unit, onSuccess: () -> Unit) {
    val ctx = LocalContext.current
    var pwd by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var diag by remember { mutableStateOf("") }
    // 5.6.70：口令校验放到后台线程。PBKDF2 一轮三十万次迭代，主线程里跑就是几百毫秒到几秒的卡死，
    // 连着错几次、再叠上审计写盘，系统直接按「无响应」把进程收掉——这就是「输错密码直接闪退」。
    var busy by remember { mutableStateOf(false) }
    // 5.6.71：自检也在往 native、审计链、日志文件里翻，原来直接在主线程跑「自检」按钮点一下就是一次卡顿，
    // 这次的「闪退」很可能就是自检那条链路把界面卡死后被系统收掉的。统一挪到后台线程。
    var diagBusy by remember { mutableStateOf(false) }
    // 5.6.107：把「上次崩没崩在这条链路」直接写在弹窗里，用户截图就能定位，不用再猜
    val crashHint = remember { com.roomarchive.server.AdminBridge.entryCrashHint(ctx) }
    val gateHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    if (diag.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { diag = "" },
            title = { Text(tr("环境自检"), color = Tok.text, fontWeight = FontWeight.Bold) },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(diag, color = Tok.text, fontSize = Tok.fsSub)
                }
            },
            confirmButton = { TextButton(onClick = { diag = "" }) { Text(tr("好")) } }
        )
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("开发者入口"), color = Tok.text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (crashHint.isNotEmpty()) {
                    Text(crashHint, color = Tok.sub, fontSize = Tok.fsSub)
                    Box(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = pwd,
                    onValueChange = {
                        // 5.5.178：isLetterOrDigit 放汉字、日文进来，而 AdminBridge.norm() 只认 0-9a-zA-Z，
                        // 输中文等于被静默清空，只会得到一句“密码不正确”。这里直接只收 ASCII 与全角英数。
                        pwd = it.filter { ch ->
                            (ch in '0'..'9') || (ch in 'a'..'z') || (ch in 'A'..'Z') ||
                                (ch in '\uFF10'..'\uFF19') || (ch in '\uFF21'..'\uFF3A') || (ch in '\uFF41'..'\uFF5A')
                        }.take(16); error = ""
                    },
                    label = { Text(tr("开发者密码")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                if (error.isNotEmpty()) {
                    Box(Modifier.height(8.dp))
                    Text(error, color = Tok.danger, fontSize = Tok.fsSub)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (busy) return@TextButton
                val attempt = pwd
                busy = true
                error = ""
                Thread({
                    var exName = ""
                    val ok = try {
                        AdminBridge.verifyPassword(ctx, attempt)
                    } catch (t: Throwable) {
                        // 5.6.107：异常类型留下来显示，别再统一吞成「密码不正确」
                        exName = t.javaClass.simpleName
                        false
                    }
                    val msg = if (ok) "" else try {
                        val left = try {
                            AdminBridge.entryPauseSeconds(ctx).toIntOrNull() ?: 0
                        } catch (t: Throwable) { 0 }
                        if (left > 0) tr(ctx, "口令不对，入口已暂停") + " " + left + "s"
                        else tr(ctx, "密码不正确，失败多次将临时锁定")
                    } catch (t: Throwable) {
                        "密码不正确"
                    }
                    gateHandler.post {
                        busy = false
                        if (ok) {
                            // 5.6.107：进后台这一步也包住——渲染/启动里的异常不该把整个进程带走
                            try {
                                onSuccess()
                            } catch (t: Throwable) {
                                error = tr(ctx, "打开开发者后台失败：") + t.javaClass.simpleName
                            }
                        } else {
                            error = if (exName.isNotEmpty()) tr(ctx, "校验异常：") + exName else msg
                        }
                    }
                }, "dev-gate-verify").start()
            }) { Text(if (busy) tr("校验中…") else tr("进入")) }
        },
        dismissButton = {
            Row {
                // 5.5.166：打不开后台时先自己看状态，不用猜
                TextButton(onClick = {
                    if (diagBusy) return@TextButton
                    diagBusy = true
                    Thread({
                        val text = try {
                            AdminBridge.diag(ctx)
                        } catch (t: Throwable) {
                            "自检失败：" + t.javaClass.simpleName
                        }
                        gateHandler.post {
                            diagBusy = false
                            diag = text
                        }
                    }, "dev-gate-diag").start()
                }) { Text(if (diagBusy) tr("自检中…") else tr("自检")) }
                TextButton(onClick = onClose) { Text(tr("取消")) }
            }
        }
    )
}

/** 开发者后台：集中接入本地管理后台、云端运营后台和本机服务器/传输入口。 */
@Composable
private fun DevPanelDialog(onClose: () -> Unit, onOpenTool: (ToolItem) -> Unit) {
    val ctx = LocalContext.current

    fun openLocalAdmin() {
        val i = Intent(ctx, BrowserActivity::class.java).putExtra("admin", true)
        if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    fun openCloudAdmin() {
        val base = Telemetry.getBase(ctx).trim().trimEnd('/')
        val url = if (base.isEmpty()) "" else "$base/admin"
        if (url.isEmpty()) {
            android.widget.Toast.makeText(ctx, tr(ctx, "云端地址尚未同步，请先联网打开一次工具箱"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(ctx, BrowserActivity::class.java)
            .putExtra("url", url)
            .putExtra("title", tr(ctx, "云端后台"))
        if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    val localAdmin = ToolRepo.byId("browser")?.copy(
        name = tr("本地管理后台"),
        desc = tr("本机设备 · 存储 · 产物文件 · 服务配置记录")
    )
    val cloudAdmin = ToolItem(
        id = "cloudAdmin",
        name = tr("云端运营后台"),
        desc = tr("实时在线 · 工具排行 · 3D 房间 · 云存档"),
        section = Tools.SEC_SYS,
        color = 0xFF2563EB.toInt(),
        hot = false,
        icon = "server",
        activity = BrowserActivity::class.java
    )
    val server = ToolRepo.byId("server")
    val wifi = ToolRepo.byId("wifi")

    val rows: List<Pair<ToolItem, () -> Unit>> = listOfNotNull(
        localAdmin?.let { it to ::openLocalAdmin },
        cloudAdmin to ::openCloudAdmin,
        server?.let { it to { onOpenTool(it) } },
        wifi?.let { it to { onOpenTool(it) } }
    )

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("开发者 · 后台与服务器"), color = Tok.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                rows.forEach { (t, action) ->
                    GlassCard(
                        shape = CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        padding = PaddingValues(14.dp),
                        onClick = action
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.enName(), color = Tok.text, fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold)
                                Text(t.enDesc(), color = Tok.sub, fontSize = Tok.fsSub, maxLines = 2)
                            }
                            Icon(
                                Icons.Filled.ArrowForward,
                                contentDescription = t.enName(),
                                tint = Tok.accentSoft,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("关闭")) } }
    )
}

@Composable
private fun MineRow(
    icon: ImageVector,
    label: String,
    sub: String,
    tint: Color = Tok.accentSoft,
    delayMs: Int = 0,
    onClick: (() -> Unit)? = null,
    right: @Composable (RowScope.() -> Unit)? = null
) {
    val entered = rememberEntered()
    Reveal(entered, delayMs) {
    GlassCard(
        shape = CardShape,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        padding = PaddingValues(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .glassSurface(radius = 12.dp, strength = 0.85f),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(label, color = Tok.text, fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold)
                Text(sub, color = Tok.sub, fontSize = Tok.fsSub, maxLines = 1)
            }
            right?.invoke(this)
        }
    }
    }
}

/** 公告弹窗（深色玻璃重画，文案兜底与旧版一致） */
@Composable
private fun NoticeDialog(version: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val title = NoticeCenter.title(ctx).ifEmpty { tr("本软件永久免费 · 无广告 · 无收费") }
    val bodyRaw = NoticeCenter.body(ctx).ifEmpty { tr("如遇到收费、卡密，是诈骗软件，请勿相信！") }
    val bodyText = bodyRaw
    val time = NoticeCenter.time(ctx).ifEmpty {
        tr("v4.5.47：扫码取景修复 + 更新兜底版本码修正 + 相机/下载续传加固")
    }
    val timeText = time
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.88f)
                    .clip(RoundedCornerShape(Tok.rSheet))
                    .background(
                        if (Tok.dark) Color(0xFF141924).copy(alpha = 0.95f)
                        else Color(0xFFFCFDFF).copy(alpha = 0.97f)
                    )
                    .glassSurface(radius = Tok.rSheet, strength = 1.25f)
                    .padding(22.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF6366F1), Color(0xFF8B5CF6)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("IK", color = Color.White, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(Brand.name(ctx), fontSize = Tok.fsH, fontWeight = FontWeight.Bold, color = Tok.text)
                        Text(version, color = Tok.sub, fontSize = Tok.fsSub)
                    }
                }
                Box(Modifier.height(14.dp))
                // 正文独立滚动，标题和底部按钮固定，长公告不再把“知道了”顶出屏幕。
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(title, color = Tok.text, fontSize = Tok.fsBody, fontWeight = FontWeight.Bold)
                    Box(Modifier.height(6.dp))
                    Text(bodyText, color = Tok.text, fontSize = Tok.fsBody)
                    Box(Modifier.height(10.dp))
                    Text(timeText, color = Tok.sub, fontSize = Tok.fsSub)
                    if (bodyRaw.length > 320) {
                        Box(Modifier.height(8.dp))
                        Text(tr("内容较长，可在弹窗内上下滑动查看全文"),
                            color = Tok.accentSoft,
                            fontSize = Tok.fsSub
                        )
                    }
                }
                Box(Modifier.height(12.dp))
                Text(tr("在 GitHub 查看项目与最新版本"),
                    color = Tok.accentSoft,
                    fontSize = Tok.fsBody,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        try {
                            ctx.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/3115703202/ik-tools"))
                            )
                        } catch (_: Throwable) {
                        }
                    }
                )
                Box(Modifier.height(18.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(PillShape)
                        .background(Brush.horizontalGradient(listOf(Tok.accent, Tok.accentDeep)))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(tr("知道了"), color = Color.White, fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 5.6.64：我的页顶部「本周小结」，数据全部来自本地台账，点一下进使用台账 */
@Composable
private fun WeeklyCard(onOpenTool: (ToolItem) -> Unit) {
    val ctx = LocalContext.current
    val times = remember { Usage.weekTotal(ctx) }
    val tools = remember { Usage.distinctWeek(ctx) }
    val topId = remember { Usage.topWeek(ctx, 1).firstOrNull() }
    val top = topId?.let { ToolRepo.byId(it) }
    val usageTool = remember { ToolRepo.byId("usage") }
    GlassCard(
        shape = CardShape,
        modifier = Modifier.fillMaxWidth().padding(top = Tok.gap),
        // 5.6.67：点「本周小结」直接落在本周榜，不用进去再切一次
        onClick = {
            try {
                ctx.startActivity(
                    Intent(ctx, com.roomarchive.server.UsageActivity::class.java).putExtra("tab", 3)
                )
            } catch (_: Throwable) {
                usageTool?.let(onOpenTool)
            }
        }
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("本周小结"),
                    fontSize = Tok.fsBody,
                    fontWeight = FontWeight.Bold,
                    color = Tok.text,
                    modifier = Modifier.weight(1f)
                )
                Text(tr("本周榜"), fontSize = Tok.fsSub, color = Tok.accent)
                Icon(
                    Icons.Filled.ArrowForward,
                    contentDescription = null,
                    tint = Tok.accent,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            if (times <= 0) {
                Text(
                    tr("这周还没开过工具，挑一个常驻的先用起来"),
                    fontSize = Tok.fsSub,
                    color = Tok.dim
                )
            } else {
                Text(
                    trf("开过 {n} 次", times) + " · " + trf("{n} 个工具", tools),
                    fontSize = Tok.fsH,
                    fontWeight = FontWeight.SemiBold,
                    color = Tok.text
                )
                if (top != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("最常用") + "：" + top.enName() + " · " +
                            trf("{n} 次", Usage.weekCount(ctx, top.id)),
                        fontSize = Tok.fsSub,
                        color = Tok.sub,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
