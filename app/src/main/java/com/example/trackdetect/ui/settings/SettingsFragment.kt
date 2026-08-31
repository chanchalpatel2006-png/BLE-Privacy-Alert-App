package com.example.trackdetect.ui.settings

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.example.trackdetect.MainActivity
import com.example.trackdetect.R

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val clearHistoryButton: TextView = view.findViewById(R.id.clear_history_button)

        clearHistoryButton.setOnClickListener {
            showClearHistoryConfirmation()
        }
    }

    private fun showClearHistoryConfirmation() {
        // We need to get the MainActivity context to call the function and show the AlertDialog
        val activity = activity as? MainActivity

        if (activity == null) return

        AlertDialog.Builder(activity)
            .setTitle("Confirm Deletion")
            .setMessage("Are you sure you want to clear all detection history? This action cannot be undone.")
            .setPositiveButton("Clear History") { dialog, which ->
                // User confirmed, call the clearing function in MainActivity
                activity.clearDetectionHistory()
            }
            .setNegativeButton("Cancel") { dialog, which ->
                // Do nothing
                dialog.dismiss()
            }
            .show()
    }
}