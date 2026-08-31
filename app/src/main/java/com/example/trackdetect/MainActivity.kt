package com.example.trackdetect

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.location.LocationManager // <-- NEW: Required for Location Services Check
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import com.example.trackdetect.data.HistoryEntry
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.example.trackdetect.ui.history.HistoryFragment
import com.example.trackdetect.ui.settings.SettingsFragment
// --- REQUIRED GSON IMPORTS ---
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
// -----------------------------

// Utility extension function
fun Context.dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()
fun View.dpToPx(dp: Int): Int = context.dpToPx(dp)

class MainActivity : AppCompatActivity() {

    private val TAG = "TrackerApp"

    // --- UI Components ---
    private lateinit var scanButton: Button
    private lateinit var deviceListLayout: LinearLayout
    private lateinit var mainStatusLayout: LinearLayout
    private lateinit var detectionStatusTitle: TextView
    private lateinit var detectionStatusSubtitle: TextView
    private lateinit var bluetoothIcon: ImageView
    private lateinit var bottomNavigationView: com.google.android.material.bottomnavigation.BottomNavigationView

    // References to the main layout elements (now resolved by activity_main.xml)
    private lateinit var fragmentContainer: FrameLayout
    private lateinit var mainContentScrollView: ScrollView

    // --- Bluetooth ---
    private var isScanning = false
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bleScanner: BluetoothLeScanner? = null
    private val scanHandler = Handler(Looper.getMainLooper())
    private val scanDuration: Long = 10000 // Scan for 10 seconds

    // --- Data structures and Persistence ---
    private val detectedDevices = mutableMapOf<String, DeviceInfo>()
    private val detectionHistory = mutableListOf<HistoryEntry>()
    private lateinit var sharedPreferences: SharedPreferences
    private val PREFS_NAME = "TrackerDetectorPrefs"
    private val HISTORY_KEY = "DetectionHistoryList"


    companion object {
        // Static reference for fragments to access the history list (read-only access)
        var HISTORY_LOG: List<HistoryEntry> = emptyList()
    }

    // Device information data class
    data class DeviceInfo(
        val name: String,
        val macAddress: String,
        var rssi: Int,
        val firstSeen: Long,
        var lastSeen: Long,
        val manufacturerData: String,
        var isSuspicious: Boolean,
        var deviceView: View? = null // Reference to the view for easy updates
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Initialize SharedPreferences
        sharedPreferences = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Load history from SharedPreferences on startup
        loadDetectionHistory()

        // Initialize History Log Static Reference
        HISTORY_LOG = detectionHistory

        // Initialize UI components
        scanButton = findViewById(R.id.scan_button)
        deviceListLayout = findViewById(R.id.device_list_layout)
        mainStatusLayout = findViewById(R.id.main_status_layout)
        detectionStatusTitle = findViewById(R.id.detection_status_title)
        detectionStatusSubtitle = findViewById(R.id.detection_status_subtitle)
        bluetoothIcon = findViewById(R.id.bluetooth_icon)

        // Initialize Navigation and Fragment references
        bottomNavigationView = findViewById(R.id.bottom_navigation)
        fragmentContainer = findViewById(R.id.fragment_container)
        mainContentScrollView = findViewById(R.id.main_content_scrollview)


        // Set initial status (this relies on the views being initialized above)
        updateStatus(
            "Ready to Scan",
            "Press the button to start detecting nearby Bluetooth Low Energy devices.",
            R.drawable.ic_bluetooth_24
        )

        // Setup Bottom Navigation
        bottomNavigationView.setOnItemSelectedListener { item: MenuItem ->
            when (item.itemId) {
                R.id.navigation_home -> {
                    showHomeContent()
                    true
                }
                R.id.navigation_history -> {
                    showFragment(HistoryFragment())
                    true
                }
                R.id.navigation_settings -> {
                    showFragment(SettingsFragment())
                    true
                }
                else -> false
            }
        }

        // Ensure the home view is visible initially
        showHomeContent()

        // Set up Scan Button listener
        scanButton.setOnClickListener {
            if (isScanning) {
                stopBleScan()
            } else {
                startBleScan()
            }
        }

        // Initialize Bluetooth components
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter

        // Request permissions
        checkBluetoothPermissions()
    }

    // --- NAVIGATION FIX: Handle back press from a fragment to return to home ---
    override fun onBackPressed() {
        if (fragmentContainer.visibility == View.VISIBLE) {
            // If a fragment is visible, navigate back to Home
            showHomeContent()
            bottomNavigationView.selectedItemId = R.id.navigation_home
        } else {
            // If on the home screen, allow default back behavior (exit app)
            super.onBackPressed()
        }
    }
    // -------------------------------------------------------------------------


