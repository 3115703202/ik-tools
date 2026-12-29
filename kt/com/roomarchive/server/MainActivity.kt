package com.roomarchive.server

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.roomarchive.server.ui.GlassCard
import com.roomarchive.server.ui.glassSurface
import com.roomarchive.server.ui.IKApp
import com.roomarchive.server.ui.IKTheme
import com.roomarchive.server.ui.LangTick
import com.roomarchive.server.ui.PillShape
import com.roomarchive.server.ui.Tab
import com.roomarchive.server.ui.Tok
import com.roomarchive.server.ui.tr
import com.roomarchive.server.ui.trf

/**
 * 主界面宿主（Kotlin + Compose）。
 * 从 legacy_ref/MainActivity.java 逐项移植：公告弹窗 / 自动检查更新 / Shizuku 检测与补授权 /
 * 剪贴板链接识别 / 深色状态栏导航栏；弹窗用 Compose 深色玻璃重画，文案与按钮行为与旧版一致。
 */
class MainActivity : ComponentActivity() {

    private class HostState {
        var notice by mutableStateOf(false)
        var updateResult by mutableStateOf<UpdateChecker.Result?>(null)
        var shizukuAsk by mutableStateOf(false)
        var clipText by mutableStateOf<String?>(null)
        var downloading by mutableStateOf(false)
        var progress by mutableStateOf(0)
        var lastModule by mutableStateOf("")
    }

    private lateinit var host: HostState
    private var epoch = 0
    private var langEpoch = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 5.6.70：卡密改成硬闸——没有可用的本体卡就直接去登录页，主界面这一层根本不渲染。
        // 这里不再留「稍后再说」：不登录就退出，激活成功后由卡密页把主界面重新拉起来。
        // 逃生口在卡密页（标题连点 5 下 + 开发者口令，放行 30 分钟），见 LicenseActivity.devUnlock。
        if (LicenseActivity.needsGate(this)) {
            try {
                LicenseActivity.GateGuard.arm(this)
                startActivity(Intent(this, LicenseActivity::class.java).putExtra("gate", true))
            } catch (_: Throwable) {
            }
            finish()
            return
        }
        Tok.setDarkMode(Tools.isDark(this))
        Tools.applyStatusBar(this)
        epoch = Tools.themeEpoch(this)
        langEpoch = I18n.epoch(this)
        App.resumeCheck()

        host = HostState()
        host.lastModule = P0.lastModule(this)
        val sp = getSharedPreferences("ik", MODE_PRIVATE)
        // 首次安装弹一次公告（旧逻辑：noticed_v316 标记）
        host.notice = !sp.getBoolean("noticed_v316", false)

        // 5.6.76：主界面第一帧画完就结算一次冷启动耗时（只记进程新起后的第一次）
        com.roomarchive.server.Boot.armFirstFrame(this)
        setContent {
            IKTheme {
                IKApp(startTab = tabFromIntent(intent), lastModule = host.lastModule)

                if (host.notice) {
                    NoticeDialog(onDismiss = {
                        host.notice = false
                        sp.edit().putBoolean("noticed_v316", true).apply()
                    })
                }
                host.updateResult?.let { res ->
                    UpdateDialog(
                        result = res,
                        onDismiss = {
                            host.updateResult = null
                            if (!host.downloading) PluginAutoUpdater.maybeCheck(this@MainActivity, null)
                        },
                        onUpdate = { startDownload(UpdateChecker.effectiveApkUrl(res)) }
                    )
                }
                if (host.shizukuAsk) {
                    ShizukuAskDialog(onDismiss = { host.shizukuAsk = false })
                }
                host.clipText?.let { ct ->
                    ClipDialog(text = ct, onDismiss = { host.clipText = null })
                }
                if (host.downloading) {
                    DownloadDialog(progress = host.progress)
                }
            }
        }

        // 5.5.111：界面真正画出来之后再标记「这次启动是好的」，安全模式靠它判断上次是否异常退出
        Handler(Looper.getMainLooper()).postDelayed({
            SafeMode.onUiReady(this)
            com.roomarchive.server.Stability.onUiReady(this)
        }, 1200L)

