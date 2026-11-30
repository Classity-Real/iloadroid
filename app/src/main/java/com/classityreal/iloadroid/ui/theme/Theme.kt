package com.classityreal.iloadroid.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.classityreal.iloadroid.ui.settings.AppStyle

private fun iloaderLight() = lightColorScheme(
    primary = IloaderAccentLight,
    onPrimary = Color(0xFFFFFFFF),
    secondary = IloaderSubduedGrey,
    onSecondary = Color(0xFFFFFFFF),
    background = IloaderSurfaceLight,
    onBackground = IloaderOnSurfaceLight,
    surface = IloaderSurfaceLight,
    onSurface = IloaderOnSurfaceLight,
    surfaceVariant = IloaderSurfaceContainerLight,
    onSurfaceVariant = IloaderSubduedGrey,
    outline = IloaderOutlineLight,
)

private fun iloaderDark() = darkColorScheme(
    primary = IloaderAccentDark,
    onPrimary = Color(0xFF0C1626),
    secondary = IloaderSubduedGrey,
    onSecondary = Color(0xFF000000),
    background = IloaderSurfaceDark,
    onBackground = IloaderOnSurfaceDark,
    surface = IloaderSurfaceDark,
    onSurface = IloaderOnSurfaceDark,
    surfaceVariant = IloaderSurfaceContainerDark,
    onSurfaceVariant = IloaderSubduedGrey,
    outline = IloaderOutlineDark,
)

private fun picsArtLight() = lightColorScheme(
    primary = PicsArtAccentLight,
    onPrimary = Color(0xFFFFFFFF),
    secondary = PicsArtSubdued,
    onSecondary = Color(0xFFFFFFFF),
    background = PicsArtSurfaceLight,
    onBackground = PicsArtOnSurfaceLight,
    surface = PicsArtSurfaceLight,
    onSurface = PicsArtOnSurfaceLight,
    surfaceVariant = PicsArtSurfaceContainerLight,
    onSurfaceVariant = PicsArtSubdued,
    outline = PicsArtOutlineLight,
)

private fun picsArtDark() = darkColorScheme(
    primary = PicsArtAccentDark,
    onPrimary = Color(0xFF1A1030),
    secondary = PicsArtSubdued,
    onSecondary = Color(0xFF000000),
    background = PicsArtSurfaceDark,
    onBackground = PicsArtOnSurfaceDark,
    surface = PicsArtSurfaceDark,
    onSurface = PicsArtOnSurfaceDark,
    surfaceVariant = PicsArtSurfaceContainerDark,
    onSurfaceVariant = PicsArtSubdued,
    outline = PicsArtOutlineDark,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IloadroidTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    appStyle: AppStyle = AppStyle.PICSART_UI,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        appStyle == AppStyle.ILOADER -> if (darkTheme) iloaderDark() else iloaderLight()
        else -> if (darkTheme) picsArtDark() else picsArtLight()
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.surface.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
