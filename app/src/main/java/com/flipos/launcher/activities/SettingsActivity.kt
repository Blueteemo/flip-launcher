package com.flipos.launcher.activities

import com.flipos.launcher.R

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import android.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.flipos.launcher.ui.ListRowAdapter
import com.flipos.launcher.ui.Row

/**
 * The launcher's single, unified settings hub, reached from the Home screen
 * (long-press the center key). Groups launcher preferences into categories
 * that drill into their own screens, plus access to the relevant system screens.
 */
class SettingsActivity : BaseListActivity() {

    private lateinit var adapter: ListRowAdapter
    private val actions = HashMap<String, () -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        titleView.text = getString(R.string.title_settings)

        actions[ID_APPEARANCE] = { open(AppearanceSettingsActivity::class.java) }
        actions[ID_NOTIFICATIONS] = { open(NotificationSettingsActivity::class.java) }
        actions[ID_HOME_KEYS] = { open(HomeKeysSettingsActivity::class.java) }
        actions[ID_APPS_DRAWER] = { open(AppsSettingsActivity::class.java) }
        actions[ID_LANGUAGE] = { chooseLanguage() }
        actions[ID_DEFAULT_LAUNCHER] = { openHomeSettings() }
        actions[ID_SYSTEM_SETTINGS] = { startSafely(Intent(Settings.ACTION_SETTINGS)) }

        adapter = ListRowAdapter(onClick = { dispatch(it) })
        listView.adapter = adapter
        adapter.submit(buildRows())

        softKeys.setLabels(
            getString(R.string.softkey_back),
            getString(R.string.softkey_select),
            null,
        )
        softKeys.setOnLeftBackClick { finish() }
        softKeys.setOnCenterClick { focusedPosition().takeIf { it >= 0 }?.let { dispatch(it) } }
        focusFirst()
    }

    private fun buildRows(): List<Row> = listOf(
        Row.section(getString(R.string.sec_personalize)),
        Row(
            id = ID_APPEARANCE,
            title = getString(R.string.cat_appearance),
            subtitle = getString(R.string.cat_appearance_sub),
            chevron = true,
        ),
        Row(
            id = ID_NOTIFICATIONS,
            title = getString(R.string.cat_notifications),
            subtitle = getString(R.string.cat_notifications_sub),
            chevron = true,
        ),
        Row.section(getString(R.string.sec_home_apps)),
        Row(
            id = ID_HOME_KEYS,
            title = getString(R.string.cat_home_keys),
            subtitle = getString(R.string.cat_home_keys_sub),
            chevron = true,
        ),
        Row(
            id = ID_APPS_DRAWER,
            title = getString(R.string.cat_apps_drawer),
            subtitle = getString(R.string.cat_apps_drawer_sub),
            chevron = true,
        ),
        Row.section(getString(R.string.sec_system)),
        Row(
            id = ID_LANGUAGE,
            title = getString(R.string.settings_language),
            trailing = languageLabels()[selectedLanguage()],
            chevron = true,
        ),
        Row(id = ID_DEFAULT_LAUNCHER, title = getString(R.string.opt_default_launcher), chevron = true),
        Row(id = ID_SYSTEM_SETTINGS, title = getString(R.string.opt_system_settings), chevron = true),
    )

    private fun languageLabels() = arrayOf(
        getString(R.string.language_system),
        getString(R.string.language_english),
        getString(R.string.language_simplified_chinese),
    )

    private fun selectedLanguage(): Int {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return 0
        return if (locales[0]?.language == "zh") 2 else 1
    }

    private fun chooseLanguage() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_language)
            .setSingleChoiceItems(languageLabels(), selectedLanguage()) { dialog, which ->
                dialog.dismiss()
                val locales = when (which) {
                    1 -> LocaleListCompat.forLanguageTags("en")
                    2 -> LocaleListCompat.forLanguageTags("zh-CN")
                    else -> LocaleListCompat.getEmptyLocaleList()
                }
                AppCompatDelegate.setApplicationLocales(locales)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dispatch(position: Int) {
        adapter.rowAt(position)?.id?.let { actions[it]?.invoke() }
    }

    private fun open(cls: Class<*>) = startActivity(Intent(this, cls))

    /** Opens the system Home chooser, not an automatic default change.
     * Older/custom ROMs can lack a dedicated Home settings activity; keep the
     * system settings as a fallback so users can still switch back.
     */
    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (e: Exception) {
            startSafely(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_not_available, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SOFT_LEFT) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        private const val ID_APPEARANCE = "appearance"
        private const val ID_NOTIFICATIONS = "notifications"
        private const val ID_HOME_KEYS = "home_keys"
        private const val ID_APPS_DRAWER = "apps_drawer"
        private const val ID_LANGUAGE = "language"
        private const val ID_DEFAULT_LAUNCHER = "default_launcher"
        private const val ID_SYSTEM_SETTINGS = "system_settings"
    }
}