        // 后台拉取最新公告，有新版本公告再弹一次
        NoticeCenter.fetch(this) {
            runOnUiThread {
                if (NoticeCenter.shouldShow(this)) {
                    host.notice = true
                    NoticeCenter.markShown(this)
                }
            }
        }
        autoCheckUpdate()
    }

    /** 旧 Java 页底部导航会带 tab / scroll_ent 回来，这里映射到 Compose 对应页签。 */
    private fun tabFromIntent(i: Intent?): Tab {
        if (i?.getBooleanExtra("scroll_ent", false) == true) return Tab.Games
        return when (i?.getStringExtra("tab")?.lowercase()) {
            "tools" -> Tab.Tools
            "fav", "favorites" -> Tab.Fav
            "games", "game" -> Tab.Games
            "mine", "user" -> Tab.Mine
            else -> Tab.Home
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("tab") || intent.hasExtra("scroll_ent")) {
            // 5.5.114：老页面回来不再重建宿主（重建时 Compose frame 协程被取消会崩），
            // 只记一个目标页，IKApp 里直接翻过去。
            com.roomarchive.server.ui.TabJump.request(tabFromIntent(intent))
        }
    }

    override fun onResume() {
        super.onResume()
        Tools.applyStatusBar(this)
        Presence.ping(this)
        // 从 P0 功能页回来时刷新“继续上次”卡片；CUR 模块已是 MainActivity 自身，不会覆盖记录。
        host.lastModule = P0.lastModule(this)
        // 主题版本号变化（深浅色切换）→ 重建界面
        val now = Tools.themeEpoch(this)
        if (now != epoch) {
            epoch = now
            recreate()
            return
        }
        // 语言版本号变化（可能在 Java 页面里切的）→ 只刷新 Compose 文案，不重建。
        // 之前这里没有监听，页面留在旧语言；改成重建又会闪退，所以统一走 LangTick。
        val langNow = I18n.epoch(this)
        if (langNow != langEpoch) {
            langEpoch = langNow
            // 5.5.114：语言在别的页面被改过 → 只 bump 版本号让文案重算，不 recreate。
            // recreate 会打断 Compose 的 frame 协程（切英文回首页秒退的根因），
            // 而 tr() 已经订阅版本号，局部重组即可，页面结构与滚动位置都保住。
            Handler(Looper.getMainLooper()).post { LangTick.bump() }
        }
        // 5.5.111：上次英文界面崩在启动阶段、已被安全模式回落中文时，明确告诉用户去哪看堆栈
        // 5.6.79：上一轮英文自检如果崩了，这里明确告诉用户崩在第几步哪一页
        try {
            if (com.roomarchive.server.Probe.takeNotice(this)) {
                val d = com.roomarchive.server.Probe.describe(this)
                if (d.isNotEmpty()) {
                    Toast.makeText(this, tr(this, "英文自检中断：") + d, Toast.LENGTH_LONG).show()
                }
            }
        } catch (_: Throwable) {
        }
        if (SafeMode.consumeFallback(this)) {
            Toast.makeText(
                this,
                tr(this, "上次英文界面异常退出，已自动切回中文。堆栈在「我的 → 崩溃记录」"),
                Toast.LENGTH_LONG
            ).show()
        }
        // 5.6.86：上一轮界面在渲染时崩过，系统没弹「已停止」，是我们自己把主界面重新拉起来的
        try {
            if (com.roomarchive.server.CrashLogger.consumeTip(this)) {
                Toast.makeText(
                    this,
                    tr(this, "上次界面渲染出错，已自动恢复到主界面。详情在「我的 → 崩溃记录」"),
                    Toast.LENGTH_LONG
                ).show()
            }
        } catch (_: Throwable) {
        }
        checkClipboardForLink()
        checkShizukuStatus()
        // 回前台顺手检查扩展包更新：内部有 10 分钟节流，不会每次回来都弹
        if (host.updateResult == null && !host.notice) {
            PluginAutoUpdater.maybeCheck(this, null)
        }
    }

    // ================= 旧逻辑移植 =================

    private fun myVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Throwable) {
        "?"
    }

    /** 启动后静默检查更新：发现新版本弹窗，不打扰其它操作（旧 autoCheckUpdate） */
    private fun autoCheckUpdate() {
        Handler(Looper.getMainLooper()).postDelayed({
            Thread {
                val r = try {
                    UpdateChecker.check(UpdateChecker.defaultUrl(this), myVersion())
                } catch (_: Throwable) {
                    return@Thread
                }
                if (r.error != null || r.code <= 0) {
                    runOnUiThread { PluginAutoUpdater.maybeCheck(this@MainActivity, null) }
                    return@Thread
                }
                val cur = try {
                    packageManager.getPackageInfo(packageName, 0).versionCode
                } catch (_: Throwable) {
                    runOnUiThread { PluginAutoUpdater.maybeCheck(this@MainActivity, null) }
                    return@Thread
                }
                if (r.code <= cur) {
                    runOnUiThread { PluginAutoUpdater.maybeCheck(this@MainActivity, null) }
                    return@Thread
                }
                runOnUiThread { host.updateResult = r }
            }.start()
        }, 3000)
    }

    /** 下载更新包 → 调系统安装器（旧 startDownload） */
    private fun startDownload(apkUrl: String) {
        host.downloading = true
        host.progress = 0
        Thread {
            val apk = try {
                UpdateChecker.download(this, apkUrl, myVersion()) { p ->
                    if (p >= 0) runOnUiThread { host.progress = p }
                }
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                host.downloading = false
                if (apk != null) {
                    try {
                        UpdateChecker.install(this, apk)
                    } catch (_: Throwable) {
                        Toast.makeText(
                            this, tr(this, "无法打开安装器：请在系统设置中允许安装未知应用"), Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    Toast.makeText(this, tr(this, "下载失败，请检查网络后重试"), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** Shizuku 主动检测：binder 拉取放后台线程，避免启动时卡 UI。 */
    private fun checkShizukuStatus() {
        Thread {
            try {
                ShizukuManager.requestBinderFromManager(applicationContext)
                if (ShizukuManager.isConnected()) {
                    if (!ShizukuManager.isAuthorized()) App.autoRequestPermission()
                } else {
                    val sp = getSharedPreferences("ik", MODE_PRIVATE)
                    val asked = sp.getBoolean("shizuku_asked", false)
                    if (!asked && ShizukuManager.isShizukuInstalled(applicationContext)) {
                        sp.edit().putBoolean("shizuku_asked", true).apply()
                        runOnUiThread { host.shizukuAsk = true }
                    }
                }
            } catch (_: Throwable) {
            }
        }.start()
    }

    /** 剪贴板链接识别：复制分享链接就弹窗问要不要解析（旧 checkClipboardForLink） */
    private fun checkClipboardForLink() {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            if (!cm.hasPrimaryClip()) return
            val cd = cm.primaryClip ?: return
            if (cd.itemCount == 0) return
            val text = cd.getItemAt(0).text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return
            val isLink = text.startsWith("http://") || text.startsWith("https://")
                || text.startsWith("magnet:") || text.startsWith("thunder://")
            if (!isLink) return
            val sp = getSharedPreferences("ik", MODE_PRIVATE)
            val last = sp.getString("last_clip", "") ?: ""
            if (last == text) return
            sp.edit().putString("last_clip", text).apply()
            host.clipText = text
        } catch (_: Throwable) {
        }
    }
}

// ================= Compose 深色玻璃弹窗 =================

@Composable
private fun GlassDialogShell(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.86f)
                    .clip(RoundedCornerShape(Tok.rSheet))
                    .background(
                        if (Tok.dark) Color(0xFF141924).copy(alpha = 0.95f)
                        else Color(0xFFFCFDFF).copy(alpha = 0.97f)
                    )
                    .glassSurface(radius = Tok.rSheet, strength = 1.25f)
                    // 只保留这一层滚动。之前公告正文里又套了一层 verticalScroll，
                    // 内外同向嵌套会抢手势，长公告看起来“划不动”。
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                content = content
            )
        }
    }
}

@Composable
private fun DialogPrimaryButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(PillShape)
            .background(Brush.horizontalGradient(listOf(Tok.accent, Tok.accentDeep)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DialogGhostButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .glassSurface(radius = Tok.rPill, strength = 0.9f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Tok.sub, fontSize = Tok.fsBody)
    }
}

/** 公告弹窗：图标块 + 名称/版本 + 标题/正文/时间 + GitHub 链接（旧 showNoticeDialog 文案兜底） */
@Composable
private fun NoticeDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val title = NoticeCenter.title(ctx).ifEmpty { tr("本软件永久免费 · 无广告 · 无收费") }
    val body = NoticeCenter.body(ctx).ifEmpty { tr("如遇到收费、卡密，是诈骗软件，请勿相信！") }
    val time = NoticeCenter.time(ctx).ifEmpty {
        tr("v4.5.47：扫码取景修复 + 更新兜底版本码修正 + 相机/下载续传加固")
    }
    val version = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { "${it.versionName ?: "?"} / ${it.versionCode}" }
    } catch (_: Throwable) {
        "?"
    }
    GlassDialogShell(onDismiss) {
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
        Column {
            Text(title, color = Tok.text, fontSize = Tok.fsBody, fontWeight = FontWeight.Bold)
            Box(Modifier.height(6.dp))
            Text(body, color = Tok.text, fontSize = Tok.fsBody)
            Box(Modifier.height(10.dp))
            Text(time, color = Tok.sub, fontSize = Tok.fsSub)
            if (body.length > 320) {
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
        DialogPrimaryButton(tr("知道了"), onDismiss)
    }
}

/** 更新弹窗：标题版本 + 更新说明 + 立即更新 / 稍后（旧 showUpdateDialog） */
@Composable
private fun UpdateDialog(
    result: UpdateChecker.Result,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit
) {
    GlassDialogShell(onDismiss) {
        Text(trf("发现新版本 v{n}", result.version),
            color = Tok.text,
            fontSize = Tok.fsH,
            fontWeight = FontWeight.Bold
        )
        Box(Modifier.height(10.dp))
        Text(
            result.note.ifEmpty { tr("点击下载并安装") },
            color = Tok.sub,
            fontSize = Tok.fsBody
        )
        Box(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { DialogGhostButton(tr("稍后"), onDismiss) }
            Box(Modifier.weight(1f)) {
                DialogPrimaryButton(tr("立即更新"), onUpdate)
            }
        }
    }
}

/** Shizuku 未运行引导弹窗（旧 checkShizukuStatus 弹窗） */
@Composable
private fun ShizukuAskDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    GlassDialogShell(onDismiss) {
        Text(tr("Shizuku 未运行"), color = Tok.text, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
        Box(Modifier.height(10.dp))
        Text(tr("强制卸载/停用等高级功能需要 Shizuku 授权。\n\n请打开 Shizuku App 并启动服务（无线调试或ADB）。"),
            color = Tok.sub,
            fontSize = Tok.fsBody
        )
        Box(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { DialogGhostButton(tr("以后再说"), onDismiss) }
            Box(Modifier.weight(1f)) {
                DialogPrimaryButton(tr("去开启")) {
                    try { ShizukuManager.openShizuku(ctx) } catch (_: Throwable) { }
                    onDismiss()
                }
            }
        }
    }
}

/** 剪贴板链接弹窗（旧 checkClipboardForLink 弹窗） */
@Composable
private fun ClipDialog(text: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val shown = if (text.length > 60) text.substring(0, 60) + "…" else text
    GlassDialogShell(onDismiss) {
        Text(tr("检测到分享链接"), color = Tok.text, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
        Box(Modifier.height(10.dp))
        Text(trf("要打开网盘解析吗？\n\n{n}", shown), color = Tok.sub, fontSize = Tok.fsBody)
        Box(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { DialogGhostButton(tr("忽略"), onDismiss) }
            Box(Modifier.weight(1f)) {
                DialogPrimaryButton(tr("去解析")) {
                    try {
                        ctx.startActivity(Intent(ctx, NetDiskActivity::class.java))
                    } catch (_: Throwable) {
                    }
                    onDismiss()
                }
            }
        }
    }
}

/** 下载进度弹窗（新版玻璃卡片，百分比 + 进度条） */
@Composable
private fun DownloadDialog(progress: Int) {
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Tok.rSheet)
        ) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(tr("正在下载更新"), color = Tok.text, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
                Box(Modifier.height(6.dp))
                Text(
                    if (progress > 0) tr("已下载 $progress%") else tr("正在连接下载服务器…"),
                    color = Tok.sub,
                    fontSize = Tok.fsSub
                )
                Box(Modifier.height(18.dp))
                Text(
                    if (progress > 0) "$progress%" else tr("连接中…"),
                    color = Tok.accentSoft,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Bold
                )
                Box(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0, 100) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(Tok.rPill)),
                    color = Tok.accent,
                    trackColor = Tok.glassEdge
                )
                Box(Modifier.height(14.dp))
                Text(tr("下载完成后会自动打开系统安装器\n请保持页面打开，不要退出"),
                    color = Tok.dim,
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
