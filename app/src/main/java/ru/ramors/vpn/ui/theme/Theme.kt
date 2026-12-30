package ru.ramors.vpn.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Natural Titanium + Graphite palette matching RAMORS VPN desktop
object RamorsColors {
    val Bg = Color(0xFF0E0E10)
    val Sidebar = Color(0xFF131316)
    val Surface = Color(0xFF17171A)
    val Surface2 = Color(0x0BD6CEC3)
    val SurfaceHover = Color(0x16D6CEC3)
    val Border = Color(0x1AD6CEC3)
    val BorderStrong = Color(0x33D6CEC3)
    val Text = Color(0xFFF2EFEA)
    val TextSoft = Color(0xFFCAC4BB)
    val Muted = Color(0xFF8E8A84)
    val Titanium = Color(0xFFC6BCB0)
    val TitaniumHi = Color(0xFFE2DAD0)
    val TitaniumLo = Color(0xFF8F877C)
    val InkOnTi = Color(0xFF121214)
    val Ok = Color(0xFF34B371)
    val OkSoft = Color(0x2434B371)
    val Warn = Color(0xFFD6A03C)
    val WarnSoft = Color(0x24D6A03C)
    val Danger = Color(0xFFDC5A5A)
    val DangerSoft = Color(0x24DC5A5A)
    val InputBg = Color(0xFF101013)
    val TermBg = Color(0xFF0A0A0C)
}

private val DarkPalette = darkColorScheme(
    primary = RamorsColors.Titanium,
    onPrimary = RamorsColors.InkOnTi,
    primaryContainer = Color(0xFF262529),
    onPrimaryContainer = RamorsColors.TitaniumHi,
    secondary = RamorsColors.TitaniumLo,
    onSecondary = RamorsColors.InkOnTi,
    background = RamorsColors.Bg,
    onBackground = RamorsColors.Text,
    surface = RamorsColors.Surface,
    onSurface = RamorsColors.Text,
    surfaceVariant = Color(0xFF1E1E22),
    onSurfaceVariant = RamorsColors.TextSoft,
    outline = RamorsColors.BorderStrong,
    outlineVariant = RamorsColors.Border,
    error = RamorsColors.Danger,
    onError = Color.White,
)

private val LightPalette = lightColorScheme(
    primary = Color(0xFF1C1B19),
    onPrimary = Color(0xFFF4F3F0),
    background = Color(0xFFF4F3F0),
    onBackground = Color(0xFF1C1B19),
    surface = Color(0xFFFFFFFD),
    onSurface = Color(0xFF1C1B19),
    surfaceVariant = Color(0xFFECEAE5),
    onSurfaceVariant = Color(0xFF47443F),
    outline = Color(0x2E1C1B19),
    outlineVariant = Color(0x1A1C1B19),
    error = Color(0xFFC43E3E),
    onError = Color.White,
)

@Composable
fun RamorsVpnTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkPalette else LightPalette,
        typography = Typography(),
        content = content,
    )
}
