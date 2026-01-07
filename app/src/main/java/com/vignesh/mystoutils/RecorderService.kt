package com.vignesh.mystoutils

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.CamcorderProfile
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecorderService : Service() {

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val NOTIFICATION_ID = 999
        const val CHANNEL_ID = "SpyCamChannel"
        private const val TAG = "RecorderService"
        
        var isRecording = false
        var startTime: Long = 0
    }

    private var cameraDevice: CameraDevice? = null
    private var mediaRecorder: MediaRecorder? = null
    private var captureSession: CameraCaptureSession? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_STOP -> stopRecordingService()
        }
        return START_NOT_STICKY
    }

    private fun startRecording() {
        if (isRecording) return
        
        startForeground(NOTIFICATION_ID, createNotification())
        startBackgroundThread()
        
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "Permissions missing")
            stopRecordingService()
            return
        }

        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                val characteristics = manager.getCameraCharacteristics(id)
                characteristics.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull()

            if (cameraId != null) {
                manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        try {
                            setupMediaRecorder(cameraId)
                            startCaptureSession()
                        } catch (e: Exception) {
                            Log.e(TAG, "Setup failed", e)
                            stopRecordingService()
                        }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                        stopRecordingService()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                        stopRecordingService()
                    }
                }, backgroundHandler)
            } else {
                Log.e(TAG, "No camera found")
                stopRecordingService()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error opening camera", e)
            stopRecordingService()
        }
    }

    private fun startBackgroundThread() {
        backgroundThread = HandlerThread("CameraBackground").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun setupMediaRecorder(cameraId: String) {
        val file = getOutputMediaFile()
        mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            MediaRecorder()
        }.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            
            // Try to use CamcorderProfile, fallback to manual config
            if (CamcorderProfile.hasProfile(CamcorderProfile.QUALITY_720P)) {
                setProfile(CamcorderProfile.get(CamcorderProfile.QUALITY_720P))
            } else {
                 setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                 setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                 setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                 setVideoEncodingBitRate(2000000)
                 setVideoFrameRate(30)
                 setVideoSize(1280, 720)
            }
            
            setOutputFile(file.absolutePath)
            setOrientationHint(90) // Usually 90 for back camera portrait
            prepare()
        }
    }

    private fun startCaptureSession() {
        if (cameraDevice == null || mediaRecorder == null) return

        try {
            val surface = mediaRecorder!!.surface
            val sessionCallback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        val requestBuilder = cameraDevice!!.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                        requestBuilder.addTarget(surface)
                        
                        // Auto-focus logic
                        requestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                        
                        session.setRepeatingRequest(requestBuilder.build(), null, backgroundHandler)
                        mediaRecorder?.start()
                        isRecording = true
                        startTime = System.currentTimeMillis()
                        
                        // Notify UI
                        sendBroadcast(Intent("ACTION_RECORDER_STATUS")
                            .putExtra("isRecording", true)
                            .putExtra("startTime", startTime))
                        
                    } catch (e: Exception) {
                        Log.e(TAG, "Session config failed", e)
                        stopRecordingService()
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    Log.e(TAG, "Configuration failed")
                    stopRecordingService()
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                 val config = android.hardware.camera2.params.SessionConfiguration(
                     android.hardware.camera2.params.SessionConfiguration.SESSION_REGULAR,
                     listOf(android.hardware.camera2.params.OutputConfiguration(surface)),
                     java.util.concurrent.Executors.newSingleThreadExecutor(),
                     sessionCallback
                 )
                 cameraDevice?.createCaptureSession(config)
            } else {
                @Suppress("DEPRECATION")
                cameraDevice?.createCaptureSession(listOf(surface), sessionCallback, backgroundHandler)
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error starting session", e)
            stopRecordingService()
        }
    }

    private fun stopRecordingService() {
        isRecording = false
        startTime = 0
        sendBroadcast(Intent("ACTION_RECORDER_STATUS").putExtra("isRecording", false))
        
        try {
            captureSession?.close()
            captureSession = null
            
            cameraDevice?.close()
            cameraDevice = null
            
            mediaRecorder?.stop()
            mediaRecorder?.reset()
            mediaRecorder?.release()
            mediaRecorder = null
            
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        stopBackgroundThread()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Log.d(TAG, "Service Stopped")
        
        // Show Toast on Main Thread
        Handler(mainLooper).post {
            Toast.makeText(this, "Recording Saved", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
            backgroundThread = null
            backgroundHandler = null
        } catch (e: InterruptedException) {
            e.printStackTrace()
        }
    }

    private fun createNotification(): Notification {
        val channelId = CHANNEL_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, "SpyCam Service", NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        
        // Stop Action
        val stopIntent = Intent(this, RecorderService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Mysto Service")
            .setContentText("Background process running...")
            .setSmallIcon(R.mipmap.ic_launcher)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "STOP", stopPendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun getOutputMediaFile(): File {
        val mediaStorageDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Mysto")
        if (!mediaStorageDir.exists()) {
            if (!mediaStorageDir.mkdirs()) {
                Log.e(TAG, "failed to create directory")
                return File(filesDir, "temp.mp4")
            }
        }
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(mediaStorageDir.path + File.separator + "VID_" + timeStamp + ".mp4")
    }
}
