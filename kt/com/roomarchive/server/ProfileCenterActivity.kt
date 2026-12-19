package com.roomarchive.server

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.roomarchive.server.ui.CardShape
import com.roomarchive.server.ui.GlassCard
import com.roomarchive.server.ui.IKTheme
import com.roomarchive.server.ui.Tok
import com.roomarchive.server.ui.ToolRepo
import java.io.File
import com.roomarchive.server.ui.tr
import com.roomarchive.server.ui.trf

/**
 * 新版个人中心（Compose）。
 * 只保留资料 / 反馈 / 壁纸 / 插件 / 缓存 / 赞赏；关于、更新、主题、自检统一在「我的」页。
 * 不再绘制旧版四栏底部导航，返回统一走顶栏，避免和主壳五栏导航冲突。
 */
class ProfileCenterActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Tok.setDarkMode(Tools.isDark(this))
        Tools.applyStatusBar(this)
        setContent {
            IKTheme {
                ProfileCenterScreen(onBack = { finish() })
            }
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
        overridePendingTransition(R.anim.ui_back_in, R.anim.ui_back_out)
    }
}

private enum class ProfileDialog { NICK, FEEDBACK, DONATE, PLUGINS }

@Composable
private fun ProfileCenterScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val sp = remember { ctx.getSharedPreferences("ik_tools", Context.MODE_PRIVATE) }
    var nick by remember { mutableStateOf(sp.getString("nick", tr(ctx, "IK 用户")) ?: tr(ctx, "IK 用户")) }
    var dialog by remember { mutableStateOf<ProfileDialog?>(null) }
    var cacheSize by remember { mutableStateOf(dirSize(ctx.cacheDir)) }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Tok.bgTop, Tok.bgMid, Tok.bgBottom)
                    )
                )
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(Tok.accent.copy(alpha = if (Tok.dark) 0.26f else 0.12f), Color.Transparent),
                        radius = 900f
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
                .padding(bottom = 20.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassCard(
                    shape = RoundedCornerShape(14.dp),
                    onClick = onBack,
                    modifier = Modifier.size(40.dp),
                    padding = PaddingValues(0.dp)
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("‹", color = Tok.text, fontSize = 30.sp, fontWeight = FontWeight.Light)
                    }
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text(tr("个人中心"), color = Tok.text, fontSize = Tok.fsTitle, fontWeight = FontWeight.Bold)
                    Text(tr("资料 · 反馈 · 壁纸 · 插件"), color = Tok.sub, fontSize = Tok.fsSub)
                }
            }

            // 头像 + 昵称，点击直接改资料
            GlassCard(
                shape = CardShape,
                onClick = { dialog = ProfileDialog.NICK },
                modifier = Modifier.fillMaxWidth(),
                padding = PaddingValues(18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(17.dp))
                            .background(Brush.linearGradient(listOf(Tok.accent, Tok.accentAlt))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            nick.take(1).ifBlank { "I" },
                            color = Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(nick, color = Tok.text, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
                        Text(tr("点击修改昵称"), color = Tok.sub, fontSize = Tok.fsSub)
                    }
                    Text(tr("编辑"), color = Tok.accentSoft, fontSize = Tok.fsSub)
                }
            }

            Spacer(Modifier.height(4.dp))

            ProfileRow(tr("资"), tr("个人资料"), tr("昵称：$nick")) { dialog = ProfileDialog.NICK }
            ProfileRow(tr("反"), tr("意见反馈"), tr("保存到「我的文件 / 反馈」")) { dialog = ProfileDialog.FEEDBACK }
            ProfileRow(tr("壁"), tr("壁纸随心换"), tr("默认 / 自定义 / 图片 3D")) {
                try {
                    ctx.startActivity(Intent(ctx, WallpaperActivity::class.java))
                } catch (_: Throwable) {
                    Toast.makeText(ctx, tr(ctx, "壁纸页打开失败"), Toast.LENGTH_SHORT).show()
                }
            }
            ProfileRow(tr("插"), tr("插件管理"), tr("已内置 ${ToolRepo.all.size} 个功能模块")) {
                dialog = ProfileDialog.PLUGINS
            }
            ProfileRow(tr("缓"), tr("清除缓存"), tr("当前 ${fmt(cacheSize)}，点击释放空间")) {
                Thread {
                    val before = dirSize(ctx.cacheDir)
                    deleteDir(ctx.cacheDir)
                    cacheSize = dirSize(ctx.cacheDir)
                    (ctx as? android.app.Activity)?.runOnUiThread {
                        Toast.makeText(ctx, trf(ctx, "已清理 {n} 缓存", fmt(before)), Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
            ProfileRow(tr("赏"), tr("赞赏我们"), tr("永久免费 · 无广告 · 无收费")) {
                dialog = ProfileDialog.DONATE
            }

            Text(tr("关于与更新、深色主题、本机自检统一在「我的」页，个人中心不再重复。"),
                color = Tok.dim,
                fontSize = Tok.fsSub,
                modifier = Modifier.padding(top = 16.dp, start = 4.dp, end = 4.dp)
            )
        }
    }

    when (dialog) {
        ProfileDialog.NICK -> InputDialog(
            title = tr("个人资料"),
            hint = tr("输入昵称"),
            initial = nick,
            confirm = tr("保存"),
            onDismiss = { dialog = null },
            onConfirm = { value ->
                val n = value.trim().ifEmpty { tr(ctx, "IK 用户") }
                sp.edit().putString("nick", n).apply()
                nick = n
                dialog = null
                Toast.makeText(ctx, tr(ctx, "昵称已保存"), Toast.LENGTH_SHORT).show()
            }
        )

        ProfileDialog.FEEDBACK -> InputDialog(
            title = tr("意见反馈"),
            hint = tr("写下你的建议或遇到的问题…"),
            initial = "",
            confirm = tr("保存到我的文件"),
            singleLine = false,
            onDismiss = { dialog = null },
            onConfirm = { value ->
                val txt = value.trim()
                if (txt.isEmpty()) {
                    Toast.makeText(ctx, tr(ctx, "内容不能为空"), Toast.LENGTH_SHORT).show()
                } else {
                    dialog = null
                    Thread {
                        val message = try {
                            val dir = File(FileStore.outDir(ctx), tr(ctx, "反馈"))
                            dir.mkdirs()
                            val f = File(dir, "feedback_" + System.currentTimeMillis() + ".txt")
                            f.writeText(txt, Charsets.UTF_8)
                            tr(ctx, "已保存到「我的文件 / 反馈」")
                        } catch (e: Throwable) {
                            trf(ctx, "保存失败：{n}", e.message)
                        }
                        (ctx as? android.app.Activity)?.runOnUiThread {
                            Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
                        }
                    }.start()
                }
            }
        )

        ProfileDialog.PLUGINS -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(tr("插件管理")) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(trf("已内置 {n} 个功能模块，全部免费、离线可用。\n", ToolRepo.all.size),
                        color = Tok.text,
                        fontSize = Tok.fsBody
                    )
                    ToolRepo.all.forEach { t ->
                        Text("· ${t.name}", color = Tok.sub, fontSize = Tok.fsSub, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { dialog = null }) { Text(tr("知道了")) }
            }
        )

        ProfileDialog.DONATE -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(tr("赞赏我们")) },
            text = {
                Text(tr("感谢你的喜欢！\n\nIK工具箱坚持永久免费、无广告、无收费。\n\n支持我们的最好方式：\n· 把软件分享给需要的朋友\n· 通过「意见反馈」告诉我们使用体验\n· 在应用商店给个好评\n\n如遇到收费卡密均为诈骗，请勿相信！"),
                    color = Tok.text,
                    fontSize = Tok.fsBody
                )
            },
            confirmButton = {
                TextButton(onClick = { dialog = null }) { Text(tr("知道了")) }
            }
        )

        null -> Unit
    }
}

