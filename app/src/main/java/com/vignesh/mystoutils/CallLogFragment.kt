package com.vignesh.mystoutils

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class CallLogFragment : Fragment(R.layout.fragment_call_log) {

    private lateinit var recyclerView: RecyclerView
    private lateinit var progressBar: View
    private lateinit var tvEmpty: View
    private val adapter = CallLogAdapter { number -> openWhatsApp(number) }

    companion object {
        private const val PERMISSION_REQUEST_CODE = 101
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        recyclerView = view.findViewById(R.id.recyclerView)
        progressBar = view.findViewById(R.id.progressBar)
        tvEmpty = view.findViewById(R.id.tvEmpty)

        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter

        checkAndRequestPermissions()
    }

    private fun checkAndRequestPermissions() {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_CALL_LOG)
            == PackageManager.PERMISSION_GRANTED
        ) {
            loadCallLogs()
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.READ_CALL_LOG),
                PERMISSION_REQUEST_CODE
            )
        }
    }

    @Deprecated("Deprecated in Java but needed for Fragment permission callback")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadCallLogs()
            } else {
                Toast.makeText(context, "Permission Denied. Cannot list call logs.", Toast.LENGTH_SHORT).show()
                tvEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun loadCallLogs() {
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        
        Thread {
            try {
                val callLogs = mutableListOf<CallLogItem>()
                // Check permission again safely before query
                if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
                     val cursor: Cursor? = requireContext().contentResolver.query(
                        CallLog.Calls.CONTENT_URI,
                        arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE, CallLog.Calls.CACHED_NAME),
                        null,
                        null,
                        "${CallLog.Calls.DATE} DESC"
                    )

                    cursor?.use {
                        val numberIndex = it.getColumnIndex(CallLog.Calls.NUMBER)
                        val dateIndex = it.getColumnIndex(CallLog.Calls.DATE)
                        val nameIndex = it.getColumnIndex(CallLog.Calls.CACHED_NAME)
                        var count = 0
                        
                        while (it.moveToNext() && count < 100) {
                            if (numberIndex != -1 && dateIndex != -1) {
                                val number = it.getString(numberIndex)
                                val date = it.getLong(dateIndex)
                                val name = if (nameIndex != -1) it.getString(nameIndex) else null
                                
                                if (number != null) {
                                    callLogs.add(CallLogItem(number, name, date))
                                    count++
                                }
                            }
                        }
                    }
                }

                activity?.runOnUiThread {
                    progressBar.visibility = View.GONE
                    if (callLogs.isEmpty()) {
                        tvEmpty.visibility = View.VISIBLE
                        // Only show toast if attached
                        if (isAdded) {
                            Toast.makeText(context, "No call logs found", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        adapter.submitList(callLogs)
                    }
                }
            } catch (e: SecurityException) {
                e.printStackTrace()
                activity?.runOnUiThread {
                    progressBar.visibility = View.GONE
                    if (isAdded) {
                         Toast.makeText(context, "Permission error: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                activity?.runOnUiThread {
                     progressBar.visibility = View.GONE
                     if (isAdded) {
                        Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                     }
                }
            }
        }.start()
    }

    private fun openWhatsApp(number: String) {
        try {
            val cleanNumber = number.replace(Regex("[^0-9]"), "")
            val intent = Intent(Intent.ACTION_VIEW)
            intent.data = Uri.parse("https://wa.me/$cleanNumber")
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "WhatsApp not installed or error opening: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
