package com.vignesh.mystoutils

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.content.Context
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.api.client.extensions.android.http.AndroidHttp
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import androidx.appcompat.app.AlertDialog

class DriveFragment : Fragment() {

    private lateinit var tvStatus: TextView
    private lateinit var btnSignIn: View
    private lateinit var btnSignOut: View
    private lateinit var progressBar: ProgressBar
    private lateinit var rvFiles: RecyclerView
    private lateinit var adapter: FileExplorerAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_drive, container, false)
    }

    private val signInLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(com.google.android.gms.common.api.ApiException::class.java)
            updateUI(account)
            if (account != null) {
                listDriveFiles(account)
            }
        } catch (e: Exception) {
            Log.w("DriveFragment", "signInResult:failed code=" + e.message)
            tvStatus.text = "Sign in failed: ${e.message}"
            updateUI(null)
        }
    }

    private var serverUrl: String = ""
    private val serverReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ServerService.ACTION_SERVER_STATUS_CHANGED) {
                val isRunning = intent.getBooleanExtra(ServerService.EXTRA_IS_RUNNING, false)
                val address = intent.getStringExtra(ServerService.EXTRA_ADDRESS) ?: ""
                val tunnelUrl = intent.getStringExtra(ServerService.EXTRA_TUNNEL_URL) ?: ""
                
                if (isRunning) {
                    serverUrl = if (tunnelUrl.isNotEmpty()) tunnelUrl else address
                } else {
                    serverUrl = ""
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        tvStatus = view.findViewById(R.id.tvDriveStatus)
        btnSignIn = view.findViewById(R.id.btnSignIn)
        btnSignOut = view.findViewById(R.id.btnSignOut)
        progressBar = view.findViewById(R.id.progressBar)
        rvFiles = view.findViewById(R.id.rvDriveFiles)

        setupAdapter()
        
        btnSignIn.setOnClickListener { signIn() }
        btnSignOut.setOnClickListener { signOut() }

        val account = GoogleSignIn.getLastSignedInAccount(requireContext())
        updateUI(account)
        // Check for DRIVE scope (Full Access)
        if (account != null && GoogleSignIn.hasPermissions(account, Scope(DriveScopes.DRIVE))) {
            listDriveFiles(account)
        }
    }

    override fun onResume() {
        super.onResume()
        // Register receiver for server status
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            requireContext().registerReceiver(serverReceiver, android.content.IntentFilter(ServerService.ACTION_SERVER_STATUS_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        } else {
            requireContext().registerReceiver(serverReceiver, android.content.IntentFilter(ServerService.ACTION_SERVER_STATUS_CHANGED))
        }
        
        // Query status to get immediate IP
        val queryIntent = Intent(requireContext(), ServerService::class.java)
        queryIntent.action = ServerService.ACTION_QUERY_STATUS
        requireContext().startService(queryIntent)
    }

    override fun onPause() {
        super.onPause()
        try {
            requireContext().unregisterReceiver(serverReceiver)
        } catch (e: Exception) {
            // Ignore
        }
    }

    private fun setupAdapter() {
        adapter = FileExplorerAdapter(
            onFileClick = { file -> 
                copyDriveLink(file)
            },
            onActionClick = { file ->
                copyDriveLink(file)
            },
            onFavoriteClick = { },
            isFavorite = { false },
            onFileLongClick = { file ->
                if (file is DriveFile) {
                    showDeleteConfirmation(file)
                }
            }
        )
        rvFiles.layoutManager = LinearLayoutManager(requireContext())
        rvFiles.adapter = adapter
    }

    private fun showDeleteConfirmation(file: DriveFile) {
        AlertDialog.Builder(requireContext())
            .setTitle("Delete File")
            .setMessage("Are you sure you want to permanently delete '${file.name}' from Google Drive?")
            .setPositiveButton("Delete") { _, _ -> deleteDriveFile(file) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteDriveFile(file: DriveFile) {
        progressBar.visibility = View.VISIBLE
        tvStatus.text = "Deleting ${file.name}..."
        
        val account = GoogleSignIn.getLastSignedInAccount(requireContext())
        if (account == null) {
            tvStatus.text = "Not signed in"
            progressBar.visibility = View.GONE
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val credential = GoogleAccountCredential.usingOAuth2(
                    requireContext(), Collections.singleton(DriveScopes.DRIVE)
                )
                credential.selectedAccount = account.account
                
                val driveService = Drive.Builder(
                    AndroidHttp.newCompatibleTransport(),
                    GsonFactory(),
                    credential
                ).setApplicationName("Mysto Utils").build()

                driveService.files().delete(file.driveId).execute()
                
                withContext(Dispatchers.Main) {
                    Toast.makeText(requireContext(), "Deleted ${file.name}", Toast.LENGTH_SHORT).show()
                    listDriveFiles(account) // Refresh list
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvStatus.text = "Delete failed: ${e.message}"
                    Log.e("DriveFragment", "Error deleting file", e)
                    Toast.makeText(requireContext(), "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun listDriveFiles(account: GoogleSignInAccount) {
        progressBar.visibility = View.VISIBLE
        tvStatus.text = "Fetching video files..."
        
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val credential = GoogleAccountCredential.usingOAuth2(
                    requireContext(), Collections.singleton(DriveScopes.DRIVE)
                )
                credential.selectedAccount = account.account
                
                val driveService = Drive.Builder(
                    AndroidHttp.newCompatibleTransport(),
                    GsonFactory(),
                    credential
                ).setApplicationName("Mysto Utils").build()

                val query = "mimeType contains 'video/' and trashed = false and 'root' in parents"
                val fileList = driveService.files().list()
                    .setQ(query)
                    .setFields("files(id, name, size, mimeType)")
                    .execute()

                val files = fileList.files
                
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvStatus.text = "Found ${files.size} videos"
                    
                    val driveFiles = files.map { f ->
                        DriveFile(f.id, f.name, f.getSize() ?: 0L)
                    }
                    adapter.submitList(driveFiles)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvStatus.text = "Error: ${e.message}"
                    Log.e("DriveFragment", "Error listing files", e)
                }
            }
        }
    }

    private fun copyDriveLink(file: java.io.File) {
        if (serverUrl.isEmpty()) {
            Toast.makeText(requireContext(), "Start Server first!", Toast.LENGTH_SHORT).show()
            return
        }
        
        if (file is DriveFile) {
            val link = "$serverUrl/drive/${file.driveId}/${file.name}"
            
            val clipboard = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = android.content.ClipData.newPlainText("Drive Link", link)
            clipboard.setPrimaryClip(clip)
            // No toast as per user preference (or maybe show short one? User said "dont show toast after it is copied" earlier. I will respect that.)
            // But for Drive, maybe visual feedback is nice? I'll skip toast to be consistent.
            
            // To be safe, let's show a Snackbar or something? Or just nothing?
            // User said "dont show toast". OK.
        }
    }

    // Custom File wrapper for Drive files
    class DriveFile(val driveId: String, val driveName: String, val driveSize: Long) : java.io.File("/drive/$driveId/$driveName") {
        override fun getName(): String = driveName
        override fun length(): Long = driveSize
        override fun isDirectory(): Boolean = false
        override fun exists(): Boolean = true
        override fun getAbsolutePath(): String = "/drive/$driveId/$driveName"
    }

    private fun signIn() {
        val signInOptions = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(DriveScopes.DRIVE))
            .build()
        val client = GoogleSignIn.getClient(requireContext(), signInOptions)
        signInLauncher.launch(client.signInIntent)
    }

    private fun signOut() {
        val signInOptions = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).build()
        val client = GoogleSignIn.getClient(requireContext(), signInOptions)
        client.signOut().addOnCompleteListener {
            updateUI(null)
            adapter.submitList(emptyList())
        }
    }

    private fun updateUI(account: GoogleSignInAccount?) {
        if (account != null) {
            tvStatus.text = "Signed in as: ${account.email}"
            btnSignIn.visibility = View.GONE
            btnSignOut.visibility = View.VISIBLE
        } else {
            tvStatus.text = "Not Signed In"
            btnSignIn.visibility = View.VISIBLE
            btnSignOut.visibility = View.GONE
        }
    }
}
