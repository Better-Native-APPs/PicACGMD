package app.picacgmd.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Custom color roles that Material 3 does not define (design board 01):
 * success (e.g. the 「完结」 tag, finished downloads) and warning.
 * Read them through [PicaTheme.extendedColors].
 */
@Immutable
data class PicaExtendedColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

internal val LocalPicaExtendedColors = staticCompositionLocalOf { BrandLightExtendedColors }
