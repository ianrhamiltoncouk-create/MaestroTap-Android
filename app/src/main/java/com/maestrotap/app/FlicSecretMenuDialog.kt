package com.maestrotap.app

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.maestrotap.app.databinding.DialogFlicSecretMenuBinding
import io.flic.flic2libandroid.Flic2Button
import io.flic.flic2libandroid.Flic2Manager
import io.flic.flic2libandroid.Flic2ScanCallback

class FlicSecretMenuDialog : DialogFragment() {

    private var _binding: DialogFlicSecretMenuBinding? = null
    private val binding get() = _binding

    private lateinit var flicButtonAdapter: FlicButtonAdapter
    private val buttons = mutableListOf<Flic2Button>()
    private val actionMappings = mutableMapOf<String, FlicAction>()
    private val disabledButtons = mutableSetOf<String>()
    private lateinit var prefs: SharedPreferences



        private val requestPermissionLauncher =



            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->



                if (permissions.values.all { it }) {



                    startScan()



                } else {



                    Toast.makeText(requireContext(), "Permissions are required to scan for Flic buttons.", Toast.LENGTH_SHORT).show()



                }



            }



    



        override fun onCreateView(



            inflater: LayoutInflater, container: ViewGroup?,



            savedInstanceState: Bundle?



        ): View {



            _binding = DialogFlicSecretMenuBinding.inflate(inflater, container, false)



            return _binding!!.root



        }



    



        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            prefs = requireActivity().getSharedPreferences("flic_actions", Context.MODE_PRIVATE)
            loadActionMappings()
            loadDisabledState()
            setupRecyclerView()
            updateButtonList()

            // On Android 9, move the tvFlicStatus above the scan/refresh buttons
            if (Build.VERSION.SDK_INT == 28) {
                val container = binding?.flicDialogContainer
                val buttonsLayout = binding?.layoutButtons
                val statusText = binding?.tvFlicStatus
                if (container != null && buttonsLayout != null && statusText != null) {
                    container.removeView(statusText)
                    val index = container.indexOfChild(buttonsLayout)
                    if (index >= 0) {
                        container.addView(statusText, index)
                    }
                }
            }

            binding?.btnScan?.setOnClickListener {
                if (hasPermissions()) {
                    startScan()
                } else {
                    requestPermissions()
                }
            }

            binding?.btnRefresh?.setOnClickListener {
                refreshButtons()
            }

            binding?.btnCloseDialog?.setOnClickListener {
                dismiss()
            }
        }

        private fun refreshButtons() {
            val manager = Flic2Manager.getInstance()
            if (manager == null) {
                Toast.makeText(requireContext(), "Flic Manager not initialized", Toast.LENGTH_SHORT).show()
                return
            }

            val buttonsToRefresh = manager.buttons
            if (buttonsToRefresh.isEmpty()) {
                Toast.makeText(requireContext(), "No buttons to refresh", Toast.LENGTH_SHORT).show()
                return
            }

            binding?.tvFlicStatus?.text = "Refreshing connections..."

            for (button in buttonsToRefresh) {
                // Disconnect and reconnect to force a "repair" of the link
                button.disconnectOrAbortPendingConnection()
                button.connect()
            }

            // Delay update to show "Refreshing" state briefly
            view?.postDelayed({
                updateButtonList()
                Toast.makeText(requireContext(), "Refresh triggered for ${buttonsToRefresh.size} button(s)", Toast.LENGTH_SHORT).show()
            }, 1500)
        }

        private fun setupRecyclerView() {
            flicButtonAdapter = FlicButtonAdapter(requireContext(), buttons, actionMappings, disabledButtons,
                onActionSelected = { button, event, action ->
                    saveActionMapping(button, event, action)
                },
                onDisabledChanged = { button, isDisabled ->
                    saveDisabledState(button, isDisabled)
                },
                onForgetButtonClicked = { button ->
                    forgetFlicButton(button)
                }
            )
            binding?.rvFlicButtons?.layoutManager = LinearLayoutManager(context)
            binding?.rvFlicButtons?.adapter = flicButtonAdapter
        }

        private fun updateButtonList() {
            buttons.clear()
            val manager = Flic2Manager.getInstance()
            buttons.addAll(manager.buttons)

            // Add listeners to each button to track status changes in real-time while dialog is open
            for (button in buttons) {
                button.addListener(object : io.flic.flic2libandroid.Flic2ButtonListener() {
                    override fun onConnect(button: Flic2Button) {
                        activity?.runOnUiThread { flicButtonAdapter.notifyDataSetChanged() }
                    }
                    override fun onDisconnect(button: Flic2Button) {
                        activity?.runOnUiThread { flicButtonAdapter.notifyDataSetChanged() }
                    }
                })
            }

            flicButtonAdapter.notifyDataSetChanged()
            binding?.tvFlicStatus?.text = if (buttons.isEmpty()) "No buttons found. Press scan to begin." else "${buttons.size} button(s) found."
        }



    



                private fun hasPermissions(): Boolean {



    



                    return if (Build.VERSION.SDK_INT >= 31) {



    



                        ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&



    



                        ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED



    



                    } else {



    



                        ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED



    



                    }



    



                }



    



                    private fun requestPermissions() {



    



                        if (Build.VERSION.SDK_INT >= 31) {



    



                            requestPermissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT))



    



                        } else {



    



                            requestPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))



    



                        }



    



                    }



    



        private fun forgetFlicButton(button: Flic2Button) {



            Flic2Manager.getInstance().forgetButton(button)



            Toast.makeText(requireContext(), "Forgot button ${button.name}", Toast.LENGTH_SHORT).show()



            updateButtonList()



        }



    



        private fun startScan() {



            binding?.tvFlicStatus?.text = "Scanning..."



            Flic2Manager.getInstance().startScan(object : Flic2ScanCallback {



                override fun onDiscoveredAlreadyPairedButton(button: Flic2Button) {



                    binding?.tvFlicStatus?.text = "Found paired button: ${button.name}"



                    updateButtonList()



                }



    



                override fun onDiscovered(bdAddr: String) {



                    binding?.tvFlicStatus?.text = "Found Flic, connecting..."



                }



    



                override fun onConnected() {



                    binding?.tvFlicStatus?.text = "Connected, pairing..."



                }



    



                override fun onComplete(result: Int, subCode: Int, button: Flic2Button?) {



                    if (result == MainActivity.RESULT_SUCCESS && button != null) {



                        (activity as? MainActivity)?.connectFlicButton(button)



                        binding?.tvFlicStatus?.text = "Paired with ${button.name}"



                        updateButtonList()



                    } else {



                        binding?.tvFlicStatus?.text = "Scan failed. Please try again."



                    }



                }



            })



        }



    



        private fun saveActionMapping(button: Flic2Button, event: FlicButtonEvent, action: FlicAction) {



            val key = "${button.bdAddr}_${event.name}"



            prefs.edit().putString(key, action.name).apply()



        }



    



        private fun saveDisabledState(button: Flic2Button, isDisabled: Boolean) {



            val key = "disabled_${button.bdAddr}"



            prefs.edit().putBoolean(key, isDisabled).apply()



        }



    



        private fun loadDisabledState() {



            disabledButtons.clear()



            Flic2Manager.getInstance().buttons.forEach { button ->



                val key = "disabled_${button.bdAddr}"



                if (prefs.getBoolean(key, false)) {



                    disabledButtons.add(button.bdAddr)



                }



            }



        }



    



        private fun loadActionMappings() {



            Flic2Manager.getInstance().buttons.forEach { button ->



                FlicButtonEvent.values().forEach { event ->



                    val key = "${button.bdAddr}_${event.name}"



                    val actionName = prefs.getString(key, FlicAction.NONE.name)



                    val action = FlicAction.valueOf(actionName ?: FlicAction.NONE.name)



                    actionMappings[key] = action



                }



            }



        }



    



    



        override fun onDestroyView() {



            super.onDestroyView()



            _binding = null



        }



    }
