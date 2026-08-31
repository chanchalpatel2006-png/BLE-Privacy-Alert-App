package com.example.trackdetect.ui.history

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.trackdetect.MainActivity
import com.example.trackdetect.R

class HistoryFragment : Fragment(R.layout.fragment_history) {

    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: HistoryAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        recyclerView = view.findViewById(R.id.history_recycler_view)

        // 1. Get data from the static log in MainActivity
        val historyData = MainActivity.HISTORY_LOG

        // 2. Setup Adapter and RecyclerView
        // The adapter handles sorting the list by timestamp internally
        adapter = HistoryAdapter(requireContext(), historyData)

        recyclerView.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@HistoryFragment.adapter
        }

        // Note: For simplicity, the list updates only when the fragment is created.
        // If the user navigates back to Home and scans, they must return to History
        // to see the refresh.
    }

    // We update the adapter's list when the fragment resumes (navigated back to it)
    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) {
            adapter.updateList(MainActivity.HISTORY_LOG)
        }
    }
}