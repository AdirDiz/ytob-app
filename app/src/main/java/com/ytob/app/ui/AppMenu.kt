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
import com.ytob.app.adblock.RulesRepository
import com.ytob.app.extras.ExtrasSettings
import com.ytob.app.extras.SegmentCategory
import com.ytob.app.media.PlaybackSettings
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * The app menu: rules status, ad blocking on/off, playback switches ("Фон", "PiP",
 * mini player), SponsorBlock (on/off, categories, seek bar marks), dislike counts, "Обновить фильтры", rules source and page reload. Changes of rules or of the switch reach the page through [AdBlocker]'s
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
) {

    private var dialog: AlertDialog? = null
    private lateinit var statusText: TextView
    private lateinit var updateButton: Button

    fun show() {
        if (dialog?.isShowing == true) return
        val content = buildContent()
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
        if (injectionFallback) lines += context.getString(R.string.menu_injection_fallback)
        statusText.text = lines.joinToString("\n")
    }

    private fun updateRules() {
        updateButton.isEnabled = false
        updateButton.setText(R.string.menu_updating)
        adBlocker.updateRules { result ->
            updateButton.isEnabled = true
            updateButton.setText(R.string.menu_update_rules)
            refreshStatus()
            val message = when (result) {
                is RulesRepository.UpdateResult.Updated ->
                    context.getString(R.string.rules_updated, result.rules.version)
                is RulesRepository.UpdateResult.AlreadyLatest ->
                    context.getString(R.string.rules_latest, result.rules.version)
                is RulesRepository.UpdateResult.Failed ->
                    context.getString(R.string.rules_failed, result.reason)
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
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
