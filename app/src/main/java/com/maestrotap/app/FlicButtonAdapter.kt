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
    private val onActionSelected: (button: Flic2Button, event: FlicButtonEvent, action: FlicAction) -> Unit,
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
        private val singleClickSpinner: Spinner = itemView.findViewById(R.id.spnSingleClick)
        private val doubleClickSpinner: Spinner = itemView.findViewById(R.id.spnDoubleClick)
        private val holdSpinner: Spinner = itemView.findViewById(R.id.spnHold)
        private val forgetButton: android.widget.ImageButton = itemView.findViewById(R.id.btnForget)

        fun bind(button: Flic2Button) {
            nameTextView.text = button.name

            setupSpinner(singleClickSpinner, button, FlicButtonEvent.SINGLE_CLICK)
            setupSpinner(doubleClickSpinner, button, FlicButtonEvent.DOUBLE_CLICK)
            setupSpinner(holdSpinner, button, FlicButtonEvent.HOLD)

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