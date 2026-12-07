package io.github.hyunchan.boggart.android.ui.prefs

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.hyunchan.boggart.android.ui.common.BoggartTheme
import io.github.hyunchan.boggart.android.ui.home.HomeContent
import io.github.hyunchan.boggart.android.ui.home.HomeTab
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageKind
import io.github.hyunchan.boggart.control.StoragePreset
import io.github.hyunchan.boggart.control.StoragePresetValue

private val PREVIEW_PRESETS = listOf(
    StoragePreset(
        "first-launch",
        "First launch",
        "As if the app had just been installed",
        listOf(
            StoragePresetValue(StorageKind.SHARED_PREFERENCES, "settings", "launch_count", PrefValue.IntValue(0)),
            StoragePresetValue(StorageKind.SHARED_PREFERENCES, "settings", "last_seen_version", null),
            StoragePresetValue(StorageKind.SHARED_PREFERENCES, "session", null, null),
            StoragePresetValue(StorageKind.DATA_STORE, "userPrefs", "show_ids", PrefValue.BooleanValue(true)),
        ),
    ),
    StoragePreset(
        "power-user",
        "Power user",
        null,
        listOf(StoragePresetValue(StorageKind.SHARED_PREFERENCES, "settings", "launch_count", PrefValue.IntValue(100))),
    ),
)

private val PREVIEW_FILES = StorageState(
    loading = false,
    sections = listOf(
        StorageSection(
            StorageKind.SHARED_PREFERENCES,
            listOf(
                PrefsFileRow("com.example_preferences", 4, 0, encrypted = false),
                PrefsFileRow("secure_session", 3, 0, encrypted = true),
                PrefsFileRow("settings", 6, 3, encrypted = false),
            ),
        ),
        StorageSection(StorageKind.DATA_STORE, listOf(PrefsFileRow("userPrefs", 3, 1, encrypted = false))),
    ),
    changedCount = 4,
    presets = PREVIEW_PRESETS,
    databases = listOf(
        DatabaseRow("app.db", 5, changed = true),
        DatabaseRow("cache", null, changed = false, error = "Room databases built with setDriver() aren't supported yet."),
    ),
    changedDatabases = 1,
)

private val PREVIEW_ENTRIES = PrefsFileState(
    kind = StorageKind.SHARED_PREFERENCES,
    name = "settings",
    loading = false,
    entries = listOf(
        PrefEntry("dark_mode", PrefValue.BooleanValue(true)),
        PrefEntry("hide_completed", PrefValue.BooleanValue(true), changed = true, original = null),
        PrefEntry("last_seen_version", null, changed = true, original = PrefValue.StringValue("0.5.0")),
        PrefEntry("last_sync_at", PrefValue.LongValue(1_764_201_600_000)),
        PrefEntry("launch_count", PrefValue.IntValue(42), changed = true, original = PrefValue.IntValue(6)),
        PrefEntry("seen_tips", PrefValue.StringSetValue(setOf("filters", "swipe"))),
        PrefEntry("user_name", PrefValue.StringValue("Ann")),
    ),
)

@Preview(name = "홈 · 저장소 탭 · 라이트", widthDp = 380, heightDp = 560)
@Composable
private fun StoragePreview() {
    BoggartTheme {
        HomeContent(HomeTab.Storage, HomeTab.entries, onTab = {}, onBack = {}) { _, modifier ->
            StorageContent(PREVIEW_FILES, onOpenFile = { _, _ -> }, onOpenDatabase = {}, onRestoreAll = {}, onRestartApp = {}, onOpenPreset = {}, onDismissPreset = {}, onApplyPreset = {}, modifier = modifier)
        }
    }
}

@Preview(name = "저장소 프리셋 적용 확인 · 다크 · 적용하지 못함", widthDp = 380, heightDp = 640, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun StoragePresetDialogPreview() {
    BoggartTheme {
        StorageContent(
            PREVIEW_FILES.copy(
                confirming = PREVIEW_PRESETS.first(),
                presetProblems = listOf("The dataStore file 'userPrefs' isn't open yet. Open a screen of the app that uses it, then try again."),
            ),
            onOpenFile = { _, _ -> },
            onOpenDatabase = {},
            onRestoreAll = {},
            onRestartApp = {},
            onOpenPreset = {},
            onDismissPreset = {},
            onApplyPreset = {},
        )
    }
}

@Preview(name = "SharedPreferences 키 · 라이트", widthDp = 380, heightDp = 720)
@Composable
private fun PrefsFilePreview() {
    BoggartTheme { PrefsFileContent(PREVIEW_ENTRIES, onBack = {}, onIntent = {}) }
}

@Preview(name = "SharedPreferences 키 · 다크 · 암호화", widthDp = 380, heightDp = 480, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PrefsFileEncryptedPreview() {
    BoggartTheme {
        PrefsFileContent(
            PrefsFileState(
                kind = StorageKind.SHARED_PREFERENCES,
                name = "secure_session",
                loading = false,
                encrypted = true,
                entries = listOf(
                    PrefEntry("AX3fQm9k", PrefValue.StringValue("ATk2c0Zx…")),
                    PrefEntry("__androidx_security_crypto_encrypted_prefs_key_keyset__", PrefValue.StringValue("12a9…")),
                ),
            ),
            onBack = {},
            onIntent = {},
        )
    }
}

@Preview(name = "DataStore 키 · 라이트 · 아직 열리지 않음", widthDp = 360, heightDp = 360)
@Composable
private fun PrefsFileUnavailablePreview() {
    BoggartTheme {
        PrefsFileContent(
            PrefsFileState(kind = StorageKind.DATA_STORE, name = "userPrefs", loading = false, unavailable = true),
            onBack = {},
            onIntent = {},
        )
    }
}
