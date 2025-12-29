package com.vignesh.mystoutils

import android.content.Context
import android.util.Log
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.KeyPair
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.Properties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import java.io.BufferedReader
import java.io.InputStreamReader

data class TunnelConfig(
    val host: String = "207.211.172.177",
    val user: String = "ubuntu",
    val port: Int = 22,
    val remotePort: Int = 8080
)

class TunnelManager(private val context: Context, private val onUrlReceived: (String) -> Unit, private val onLog: (String) -> Unit) {

    private var session: Session? = null
    private var tunnelJob: Job? = null
    private var isRunning = false
    private val scope = CoroutineScope(Dispatchers.IO)
    
    // Default config
    var config = TunnelConfig()

    private val HARDCODED_KEY = """
-----BEGIN OPENSSH PRIVATE KEY-----
b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW
QyNTUxOQAAACCt97Rk6Jf9qdz2WX73WBqbnoZnKTMyyVU0R/3G4LmRSgAAAKgdrXbnHa12
5wAAAAtzc2gtZWQyNTUxOQAAACCt97Rk6Jf9qdz2WX73WBqbnoZnKTMyyVU0R/3G4LmRSg
AAAEB3/tU29AIjSCc8mRWBtPUbyvowxqMa2rjpb/Qd25UQLq33tGTol/2p3PZZfvdYGpue
hmcpMzLJVTRH/cbguZFKAAAAH3ZpZ25ya0B2aWducmstbWFjLnJvYW0uaW50ZXJuYWwBAg
MEBQY=
-----END OPENSSH PRIVATE KEY-----
""".trimIndent()

    fun generateNewKey(): String {
        val keyFile = File(context.filesDir, "custom_key_ed25519")
        try {
            val jsch = JSch()
            val kpair = KeyPair.genKeyPair(jsch, KeyPair.ED25519)
            kpair.writePrivateKey(keyFile.absolutePath)
            kpair.dispose()
            return getPublicKeyString()
        } catch (e: Exception) {
            e.printStackTrace()
            return "Error generating key: ${e.message}"
        }
    }

    fun getPublicKeyString(): String {
         val keyFile = File(context.filesDir, "custom_key_ed25519")
         if (!keyFile.exists()) {
             // Init with hardcoded if missing
             keyFile.writeText(HARDCODED_KEY)
         }
         
         return try {
             val jsch = JSch()
             val kp = KeyPair.load(jsch, keyFile.absolutePath, null)
             val blob = kp.publicKeyBlob
             val type = if (kp.keyType == KeyPair.ED25519) "ssh-ed25519" else "ssh-rsa"
             val b64 = android.util.Base64.encodeToString(blob, android.util.Base64.NO_WRAP)
             kp.dispose()
             "$type $b64"
         } catch (e: Exception) {
             "Error reading key: ${e.message}"
         }
    }

    fun startTunnel(localPort: Int, tunnelConfig: TunnelConfig? = null) {
        if (tunnelConfig != null) {
            this.config = tunnelConfig
        }
        
        if (isRunning) return
        isRunning = true
        onLog("Starting Tunnel to ${config.host}...")
        
        tunnelJob = scope.launch {
            while (isActive && isRunning) {
                try {
                    connect(localPort)
                } catch (e: Exception) {
                    onLog("Tunnel Error: ${e.message}. Retrying in 5s...")
                    e.printStackTrace()
                    delay(5000)
                }
            }
        }
    }

    fun stopTunnel() {
        isRunning = false
        tunnelJob?.cancel()
        disconnect()
        onLog("Tunnel Stopped")
    }

    private suspend fun connect(localPort: Int) {
        val jsch = JSch()
        
        // Ensure Key Exists (Do not overwrite if exists, unless invalid?)
        val keyFile = File(context.filesDir, "custom_key_ed25519")
        if (!keyFile.exists()) {
             onLog("Initializing with Hardcoded Key...")
             keyFile.writeText(HARDCODED_KEY)
        }

        // Enable JSch Debug Logging
        JSch.setLogger(object : com.jcraft.jsch.Logger {
            override fun isEnabled(level: Int): Boolean = true
            override fun log(level: Int, message: String) {
                // Log JSch internals strictly to logcat or onLog if detailed
                // onLog("JSch: $message") // This might be too spammy for UI, but good for one-shot debug
                if (level == com.jcraft.jsch.Logger.FATAL || level == com.jcraft.jsch.Logger.ERROR) {
                    onLog("SSH Err: $message")
                }
            }
        })

        jsch.addIdentity(keyFile.absolutePath)
        
        // DEBUG: Verify Key Loading
        try {
            val kp = KeyPair.load(jsch, keyFile.absolutePath, null)
            onLog("KeyPair Check: Encryption=${kp.isEncrypted}")
            
            // Derive Public Key String
            val blob = kp.publicKeyBlob
            if (blob != null) {
                val b64 = android.util.Base64.encodeToString(blob, android.util.Base64.NO_WRAP)
                val type = if (kp.keyType == KeyPair.ED25519) "ssh-ed25519" else "ssh-rsa"
                val pubKey = "$type $b64"
                onLog("DERIVED PUBKEY: $pubKey")
                onLog("ACTION: Check if this EXACT key is in server's authorized_keys")
            }
            kp.dispose()
        } catch (e: Exception) {
            onLog("FATAL: KeyPair Load Error: ${e.message}")
            e.printStackTrace()
        }

        val identities = jsch.identityRepository.identities
        if (identities.isEmpty()) {
            onLog("FATAL: JSch failed to add identity to repository!")
        }

        val targetHost = config.host
        val targetUser = config.user
        val targetPort = config.port
        val remoteBindPort = config.remotePort

        session = jsch.getSession(targetUser, targetHost, targetPort)
        val sshConfig = Properties()
        sshConfig["StrictHostKeyChecking"] = "no"
        sshConfig["PreferredAuthentications"] = "publickey,password,keyboard-interactive"
        session?.setConfig(sshConfig)
        session?.serverAliveInterval = 30000 
        
        onLog("Connecting to $targetHost:$targetPort as $targetUser...")
        
        try {
            withContext(Dispatchers.IO) {
                 session?.connect(30000)
            }
        } catch(e: Exception) {
            onLog("Connect Failed: ${e.message}")
            throw e
        }

        if (session?.isConnected == true) {
            onLog("SSH Connected! Requesting Remote Port $remoteBindPort -> Local $localPort...")
            
            try {
                // If remoteBindPort is 0, dynamic allocation (only if server supports)
                session?.setPortForwardingR(remoteBindPort, "localhost", localPort) 
            } catch(e: Exception) {
                onLog("PortForward Failed: ${e.message}")
                throw e
            }
            
            // Custom Tunnel Logic
            val url = "http://${targetHost}:${remoteBindPort}"
            onLog("Tunnel Established: $url")
            onLog("Note: Ensure 'GatewayPorts yes' or 'GatewayPorts clientspecified' is set in sshd_config on the server.")
            onUrlReceived(url)
            
            // Output Channel Logging (Optional, mostly for debug if server sends anything)
            // But we don't need PTY or banner parsing anymore.
            // Just Keep Alive.
            
            while (currentCoroutineContext().isActive && session?.isConnected == true) {
                delay(1000)
            }
        }
    }

    private fun disconnect() {
        try {
            session?.disconnect()
        } catch (e: Exception) {}
        session = null
    }
}