    // --- CRITICAL LIFECYCLE FIXES ---

    override fun onPause() {
        super.onPause()
        // Stop scan when the user navigates away from the app
        stopBleScan(isAppPausing = true)

        // Explicitly clear all dynamic views when leaving the home screen
        deviceListLayout.removeAllViews()

        // Save history in case the app is killed while paused
        saveDetectionHistory()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Stop the BLE scanner and remove all pending Handler callbacks
        stopBleScan(isAppPausing = true)
        scanHandler.removeCallbacksAndMessages(null)
    }

    // --- Persistence Logic ---
    private fun saveDetectionHistory() {
        // GSON is now available thanks to the Gradle fix
        val json = Gson().toJson(detectionHistory)
        sharedPreferences.edit().putString(HISTORY_KEY, json).apply()
        Log.d(TAG, "Detection history saved: ${detectionHistory.size} entries.")
    }

    private fun loadDetectionHistory() {
        val json = sharedPreferences.getString(HISTORY_KEY, null)
        if (json != null) {
            // Use TypeToken to get the correct generic type for Gson deserialization
            val type = object : TypeToken<MutableList<HistoryEntry>>() {}.type
            try {
                // GSON is now available thanks to the Gradle fix
                val loadedList: MutableList<HistoryEntry>? = Gson().fromJson(json, type)
                if (loadedList != null) {
                    detectionHistory.clear()
                    detectionHistory.addAll(loadedList)
                    Log.d(TAG, "Detection history loaded: ${loadedList.size} entries.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading history from JSON: ${e.message}")
            }
        }
    }

    // --- Navigation and UI Helpers ---

    private fun showHomeContent() {
        // 1. Set visibility for all main content first
        mainContentScrollView.visibility = View.VISIBLE
        scanButton.visibility = View.VISIBLE
        fragmentContainer.visibility = View.GONE

        // 2. Explicitly reset the home screen status upon return.
        // This ensures the TextViews are ready before being updated.
        updateStatus(
            "Ready to Scan",
            "Press the button to start detecting nearby Bluetooth Low Energy devices.",
            R.drawable.ic_bluetooth_24
        )

        // 3. REMOVED THE DANGEROUS RECURSIVE CHECK:
        // This block caused the infinite loop and must be removed.
        // if (bottomNavigationView.selectedItemId != R.id.navigation_home) {
        //     bottomNavigationView.selectedItemId = R.id.navigation_home
        // }
    }

    private fun showFragment(fragment: Fragment) {
        // Stop scanning immediately before the UI is hidden.
        stopBleScan(isAppPausing = true)

        // Hide Main content, show Fragment container
        mainContentScrollView.visibility = View.GONE
        scanButton.visibility = View.GONE
        fragmentContainer.visibility = View.VISIBLE

        supportFragmentManager.commit {
            setReorderingAllowed(true)
            replace(R.id.fragment_container, fragment)
        }
    }

    // Public function to clear history from settings fragment
    fun clearDetectionHistory() {
        detectionHistory.clear()
        // Update the static reference
        HISTORY_LOG = emptyList()
        // Also clear the data from SharedPreferences
        sharedPreferences.edit().remove(HISTORY_KEY).apply()
        // Notify the user
        Toast.makeText(this, "Detection history cleared successfully.", Toast.LENGTH_SHORT).show()
    }

    // --- Location Check (Critical for modern BLE scanning) ---
    private fun isLocationEnabled(): Boolean {
        // Required for BLE scanning on Android 6.0+
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        // Check for both GPS and Network providers as required by BLE
        return locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }

    // --- BLE Scanning Logic ---

    // Permission launcher
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (allGranted) {
            startBleScan()
        } else {
            Toast.makeText(this, "Bluetooth permissions are required to scan.", Toast.LENGTH_LONG).show()
            updateStatus(
                "Permission Denied",
                "Cannot perform scan without required Bluetooth permissions.",
                R.drawable.ic_error_24
            )
        }
    }

    private fun checkBluetoothPermissions() {
        // Determine required permissions based on Android version
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

        val neededPermissions = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()

        if (neededPermissions.isNotEmpty()) {
            requestPermissionLauncher.launch(neededPermissions)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter!!.isEnabled) {
            Toast.makeText(this, "Bluetooth is disabled or not available.", Toast.LENGTH_LONG).show()
            updateStatus(
                "Bluetooth Off",
                "Please enable Bluetooth to start scanning.",
                R.drawable.ic_bluetooth_disabled_24
            )
            return
        }

        // ** NEW CRITICAL CHECK: Location Services **
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !isLocationEnabled()) {
            Toast.makeText(this, "Location Services (GPS) must be enabled for scanning.", Toast.LENGTH_LONG).show()
            updateStatus(
                "Location Required",
                "Please enable Location Services/GPS in your device settings to scan.",
                R.drawable.ic_error_24
            )
            return
        }
        // -----------------------------------------

