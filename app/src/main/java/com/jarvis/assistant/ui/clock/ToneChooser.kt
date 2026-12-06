package com.jarvis.assistant.ui.clock

import android.app.Activity
import android.content.Context
import com.jarvis.assistant.R
import com.jarvis.assistant.clock.AlarmSoundPlayer
import com.jarvis.assistant.clock.ToneCatalog
import com.jarvis.assistant.clock.ToneChoice
import com.jarvis.assistant.clock.ToneMode
import com.jarvis.assistant.clock.ToneOption
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.PremiumOptionList
import com.jarvis.assistant.ui.premium.PremiumPalette

/**
 * Crystal glass tone picker with live audio preview and safe lifecycle cleanup.
 */
object ToneChooser {

    fun show(activity: Activity, current: ToneChoice, titleRes: Int = R.string.clock_choose_tone, onChosen: (ToneChoice) -> Unit) {
        val tones: List<ToneOption> = ToneCatalog.list(activity)
        val choices = ArrayList<ToneChoice>()
        val labels = ArrayList<String>()
        choices += ToneChoice.PHONE_DEFAULT
        labels += activity.getString(R.string.clock_tone_phone_default_named, ToneCatalog.phoneDefaultTitle(activity))
        tones.forEach {
            choices += ToneChoice(ToneMode.CUSTOM_URI, it.uri, it.title)
            labels += it.title
        }
        choices += ToneChoice.SILENT
        labels += activity.getString(R.string.clock_tone_vibration_only)

        if (current.mode == ToneMode.CUSTOM_URI && !current.uri.isNullOrBlank() && tones.none { it.uri == current.uri }) {
            choices.add(1, current)
            labels.add(1, ToneCatalog.describe(activity, current))
        }

        var selected = choices.indexOfFirst {
            it.mode == current.mode && (it.mode != ToneMode.CUSTOM_URI || it.uri == current.uri)
        }.let { if (it < 0) 0 else it }

        val player = AlarmSoundPlayer(activity.applicationContext)
        fun preview(choice: ToneChoice) {
            player.stop()
            val candidates = ToneCatalog.playbackCandidates(activity, choice.mode, choice.uri)
            if (candidates.isNotEmpty()) player.start(candidates, loop = false, volume = 1f)
        }

        val palette = PremiumPalette.from(activity)
        val optionList = PremiumOptionList(activity, palette, labels, selected) { which ->
            selected = which
            preview(choices[which])
        }

        PremiumDialog.create(activity)
            .eyebrow("AUDIO SIGNAL")
            .title(activity.getString(titleRes))
            .add(PremiumDialog.scrollOf(activity, optionList.view, 0.50f))
            .negative(activity.getString(R.string.clock_cancel))
            .positive(activity.getString(R.string.clock_ok)) {
                onChosen(choices[selected])
                true
            }
            .onDismissed { player.stop() }
            .show()
    }

    fun previewOnce(context: Context, player: AlarmSoundPlayer, choice: ToneChoice): Boolean {
        player.stop()
        val candidates = ToneCatalog.playbackCandidates(context, choice.mode, choice.uri)
        return candidates.isNotEmpty() && player.start(candidates, loop = false, volume = 1f)
    }
}
