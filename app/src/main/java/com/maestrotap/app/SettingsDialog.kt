package com.maestrotap.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.fragment.app.DialogFragment
import com.maestrotap.app.databinding.DialogSettingsBinding
import java.util.Locale

class SettingsDialog : DialogFragment() {

    private var _binding: DialogSettingsBinding? = null
    private val binding get() = _binding!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Use the standard dark dialog theme
        setStyle(STYLE_NORMAL, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val prefs = requireContext().getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        val currentDucking = (prefs.getFloat("ducking_volume", 0.2f) * 100).toInt()
        binding.seekBarDuckingVol.progress = currentDucking

        binding.seekBarDuckingVol.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {
                if (fromUser) {
                    val vol = prg / 100f
                    prefs.edit().putFloat("ducking_volume", vol).apply()
                    // Notify service to reload ducking volume
                    val intent = Intent("com.maestrotap.app.action.UPDATE_DUCKING_VOL").setPackage(requireContext().packageName)
                    requireContext().sendBroadcast(intent)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val currentDuckingSpeed = prefs.getInt("ducking_speed_ms", 1200)
        binding.seekBarDuckingSpeed.progress = currentDuckingSpeed
        binding.tvDuckingSpeedLabel.text = "FX Ducking Speed (${currentDuckingSpeed}ms)"

        binding.seekBarDuckingSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {
                binding.tvDuckingSpeedLabel.text = "FX Ducking Speed (${prg}ms)"
                if (fromUser) {
                    prefs.edit().putInt("ducking_speed_ms", prg).apply()
                    val intent = Intent("com.maestrotap.app.action.UPDATE_DUCKING_VOL").setPackage(requireContext().packageName)
                    requireContext().sendBroadcast(intent)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.btnLanguageSettings.setOnClickListener {
            (activity as? MainActivity)?.showLanguageDialog()
            dismiss()
        }

        binding.btnFlicVolSettings.setOnClickListener {
            FlicSecretMenuDialog().show(parentFragmentManager, "FlicSecretMenuDialog")
            dismiss()
        }

        binding.btnRedeemTrial.setOnClickListener {
            (activity as? MainActivity)?.activateTrialDirectly()
            dismiss()
        }

        binding.btnRateApp.setOnClickListener {
            (activity as? MainActivity)?.redirectToPlayStore()
            dismiss()
        }

        if (AppConfig.ENABLE_STAGE_MEDIA) {
            binding.btnDownloadReceiver.visibility = View.VISIBLE
            binding.btnDownloadReceiver.setOnClickListener {
                val url = AppConfig.PC_RECEIVER_URL
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.download_pc_receiver)
                    .setMessage(getString(R.string.download_receiver_desc, url))
                    .setPositiveButton(R.string.copy_link) { _, _ ->
                        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        val clip = android.content.ClipData.newPlainText("Receiver URL", url)
                        clipboard.setPrimaryClip(clip)
                        android.widget.Toast.makeText(requireContext(), R.string.link_copied, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton(R.string.direct_download) { _, _ ->
                        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                        startActivity(intent)
                    }
                    .setNeutralButton(android.R.string.cancel, null)
                    .show()
            }
        }

        val networkPlayEnabled = prefs.getBoolean("network_play_enabled", false)
        binding.switchNetworkPlay.isChecked = networkPlayEnabled
        binding.switchNetworkPlay.setOnCheckedChangeListener { _: android.widget.CompoundButton, isChecked: Boolean ->
            prefs.edit().putBoolean("network_play_enabled", isChecked).apply()
        }

        val mutePhoneEnabled = prefs.getBoolean("mute_phone_audio", false)
        binding.switchMutePhone.isChecked = mutePhoneEnabled
        binding.switchMutePhone.setOnCheckedChangeListener { _: android.widget.CompoundButton, isChecked: Boolean ->
            prefs.edit().putBoolean("mute_phone_audio", isChecked).apply()
        }
    }



    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
