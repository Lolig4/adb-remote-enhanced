package com.jcapps.adbremote.dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentManager
import androidx.preference.PreferenceManager
import androidx.transition.TransitionManager
import com.jcapps.adbremote.R
import com.jcapps.adbremote.databinding.DialogUpdateBinding
import com.jcapps.adbremote.model.AppUpdate
import com.jcapps.adbremote.model.Link
import com.jcapps.adbremote.utils.PlayStore
import com.jcapps.adbremote.utils.UpdateChecker
import com.jcapps.adbremote.utils.getParcelableCompat
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.linkify.LinkifyPlugin

/**
 * Offers a newer release ([AppUpdate], argument "update") from GitHub.
 */
class DialogUpdate : BaseBottomSheet<DialogUpdateBinding>() {
    // obf: C1586

    // obf: mo1933 (C1726)
    override val bindingInflater: (LayoutInflater, ViewGroup?, Boolean) -> DialogUpdateBinding
        get() = DialogUpdateBinding::inflate

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        // obf: m4416 mask 4 (first arg explicit false, second default)
        return createBottomSheetDialog(savedInstanceState, false, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val update = requireArguments().getParcelableCompat(ARG_UPDATE, AppUpdate::class.java)
        if (update == null) {
            dismiss()
            return
        }
        binding.textTitle.text = update.title
        val markwon = Markwon.builder(requireContext())
            // obf: C0554 case 1
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder.bulletWidth(16)
                }
            })
            // obf: C0554 case 0 (= io.noties.markwon.linkify.LinkifyPlugin, R8-merged into the plugin
            //  group: configure() requires CorePlugin and adds a text-added listener running
            //  Linkify.addLinks(mask 7 = WEB_URLS|EMAIL_ADDRESSES|PHONE_NUMBERS))
            .usePlugin(LinkifyPlugin.create())
            .build()
        markwon.setMarkdown(binding.textAppRequestingApplyIconPack, update.notes)
        binding.btnUpdate.setText(R.string.download)
        binding.btnUpdate.setOnClickListener {
            with(PlayStore) {
                requireActivity().launchLink(Link(update.downloadUrl, null))
            }
            dismiss()
        }
        binding.btnClose.setOnClickListener { dismiss() }
        binding.btnCancel.setOnClickListener { dismiss() }
        // obf: ViewOnClickListenerC2219 case 8
        binding.btnMore.setOnClickListener {
            TransitionManager.beginDelayedTransition(requireView().parent as ViewGroup)
            binding.btnMore.visibility = View.GONE
            binding.btnIgnoreTime.visibility = View.VISIBLE
        }
        // not offered again until the next release
        binding.btnIgnoreTime.setOnClickListener {
            PreferenceManager.getDefaultSharedPreferences(requireContext()).edit()
                .putString(UpdateChecker.KEY_IGNORED_VERSION, update.version)
                .apply()
            dismiss()
        }
    }

    companion object {
        // obf: f6980 (C1671 = this companion)
        const val ARG_UPDATE = "update"

        /** Inlined at its only call site (C3479). */
        fun show(fragmentManager: FragmentManager, update: AppUpdate) {
            val dialog = DialogUpdate()
            dialog.arguments = Bundle().apply { putParcelable(ARG_UPDATE, update) }
            dialog.show(fragmentManager, DialogUpdate::class.java.name)
        }
    }
}
