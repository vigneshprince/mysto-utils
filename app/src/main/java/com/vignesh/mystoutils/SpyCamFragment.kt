package com.vignesh.mystoutils

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton

class SpyCamFragment : Fragment(R.layout.fragment_spy_cam) {

    private lateinit var tvStatus: TextView
    private lateinit var btnStart: MaterialButton
    private lateinit var btnStop: MaterialButton

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var startTime: Long = 0L

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (RecorderService.isRecording) {
                val millis = System.currentTimeMillis() - startTime
                val seconds = (millis / 1000).toInt()
                val minutes = seconds / 60
                val remainingSeconds = seconds % 60
                tvStatus.text = String.format("Recording: %02d:%02d", minutes, remainingSeconds)
                handler.postDelayed(this, 1000)
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "ACTION_RECORDER_STATUS") {
                val isRecording = intent.getBooleanExtra("isRecording", false)
                val start = intent.getLongExtra("startTime", 0L)
                if (start > 0) startTime = start
                updateUI(isRecording)
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        val cameraGranted = permissions[Manifest.permission.CAMERA] ?: false
        val audioGranted = permissions[Manifest.permission.RECORD_AUDIO] ?: false
        
        if (cameraGranted && audioGranted) {
            startService()
        } else {
            Toast.makeText(requireContext(), "Permissions Required", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        tvStatus = view.findViewById(R.id.tvRecorderStatus)
        btnStart = view.findViewById(R.id.btnStartRecord)
        btnStop = view.findViewById(R.id.btnStopRecord)

        btnStart.setOnClickListener {
            checkPermissionsAndStart()
        }

        btnStop.setOnClickListener {
            stopService()
        }
        
        // Sync with Service state on view creation
        if (RecorderService.isRecording && RecorderService.startTime > 0) {
            startTime = RecorderService.startTime
        }
        updateUI(RecorderService.isRecording)
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter("ACTION_RECORDER_STATUS")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requireContext().registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            ContextCompat.registerReceiver(requireContext(), receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }
        
        // ensure we have latest time if service is running
        if (RecorderService.isRecording && RecorderService.startTime > 0) {
             startTime = RecorderService.startTime
        }
        updateUI(RecorderService.isRecording)
    }

    override fun onPause() {
        super.onPause()
        requireContext().unregisterReceiver(receiver)
        handler.removeCallbacks(timerRunnable) // Stop timer when backgrounded to save resources? 
        // User asked for background recording, but UI doesn't need to update if not visible.
        // Yes, remove callbacks.
    }

    private fun checkPermissionsAndStart() {
        val permissions = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = permissions.filter { 
            ContextCompat.checkSelfPermission(requireContext(), it) != PackageManager.PERMISSION_GRANTED 
        }

        if (missing.isEmpty()) {
            tvStatus.text = "Starting..."
            btnStart.isEnabled = false
            startService()
        } else {
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    private fun startService() {
        val intent = Intent(requireContext(), RecorderService::class.java).apply {
            action = RecorderService.ACTION_START
        }
        ContextCompat.startForegroundService(requireContext(), intent)
    }

    private fun stopService() {
        tvStatus.text = "Stopping..."
        btnStop.isEnabled = false
        
        val intent = Intent(requireContext(), RecorderService::class.java).apply {
            action = RecorderService.ACTION_STOP
        }
        requireContext().startService(intent)
    }

    private fun updateUI(isRecording: Boolean) {
        if (isRecording) {
            tvStatus.setTextColor(requireContext().getColor(android.R.color.holo_red_dark))
            btnStart.isEnabled = false
            btnStop.isEnabled = true
            
            // Start Timer
            handler.removeCallbacks(timerRunnable)
            handler.post(timerRunnable)
        } else {
            tvStatus.text = "Ready"
            tvStatus.setTextColor(requireContext().getColor(android.R.color.black))
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            handler.removeCallbacks(timerRunnable)
        }
    }
}
