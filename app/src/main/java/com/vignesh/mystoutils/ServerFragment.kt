package com.vignesh.mystoutils

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import java.io.File
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

class ServerFragment : Fragment(R.layout.fragment_server) {

    private lateinit var tvStatus: TextView
    private lateinit var tvAddress: TextView
    private lateinit var tvPublicAddress: TextView

    private lateinit var switchTunnel: com.google.android.material.materialswitch.MaterialSwitch
    private lateinit var btnToggle: MaterialButton
    private lateinit var btnBatteryOpt: MaterialButton

    private lateinit var rvFiles: RecyclerView
    private lateinit var rvFavorites: RecyclerView
    private lateinit var tvFavLabel: TextView
    private lateinit var tvCurrentPath: TextView
    private lateinit var btnUp: View
    private lateinit var fileAdapter: FileExplorerAdapter
    private lateinit var favoritesAdapter: FavoritesAdapter
    
    // File Browser State
    private var currentDir: java.io.File = Environment.getExternalStorageDirectory()
    private var isReceiverRegistered = false
    private var lastServerAddress = ""
    private val favoritePaths = mutableSetOf<String>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ServerService.ACTION_SERVER_STATUS_CHANGED) {
                val isRunning = intent.getBooleanExtra(ServerService.EXTRA_IS_RUNNING, false)
                val address = intent.getStringExtra(ServerService.EXTRA_ADDRESS) ?: ""
                val tunnelUrl = intent.getStringExtra(ServerService.EXTRA_TUNNEL_URL) ?: ""
                
                android.util.Log.d("ServerFragment", "Broadcast Received: Running=$isRunning, Address=$address, Tunnel=$tunnelUrl")
                updateUI(isRunning, address, tunnelUrl)
                
                if (isRunning && address.isNotEmpty()) {
                    lastServerAddress = if (tunnelUrl.isNotEmpty()) tunnelUrl else address
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tvStatus = view.findViewById(R.id.tvServerStatus)
        tvAddress = view.findViewById(R.id.tvServerAddress)
        tvPublicAddress = view.findViewById(R.id.tvPublicAddress)
        switchTunnel = view.findViewById(R.id.switchTunnel)
        btnToggle = view.findViewById(R.id.btnToggleServer)
        btnBatteryOpt = view.findViewById(R.id.btnBatteryOpt)
        rvFiles = view.findViewById(R.id.rvFiles)
        rvFavorites = view.findViewById(R.id.rvFavorites)
        tvFavLabel = view.findViewById(R.id.tvFavLabel)
        tvCurrentPath = view.findViewById(R.id.tvCurrentPath)
        btnUp = view.findViewById(R.id.btnUp)

        loadFavorites()
        setupFileBrowser()
        checkBatteryOptimization()

        switchTunnel.setOnCheckedChangeListener { _, isChecked ->
            val intent = Intent(requireContext(), ServerService::class.java)
            intent.action = ServerService.ACTION_TOGGLE_TUNNEL
            intent.putExtra(ServerService.EXTRA_ENABLE_TUNNEL, isChecked)
            requireContext().startService(intent)
        }
        


        btnToggle.setOnClickListener {
            if (hasStoragePermission()) {
                try {
                    toggleServer()
                } catch (e: Exception) {
                    android.util.Log.e("ServerFragment", "Error starting service: ${e.message}")
                    e.printStackTrace()
                }
            } else {
                requestStoragePermission()
            }
        }
        
        btnBatteryOpt.setOnClickListener {
            requestBatteryOptimization()
        }

        btnUp.setOnClickListener {
            val parent = currentDir.parentFile
            if (parent != null && parent.canRead()) {
                loadDirectory(parent)
            } else {
                Toast.makeText(requireContext(), "Cannot go up", Toast.LENGTH_SHORT).show()
            }
        }
        
        // Handle Back Press for Folder Navigation
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentDir != Environment.getExternalStorageDirectory() && currentDir.parentFile?.canRead() == true) {
                    loadDirectory(currentDir.parentFile!!)
                } else {
                    isEnabled = false
                    requireActivity().onBackPressed()
                }
            }
        })
    }

    private fun setupFileBrowser() {
        // Favorites Adapter
        favoritesAdapter = FavoritesAdapter(
            onFavoriteClick = { file -> loadDirectory(file) },
            onLongClick = { file -> 
                toggleFavorite(file)
            }
        )
        rvFavorites.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        rvFavorites.adapter = favoritesAdapter
        updateFavoritesUI()

        // Files Adapter
        fileAdapter = FileExplorerAdapter(
            onFileClick = { file ->
                if (file.isDirectory) {
                    loadDirectory(file)
                } else {
                    copyLinkForFile(file)
                }
            },
            onActionClick = { file ->
                copyLinkForFile(file)
            },
            onFavoriteClick = { file ->
                toggleFavorite(file)
            },
            isFavorite = { file ->
                favoritePaths.contains(file.absolutePath)
            }
        )
        rvFiles.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext())
        rvFiles.adapter = fileAdapter
        
        if (hasStoragePermission()) {
            loadDirectory(currentDir)
        }
    }

    private fun loadFavorites() {
        val prefs = requireContext().getSharedPreferences("MystoPref", Context.MODE_PRIVATE)
        val set = prefs.getStringSet("favorites", emptySet())
        favoritePaths.clear()
        if (set != null) {
            favoritePaths.addAll(set)
        }
    }
    
    private fun saveFavorites() {
        val prefs = requireContext().getSharedPreferences("MystoPref", Context.MODE_PRIVATE)
        prefs.edit().putStringSet("favorites", favoritePaths).apply()
        updateFavoritesUI()
    }
    
    private fun toggleFavorite(file: java.io.File) {
        if (favoritePaths.contains(file.absolutePath)) {
            favoritePaths.remove(file.absolutePath)
            Toast.makeText(requireContext(), "Removed from Favorites", Toast.LENGTH_SHORT).show()
        } else {
            favoritePaths.add(file.absolutePath)
            Toast.makeText(requireContext(), "Added to Favorites", Toast.LENGTH_SHORT).show()
        }
        saveFavorites()
        fileAdapter.notifyDataSetChanged()
    }
    
    private fun updateFavoritesUI() {
        val list = favoritePaths.map { java.io.File(it) }.filter { it.exists() }.sortedBy { it.name }
        favoritesAdapter.submitList(list)
        
        if (list.isNotEmpty()) {
            rvFavorites.visibility = View.VISIBLE
            tvFavLabel.visibility = View.VISIBLE
        } else {
            rvFavorites.visibility = View.GONE
            tvFavLabel.visibility = View.GONE
        }
    }

    private fun loadDirectory(dir: java.io.File) {
        currentDir = dir
        tvCurrentPath.text = dir.absolutePath
        
        if (!dir.exists() || !dir.canRead()) {
            android.util.Log.d("ServerFragment", "Cannot read directory: ${dir.absolutePath}")
            return
        }

        val files = dir.listFiles()?.toList()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })) ?: emptyList()
        fileAdapter.submitList(files)
    }

    private fun copyLinkForFile(file: java.io.File) {
        if (lastServerAddress.isEmpty()) {
            Toast.makeText(requireContext(), "Start server first to generate links", Toast.LENGTH_SHORT).show()
            return
        }

        // Calculate relative path from root
        val rootPath = Environment.getExternalStorageDirectory().absolutePath
        val filePath = file.absolutePath
        
        if (!filePath.startsWith(rootPath)) {
             Toast.makeText(requireContext(), "File not in served root", Toast.LENGTH_SHORT).show()
             return
        }
        
        val relativePath = filePath.removePrefix(rootPath)
        // URLEncoder logic same as StreamingServer
        val encodedPath = relativePath.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        
        val fullInfo = "$lastServerAddress$encodedPath"
        
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("File Link", fullInfo)
        clipboard.setPrimaryClip(clip)
        // Toast removed as per request
    }

    private fun checkBatteryOptimization() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = requireContext().getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            val isIgnored = pm.isIgnoringBatteryOptimizations(requireContext().packageName)
            if (isIgnored) {
                btnBatteryOpt.visibility = View.GONE
            } else {
                btnBatteryOpt.visibility = View.VISIBLE
            }
        } else {
            btnBatteryOpt.visibility = View.GONE
        }
    }

    private fun requestBatteryOptimization() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            intent.data = Uri.parse("package:${requireContext().packageName}")
            try {
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Could not open settings", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasStoragePermission()) {
            loadDirectory(currentDir)
        }
        checkBatteryOptimization()
        
        // Query current status just in case service is already running
        val queryIntent = Intent(requireContext(), ServerService::class.java)
        queryIntent.action = ServerService.ACTION_QUERY_STATUS
        requireContext().startService(queryIntent)
        
        if (!isReceiverRegistered) {
            val filter = IntentFilter()
            filter.addAction(ServerService.ACTION_SERVER_STATUS_CHANGED)
            filter.addAction(ServerService.ACTION_LOG)
            
            ContextCompat.registerReceiver(
                requireContext(),
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isReceiverRegistered = true
        }
    }
        // Trigger a fake start to get status if running? Use SharedPreferences generally, but for now just wait for update or user interaction.
        // Or we can simple attempt to start without force to check? No.


    override fun onPause() {
        super.onPause()
        if (isReceiverRegistered) {
            requireContext().unregisterReceiver(receiver)
            isReceiverRegistered = false
        }
    }

    private fun toggleServer() {
        val intent = Intent(requireContext(), ServerService::class.java)
        if (tvStatus.text.toString().contains("Running")) {
            intent.action = ServerService.ACTION_STOP
        } else {
            intent.action = ServerService.ACTION_START
        }
        requireContext().startService(intent)
    }

    private fun updateUI(isRunning: Boolean, address: String, tunnelUrl: String) {
        if (isRunning) {
            tvStatus.text = "Running"
            tvStatus.setTextColor(requireContext().getColor(android.R.color.holo_green_dark))
            tvAddress.text = address
            tvAddress.visibility = View.VISIBLE
            btnToggle.text = "Stop Server"
            
            // Allow clicking address to copy
            tvAddress.setOnClickListener {
                copyToClipboard("Local Address", address)
            }
            
            // Tunnel UI
            if (tunnelUrl.isNotEmpty()) {
                tvPublicAddress.text = tunnelUrl
                tvPublicAddress.visibility = View.VISIBLE
                tvPublicAddress.setOnClickListener { copyToClipboard("Public Address", tunnelUrl) }
                switchTunnel.isChecked = true
            } else {
                tvPublicAddress.visibility = View.GONE
            }
            switchTunnel.isEnabled = true
        } else {
            tvStatus.text = "Stopped"
            tvStatus.setTextColor(requireContext().getColor(android.R.color.black))
            tvAddress.visibility = View.GONE
            tvPublicAddress.visibility = View.GONE
            btnToggle.text = "Start Server"
            switchTunnel.isChecked = false
            switchTunnel.isEnabled = false
        }
    }
    
    private fun copyToClipboard(label: String, text: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText(label, text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(requireContext(), "$label Copied", Toast.LENGTH_SHORT).show()
    }

    private fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                intent.addCategory("android.intent.category.DEFAULT")
                intent.data = Uri.parse(String.format("package:%s", requireContext().packageName))
                startActivity(intent)
            } catch (e: Exception) {
                val intent = Intent()
                intent.action = Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
                startActivity(intent)
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 102)
        }
    }

}
