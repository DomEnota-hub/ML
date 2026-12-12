package com.domenota.medialoader.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Settings accents belong to actions, not to the global purple theme.
 * All seven top-level groups have distinct container pairs (former violet accents share the approved gold) in both
 * day and night mode. Brand icons keep their own identity.
 */
data class SettingsIconSwatch(val foreground: Color, val container: Color)

/** Semantics are stable while the material theme determines the actual palette. */
enum class SettingIconTone {
    ACCOUNTS, DOWNLOAD, BULK, VK_COMMUNITY, EQUALIZER, MUSIC_SETTINGS, APPEARANCE,
    PURPLE, BLUE, AMBER, GREEN, RED, NEUTRAL, FOLDER, NOTIFICATIONS, INSTAGRAM,
    CLOSE_PICKER, MUSIC, RECOGNITION, RENAME, THEME, PLAYER,
    TRASH, CLEAR_HISTORY, YTDLP, ABOUT, DIAGNOSTICS, LOG, INSTAGRAM_MODE,
    BACKUP_AUTH, DOWNLOAD_FOLDER, QUALITY, VIDEO_THUMBNAIL, BUILTIN_PLAYER,
    FILE_ACCESS, MEDIA_MANAGEMENT, ADVANCED_LOG, AI_MODELS, SHORTCUTS, SHORTCUT_STYLE, SHORTCUT_GALLERY, SHORTCUT_MUSIC, HIDE_EXTENSIONS, DRAWER, PERFORMANCE, RECOVERY_LAB, SOURCE_PROFILES, NETWORK, LYRICS_ALIGNMENT;

