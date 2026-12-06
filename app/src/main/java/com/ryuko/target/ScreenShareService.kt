package com.ryuko.target

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import okhttp3.*
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ScreenShareService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var socket: WebSocket? = null
    private val active = AtomicBoolean(false)
    private val http by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        startForeground(81, Notification.Builder(this, "ryuko_share")
            .setContentTitle("RYUKO screen sharing is active")
            .setContentText("Your screen is being shared. Open RYUKO TARGET to stop.")
            .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build())

        val code = intent?.getStringExtra("pairingCode") ?: return stopNow()
        val resultCode = intent.getIntExtra("resultCode", 0)
        val data = intent.getParcelableExtra<Intent>("projectionData") ?: return stopNow()
        val url = intent.getStringExtra("serverUrl") ?: return stopNow()

        socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("type","target_stream_register").put("code",code).toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("stream_ready")) startProjection(resultCode, data)
                if (text.contains("error")) stopSelf()
            }
        })
        return START_NOT_STICKY
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)
        val dm = resources.displayMetrics
        val w = (dm.widthPixels / 2).coerceAtLeast(240)
        val h = (dm.heightPixels / 2).coerceAtLeast(320)
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        display = projection?.createVirtualDisplay("RYUKO-visible-share",w,h,dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader?.surface,null,null)
        active.set(true)
        reader?.setOnImageAvailableListener({ r ->
            if (!active.get()) return@setOnImageAvailableListener
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val p = img.planes[0]; val stride = p.rowStride; val px = p.pixelStride
                val paddedWidth = w + (stride - px*w)/px
                val padded = Bitmap.createBitmap(paddedWidth,h,Bitmap.Config.ARGB_8888)
                padded.copyPixelsFromBuffer(p.buffer)
                val frame = Bitmap.createBitmap(padded,0,0,w,h)
                val out = ByteArrayOutputStream()
                frame.compress(Bitmap.CompressFormat.JPEG,45,out)
                socket?.send(ByteString.of(*out.toByteArray()))
                padded.recycle(); frame.recycle()
            } catch (_: Exception) { } finally { img.close() }
        }, android.os.Handler(mainLooper))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("ryuko_share","RYUKO screen sharing",NotificationManager.IMPORTANCE_LOW))
    }
    private fun stopNow(): Int { stopSelf(); return START_NOT_STICKY }
    override fun onDestroy() {
        active.set(false); display?.release(); reader?.close(); projection?.stop()
        socket?.close(1000,"Sharing stopped"); http.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
