package com.example.trackdetect.ui.history

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.trackdetect.R
import com.example.trackdetect.data.HistoryEntry
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

class HistoryAdapter(
    private val context: Context,
    private var historyList: List<HistoryEntry>
) : RecyclerView.Adapter<HistoryAdapter.HistoryViewHolder>() {

    class HistoryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView = itemView.findViewById(R.id.history_icon)
        val name: TextView = itemView.findViewById(R.id.history_device_name)
        val details: TextView = itemView.findViewById(R.id.history_mac_address)
        val timestamp: TextView = itemView.findViewById(R.id.history_timestamp)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_history_entry, parent, false)
        return HistoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
        val entry = historyList[position]

        // 1. Set Status Icon and Color
        if (entry.isSuspicious) {
            holder.icon.setImageResource(R.drawable.ic_warning_24)
            holder.icon.setColorFilter(ContextCompat.getColor(context, R.color.app_red))
        } else {
            // Use the check circle icon for successful/normal detections
            holder.icon.setImageResource(R.drawable.ic_check_circle_24)
            holder.icon.setColorFilter(ContextCompat.getColor(context, R.color.app_green))
        }

        // 2. Set Text Content
        holder.name.text = entry.deviceName
        holder.details.text = entry.eventDetails

        // 3. Format and Set Timestamp
        holder.timestamp.text = formatTimestampRelative(entry.timestamp)
    }

    override fun getItemCount(): Int = historyList.size

    fun updateList(newList: List<HistoryEntry>) {
        historyList = newList.sortedByDescending { it.timestamp }
        notifyDataSetChanged()
    }

    // Helper function to format timestamp (e.g., "5 min ago")
    private fun formatTimestampRelative(timestamp: Long): String {
        val diff = System.currentTimeMillis() - timestamp

        return when {
            diff < TimeUnit.MINUTES.toMillis(1) -> "Just now"
            diff < TimeUnit.HOURS.toMillis(1) -> "${TimeUnit.MILLISECONDS.toMinutes(diff)} min ago"
            diff < TimeUnit.DAYS.toMillis(1) -> "${TimeUnit.MILLISECONDS.toHours(diff)} hr ago"
            else -> SimpleDateFormat("MMM dd", Locale.getDefault()).format(Date(timestamp))
        }
    }
}