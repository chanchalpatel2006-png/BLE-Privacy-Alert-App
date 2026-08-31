package com.example.trackdetect.data

/**
 * Data class representing a single event recorded in the detection history.
 */
data class HistoryEntry(
    val id: Long = 0,
    val deviceName: String,
    val macAddress: String,
    val rssi: Int,
    val timestamp: Long,
    val isSuspicious: Boolean,
    val eventDetails: String
)