        if (isScanning) return

        // Clear previous results on the main screen
        detectedDevices.clear()
        deviceListLayout.removeAllViews()

        bleScanner = bluetoothAdapter?.bluetoothLeScanner
        if (bleScanner == null) {
            Toast.makeText(this, "BLE Scanner not available. Check device support.", Toast.LENGTH_LONG).show()
            return
        }

        // --- ENHANCED CRASH PROTECTION ---
        try {
            // This is the call that throws SecurityException if permissions are missing.
            bleScanner?.startScan(scanCallback)

            // If the scan starts successfully, update UI state
            isScanning = true
            scanButton.text = "STOP SCAN"
            scanButton.setBackgroundColor(ContextCompat.getColor(this, R.color.app_red))
            updateStatus(
                "Scanning...",
                "Searching for nearby devices (10 seconds remaining).",
                R.drawable.ic_scan_24
            )

            // Stop scan after duration
            scanHandler.postDelayed({
                // Check if the activity is finishing before trying to stop the scan and update UI
                if (!isFinishing && !isDestroyed) {
                    stopBleScan()
                }
            }, scanDuration)

            Log.i(TAG, "BLE Scan Started successfully.")

        } catch (e: SecurityException) {
            // This catches the most common crash reason: Missing runtime permission
            Log.e(TAG, "BLE Scan failed due to SecurityException. Permissions denied.", e)
            Toast.makeText(this, "Permission Error: Bluetooth permissions required.", Toast.LENGTH_LONG).show()
            updateStatus(
                "Permission Error",
                "Cannot scan. Ensure all location and Bluetooth permissions are granted.",
                R.drawable.ic_error_24
            )
            // Immediately reset state if an error occurs
            isScanning = false
            scanButton.text = "START SCAN"
            scanButton.setBackgroundColor(ContextCompat.getColor(this, R.color.app_blue))

        } catch (e: Exception) {
            // Catch any other unexpected exceptions
            Log.e(TAG, "An unknown error occurred during BLE Scan start.", e)
            Toast.makeText(this, "Scan failed due to an unexpected error: ${e.message}", Toast.LENGTH_LONG).show()
            isScanning = false
            scanButton.text = "START SCAN"
            scanButton.setBackgroundColor(ContextCompat.getColor(this, R.color.app_blue))
        }
        // ------------------------------------
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan(isAppPausing: Boolean = false) {
        if (!isScanning) return

        isScanning = false
        scanHandler.removeCallbacksAndMessages(null) // Stop the handler timer

        // Safety check: Only attempt to stop the scan if the scanner was initialized
        try {
            bleScanner?.stopScan(scanCallback)
            Log.i(TAG, "BLE Scan Stopped.")
        } catch (e: SecurityException) {
            Log.e(TAG, "Failed to stop scan due to SecurityException.", e)
            // Continue with UI update even if stopping fails
        }

        // Only update the UI if the app isn't being backgrounded or destroyed
        if (!isAppPausing) {
            scanButton.text = "START SCAN"
            scanButton.setBackgroundColor(ContextCompat.getColor(this, R.color.app_blue))

            // Update UI based on results
            val totalCount = detectedDevices.size
            val suspiciousCount = detectedDevices.values.count { it.isSuspicious }

            // Log the overall scan result
            logHistoryEvent(
                deviceName = "Scan Summary",
                macAddress = "N/A",
                rssi = 0, // Not applicable
                isSuspicious = (suspiciousCount > 0), // Suspicious if any device was suspicious
                eventDetails = if (suspiciousCount > 0)
                    "Scan finished. Found $suspiciousCount suspicious devices out of $totalCount total."
                else
                    "Scan finished. Found $totalCount devices, all normal."
            )

            if (totalCount > 0) {
                updateStatus(
                    "Scan Finished. Found $totalCount devices.",
                    if (suspiciousCount > 0) "WARNING: $suspiciousCount suspicious devices detected!" else "No suspicious devices found.",
                    if (suspiciousCount > 0) R.drawable.ic_warning_24 else R.drawable.ic_security_24
                )
            } else {
                updateStatus(
                    "Scan Finished. Found 0 devices.",
                    "No Devices Found",
                    R.drawable.ic_bluetooth_24
                )
            }
        } else {
            // When pausing, reset the button state but don't log a finished scan
            scanButton.text = "START SCAN"
            scanButton.setBackgroundColor(ContextCompat.getColor(this, R.color.app_blue))
        }
    }

