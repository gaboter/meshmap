package app.meshmap.design

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.meshmap.preferences.ThemeChoice
import app.meshmap.preferences.UserSettings

private val LocalPalette = staticCompositionLocalOf { NightPalette }
private val LocalTypography = staticCompositionLocalOf<Typography> { error("Экран должен быть внутри MeshmapTheme") }

/** Тема, размер интерфейса и мой цвет, которые игрок выбрал в настройках. */
@Composable
public fun MeshmapTheme(settings: UserSettings, content: @Composable () -> Unit) {
    val night = when (settings.theme) {
        ThemeChoice.Dark -> true
        ThemeChoice.Light -> false
        ThemeChoice.System -> isSystemInDarkTheme()
    }
    val palette = remember(night, settings.color) {
        (if (night) NightPalette else DayPalette).copy(self = settings.color.color)
    }
    val density = LocalDensity.current
    val scale = settings.scale / 100f
    CompositionLocalProvider(
        LocalPalette provides palette,
        LocalTypography provides rememberTypography(),
        LocalIndication provides PressIndication(palette.pressed),
        LocalDensity provides Density(density.density * scale, density.fontScale),
        content = content,
    )
}

public object MeshmapTheme {
    public val colors: Palette
        @Composable @ReadOnlyComposable get() = LocalPalette.current
    public val type: Typography
        @Composable @ReadOnlyComposable get() = LocalTypography.current
}
