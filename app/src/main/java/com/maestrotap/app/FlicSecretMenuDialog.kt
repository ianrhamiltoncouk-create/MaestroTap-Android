package com.maestrotap.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
    private var scanInProgress = false
    private val statusListener = object : io.flic.flic2libandroid.Flic2ButtonListener() {
        override fun onConnect(button: Flic2Button) = refreshStatusOnUiThread()
        override fun onReady(button: Flic2Button, timestamp: Long) = refreshStatusOnUiThread()
        override fun onDisconnect(button: Flic2Button) = refreshStatusOnUiThread()
        override fun onFailure(button: Flic2Button, errorCode: Int, subCode: Int) = refreshStatusOnUiThread()
        override fun onBatteryLevelUpdated(button: Flic2Button, level: io.flic.flic2libandroid.BatteryLevel) = refreshStatusOnUiThread()
    }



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

            // Keep connection ownership in the foreground service even when this
            // dialog was reached after Android recreated only the activity.
            if (Flic2Manager.getInstance().buttons.isNotEmpty()) {
                ContextCompat.startForegroundService(
                    requireContext(),
                    android.content.Intent(requireContext(), Flic2SampleService::class.java)
                )
            }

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

            binding?.btnRefresh?.isEnabled = false
            val intent = android.content.Intent(requireContext(), Flic2SampleService::class.java).apply {
                action = Flic2SampleService.ACTION_REFRESH_FLIC
            }
            ContextCompat.startForegroundService(requireContext(), intent)
            FlicDiagnostics.record(requireContext(), "refresh requested from settings")

            // Delay update to show "Refreshing" state briefly
            view?.postDelayed({
                updateButtonList()
                Toast.makeText(requireContext(), "Refresh triggered for ${buttonsToRefresh.size} button(s)", Toast.LENGTH_SHORT).show()
                binding?.btnRefresh?.isEnabled = true
            }, 5000)
        }

        private fun setupRecyclerView() {
            flicButtonAdapter = FlicButtonAdapter(requireContext(), buttons, actionMappings, disabledButtons,
                onActionSelected = { button, event, action ->
                    saveActionMapping(button, event, action)
                },
                onDisabledChanged = { button, isDisabled ->
                    saveDisabledState(button, isDisabled)
                },
                onRefreshButtonClicked = { button ->
                    refreshButton(button)
                },
                onForgetButtonClicked = { button ->
                    forgetFlicButton(button)
                }
            )
            binding?.rvFlicButtons?.layoutManager = LinearLayoutManager(context)
            binding?.rvFlicButtons?.adapter = flicButtonAdapter
        }

        private fun refreshButton(button: Flic2Button) {
            if (disabledButtons.contains(button.bdAddr)) {
                Toast.makeText(requireContext(), "Enable ${button.name} before reconnecting", Toast.LENGTH_SHORT).show()
                return
            }
            val intent = android.content.Intent(requireContext(), Flic2SampleService::class.java).apply {
                action = Flic2SampleService.ACTION_REFRESH_FLIC_BUTTON
                putExtra(Flic2SampleService.EXTRA_FLIC_ADDRESS, button.bdAddr)
            }
            ContextCompat.startForegroundService(requireContext(), intent)
            binding?.tvFlicStatus?.text = "Reconnecting ${button.name}..."
            Toast.makeText(requireContext(), "Reconnecting ${button.name}", Toast.LENGTH_SHORT).show()
            FlicDiagnostics.record(requireContext(), "individual refresh requested for ${button.bdAddr}")
            view?.postDelayed({ updateButtonList() }, 5000)
        }

        private fun updateButtonList() {
            buttons.clear()
            val manager = Flic2Manager.getInstance()
            buttons.addAll(manager.buttons)

            for (button in buttons) {
                button.removeListener(statusListener)
                button.addListener(statusListener)
            }

            flicButtonAdapter.notifyDataSetChanged()
            updateConnectionSummary()
        }

        private fun refreshStatusOnUiThread() {
            activity?.runOnUiThread {
                if (_binding != null) {
                    flicButtonAdapter.notifyDataSetChanged()
                    updateConnectionSummary()
                }
            }
        }

        private fun updateConnectionSummary() {
            if (buttons.isEmpty()) {
                binding?.tvFlicStatus?.text = "No buttons found. Press scan to begin."
                return
            }
            val ready = buttons.count { it.connectionState == Flic2Button.CONNECTION_STATE_CONNECTED_READY }
            val low = buttons.mapNotNull { button ->
                button.lastKnownBatteryLevel?.takeIf { it.estimatedPercentage <= 20 }?.let {
                    "${button.name} battery ${it.estimatedPercentage}%"
                }
            }
            binding?.tvFlicStatus?.text = buildString {
                append("$ready of ${buttons.size} connected and ready")
                if (low.isNotEmpty()) append("\nWarning: ${low.joinToString()}")
            }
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
            button.removeListener(statusListener)
            button.disconnectOrAbortPendingConnection()
            Flic2Manager.getInstance().forgetButton(button)
            Toast.makeText(requireContext(), "Forgot button ${button.name}", Toast.LENGTH_SHORT).show()
            updateButtonList()
            if (Flic2Manager.getInstance().buttons.isEmpty()) {
                requireContext().stopService(
                    android.content.Intent(requireContext(), Flic2SampleService::class.java)
                )
            }
            binding?.tvFlicStatus?.text = "Button forgotten. Wait a few seconds, then hold the Flic for 7 seconds and press Scan."
        }



    



        private fun startScan() {
            if (scanInProgress) {
                Toast.makeText(requireContext(), "A Flic scan is already running.", Toast.LENGTH_SHORT).show()
                return
            }
            scanInProgress = true
            binding?.btnScan?.isEnabled = false
            binding?.tvFlicStatus?.text = "Preparing Bluetooth for pairing..."

            val manager = Flic2Manager.getInstance()
            val existingButtons = manager.buttons.toList()
            var connectionsRestored = false

            fun restoreExistingConnections() {
                if (connectionsRestored) return
                connectionsRestored = true
                existingButtons.forEach { button ->
                    try { button.connect() } catch (e: Exception) {
                        Log.w("Flic2", "Could not reconnect ${button.bdAddr} after scan", e)
                    }
                }
                context?.let { FlicDiagnostics.record(it, "pairing scan finished; reconnecting ${existingButtons.size} existing button(s)") }
            }

            // Some older Android Bluetooth stacks (notably this Huawei/Android 9
            // device) time out a new Flic GATT pairing while two existing Flic
            // GATT links remain active. Release them only for the duration of the
            // scan, then restore every existing desired connection in onComplete.
            existingButtons.forEach { button ->
                try { button.disconnectOrAbortPendingConnection() } catch (e: Exception) {
                    Log.w("Flic2", "Could not pause ${button.bdAddr} before scan", e)
                }
            }
            FlicDiagnostics.record(requireContext(), "pairing scan requested; paused ${existingButtons.size} existing button(s)")

            Handler(Looper.getMainLooper()).postDelayed({
                if (!isAdded || !scanInProgress) {
                    restoreExistingConnections()
                    return@postDelayed
                }
                binding?.tvFlicStatus?.text = "Scanning... Hold the new Flic for 7 seconds."

                try {
                    manager.startScan(object : Flic2ScanCallback {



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
                    scanInProgress = false
                    binding?.btnScan?.isEnabled = true
                    restoreExistingConnections()
                    context?.let { FlicDiagnostics.record(it, "pairing scan complete result=$result subCode=$subCode button=${button?.bdAddr ?: "none"}") }
                    if (result == MainActivity.RESULT_SUCCESS && button != null) {



                        (activity as? MainActivity)?.connectFlicButton(button)



                        binding?.tvFlicStatus?.text = "Paired with ${button.name}"



                        updateButtonList()



                    } else {
                        val error = scanErrorMessage(result, subCode)
                        Log.e("Flic2", "Settings scan failed: result=$result subCode=$subCode: $error")
                        binding?.tvFlicStatus?.text = error
                        // Pairing may finish after this dialog has been closed or
                        // recreated. Never crash the app from a stale callback.
                        context?.let { Toast.makeText(it, error, Toast.LENGTH_LONG).show() }
                    }



                }

                override fun onAskToAcceptPairRequest() {
                    binding?.tvFlicStatus?.text = "Accept Pair & Connect in Android Bluetooth settings."
                    context?.let {
                        FlicDiagnostics.record(it, "system pairing confirmation requested; opening Bluetooth settings")
                        Toast.makeText(it, "Tap Pair or Pair & Connect in Bluetooth settings", Toast.LENGTH_LONG).show()
                    }
                    try {
                        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    } catch (e: Exception) {
                        Log.e("Flic2", "Could not open Bluetooth settings for pairing confirmation", e)
                    }
                }



                    })
                } catch (e: Exception) {
                    scanInProgress = false
                    binding?.btnScan?.isEnabled = true
                    restoreExistingConnections()
                    Log.e("Flic2", "Could not start pairing scan", e)
                    binding?.tvFlicStatus?.text = "Could not start Bluetooth scan. Try again."
                }
            }, 1500L)



        }

        private fun scanErrorMessage(result: Int, subCode: Int): String = when (result) {
            MainActivity.RESULT_FAILED_ALREADY_RUNNING -> "A Flic scan is already running. Please wait."
            MainActivity.RESULT_FAILED_BLUETOOTH_OFF -> "Bluetooth is off. Turn it on and try again."
            MainActivity.RESULT_FAILED_SCAN_ERROR -> "Android could not start Bluetooth scanning. Wait 30 seconds and try once."
            MainActivity.RESULT_FAILED_NO_NEW_BUTTONS_FOUND -> "No new Flic found. Hold it for 7 seconds until it blinks."
            MainActivity.RESULT_FAILED_BUTTON_ALREADY_CONNECTED_TO_OTHER_DEVICE -> "This Flic is connected to another phone, tablet, or computer. Turn Bluetooth off on that device, then hold the Flic for 7 seconds and scan again."
            MainActivity.RESULT_FAILED_CONNECT_TIMED_OUT -> "The Flic was found, but connecting timed out. Put it closer and try again."
            MainActivity.RESULT_FAILED_VERIFY_TIMED_OUT -> "The Flic was found, but verification timed out. Try again."
            MainActivity.RESULT_SYSTEM_PAIRING_DIALOG_NOT_ACCEPTED -> "Pairing was not accepted. Scan again and accept Android's pairing dialog."
            io.flic.flic2libandroid.Flic2ButtonListener.FAILURE_BUTTON_NOT_IN_PAIRABLE_MODE ->
                "Flic found, but it is not in pairing mode. Hold it for 7 seconds until it flashes, release it, then scan immediately."
            else -> "Flic scan failed (code $result/$subCode)."
        }



    



        private fun saveActionMapping(button: Flic2Button, event: FlicButtonEvent, action: FlicAction) {



            val key = "${button.bdAddr}_${event.name}"



            prefs.edit().putString(key, action.name).apply()



        }



    



        private fun saveDisabledState(button: Flic2Button, isDisabled: Boolean) {



            val key = "disabled_${button.bdAddr}"



            prefs.edit().putBoolean(key, isDisabled).apply()

            if (isDisabled) {
                button.disconnectOrAbortPendingConnection()
                Toast.makeText(requireContext(), "${button.name} released from this device", Toast.LENGTH_SHORT).show()
            } else {
                button.connect()
                ContextCompat.startForegroundService(
                    requireContext(),
                    android.content.Intent(requireContext(), Flic2SampleService::class.java)
                )
                Toast.makeText(requireContext(), "Connecting ${button.name} on this device", Toast.LENGTH_SHORT).show()
            }
            refreshStatusOnUiThread()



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
            buttons.forEach { it.removeListener(statusListener) }
            super.onDestroyView()



            _binding = null



        }



    }
