package com.maestrotap.app

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.DialogFragment
import com.maestrotap.app.databinding.DialogSettingsBinding
import java.util.Locale

class SettingsDialog : DialogFragment() {

    private var _binding: DialogSettingsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnLanguageSettings.setOnClickListener {
            (activity as? MainActivity)?.showLanguageDialog()
            dismiss()
        }

        binding.btnFlicVolSettings.setOnClickListener {
            FlicSecretMenuDialog().show(parentFragmentManager, "FlicSecretMenuDialog")
            dismiss()
        }
    }

    private fun showLanguageDialog() {
        val languages = arrayOf("English", "Español")
        AlertDialog.Builder(requireContext())
            .setTitle(getString(R.string.select_language))
            .setItems(languages) { dialog, which ->
                val languageCode = when (which) {
                    0 -> "en"
                    1 -> "es"
                    else -> "en"
                }
                (activity as? MainActivity)?.setLocale(languageCode)
                dialog.dismiss()
                dismiss() // Dismiss the settings dialog as well
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
