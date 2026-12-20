package com.roomarchive.server.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * IK 工具箱 · Compose 设计令牌（深色蓝调液态玻璃 / 浅色雾蓝玻璃）
 * 所有页面只用这里的颜色 / 圆角 / 字号。主题由 MainActivity 在 setContent 前注入。
 */
object Tok {
    /** 当前主题。MainActivity 在 onCreate 里按 Tools.isDark 注入。 */
    var dark by mutableStateOf(true)
        private set

    fun setDarkMode(value: Boolean) {
        if (dark != value) dark = value
    }

    // 背景（深色夜晚 / 浅色雾蓝）
    // v5.5.103：浅色底不再接近纯白，否则玻璃卡叠上去只能变成一块灰白，看不出通透。
    val bgTop: Color get() = if (dark) Color(0xFF0B1222) else Color(0xFFD5E4F8)
    val bgMid: Color get() = if (dark) Color(0xFF070B14) else Color(0xFFE6F0FC)
    val bgBottom: Color get() = if (dark) Color(0xFF04050A) else Color(0xFFF6FAFF)

    // 玻璃 / 卡片
    val glass: Color get() = if (dark) Color(0x1FFFFFFF) else Color(0x1F2F6BFF)
    val glassHi: Color get() = if (dark) Color(0x33FFFFFF) else Color(0x33FFFFFF)
    val glassEdge: Color get() = if (dark) Color(0x33FFFFFF) else Color(0x2E2F6BFF)
    val card: Color get() = if (dark) Color(0xFF12161F) else Color(0xFFFFFFFF)
    val cardHi: Color get() = if (dark) Color(0xFF1A2030) else Color(0xFFFFFFFF)
    val navBar: Color get() = if (dark) Color(0xFF0A0D14) else Color(0xFFFDFEFF)
    val navBar2: Color get() = if (dark) Color(0xFF06080F) else Color(0xFFEAF1FB)
    val scrim: Color get() = if (dark) Color(0xCC05070C) else Color(0xB3FFFFFF)

    // 主色：蓝，辅助：蓝紫（只用于渐变高光，不做大面积紫底）
    val accent = Color(0xFF2F6BFF)
    val accentDeep = Color(0xFF1B49C4)
    val accentSoft: Color get() = if (dark) Color(0xFF6B8BFF) else Color(0xFF2F5BD0)
    val accentAlt = Color(0xFF7C5CFF)

    // 文字
    val text: Color get() = if (dark) Color(0xFFF3F7FF) else Color(0xFF0B1526)
    val sub: Color get() = if (dark) Color(0xFF9AA8C0) else Color(0xFF5A6980)
    val dim: Color get() = if (dark) Color(0xFF66748C) else Color(0xFF8492A7)

    // 系统色
    val ok = Color(0xFF34D399)
    val warn: Color get() = if (dark) Color(0xFFFBBF24) else Color(0xFFB77900)
    val danger: Color get() = if (dark) Color(0xFFF87171) else Color(0xFFD92D20)

    // 圆角
    val rHero = 20.dp
    val rCard = 18.dp
    val rPill = 26.dp
    val rSheet = 24.dp
    val rTile = 14.dp

    // 尺寸
    val pad = 16.dp
    val gap = 12.dp
    val navH = 76.dp
    val heroH = 188.dp
    val touchMin = 48.dp

    // 字号
    val fsTitle = 21.sp
    val fsH = 18.sp
    val fsBody = 15.sp
    val fsSub = 12.sp
    val fsNav = 11.sp
}

@Composable
fun IKTheme(content: @Composable () -> Unit) {
    val scheme = if (Tok.dark) {
        darkColorScheme(
            primary = Tok.accent,
            onPrimary = Color.White,
            secondary = Tok.accentSoft,
            background = Tok.bgBottom,
            onBackground = Tok.text,
            surface = Tok.card,
            onSurface = Tok.text,
            surfaceVariant = Tok.cardHi,
            onSurfaceVariant = Tok.sub,
            error = Tok.danger
        )
    } else {
        lightColorScheme(
            primary = Tok.accent,
            onPrimary = Color.White,
            secondary = Tok.accentSoft,
            background = Tok.bgBottom,
            onBackground = Tok.text,
            surface = Tok.card,
            onSurface = Tok.text,
            surfaceVariant = Tok.cardHi,
            onSurfaceVariant = Tok.sub,
            error = Tok.danger
        )
    }
    val typo = Typography(
        headlineSmall = TextStyle(fontSize = Tok.fsTitle, fontWeight = FontWeight.Bold, color = Tok.text),
        titleMedium = TextStyle(fontSize = Tok.fsH, fontWeight = FontWeight.SemiBold, color = Tok.text),
        bodyMedium = TextStyle(fontSize = Tok.fsBody, fontWeight = FontWeight.Normal, color = Tok.text),
        bodySmall = TextStyle(fontSize = Tok.fsSub, fontWeight = FontWeight.Normal, color = Tok.sub),
        labelSmall = TextStyle(fontSize = Tok.fsNav, fontWeight = FontWeight.Medium, color = Tok.sub)
    )
    MaterialTheme(colorScheme = scheme, typography = typo, content = content)
}

/** 卡片统一圆角形状 */
val CardShape = RoundedCornerShape(Tok.rCard)
val HeroShape = RoundedCornerShape(Tok.rHero)
val PillShape = RoundedCornerShape(Tok.rPill)
