package com.ytob.app.ui

import android.content.Context
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.ScrollView
import com.ytob.app.BuildConfig
import com.ytob.app.R
import com.ytob.app.adblock.AdBlocker
import com.ytob.app.adblock.AppUpdate
import com.ytob.app.adblock.RulesRepository
import com.ytob.app.extras.ExtrasSettings
import com.ytob.app.extras.SegmentCategory
import com.ytob.app.media.PlaybackSettings
import com.ytob.app.style.StyleFeature
import com.ytob.app.style.UserFiles
import com.ytob.app.web.LinkHandling
import android.net.Uri
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * The app menu: rules status, ad blocking on/off, playback switches ("Фон", "PiP",
 * mini player), SponsorBlock (on/off, categories, seek bar marks), dislike counts, the look of
 * the page (compact sheets, hide Shorts / clutter, user.css and user.js), "Обновить фильтры"
 * (rules and the user files), rules source and page reload. Changes of rules or of the switch reach the page through [AdBlocker]'s
 * listeners, which the activity uses to re-register the scripts and reload.
 */
class AppMenu(
    private val context: Context,
    private val adBlocker: AdBlocker,
    private val playback: PlaybackSettings,
    private val pipSupported: Boolean,
    private val injectionFallback: Boolean,
    private val onReload: () -> Unit,
    private val onPlaybackChanged: () -> Unit,
    private val extras: ExtrasSettings,
    private val onExtrasChanged: () -> Unit,
    private val skippedSegments: () -> Int,
    private val playbackLog: () -> String,
    private val clearPlaybackLog: () -> Unit,
    private val style: StyleFeature,
    /** Look settings or user files changed; true when the page must reload (user.js). */
    private val onStyleChanged: (reload: Boolean) -> Unit,
) {

    private var dialog: AlertDialog? = null
    private lateinit var statusText: TextView
    private lateinit var updateButton: Button
    private lateinit var linksButton: Button

    fun show() {
        if (dialog?.isShowing == true) {
            refreshLinks()
            return
        }
        // The menu is taller than many screens: it scrolls, so the last items (log, reload) stay reachable.
        val content = ScrollView(context).apply {
            isFillViewport = true
            addView(buildContent())
        }
        dialog = AlertDialog.Builder(context)
            .setTitle(R.string.menu_title)
            .setView(content)
            .setPositiveButton(R.string.menu_close, null)
            .create()
            .also { it.show() }
    }

    private fun buildContent(): View {
        val pad = dp(20)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(8), pad, 0)
        }

        statusText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(0f, 1.15f)
        }
        root.addView(statusText)
        refreshStatus()

        adBlocker.newApp?.let { app ->
            root.addView(Button(context).apply {
                text = context.getString(R.string.menu_new_app, app.version)
                isAllCaps = false
                setOnClickListener { openUrl(AppUpdate.DOWNLOAD_URL) }
            }, matchWidth())
        }

        val toggle = SwitchCompat(context).apply {
            setText(R.string.menu_adblock_switch)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isChecked = adBlocker.enabled
            setPadding(0, dp(12), 0, dp(4))
            setOnCheckedChangeListener { _, checked ->
                adBlocker.setEnabled(checked)
                toast(if (checked) R.string.adblock_on else R.string.adblock_off)
                refreshStatus()
            }
        }
        root.addView(toggle, matchWidth())

        root.addView(sectionTitle(R.string.menu_playback_section))
        root.addView(settingSwitch(R.string.menu_background_switch, playback.background) { checked ->
            playback.background = checked
            toast(if (checked) R.string.background_on else R.string.background_off)
            onPlaybackChanged()
        }, matchWidth())
        root.addView(settingSwitch(R.string.menu_pip_switch, playback.pip) { checked ->
            playback.pip = checked
            if (checked && !pipSupported) toast(R.string.pip_unsupported)
            onPlaybackChanged()
        }, matchWidth())
        root.addView(settingSwitch(R.string.menu_mini_switch, playback.miniPlayer) { checked ->
            playback.miniPlayer = checked
            onPlaybackChanged()
        }, matchWidth())

        root.addView(sectionTitle(R.string.menu_extras_section))
        root.addView(settingSwitch(R.string.menu_sponsorblock_switch, extras.sponsorBlock) { checked ->
            extras.sponsorBlock = checked
            onExtrasChanged()
        }, matchWidth())
        root.addView(actionButton(R.string.menu_sponsorblock_categories) { editCategories() }, matchWidth())
        root.addView(settingSwitch(R.string.menu_marks_switch, extras.seekBarMarks) { checked ->
            extras.seekBarMarks = checked
            onExtrasChanged()
        }, matchWidth())
        root.addView(settingSwitch(R.string.menu_dislikes_switch, extras.dislikes) { checked ->
            extras.dislikes = checked
            onExtrasChanged()
        }, matchWidth())

        val look = style.settings
        root.addView(sectionTitle(R.string.menu_style_section))
        root.addView(settingSwitch(R.string.menu_compact_switch, look.compact) { checked ->
            look.compact = checked
            onStyleChanged(false)
        }, matchWidth())
        root.addView(settingSwitch(R.string.menu_comments_switch, look.comments) { checked ->
            look.comments = checked
            onStyleChanged(false)
        }, matchWidth())
        root.addView(settingSwitch(R.string.menu_shorts_switch, look.hideShorts) { checked ->
            look.hideShorts = checked
            onStyleChanged(false)
        }, matchWidth())
        root.addView(settingSwitch(R.string.menu_clutter_switch, look.hideClutter) { checked ->
            look.hideClutter = checked
            onStyleChanged(false)
        }, matchWidth())
        root.addView(settingSwitch(R.string.menu_user_files_switch, look.userFiles) { checked ->
            look.userFiles = checked
            onStyleChanged(StyleFeature.hasCode(style.userJs.text))
            refreshStatus()
        }, matchWidth())
        root.addView(actionButton(R.string.menu_user_files_help) { showUserFilesHelp() }, matchWidth())

        root.addView(sectionTitle(R.string.menu_links_section))
        linksButton = actionButton(R.string.menu_links) { showLinksHelp() }
        refreshLinks()
        root.addView(linksButton, matchWidth())

        updateButton = actionButton(R.string.menu_update_rules) { updateRules() }
        root.addView(updateButton, matchWidth())
        root.addView(actionButton(R.string.menu_source) { editSource() }, matchWidth())
        root.addView(actionButton(R.string.menu_log) { showLog() }, matchWidth())
        root.addView(actionButton(R.string.menu_reload) {
            dialog?.dismiss()
            onReload()
        }, matchWidth())

        root.addView(TextView(context).apply {
            setText(R.string.menu_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            alpha = 0.7f
            setPadding(0, dp(8), 0, 0)
        })
        return root
    }

    private fun refreshStatus() {
        val rules = adBlocker.rules
        val lines = mutableListOf<String>()
        lines += context.getString(R.string.menu_version, BuildConfig.VERSION_NAME)
        lines += context.getString(R.string.menu_rules_status, rules.version, rules.updated.ifEmpty { "—" })
        lines += context.getString(
            if (adBlocker.rulesOrigin == RulesRepository.Origin.DOWNLOADED) R.string.menu_rules_downloaded
            else R.string.menu_rules_bundled
        )
        val lastCheck = adBlocker.settings.lastDownloadAt
        lines += if (lastCheck > 0) {
            context.getString(
                R.string.menu_last_check,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastCheck)),
            )
        } else {
            context.getString(R.string.menu_last_check_never)
        }
        lines += context.getString(R.string.menu_blocked, adBlocker.blockedCount.get())
        lines += context.getString(R.string.menu_skipped, skippedSegments())
        lines += context.getString(
            R.string.menu_user_files_status,
            originText(style.userCss),
            if (StyleFeature.hasCode(style.userJs.text)) originText(style.userJs) else context.getString(R.string.user_js_empty),
        )
        if (!style.settings.userFiles) lines += context.getString(R.string.menu_user_files_off)
        if (injectionFallback) lines += context.getString(R.string.menu_injection_fallback)
        statusText.text = lines.joinToString("\n")
    }

    /** "Обновить фильтры": rules.json and, from the same place, user.css and user.js. */
    private fun updateRules() {
        updateButton.isEnabled = false
        updateButton.setText(R.string.menu_updating)
        var rulesMessage: String? = null
        var filesResult: UserFiles.UpdateResult? = null

        fun finish() {
            val rulesText = rulesMessage ?: return
            val files = filesResult ?: return
            updateButton.isEnabled = true
            updateButton.setText(R.string.menu_update_rules)
            refreshStatus()
            Toast.makeText(context, rulesText + "\n" + userFilesMessage(files), Toast.LENGTH_LONG).show()
            if (files.changed.isNotEmpty()) {
                val jsChanged = UserFiles.Kind.JS in files.changed && style.settings.userFiles
                onStyleChanged(jsChanged)
            }
        }

        adBlocker.updateRules { result ->
            rulesMessage = when (result) {
                is RulesRepository.UpdateResult.Updated ->
                    context.getString(R.string.rules_updated, result.rules.version)
                is RulesRepository.UpdateResult.AlreadyLatest ->
                    context.getString(R.string.rules_latest, result.rules.version)
                is RulesRepository.UpdateResult.Failed ->
                    context.getString(R.string.rules_failed, result.reason)
            }
            finish()
        }
        style.update(adBlocker.sources()) { result ->
            filesResult = result
            finish()
        }
    }

    private fun userFilesMessage(result: UserFiles.UpdateResult): String {
        result.error?.let { return context.getString(R.string.user_files_failed, it) }
        if (result.changed.isEmpty()) return context.getString(R.string.user_files_same)
        return context.getString(R.string.user_files_updated, result.changed.joinToString { it.fileName })
    }

    private fun originText(file: UserFiles.Loaded): String = context.getString(
        if (file.origin == UserFiles.Origin.DOWNLOADED) R.string.user_file_downloaded else R.string.user_file_bundled
    )

    /** How to edit user.css and user.js from the phone, with links to their editors on GitHub. */
    /** Links status on the menu button: the user may come back from the system settings. */
    fun refreshLinks() {
        if (!::linksButton.isInitialized) return
        val status = when (LinkHandling.status(context)) {
            LinkHandling.Status.ON -> R.string.links_status_on
            LinkHandling.Status.PARTLY -> R.string.links_status_partly
            LinkHandling.Status.OFF -> R.string.links_status_off
            LinkHandling.Status.UNKNOWN -> null
        }
        linksButton.text = if (status == null) {
            context.getString(R.string.menu_links)
        } else {
            context.getString(R.string.menu_links_with_status, context.getString(R.string.menu_links), context.getString(status))
        }
    }

    private fun showLinksHelp() {
        AlertDialog.Builder(context)
            .setTitle(R.string.links_title)
            .setMessage(R.string.links_help)
            .setPositiveButton(R.string.links_open_settings) { _, _ -> LinkHandling.openSettings(context) }
            .setNegativeButton(R.string.menu_close, null)
            .show()
    }

    private fun showUserFilesHelp() {
        val source = adBlocker.sources().first()
        val cssUrl = style.fileUrl(source, UserFiles.Kind.CSS).orEmpty()
        val jsUrl = style.fileUrl(source, UserFiles.Kind.JS).orEmpty()
        val text = TextView(context).apply {
            this.text = context.getString(R.string.user_files_help, cssUrl, jsUrl)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(0f, 1.15f)
            setTextIsSelectable(true)
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.menu_user_files_help)
            .setView(ScrollView(context).apply { addView(text) })
            .setNegativeButton(R.string.menu_close, null)
        githubEditUrl(cssUrl)?.let { url ->
            dialog.setPositiveButton(R.string.user_files_edit_css) { _, _ -> openUrl(url) }
        }
        githubEditUrl(jsUrl)?.let { url ->
            dialog.setNeutralButton(R.string.user_files_edit_js) { _, _ -> openUrl(url) }
        }
        dialog.show()
    }

    /** raw.githubusercontent.com/OWNER/REPO/BRANCH/PATH → github.com/OWNER/REPO/edit/BRANCH/PATH */
    private fun githubEditUrl(rawUrl: String): String? {
        val uri = Uri.parse(rawUrl)
        if (uri.host != "raw.githubusercontent.com") return null
        val parts = uri.pathSegments
        if (parts.size < 4) return null
        return "https://github.com/${parts[0]}/${parts[1]}/edit/${parts[2]}/" + parts.drop(3).joinToString("/")
    }

    private fun openUrl(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(R.string.no_app_for_link)
        }
    }

    private fun editSource() {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(adBlocker.settings.customSourceUrl)
            hint = "https://…/rules.json"
            isSingleLine = true
        }
        val box = LinearLayout(context).apply {
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(input, matchWidth())
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.source_title)
            .setMessage(
                context.getString(R.string.source_message, RulesRepository.DEFAULT_SOURCES.joinToString("\n"))
            )
            .setView(box)
            .setPositiveButton(R.string.source_save) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty() && !value.startsWith("https://")) {
                    toast(R.string.source_invalid)
                } else {
                    adBlocker.settings.customSourceUrl = value
                }
            }
            .setNeutralButton(R.string.source_reset) { _, _ ->
                adBlocker.settings.customSourceUrl = ""
            }
            .setNegativeButton(R.string.menu_close, null)
            .show()
    }

    private fun editCategories() {
        val all = SegmentCategory.entries
        val selected = extras.categories
        val checked = BooleanArray(all.size) { all[it] in selected }
        AlertDialog.Builder(context)
            .setTitle(R.string.categories_title)
            .setMultiChoiceItems(all.map { it.label }.toTypedArray(), checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.source_save) { _, _ ->
                extras.categories = all.filterIndexed { i, _ -> checked[i] }.toSet()
                onExtrasChanged()
            }
            .setNeutralButton(R.string.source_reset) { _, _ ->
                extras.categories = all.filter { it.defaultOn }.toSet()
                onExtrasChanged()
            }
            .setNegativeButton(R.string.menu_close, null)
            .show()
    }

    private fun showLog() {
        val text = playbackLog().ifEmpty { context.getString(R.string.log_empty) }
        val view = TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val scroll = ScrollView(context).apply { addView(view) }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        val full = "Ytob " + BuildConfig.VERSION_NAME + "\n" + text
        AlertDialog.Builder(context)
            .setTitle(R.string.menu_log)
            .setView(scroll)
            .setPositiveButton(R.string.log_copy) { _, _ ->
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("Ytob log", full))
                toast(R.string.log_copied)
            }
            .setNeutralButton(R.string.log_share) { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, full)
                context.startActivity(Intent.createChooser(send, context.getString(R.string.menu_log)))
            }
            .setNegativeButton(R.string.log_clear) { _, _ -> clearPlaybackLog() }
            .show()
    }

    private fun sectionTitle(textRes: Int): TextView = TextView(context).apply {
        setText(textRes)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        alpha = 0.7f
        setPadding(0, dp(14), 0, 0)
    }

    private fun settingSwitch(textRes: Int, checked: Boolean, onChange: (Boolean) -> Unit): SwitchCompat =
        SwitchCompat(context).apply {
            setText(textRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            isChecked = checked
            setPadding(0, dp(8), 0, dp(4))
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    private fun actionButton(textRes: Int, action: () -> Unit): Button =
        Button(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            setText(textRes)
            isAllCaps = false
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setOnClickListener { action() }
        }

    private fun toast(res: Int) = Toast.makeText(context, res, Toast.LENGTH_SHORT).show()

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    )

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