    // --- History Logging ---
    private fun logHistoryEvent(
        deviceName: String,
        macAddress: String,
        rssi: Int,
        isSuspicious: Boolean,
        eventDetails: String
    ) {
        val entry = HistoryEntry(
            id = System.currentTimeMillis(), // Unique ID based on timestamp
            deviceName = deviceName,
            macAddress = macAddress,
            rssi = rssi,
            timestamp = System.currentTimeMillis(),
            isSuspicious = isSuspicious,
            eventDetails = eventDetails
        )
        detectionHistory.add(0, entry) // Add to the start (most recent first)
        // Update the static reference accessible by the Fragment
        HISTORY_LOG = detectionHistory.toList()
        // Save history immediately after adding a new entry
        saveDetectionHistory()
    }

    // --- Scan Callback and Device Processing ---

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            super.onScanResult(callbackType, result)
            // Ensure all UI-related processing runs on the Main/UI thread
            // and only if the Activity is still alive.
            if (!isFinishing && !isDestroyed) {
                runOnUiThread {
                    processScanResult(result)
                }
            }
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            super.onBatchScanResults(results)
            // Ensure all UI-related processing runs on the Main/UI thread
            if (!isFinishing && !isDestroyed) {
                runOnUiThread {
                    results.forEach { processScanResult(it) }
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "Scan failed: $errorCode")
            // CRASH PREVENTION: Check lifecycle before calling stopBleScan
            if (!isFinishing && !isDestroyed) {
                runOnUiThread {
                    stopBleScan()
                    updateStatus(
                        "Scan Failed (Error: $errorCode)",
                        "An error occurred during the Bluetooth scan.",
                        R.drawable.ic_error_24
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission") // Added because result.device.name requires BLUETOOTH_CONNECT/SCAN
    private fun processScanResult(result: ScanResult) {
        // NOTE: This function is now guaranteed to run on the Main/UI thread.
        val macAddress = result.device.address
        val rssi = result.rssi
        val deviceName = result.device.name ?: "Unknown Device" // Default name updated
        val currentTime = System.currentTimeMillis()
        val manufacturerData = result.scanRecord?.manufacturerSpecificData?.toString() ?: "None"

        val isSuspicious = determineSuspicious(result)

        if (detectedDevices.containsKey(macAddress)) {
            // Update existing device
            val info = detectedDevices.getValue(macAddress)
            info.rssi = rssi
            info.lastSeen = currentTime
            info.isSuspicious = info.isSuspicious || isSuspicious // Once suspicious, always suspicious in this scan

            // Update the existing view
            // Safety check: The parent layout must be attached to update children
            info.deviceView?.let {
                if (deviceListLayout.isAttachedToWindow) {
                    updateDeviceCard(it, info)
                }
            }

        } else {
            // Add new device
            val info = DeviceInfo(
                name = deviceName,
                macAddress = macAddress,
                rssi = rssi,
                firstSeen = currentTime,
                lastSeen = currentTime,
                manufacturerData = manufacturerData,
                isSuspicious = isSuspicious
            )

            // Safety check: Only create and add views if the UI is still active
            if (deviceListLayout.isAttachedToWindow) {
                val newView = createDeviceCard(info)
                info.deviceView = newView // Store the view reference
                detectedDevices[macAddress] = info
                deviceListLayout.addView(newView)
            } else {
                // Device was detected, but we skip UI update as activity is likely shutting down.
                detectedDevices[macAddress] = info
            }

            // Log the first time a device is detected
            logHistoryEvent(
                deviceName = deviceName,
                macAddress = macAddress,
                rssi = rssi,
                isSuspicious = isSuspicious,
                eventDetails = if (isSuspicious)
                    "First detection: Possible tracker at RSSI $rssi dBm."
                else
                    "First detection: Standard device at RSSI $rssi dBm."
            )
        }
    }

    private fun determineSuspicious(result: ScanResult): Boolean {
        // Basic heuristic: check for common tracker manufacturer data or names
        val name = result.device.name?.lowercase()
        if (name != null && (name.contains("airtag") || name.contains("tile"))) return true

        // Check for specific Apple manufacturer data (0x004C) which often precedes AirTags/FindMy protocol
        val scanRecord = result.scanRecord
        val manufacturerData = scanRecord?.getManufacturerSpecificData(0x004C)
        if (manufacturerData != null) return true // Placeholder check for Apple mfg data

        return false
    }

    // --- UI Update Logic ---

    private fun updateDeviceCard(view: View, info: DeviceInfo) {
        // Find existing TextViews using the custom IDs defined in ids.xml
        val nameTextView = view.findViewById<TextView>(R.id.device_name_text)
        val macTextView = view.findViewById<TextView>(R.id.device_mac_text)
        val badgeTextView = view.findViewById<TextView>(R.id.status_badge)
        val iconImageView = view.findViewById<ImageView>(R.id.device_icon)

        // Update content
        nameTextView.text = "${info.name} (${info.rssi} dBm)"
        macTextView.text = info.macAddress

        // Update suspicious status and badge visibility
        if (info.isSuspicious) {
            badgeTextView.visibility = View.VISIBLE
            iconImageView.setImageResource(R.drawable.ic_warning_24)
            iconImageView.setColorFilter(ContextCompat.getColor(this, R.color.app_red))
        } else {
            badgeTextView.visibility = View.GONE
            iconImageView.setImageResource(R.drawable.ic_bluetooth_24)
            iconImageView.setColorFilter(ContextCompat.getColor(this, R.color.app_blue))
        }
    }

    // Improved function for creating a device card dynamically
    private fun createDeviceCard(info: DeviceInfo): View {
        val context = this
        val cardLayout = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = context.dpToPx(8) // Spacing between cards
            }
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL

            // Apply card styling
            background = ContextCompat.getDrawable(context, R.drawable.rounded_background)
            setPadding(context.dpToPx(16), context.dpToPx(16), context.dpToPx(16), context.dpToPx(16))
            elevation = context.dpToPx(2).toFloat() // Subtle shadow
        }

        // 1. Icon (ImageView)
        val iconImageView = ImageView(context).apply {
            id = R.id.device_icon
            layoutParams = LinearLayout.LayoutParams(context.dpToPx(32), context.dpToPx(32)).apply {
                marginEnd = context.dpToPx(12)
            }
            setImageResource(if (info.isSuspicious) R.drawable.ic_warning_24 else R.drawable.ic_bluetooth_24)
            setColorFilter(ContextCompat.getColor(context, if (info.isSuspicious) R.color.app_red else R.color.app_blue))
        }
        cardLayout.addView(iconImageView)

        // 2. Text Container (Vertical LinearLayout)
        val textContainer = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1.0f // Takes remaining space
            ).apply {
                // No margin needed here
            }
            orientation = LinearLayout.VERTICAL
        }
        cardLayout.addView(textContainer)

        // 2a. Name/RSSI Text
        val nameTextView = TextView(context).apply {
            id = R.id.device_name_text
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            text = "${info.name} (${info.rssi} dBm)"
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.darker_gray))
            typeface = Typeface.DEFAULT_BOLD
        }
        textContainer.addView(nameTextView)

        // 2b. MAC Address Text
        val macTextView = TextView(context).apply {
            id = R.id.device_mac_text
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            text = info.macAddress
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.gray))
        }
        textContainer.addView(macTextView)

        // 3. Status Badge (TextView)
        val badgeTextView = TextView(context).apply {
            id = R.id.status_badge
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                // Margin to push it away from the text container
                marginStart = context.dpToPx(8)
            }
            text = "SUSPICIOUS"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.white))
            setBackgroundResource(R.drawable.rounded_badge_background)
            setPadding(context.dpToPx(6), context.dpToPx(3), context.dpToPx(6), context.dpToPx(3))
            gravity = Gravity.CENTER
            visibility = if (info.isSuspicious) View.VISIBLE else View.GONE
        }
        cardLayout.addView(badgeTextView)

        return cardLayout
    }

    private fun updateStatus(title: String, subtitle: String, iconResId: Int) {
        // CRASH PREVENTION: Only proceed if the Activity is active
        if (isFinishing || isDestroyed) return

        // CRASH FIX: Wrap UI access in a try-catch block as a final guardrail against
        // unexpected NullPointerException during rapid view transition/destruction.
        try {
            val context = this
            val iconColor = when (iconResId) {
                R.drawable.ic_warning_24 -> R.color.app_red
                R.drawable.ic_security_24 -> R.color.app_green
                else -> R.color.app_blue
            }

            detectionStatusTitle.text = title
            detectionStatusSubtitle.text = subtitle
            bluetoothIcon.setImageResource(iconResId)
            bluetoothIcon.setColorFilter(ContextCompat.getColor(context, iconColor))
        } catch (e: Exception) {
            Log.e(TAG, "UI Update Failed: Likely Null View Reference during Navigation. Skipping update.", e)
            // Do not crash; fail silently.
        }
    }
}