package net.thunderbird.mailguard

/**
 * UI design tokens for the reader / list refresh (item "界面优化").
 * The Android UI layer maps these values into Compose `ColorScheme`, `Shapes` and `Typography`.
 */
object DesignTokens {
    data class Palette(
        val primary: Long,
        val onPrimary: Long,
        val secondaryContainer: Long,
        val background: Long,
        val surface: Long,
        val surfaceVariant: Long,
        val onSurface: Long,
        val onSurfaceVariant: Long,
        val outline: Long,
        val error: Long,
        val success: Long,
        val warning: Long,
    )

    val LightPalette = Palette(
        primary = 0xFF1B5E9EL,
        onPrimary = 0xFFFFFFFFL,
        secondaryContainer = 0xFFD6E7FFL,
        background = 0xFFF7F9FCL,
        surface = 0xFFFFFFFFL,
        surfaceVariant = 0xFFEDF1F7L,
        onSurface = 0xFF15181EL,
        onSurfaceVariant = 0xFF475063L,
        outline = 0xFFD3DAE6L,
        error = 0xFFB3261EL,
        success = 0xFF1E7D3AL,
        warning = 0xFFB26A00L,
    )

    val DarkPalette = Palette(
        primary = 0xFF8FC2FFL,
        onPrimary = 0xFF00335CL,
        secondaryContainer = 0xFF1E3A5FL,
        background = 0xFF0F1218L,
        surface = 0xFF161A22L,
        surfaceVariant = 0xFF202634L,
        onSurface = 0xFFE6E9F0L,
        onSurfaceVariant = 0xFFB6BECEEL,
        outline = 0xFF343C4DL,
        error = 0xFFFF8A80L,
        success = 0xFF7BD99BL,
        warning = 0xFFFFC46BL,
    )

    data class Spacing(
        val xs: Int = 4,
        val sm: Int = 8,
        val md: Int = 12,
        val lg: Int = 16,
        val xl: Int = 24,
    )

    data class Shapes(
        val cardCornerDp: Int = 16,
        val chipCornerDp: Int = 10,
        val sheetCornerDp: Int = 24,
    )

    val spacing = Spacing()
    val shapes = Shapes()
}