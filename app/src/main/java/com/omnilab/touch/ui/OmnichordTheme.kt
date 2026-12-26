package com.omnilab.touch.ui

/**
 * Zero-allocation visual theme palettes for OMNI-TOUCH MkII:
 * 0 = DARK STUDIO (modern bronze/obsidian + cyan OLED)
 * 1 = OM-84 VINTAGE (classic 1984 Suzuki Omnichord warm cream chassis + retro amber/teal)
 * 2 = STAGE CONTRAST (pure OLED black + ultra-high-contrast neon borders for dark stages)
 */
data class OmnichordTheme(
    val id: Int,
    val label: String,
    val chassisBg: Int,
    val panelBg: Int,
    val matrixBg: Int,
    val strumHousingBg: Int,
    val borderColor: Int,
    val oledBg: Int,
    val oledTextPrimary: Int,
    val oledTextSecondary: Int,
    val btnInactiveBg: Int,
    val btnInactiveBorder: Int,
    val btnInactiveText: Int,
    val btnActiveText: Int,
    val matrixRowBgs: IntArray,
    val matrixCellText: Int,
    val strumPlateBg: Int,
    val strumTraceIdle: Int,
    val strumTraceActive: Int,
    val strumTextIdle: Int,
    val strumHeaderText: Int,
    val drawerCardBg: Int,
    val sliderTrackBg: Int
) {
    companion object {
        val DARK_STUDIO = OmnichordTheme(
            id = 0,
            label = "DARK STUDIO",
            chassisBg = 0xFF12100E.toInt(),
            panelBg = 0xFF1D1A17.toInt(),
            matrixBg = 0xFF1A1714.toInt(),
            strumHousingBg = 0xFF241F1B.toInt(),
            borderColor = 0xFF3A332C.toInt(),
            oledBg = 0xFF071A16.toInt(),
            oledTextPrimary = 0xFF48F5C8.toInt(),
            oledTextSecondary = 0xFFA2F5DF.toInt(),
            btnInactiveBg = 0xFF2B2622.toInt(),
            btnInactiveBorder = 0xFF473F38.toInt(),
            btnInactiveText = 0xFFEAE2D6.toInt(),
            btnActiveText = 0xFF12100E.toInt(),
            matrixRowBgs = intArrayOf(
                0xFF2D231E.toInt(),
                0xFF2B261C.toInt(),
                0xFF1D2927.toInt(),
                0xFF1E242E.toInt()
            ),
            matrixCellText = 0xFFF2ECE1.toInt(),
            strumPlateBg = 0xFFE8DEC8.toInt(),
            strumTraceIdle = 0xFFC29641.toInt(),
            strumTraceActive = 0xFF0A332A.toInt(),
            strumTextIdle = 0xFF3E3325.toInt(),
            strumHeaderText = 0xFFD9C7A3.toInt(),
            drawerCardBg = 0xFF221E1A.toInt(),
            sliderTrackBg = 0xFF161311.toInt()
        )

        val OM84_VINTAGE = OmnichordTheme(
            id = 1,
            label = "OM-84 VINTAGE",
            chassisBg = 0xFFD8CEBC.toInt(),
            panelBg = 0xFFE7DEC9.toInt(),
            matrixBg = 0xFFCFC3AE.toInt(),
            strumHousingBg = 0xFF3E362E.toInt(),
            borderColor = 0xFF8C7E6A.toInt(),
            oledBg = 0xFF15291E.toInt(),
            oledTextPrimary = 0xFF7CF2B8.toInt(),
            oledTextSecondary = 0xFFC5F7DD.toInt(),
            btnInactiveBg = 0xFFF4EDE0.toInt(),
            btnInactiveBorder = 0xFF9C8D78.toInt(),
            btnInactiveText = 0xFF2E261E.toInt(),
            btnActiveText = 0xFF14110E.toInt(),
            matrixRowBgs = intArrayOf(
                0xFFF5EAE1.toInt(),
                0xFFF4EFE0.toInt(),
                0xFFE3F0EC.toInt(),
                0xFFE5ECF5.toInt()
            ),
            matrixCellText = 0xFF261F18.toInt(),
            strumPlateBg = 0xFFF0E6CF.toInt(),
            strumTraceIdle = 0xFFB8862D.toInt(),
            strumTraceActive = 0xFF0A332A.toInt(),
            strumTextIdle = 0xFF3A2F22.toInt(),
            strumHeaderText = 0xFFF2E5C6.toInt(),
            drawerCardBg = 0xFF2A241E.toInt(),
            sliderTrackBg = 0xFF1B1713.toInt()
        )

        val STAGE_CONTRAST = OmnichordTheme(
            id = 2,
            label = "STAGE CONTRAST",
            chassisBg = 0xFF000000.toInt(),
            panelBg = 0xFF0A0C10.toInt(),
            matrixBg = 0xFF050608.toInt(),
            strumHousingBg = 0xFF0D1017.toInt(),
            borderColor = 0xFF4A5568.toInt(),
            oledBg = 0xFF001410.toInt(),
            oledTextPrimary = 0xFF00FFC8.toInt(),
            oledTextSecondary = 0xFFFFFFFF.toInt(),
            btnInactiveBg = 0xFF141820.toInt(),
            btnInactiveBorder = 0xFF60708A.toInt(),
            btnInactiveText = 0xFFFFFFFF.toInt(),
            btnActiveText = 0xFF000000.toInt(),
            matrixRowBgs = intArrayOf(
                0xFF24130D.toInt(),
                0xFF211C0A.toInt(),
                0xFF0A211D.toInt(),
                0xFF0D192B.toInt()
            ),
            matrixCellText = 0xFFFFFFFF.toInt(),
            strumPlateBg = 0xFF1C212B.toInt(),
            strumTraceIdle = 0xFFFFB703.toInt(),
            strumTraceActive = 0xFF00FFC8.toInt(),
            strumTextIdle = 0xFFFFFFFF.toInt(),
            strumHeaderText = 0xFF00FFC8.toInt(),
            drawerCardBg = 0xFF0B0D12.toInt(),
            sliderTrackBg = 0xFF000000.toInt()
        )

        val ALL = arrayOf(DARK_STUDIO, OM84_VINTAGE, STAGE_CONTRAST)

        fun byIndex(index: Int): OmnichordTheme = ALL[index.coerceIn(0, ALL.lastIndex)]
    }
}
