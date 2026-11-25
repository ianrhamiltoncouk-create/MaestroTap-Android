package com.maestrotap.app

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import io.flic.flic2libandroid.Flic2Button

class FlicButtonAdapter(
    private val context: Context,
    private val buttons: List<Flic2Button>,
    private val actionMappings: MutableMap<String, FlicAction>,
    private val disabledButtons: MutableSet<String>,
    private val onActionSelected: (button: Flic2Button, event: FlicButtonEvent, action: FlicAction) -> Unit,
    private val onDisabledChanged: (button: Flic2Button, isDisabled: Boolean) -> Unit,
    private val onRefreshButtonClicked: (button: Flic2Button) -> Unit,
    private val onForgetButtonClicked: (button: Flic2Button) -> Unit
) : RecyclerView.Adapter<FlicButtonAdapter.ViewHolder>() {

    private val actions = FlicAction.values()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(context).inflate(R.layout.item_flic_button, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val button = buttons[position]
        holder.bind(button)
    }

    override fun getItemCount(): Int = buttons.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val nameTextView: TextView = itemView.findViewById(R.id.tvFlicButtonName)
        private val statusTextView: TextView = itemView.findViewById(R.id.tvFlicButtonStatus)
        private val singleClickSpinner: Spinner = itemView.findViewById(R.id.spnSingleClick)
        private val doubleClickSpinner: Spinner = itemView.findViewById(R.id.spnDoubleClick)
        private val holdSpinner: Spinner = itemView.findViewById(R.id.spnHold)
        private val disableSwitch: android.widget.Switch = itemView.findViewById(R.id.swDisableButton)
        private val refreshButton: android.widget.ImageButton = itemView.findViewById(R.id.btnRefreshFlic)
        private val forgetButton: android.widget.ImageButton = itemView.findViewById(R.id.btnForget)

        fun bind(button: Flic2Button) {
            nameTextView.text = button.name
            
            val status = when (button.connectionState) {
                Flic2Button.CONNECTION_STATE_DISCONNECTED -> "Disconnected"
                Flic2Button.CONNECTION_STATE_CONNECTING -> "Connecting..."
                Flic2Button.CONNECTION_STATE_CONNECTED_STARTING -> "Connected, preparing..."
                Flic2Button.CONNECTION_STATE_CONNECTED_READY -> "Connected and ready"
                else -> "Unknown (${button.connectionState})"
            }
            statusTextView.text = status
            statusTextView.setTextColor(if (button.connectionState == Flic2Button.CONNECTION_STATE_CONNECTED_READY)
                context.getColor(android.R.color.holo_green_light) else context.getColor(android.R.color.darker_gray))

            disableSwitch.setOnCheckedChangeListener(null)
            disableSwitch.isChecked = disabledButtons.contains(button.bdAddr)
            
            // Dim the UI if disabled
            val alpha = if (disableSwitch.isChecked) 0.5f else 1.0f
            singleClickSpinner.alpha = alpha
            doubleClickSpinner.alpha = alpha
            holdSpinner.alpha = alpha
            
            disableSwitch.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) {
                    disabledButtons.add(button.bdAddr)
                } else {
                    disabledButtons.remove(button.bdAddr)
                }
                
                val newAlpha = if (isChecked) 0.5f else 1.0f
                singleClickSpinner.alpha = newAlpha
                doubleClickSpinner.alpha = newAlpha
                holdSpinner.alpha = newAlpha
                refreshButton.isEnabled = !isChecked
                refreshButton.alpha = newAlpha
                
                onDisabledChanged(button, isChecked)
            }

            setupSpinner(singleClickSpinner, button, FlicButtonEvent.SINGLE_CLICK)
            setupSpinner(doubleClickSpinner, button, FlicButtonEvent.DOUBLE_CLICK)
            setupSpinner(holdSpinner, button, FlicButtonEvent.HOLD)

            refreshButton.isEnabled = !disableSwitch.isChecked
            refreshButton.alpha = if (disableSwitch.isChecked) 0.5f else 1.0f
            refreshButton.setOnClickListener {
                onRefreshButtonClicked(button)
            }

            forgetButton.setOnClickListener {
                onForgetButtonClicked(button)
            }
        }

        private fun setupSpinner(spinner: Spinner, button: Flic2Button, event: FlicButtonEvent) {
            val adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, actions.map { it.displayName })
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinner.adapter = adapter

            val key = "${button.bdAddr}_${event.name}"
            val selectedAction = actionMappings[key] ?: FlicAction.NONE
            spinner.setSelection(actions.indexOf(selectedAction))

            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val action = actions[position]
                    actionMappings[key] = action
                    onActionSelected(button, event, action)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
    }
}

enum class FlicButtonEvent {
    SINGLE_CLICK,
    DOUBLE_CLICK,
    HOLD
}

enum class FlicAction(val displayName: String) {
    NONE("None"),
    VOLUME_UP("Volume Up"),
    VOLUME_DOWN("Volume Down"),
    STOP("Stop"),
    PLAY_PAUSE("Play / Pause"),
    SKIP_FORWARD("Skip Forward"),
    SKIP_BACKWARD("Skip Backward")
}