    fun swatch(dark: Boolean): SettingsIconSwatch = when (this) {
        ACCOUNTS, PURPLE ->
            if (dark) SettingsIconSwatch(AppGold, Color(0xFF403111))
            else SettingsIconSwatch(Color(0xFF6F36BB), Color(0xFFEEE2FF))
        DOWNLOAD, BLUE ->
            if (dark) SettingsIconSwatch(Color(0xFF59B6FF), Color(0xFF173650))
            else SettingsIconSwatch(Color(0xFF145FB5), Color(0xFFDFEFFD))
        BULK ->
            if (dark) SettingsIconSwatch(Color(0xFFFFAC79), Color(0xFF422B24))
            else SettingsIconSwatch(Color(0xFFAD4E22), Color(0xFFFFE8DA))
        VK_COMMUNITY ->
            if (dark) SettingsIconSwatch(Color(0xFF44D6D0), Color(0xFF163F40))
            else SettingsIconSwatch(Color(0xFF086F75), Color(0xFFD8F5F1))
        GREEN ->
            if (dark) SettingsIconSwatch(Color(0xFF66D99B), Color(0xFF173E30))
            else SettingsIconSwatch(Color(0xFF177546), Color(0xFFE0F5E8))
        MUSIC_SETTINGS ->
            if (dark) SettingsIconSwatch(Color(0xFFF197D5), Color(0xFF42243B))
            else SettingsIconSwatch(Color(0xFF9D2B76), Color(0xFFFDE6F4))
        APPEARANCE ->
            if (dark) SettingsIconSwatch(Color(0xFF91ACFF), Color(0xFF263557))
            else SettingsIconSwatch(Color(0xFF345BB3), Color(0xFFE4EBFF))
        INSTAGRAM ->
            if (dark) SettingsIconSwatch(Color(0xFFFFA2BD), Color(0xFF452631))
            else SettingsIconSwatch(Color(0xFFAB305F), Color(0xFFFDE2EF))
        RECOGNITION ->
            if (dark) SettingsIconSwatch(Color(0xFF69D7DF), Color(0xFF174149))
            else SettingsIconSwatch(Color(0xFF006E78), Color(0xFFDDF6F7))
        CLOSE_PICKER ->
            if (dark) SettingsIconSwatch(Color(0xFFA9B9FF), Color(0xFF292D4C))
            else SettingsIconSwatch(Color(0xFF4C56A3), Color(0xFFE9ECFF))
        RED ->
            if (dark) SettingsIconSwatch(Color(0xFFFF8791), Color(0xFF48252D))
            else SettingsIconSwatch(Color(0xFFB43149), Color(0xFFFFE4E9))
        FOLDER ->
            if (dark) SettingsIconSwatch(Color(0xFF43DDD3), Color(0xFF174440))
            else SettingsIconSwatch(Color(0xFF087B77), Color(0xFFDCF7F2))
        PLAYER ->
            if (dark) SettingsIconSwatch(AppGold, Color(0xFF3C321B))
            else SettingsIconSwatch(Color(0xFF6C48B6), Color(0xFFEEE8FF))
        AI_MODELS ->
            if (dark) SettingsIconSwatch(Color(0xFFFFD16B), Color(0xFF46371E))
            else SettingsIconSwatch(Color(0xFF92651E), Color(0xFFFFF1D6))
        YTDLP ->
            if (dark) SettingsIconSwatch(Color(0xFF8CB9F6), Color(0xFF213851))
            else SettingsIconSwatch(Color(0xFF38659E), Color(0xFFE2ECFA))
        EQUALIZER ->
            if (dark) SettingsIconSwatch(Color(0xFF74E1BB), Color(0xFF194438))
            else SettingsIconSwatch(Color(0xFF087257), Color(0xFFDCF7EB))
        RENAME ->
            if (dark) SettingsIconSwatch(Color(0xFFB7DB6A), Color(0xFF354324))
            else SettingsIconSwatch(Color(0xFF43660D), Color(0xFFEDF7D9))
        NOTIFICATIONS ->
            if (dark) SettingsIconSwatch(Color(0xFFF5E285), Color(0xFF454023))
            else SettingsIconSwatch(Color(0xFF82610B), Color(0xFFFFF7D5))
        DIAGNOSTICS ->
            if (dark) SettingsIconSwatch(Color(0xFFFF8791), Color(0xFF48252D))
            else SettingsIconSwatch(Color(0xFFB43149), Color(0xFFFFE4E9))
        LOG ->
            if (dark) SettingsIconSwatch(Color(0xFFE5C49B), Color(0xFF45392B))
            else SettingsIconSwatch(Color(0xFF815C2E), Color(0xFFF8EEDF))
        INSTAGRAM_MODE ->
            if (dark) SettingsIconSwatch(Color(0xFFC6D38C), Color(0xFF394127))
            else SettingsIconSwatch(Color(0xFF5C6B2E), Color(0xFFF0F4DD))
        MUSIC ->
            if (dark) SettingsIconSwatch(Color(0xFFFFC08A), Color(0xFF432C1C))
            else SettingsIconSwatch(Color(0xFF925118), Color(0xFFFFF0D9))
        TRASH ->
            if (dark) SettingsIconSwatch(Color(0xFFFF8D9A), Color(0xFF4A2833))
            else SettingsIconSwatch(Color(0xFFB13D54), Color(0xFFFFE3E8))
        CLEAR_HISTORY ->
            if (dark) SettingsIconSwatch(Color(0xFFCEB8E0), Color(0xFF393043))
            else SettingsIconSwatch(Color(0xFF76528F), Color(0xFFF2EAF8))
        AMBER ->
            if (dark) SettingsIconSwatch(Color(0xFFFFC46C), Color(0xFF48331A))
            else SettingsIconSwatch(Color(0xFF946018), Color(0xFFFFF1D4))
        THEME ->
            if (dark) SettingsIconSwatch(Color(0xFFF2D5A5), Color(0xFF423828))
            else SettingsIconSwatch(Color(0xFF89612D), Color(0xFFFCF0DC))
        BACKUP_AUTH ->
            if (dark) SettingsIconSwatch(Color(0xFFFFD58C), Color(0xFF493321))
            else SettingsIconSwatch(Color(0xFF86550D), Color(0xFFFFF0CE))
        DOWNLOAD_FOLDER ->
            if (dark) SettingsIconSwatch(Color(0xFF54D6C2), Color(0xFF173F3A))
            else SettingsIconSwatch(Color(0xFF006F61), Color(0xFFDBF7EE))
        QUALITY ->
            if (dark) SettingsIconSwatch(Color(0xFF9ACBE8), Color(0xFF283E4B))
            else SettingsIconSwatch(Color(0xFF37677F), Color(0xFFE3F1F8))
        HIDE_EXTENSIONS ->
            if (dark) SettingsIconSwatch(Color(0xFFC1A6BC), Color(0xFF40313D))
            else SettingsIconSwatch(Color(0xFF805775), Color(0xFFF6E9F2))
        VIDEO_THUMBNAIL ->
            if (dark) SettingsIconSwatch(Color(0xFFFF9CBB), Color(0xFF462633))
            else SettingsIconSwatch(Color(0xFFA42B5B), Color(0xFFFFE1ED))
        BUILTIN_PLAYER ->
            if (dark) SettingsIconSwatch(Color(0xFF94C2FF), Color(0xFF263B4F))
            else SettingsIconSwatch(Color(0xFF275F9B), Color(0xFFE1EEFF))
        FILE_ACCESS ->
            if (dark) SettingsIconSwatch(Color(0xFF50E0AD), Color(0xFF19473B))
            else SettingsIconSwatch(Color(0xFF117451), Color(0xFFE2F7EC))
        MEDIA_MANAGEMENT ->
            if (dark) SettingsIconSwatch(Color(0xFFB8D997), Color(0xFF32452B))
            else SettingsIconSwatch(Color(0xFF4C7128), Color(0xFFEAF4DD))
        ADVANCED_LOG ->
            if (dark) SettingsIconSwatch(Color(0xFFA3B9CC), Color(0xFF2B3945))
            else SettingsIconSwatch(Color(0xFF526E85), Color(0xFFE6EEF4))
        SHORTCUTS ->
            if (dark) SettingsIconSwatch(Color(0xFFB8D68A), Color(0xFF34412D))
            else SettingsIconSwatch(Color(0xFF506D25), Color(0xFFEAF3D8))
        SHORTCUT_STYLE ->
            if (dark) SettingsIconSwatch(Color(0xFFE7B3A0), Color(0xFF49342F))
            else SettingsIconSwatch(Color(0xFF8F4C37), Color(0xFFF8E7DF))
        SHORTCUT_GALLERY ->
            if (dark) SettingsIconSwatch(Color(0xFF80D4DB), Color(0xFF23464B))
            else SettingsIconSwatch(Color(0xFF176D76), Color(0xFFE0F5F5))
        SHORTCUT_MUSIC ->
            if (dark) SettingsIconSwatch(Color(0xFFFFB17D), Color(0xFF513426))
            else SettingsIconSwatch(Color(0xFF9B5026), Color(0xFFFFE8D9))
        DRAWER ->
            if (dark) SettingsIconSwatch(Color(0xFFC7A1F5), Color(0xFF39274C))
            else SettingsIconSwatch(Color(0xFF7844A6), Color(0xFFF0E5FA))
        PERFORMANCE ->
            if (dark) SettingsIconSwatch(Color(0xFFFFAA66), Color(0xFF49301D))
            else SettingsIconSwatch(Color(0xFF9E4D0D), Color(0xFFFFEDDB))
        LYRICS_ALIGNMENT ->
            if (dark) SettingsIconSwatch(AppGold, Color(0xFF3D3316))
            else SettingsIconSwatch(Color(0xFF815E12), Color(0xFFFFF3C9))
        RECOVERY_LAB ->
            if (dark) SettingsIconSwatch(Color(0xFFB9C77B), Color(0xFF373F24))
            else SettingsIconSwatch(Color(0xFF5C6825), Color(0xFFEFF3DA))
        SOURCE_PROFILES ->
            if(dark) SettingsIconSwatch(Color(0xFF87D5AA),Color(0xFF254535))
            else SettingsIconSwatch(Color(0xFF2E6B4A),Color(0xFFE3F3E8))
        NETWORK ->
            if(dark) SettingsIconSwatch(Color(0xFF79C7F4),Color(0xFF1A3D4E))
            else SettingsIconSwatch(Color(0xFF1B668E),Color(0xFFE1F2FC))
        NEUTRAL, ABOUT ->
            if (dark) SettingsIconSwatch(Color(0xFFB2BBD1), Color(0xFF2A303E))
            else SettingsIconSwatch(Color(0xFF515C73), Color(0xFFE9ECF3))
    }
}
