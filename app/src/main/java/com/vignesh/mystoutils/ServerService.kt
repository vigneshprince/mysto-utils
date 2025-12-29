package com.vignesh.mystoutils

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.text.format.Formatter
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.IOException

class ServerService : Service() {

    private var server: StreamingServer? = null
    private var isRunning = false
    private var currentAddress = ""
    private var currentPort = 2345
    private var tunnelManager: TunnelManager? = null
    private var currentTunnelUrl = ""
    private val CHANNEL_ID = "HttpServerChannel"

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_QUERY_STATUS = "ACTION_QUERY_STATUS"
        const val ACTION_TOGGLE_TUNNEL = "ACTION_TOGGLE_TUNNEL"
        const val EXTRA_PORT = "EXTRA_PORT"
        const val ACTION_SERVER_STATUS_CHANGED = "com.vignesh.mystoutils.SERVER_STATUS_CHANGED"
        const val EXTRA_IS_RUNNING = "EXTRA_IS_RUNNING"
        const val EXTRA_ADDRESS = "EXTRA_ADDRESS"
        const val EXTRA_TUNNEL_URL = "EXTRA_TUNNEL_URL"
        const val EXTRA_ENABLE_TUNNEL = "EXTRA_ENABLE_TUNNEL"
        const val EXTRA_LOG_MESSAGE = "EXTRA_LOG_MESSAGE"
        const val ACTION_LOG = "com.vignesh.mystoutils.TUNNEL_LOG"
        
        var tunnelManager: TunnelManager? = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val statusReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_QUERY_STATUS) {
                broadcastStatus()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tunnelManager = TunnelManager(this, 
            onUrlReceived = { url ->
                currentTunnelUrl = url
                broadcastStatus()
                val display = if (currentTunnelUrl.isNotEmpty()) "Public: $currentTunnelUrl" else "Local: $currentAddress"
                val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                notificationManager.notify(1, createNotification(display))
                broadcastLog("Public URL: $url")
            },
            onLog = { msg ->
                Log.d("Tunnel", msg)
                broadcastLog(msg)
            }
        )
        // Expose to static companion for UI access
        ServerService.tunnelManager = tunnelManager
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            registerReceiver(statusReceiver, android.content.IntentFilter(ACTION_QUERY_STATUS), Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, android.content.IntentFilter(ACTION_QUERY_STATUS))
        }
    }
    
    private fun broadcastLog(msg: String) {
        val intent = Intent(ACTION_LOG)
        intent.putExtra(EXTRA_LOG_MESSAGE, msg)
        intent.setPackage(packageName)
        sendBroadcast(intent)
    }
    
    override fun onDestroy() {
        super.onDestroy()
        tunnelManager?.stopTunnel()
        try {
            unregisterReceiver(statusReceiver)
        } catch (e: Exception) {
            // Ignore if not registered
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            startServer()
        } else if (intent?.action == ACTION_STOP) {
            stopServer()
        } else if (intent?.action == ACTION_QUERY_STATUS) {
             broadcastStatus()
        } else if (intent?.action == ACTION_TOGGLE_TUNNEL) {
            val enable = intent.getBooleanExtra(EXTRA_ENABLE_TUNNEL, false)
            if (enable && isRunning) {
                val config = loadTunnelConfig()
                tunnelManager?.startTunnel(currentPort, config)
            } else {
                tunnelManager?.stopTunnel()
                currentTunnelUrl = ""
                broadcastStatus()
            }
        }
        return START_STICKY
    }

    private fun loadTunnelConfig(): TunnelConfig {
        // Enforce Defaults as per user request
        return TunnelConfig(
            host = "207.211.172.177",
            user = "ubuntu",
            port = 22,
            remotePort = 8080
        )
    }

    private fun startServer() {
        if (isRunning) {
            broadcastStatus()
            return
        }

        val root = Environment.getExternalStorageDirectory()
        var port = 2345
        
        while (port < 2400) {
            try {
                server = StreamingServer(root, port, applicationContext)
                server?.start()
                isRunning = true
                currentPort = port
                Log.d("ServerService", "Server started on port $port")
                break
            } catch (e: IOException) {
                Log.d("ServerService", "Port $port in use, trying next...")
                port++
            }
        }

        if (isRunning) {
            val ip = getIpAddress()
            currentAddress = "http://$ip:$port" // Using actual bound port
            startForeground(1, createNotification("Server running at $currentAddress"))
            broadcastStatus(true, currentAddress)
        } else {
            stopSelf()
            broadcastStatus(false, "Failed to start")
        }
    }

    private fun stopServer() {
        server?.stop()
        server = null
        isRunning = false
        currentAddress = ""
        tunnelManager?.stopTunnel()
        currentTunnelUrl = ""
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        broadcastStatus(false, "")
    }

    private fun broadcastStatus(running: Boolean = isRunning, address: String = currentAddress) {
        val intent = Intent(ACTION_SERVER_STATUS_CHANGED).apply {
            putExtra(EXTRA_IS_RUNNING, running)
            putExtra(EXTRA_ADDRESS, address)
            putExtra(EXTRA_TUNNEL_URL, currentTunnelUrl)
            setPackage(packageName)
        }
        sendBroadcast(intent)

        if (running) {
            val display = if (currentTunnelUrl.isNotEmpty()) "Public: $currentTunnelUrl" else "Local: $address"
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(1, createNotification(display))
        }
    }
    
    // Helper to send current status to new clients (Activities)
    // We can't actually receive requests easily in a started service without binding or sticky broadcast.
    // For simplicity, we just broadcast whenever we change. 
    // The activity can ping or we can use Sticky Broadcast (deprecated but easy) or SharedPrefs.
    // Let's use Sticky for now or just simple broadcast. Ideally Activity asks status.
    // Actually, let's just save to SharedPrefs for persistence valid check or just rely on the UI keeping state? 
    // No, better to validly check. 
    // For now, we will just broadcast.

    private fun getIpAddress(): String {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return Formatter.formatIpAddress(wifiManager.connectionInfo.ipAddress)
    }

    private fun createNotification(contentText: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("HTTP Server")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "HTTP Server Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }
}
