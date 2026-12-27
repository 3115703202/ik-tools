package com.roomarchive.server.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 5.6.63：长按工具弹的快捷面板。
 *
 * 工具页和收藏页共用一张，避免两处各写一套。面板只做「立刻能干的事」：
 * 打开、收藏/取消、复制名字、忘掉这条记录 —— 不用为了取消一个收藏再翻到收藏页。
 */
@Composable
fun ToolQuickSheet(
    tool: ToolItem,
    fav: Boolean,
    total: Long,
    month: Int,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onToggleFav: () -> Unit,
    onForget: () -> Unit,
    // 只有首页 2×2 会传这两项；传 null 表示不显示「固定到首页」
    pinned: Boolean? = null,
    onTogglePin: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    // enName() 是 @Composable，先取出来，回调里才能直接用
    val name = tool.enName()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize()) {
            // 点空白处收起
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (Tok.dark) 0.55f else 0.32f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(Tok.pad)
            ) {
                GlassCard(
                    shape = RoundedCornerShape(Tok.rSheet),
                    fluid = false,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ToolIconBlock(tool, 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    name,
                                    fontSize = Tok.fsH,
                                    fontWeight = FontWeight.Bold,
                                    color = Tok.text
                                )
                                val grp = tr(tool.group).ifBlank { tr("其他") }
                                Text(
                                    when {
                                        month > 0 -> "$grp · " + trf("本月 {n} 次", month)
                                        total > 0 -> "$grp · " + trf("累计 {n} 次", total.toInt())
                                        else -> "$grp · " + tr("还没用过")
                                    },
                                    fontSize = Tok.fsSub,
                                    color = Tok.dim,
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        SheetAction(
                            label = tr("打开"),
                            accent = true,
                            onClick = {
                                onDismiss()
                                onOpen()
                            }
                        )
                        SheetAction(
                            label = if (fav) tr("取消收藏") else tr("收藏"),
                            icon = Icons.Filled.Star,
                            iconTint = if (fav) Tok.warn else Tok.dim,
                            onClick = {
                                onToggleFav()
                                onDismiss()
                            }
                        )
                        SheetAction(
                            label = tr("复制名称"),
                            onClick = {
                                clip.setText(AnnotatedString(name))
                                Toast.makeText(ctx, tr(ctx, "已复制名称"), Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                        )
                        if (pinned != null && onTogglePin != null) {
                            SheetAction(
                                label = if (pinned) tr("从首页移除") else tr("固定到首页"),
                                onClick = {
                                    onTogglePin()
                                    onDismiss()
                                }
                            )
                        }
                        if (total > 0) {
                            SheetAction(
                                label = tr("忘掉这条记录"),
                                danger = true,
                                onClick = {
                                    onForget()
                                    onDismiss()
                                }
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        SheetAction(label = tr("取消"), dim = true, onClick = onDismiss, divider = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetAction(
    label: String,
    accent: Boolean = false,
    danger: Boolean = false,
    dim: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    iconTint: Color = Tok.dim,
    divider: Boolean = true,
    onClick: () -> Unit
) {
    if (divider) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Tok.glassEdge.copy(alpha = 0.5f))
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Tok.rTile))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(
            label,
            fontSize = Tok.fsBody,
            fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                accent -> Tok.accentSoft
                danger -> Tok.danger
                dim -> Tok.dim
                else -> Tok.text
            },
            modifier = Modifier.weight(1f)
        )
        Icon(
            Icons.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Tok.dim.copy(alpha = 0.6f),
            modifier = Modifier.size(16.dp)
        )
    }
}
