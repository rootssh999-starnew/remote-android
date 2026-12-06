package com.ryuko.target

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import okhttp3.*
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

class ScreenShareService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_CODE = "pair_code"
        private const val ACTION_STOP = "com.ryuko.target.STOP_SCREEN_SHARE"
        private const val CHANNEL_ID = "ryuko_screen_share"
        private const val NOTIFICATION_ID = 7401
        private const val SERVER_URL = "wss://ryuko-remote-server.onrender.com/"
        private const val MAX_FRAME_WIDTH = 960
        private const val FRAME_INTERVAL_MS = 250L
    }
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var streamSocket: WebSocket? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var pairCode: String? = null
    private var streamReady = false
    private var lastFrameAt = 0L
    private var pendingResultData: Intent? = null
    private var pendingResultCode = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSharing(); return START_NOT_STICKY }
        createNotificationChannel()
        val notification = buildNotification("Connecting to live-view relay…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIFICATION_ID, notification)

        val code = intent?.getStringExtra(EXTRA_CODE)
        val data = readResultData(intent)
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        if (code.isNullOrBlank() || data == null || resultCode != Activity.RESULT_OK) {
            updateNotification("Missing screen permission or pairing code")
            stopSharing()
            return START_NOT_STICKY
        }
        pairCode = code
        pendingResultData = data
        pendingResultCode = resultCode
        connectStream()
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun readResultData(intent: Intent?): Intent? {
        if (intent == null) return null
        return if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_RESULT_DATA)
    }

    private fun connectStream() {
        streamSocket = client.newWebSocket(Request.Builder().url(SERVER_URL).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(JSONObject().put("type", "target_stream_register")
                        .put("code", pairCode).toString())
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = try { JSONObject(text) } catch (_: Exception) { return }
                    when (msg.optString("type")) {
                        "stream_ready" -> { streamReady = true; startCapture() }
                        "error" -> {
                            updateNotification("Relay rejected stream: ${msg.optString("message")}")
                            stopSharing()
                        }
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    updateNotification("Relay connection failed: ${t.message ?: "unknown error"}")
                    stopSharing()
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (streamReady) {
                        updateNotification("Relay disconnected")
                        stopSharing()
                    }
                }
            })
    }

    private fun startCapture() {
        if (projection != null) return
        val data = pendingResultData
        if (data == null || pendingResultCode != Activity.RESULT_OK) {
            updateNotification("Android screen permission data unavailable")
            stopSharing()
            return
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mediaProjection = manager.getMediaProjection(pendingResultCode, data)
            projection = mediaProjection
            worker = HandlerThread("RyukoScreenCapture").also { it.start() }
            handler = Handler(worker!!.looper)
            val metrics = resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            imageReader?.setOnImageAvailableListener({ reader ->
                if (streamReady) forwardLatestFrame(reader)
            }, handler)
            mediaProjection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    updateNotification("Screen sharing stopped by Android")
                    stopSharing()
                }
            }, handler)
            virtualDisplay = mediaProjection.createVirtualDisplay(
                "RYUKO-Live-View", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface, null, handler
            )
            updateNotification("Screen is being shared. Tap Stop to end.")
        } catch (e: Exception) {
            updateNotification("Screen capture failed: ${e.message ?: "unknown error"}")
            stopSharing()
        }
    }

    private fun forwardLatestFrame(reader: ImageReader) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastFrameAt < FRAME_INTERVAL_MS) return
        val image = try { reader.acquireLatestImage() } catch (_: Exception) { null } ?: return
        lastFrameAt = now
        try {
            val jpeg = imageToJpeg(image) ?: return
            if (jpeg.isNotEmpty() && jpeg.size < 900_000) streamSocket?.send(ByteString.of(*jpeg))
        } catch (_: Exception) {
            // Drop a frame; subsequent frames can continue.
        } finally { image.close() }
    }

    private fun imageToJpeg(image: Image): ByteArray? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val padding = plane.rowStride - pixelStride * image.width
        val paddedWidth = image.width + padding / pixelStride
        val full = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        full.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(full, 0, 0, image.width, image.height)
        full.recycle()
        val outputBitmap = if (cropped.width > MAX_FRAME_WIDTH) {
            val scaledHeight = (cropped.height * (MAX_FRAME_WIDTH.toFloat() / cropped.width)).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(cropped, MAX_FRAME_WIDTH, scaledHeight, true).also { cropped.recycle() }
        } else cropped
        val output = ByteArrayOutputStream()
        outputBitmap.compress(Bitmap.CompressFormat.JPEG, 55, output)
        outputBitmap.recycle()
        return output.toByteArray()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "RYUKO screen sharing",
                NotificationManager.IMPORTANCE_LOW)
            channel.description = "Shows when this phone is sharing its screen"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val stopIntent = Intent(this, ScreenShareService::class.java).apply { action = ACTION_STOP }
        val pending = PendingIntent.getService(this, 7402, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID)
        else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("RYUKO screen sharing").setContentText(message)
            .setOngoing(true).addAction(android.R.drawable.ic_media_pause, "Stop sharing", pending)
            .build()
    }

    private fun updateNotification(message: String) {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun stopSharing() {
        streamReady = false
        streamSocket?.close(1000, "Screen sharing stopped")
        streamSocket = null
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        worker?.quitSafely()
        worker = null
        handler = null
        pendingResultData = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        streamSocket?.close(1000, "Service destroyed")
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        worker?.quitSafely()
        client.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}
