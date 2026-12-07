package com.roomarchive.server

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.roomarchive.server.ui.CardShape
import com.roomarchive.server.ui.GlassCard
import com.roomarchive.server.ui.IKTheme
import com.roomarchive.server.ui.PillShape
import com.roomarchive.server.ui.Tok

/**
 * 更新中心（新版液态玻璃 UI）。
 * 检查、版本信息、更新说明、下载进度全部走 Compose 玻璃卡片，
 * 不再使用旧版 AlertDialog / 白色 ProgressDialog。
 */
class UpdateActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Tok.setDarkMode(Tools.isDark(this))
        Tools.applyStatusBar(this)
        setContent {
            IKTheme {
                UpdateScreen(onBack = { finish() })
            }
        }
    }
}

private enum class Phase { Idle, Checking, Latest, Update, Error }

@Composable
private fun UpdateScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ik_prefs", Context.MODE_PRIVATE) }
    val myVersion = remember {
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?" } catch (_: Throwable) { "?" }
    }
    val myCode = remember {
        try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
        } catch (_: Throwable) { 0 }
    }

    var url by remember { mutableStateOf(UpdateChecker.defaultUrl(ctx)) }
    var showAdvanced by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf(Phase.Idle) }
    var result by remember { mutableStateOf<UpdateChecker.Result?>(null) }
    var errorText by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }

    fun runCheck() {
        if (phase == Phase.Checking) return
        phase = Phase.Checking
        result = null
        errorText = ""
        val target = url.trim()
        prefs.edit().putString("ota_url", target).apply()
        Thread {
            val r = UpdateChecker.check(target, myVersion)
            (ctx as? android.app.Activity)?.runOnUiThread {
                if (r.error != null) {
                    phase = Phase.Error
                    errorText = r.error ?: "网络不可用"
                } else if (r.code > myCode) {
                    result = r
                    phase = Phase.Update
                } else {
                    phase = Phase.Latest
                }
            }
        }.start()
    }

    fun startDownload(r: UpdateChecker.Result) {
        if (downloading) return
        downloading = true
        progress = 0
        Thread {
            val apk = UpdateChecker.download(
                ctx,
                UpdateChecker.effectiveApkUrl(r),
                myVersion
            ) { p ->
                if (p >= 0) (ctx as? android.app.Activity)?.runOnUiThread { progress = p }
            }
            (ctx as? android.app.Activity)?.runOnUiThread {
                downloading = false
                if (apk != null) {
                    try {
                        UpdateChecker.install(ctx, apk)
                    } catch (_: Throwable) {
                        Toast.makeText(ctx, "无法打开安装器：请在系统设置中允许安装未知应用", Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(ctx, "下载失败或安装包校验未通过，请重试", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    LaunchedEffect(Unit) { runCheck() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Tok.bgTop, Tok.bgMid, Tok.bgBottom)))
    ) {
        // 与主界面一致的环境光，玻璃卡片才有层次
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(Tok.accent.copy(alpha = if (Tok.dark) 0.26f else 0.13f), Color.Transparent),
                        radius = 980f
                    )
                )
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(Tok.accentAlt.copy(alpha = if (Tok.dark) 0.14f else 0.07f), Color.Transparent),
                        radius = 800f
                    )
                )
        )

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tok.pad)
                .padding(bottom = 28.dp)
        ) {
            // 顶栏
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Tok.glass)
                        .border(1.dp, Tok.glassEdge, CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("←", color = Tok.text, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                }
                Column(Modifier.padding(start = 13.dp).weight(1f)) {
                    Text("更新中心", color = Tok.text, fontSize = Tok.fsTitle, fontWeight = FontWeight.Bold)
                    Text("OTA · 国内加速优先", color = Tok.sub, fontSize = Tok.fsSub)
                }
                StatusChip(phase, result)
            }

            // 当前版本主卡
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Tok.rHero)
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Brush.linearGradient(listOf(Tok.accent, Tok.accentAlt))),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("IK", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.padding(start = 13.dp).weight(1f)) {
                            Text(
                                "IK工具箱",
                                color = Tok.text,
                                fontSize = Tok.fsH,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "当前版本 v$myVersion",
                                color = Tok.sub,
                                fontSize = Tok.fsSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // 版本号单独成行：大字号系统字体下也不会把标题挤成两行
                    Box(
                        Modifier
                            .clip(PillShape)
                            .background(Tok.accent.copy(alpha = 0.13f))
                            .border(1.dp, Tok.accent.copy(alpha = 0.30f), PillShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            "v$myVersion",
                            color = Tok.accentSoft,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Tok.glassEdge.copy(alpha = 0.55f))
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        when (phase) {
                            Phase.Checking -> "正在读取官网版本清单…"
                            Phase.Latest -> "已是最新版本，无需更新"
                            Phase.Update -> "发现新版本 ${result?.version ?: ""}，可直接覆盖安装"
                            Phase.Error -> "检查失败：$errorText"
                            Phase.Idle -> "准备检查更新"
                        },
                        color = if (phase == Phase.Error) Tok.danger else Tok.sub,
                        fontSize = Tok.fsBody
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 发现新版本卡片
            result?.let { r ->
                if (phase == Phase.Update) {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(Tok.rHero),
                        tint = Tok.accent.copy(alpha = 0.10f)
                    ) {
                        Column(Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "新版本",
                                    color = Tok.accentSoft,
                                    fontSize = Tok.fsSub,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.weight(1f))
                                if (r.fallback) {
                                    Text("内置镜像", color = Tok.accentSoft, fontSize = 11.sp)
                                } else if (r.source == "mirror") {
                                    Text("加速通道", color = Tok.ok, fontSize = 11.sp)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                r.version,
                                color = Tok.text,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "版本码 ${r.code} · 覆盖安装，资料不丢",
                                color = Tok.sub,
                                fontSize = Tok.fsSub
                            )
                            Spacer(Modifier.height(14.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (Tok.dark) Color(0x33000000) else Color(0x0D000000))
                                    .padding(14.dp)
                            ) {
                                Text(
                                    r.note.ifEmpty { "点击下方按钮下载并安装新版本。" },
                                    color = Tok.sub,
                                    fontSize = Tok.fsBody,
                                    lineHeight = 22.sp
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            GradientButton(
                                text = "立即更新",
                                enabled = !downloading,
                                onClick = { startDownload(r) }
                            )
                            Spacer(Modifier.height(9.dp))
                            GhostButton(text = "稍后再说") { phase = Phase.Idle; result = null }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }

            // 主操作
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Tok.rCard)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = null,
                            tint = Tok.accentSoft,
                            modifier = Modifier.size(19.dp)
                        )
                        Text(
                            "检查更新",
                            color = Tok.text,
                            fontSize = Tok.fsBody,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 9.dp).weight(1f)
                        )
                        if (phase == Phase.Checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Tok.accentSoft
                            )
                            Text(
                                "检查中",
                                color = Tok.sub,
                                fontSize = Tok.fsSub,
                                modifier = Modifier.padding(start = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    GradientButton(
                        text = if (phase == Phase.Checking) "正在检查…" else "检查最新版本",
                        enabled = phase != Phase.Checking,
                        onClick = { runCheck() }
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "从官网读取版本清单，下载完成后自动打开系统安装器。",
                        color = Tok.dim,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 高级：版本清单地址
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Tok.rCard)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showAdvanced = !showAdvanced },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "高级 · 版本清单地址",
                            color = Tok.sub,
                            fontSize = Tok.fsSub,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            if (showAdvanced) "收起" else "展开",
                            color = Tok.accentSoft,
                            fontSize = Tok.fsSub
                        )
                    }
                    if (showAdvanced) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (Tok.dark) Color(0x29000000) else Color(0x0F000000))
                                .border(1.dp, Tok.glassEdge, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 11.dp)
                        ) {
                            BasicTextField(
                                value = url,
                                onValueChange = { url = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Tok.text, fontSize = 12.sp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(
                            "默认官网；局域网自建时填 ik-update.json 地址。",
                            color = Tok.dim,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "永久免费 · 无广告 · 无收费",
                color = Tok.dim,
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }

    if (downloading) DownloadOverlay(progress)
}

@Composable
private fun StatusChip(phase: Phase, result: UpdateChecker.Result?) {
    val (label, color) = when (phase) {
        Phase.Checking -> "检查中" to Tok.sub
        Phase.Latest -> "已最新" to Tok.ok
        Phase.Update -> (result?.version ?: "可更新") to Tok.accentSoft
        Phase.Error -> "连接失败" to Tok.danger
        Phase.Idle -> "待检查" to Tok.sub
    }
    Box(
        Modifier
            .clip(PillShape)
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.35f), PillShape)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GradientButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .clip(PillShape)
            .background(Brush.horizontalGradient(listOf(Tok.accent, Tok.accentAlt)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = Tok.fsBody, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun GhostButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(PillShape)
            .background(Tok.glass)
            .border(1.dp, Tok.glassEdge, PillShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Tok.sub, fontSize = Tok.fsBody, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DownloadOverlay(progress: Int) {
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
                Text("正在下载更新", color = Tok.text, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (progress > 0) "已下载 $progress%" else "正在连接下载服务器…",
                    color = Tok.sub,
                    fontSize = Tok.fsSub
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    if (progress > 0) "$progress%" else "连接中…",
                    color = Tok.accentSoft,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0, 100) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(PillShape),
                    color = Tok.accent,
                    trackColor = Tok.glassEdge
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "下载完成后会自动打开系统安装器\n请保持页面打开，不要退出",
                    color = Tok.dim,
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