@Composable
private fun ProfileRow(mark: String, title: String, sub: String, onClick: () -> Unit) {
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
                    .clip(RoundedCornerShape(12.dp))
                    .background(Tok.glass),
                contentAlignment = Alignment.Center
            ) {
                Text(mark, color = Tok.accentSoft, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, color = Tok.text, fontSize = Tok.fsBody, fontWeight = FontWeight.SemiBold)
                Text(sub, color = Tok.sub, fontSize = Tok.fsSub, maxLines = 1)
            }
            Text("›", color = Tok.dim, fontSize = 22.sp)
        }
    }
}

@Composable
private fun InputDialog(
    title: String,
    hint: String,
    initial: String,
    confirm: String,
    singleLine: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Tok.rSheet))
                .background(Tok.card.copy(alpha = 0.94f))
                .padding(20.dp)
        ) {
            Text(title, color = Tok.text, fontSize = Tok.fsH, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text(hint) },
                singleLine = singleLine,
                minLines = if (singleLine) 1 else 4,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(tr("取消")) }
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { onConfirm(value) }) { Text(confirm) }
            }
        }
    }
}

private fun dirSize(dir: File): Long {
    var size = 0L
    val files = dir.listFiles() ?: return 0L
    for (f in files) {
        size += if (f.isDirectory) dirSize(f) else f.length()
    }
    return size
}

private fun deleteDir(dir: File) {
    val files = dir.listFiles() ?: return
    for (f in files) {
        if (f.isDirectory) deleteDir(f) else f.delete()
    }
}

private fun fmt(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / 1024f / 1024f)
    bytes >= 1024 -> String.format("%.1f KB", bytes / 1024f)
    else -> "$bytes B"
}
