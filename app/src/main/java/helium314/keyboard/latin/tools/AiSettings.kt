// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.tools

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.latin.utils.prefs

object AiSettings {
    const val PREF_AI_PROVIDER = "ios_glass_ai_provider"
    const val PREF_AI_API_KEY = "ios_glass_ai_api_key"
    const val PREF_AI_BASE_URL = "ios_glass_ai_base_url"
    const val PREF_AI_MODEL = "ios_glass_ai_model"
    const val PREF_TRANSLATE_SOURCE = "ios_glass_translate_source"
    const val PREF_TRANSLATE_TARGET = "ios_glass_translate_target"
    const val PREF_PASS_DEFAULT_MANAGER = "ios_glass_pass_default_manager"
    const val PREF_AUTO_CLIPBOARD_SCREENSHOTS = "ios_glass_auto_clipboard_screenshots"
    const val PREF_LAST_IMPORTED_SCREENSHOT_ID = "ios_glass_last_imported_screenshot_id"
    const val PREF_IOS_GLASS_TOOLBAR_V1_MIGRATED = "ios_glass_toolbar_v1_migrated"

    const val PROVIDER_GEMINI = "gemini"
    const val PROVIDER_OPENAI = "openai"

    const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
    const val DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
    const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"

    const val PASS_MODE_HUB = "hub"
    const val PASS_MODE_BITWARDEN = "bitwarden"
    const val PASS_MODE_SAMSUNG_PASS = "samsung_pass"
    const val PASS_MODE_GOOGLE = "google"

    fun getProvider(context: Context): String =
        context.prefs().getString(PREF_AI_PROVIDER, PROVIDER_GEMINI) ?: PROVIDER_GEMINI

    fun setProvider(context: Context, provider: String) {
        context.prefs().edit { putString(PREF_AI_PROVIDER, provider) }
    }

    fun getApiKey(context: Context): String =
        context.prefs().getString(PREF_AI_API_KEY, "")?.trim() ?: ""

    fun setApiKey(context: Context, apiKey: String) {
        context.prefs().edit { putString(PREF_AI_API_KEY, apiKey.trim()) }
    }

    fun getBaseUrl(context: Context): String =
        context.prefs().getString(PREF_AI_BASE_URL, DEFAULT_OPENAI_BASE_URL)?.trim()?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() } ?: DEFAULT_OPENAI_BASE_URL

    fun setBaseUrl(context: Context, url: String) {
        context.prefs().edit { putString(PREF_AI_BASE_URL, url.trim().trimEnd('/')) }
    }

    fun getModel(context: Context): String {
        val saved = context.prefs().getString(PREF_AI_MODEL, "")?.trim().orEmpty()
        if (saved.isNotEmpty()) return saved
        return if (getProvider(context) == PROVIDER_GEMINI) DEFAULT_GEMINI_MODEL else DEFAULT_OPENAI_MODEL
    }

    fun setModel(context: Context, model: String) {
        context.prefs().edit { putString(PREF_AI_MODEL, model.trim()) }
    }

    fun getTranslateSource(context: Context): String =
        context.prefs().getString(PREF_TRANSLATE_SOURCE, "auto") ?: "auto"

    fun setTranslateSource(context: Context, code: String) {
        context.prefs().edit { putString(PREF_TRANSLATE_SOURCE, code) }
    }

    fun getTranslateTarget(context: Context): String =
        context.prefs().getString(PREF_TRANSLATE_TARGET, "en") ?: "en"

    fun setTranslateTarget(context: Context, code: String) {
        context.prefs().edit { putString(PREF_TRANSLATE_TARGET, code) }
    }

    fun getDefaultPassManager(context: Context): String =
        context.prefs().getString(PREF_PASS_DEFAULT_MANAGER, PASS_MODE_HUB) ?: PASS_MODE_HUB

    fun setDefaultPassManager(context: Context, mode: String) {
        context.prefs().edit { putString(PREF_PASS_DEFAULT_MANAGER, mode) }
    }

    fun isAutoScreenshotClipboardEnabled(context: Context): Boolean =
        context.prefs().getBoolean(PREF_AUTO_CLIPBOARD_SCREENSHOTS, true)

    fun setAutoScreenshotClipboardEnabled(context: Context, enabled: Boolean) {
        context.prefs().edit { putBoolean(PREF_AUTO_CLIPBOARD_SCREENSHOTS, enabled) }
    }

    fun getLastImportedScreenshotId(context: Context): Long =
        context.prefs().getLong(PREF_LAST_IMPORTED_SCREENSHOT_ID, -1L)

    fun setLastImportedScreenshotId(context: Context, id: Long) {
        context.prefs().edit { putLong(PREF_LAST_IMPORTED_SCREENSHOT_ID, id) }
    }
}
