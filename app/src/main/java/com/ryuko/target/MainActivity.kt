package com.ryuko.target

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.graphics.Typeface
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    companion object {
        private const val REQUEST_SCREEN_CAPTURE = 4107
        private const val SERVER_URL = "wss://ryuko-remote-server.onrender.com/"
    }
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var socket: WebSocket? = null
    private lateinit var codeView: TextView
    private lateinit var statusView: TextView
    private lateinit var reconnectButton: Button
    private var currentCode: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 36, 32, 36)
        }
        layout.addView(TextView(this).apply {
            text = "RYUKO TARGET"; textSize = 25f
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        })
        codeView = TextView(this).apply {
            text = "------"; textSize = 38f
            typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER
            setPadding(0, 32, 0, 16)
        }
        statusView = TextView(this).apply {
            text = "Connecting to secure pairing server…"; textSize = 16f
            gravity = Gravity.CENTER; setPadding(0, 8, 0, 24)
        }
        reconnectButton = Button(this).apply {
            text = "Reconnect"; setOnClickListener { connectTarget() }
        }
        layout.addView(codeView); layout.addView(statusView); layout.addView(reconnectButton)
        layout.addView(TextView(this).apply {
            text = "Pairing requires your approval. Screen sharing requires a separate Android system confirmation. Stop sharing from the notification. No remote taps or typing are provided."
            textSize = 13f; gravity = Gravity.CENTER; setPadding(0, 28, 0, 0)
        })
        setContentView(layout)
        connectTarget()
    }

    private fun connectTarget() {
        currentCode = null
        codeView.text = "------"
        statusView.text = "Connecting to secure pairing server…"
        reconnectButton.isEnabled = false
        socket?.close(1000, "Reconnecting")
        socket = client.newWebSocket(Request.Builder().url(SERVER_URL).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(JSONObject().put("type", "target_register").toString())
                    runOnUiThread { statusView.text = "Connected. Registering device…" }
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = try { JSONObject(text) } catch (_: Exception) { return }
                    when (msg.optString("type")) {
                        "registered" -> {
                            currentCode = msg.optString("code")
                            runOnUiThread {
                                codeView.text = currentCode ?: "------"
                                statusView.text = "Ready. Give this code to the HOST."
                                reconnectButton.isEnabled = true
                            }
                        }
                        "host_request" -> runOnUiThread { showApproval(msg.optString("requestId")) }
                        "error" -> runOnUiThread {
                            statusView.text = "Server error: ${msg.optString("message")}"
                            reconnectButton.isEnabled = true
                        }
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    runOnUiThread {
                        statusView.text = "Connection failed: ${t.message ?: "unknown error"}"
                        reconnectButton.isEnabled = true
                    }
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    runOnUiThread {
                        statusView.text = "Disconnected ($code): $reason"
                        reconnectButton.isEnabled = true
                    }
                }
            })
    }

    private fun showApproval(requestId: String) {
        AlertDialog.Builder(this).setTitle("HOST viewing request")
            .setMessage("A HOST wants to view this phone. If you approve pairing, Android will show a separate screen-sharing confirmation. Nothing is shared unless you approve that Android prompt too.")
            .setCancelable(false)
            .setPositiveButton("Continue") { _, _ ->
                decide(requestId, true)
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
            }
            .setNegativeButton("Decline") { _, _ -> decide(requestId, false) }
            .show()
        statusView.text = "A HOST is requesting permission. Choose Continue or Decline."
    }

    private fun decide(requestId: String, approved: Boolean) {
        val sent = socket?.send(JSONObject().put("type", "target_decision")
            .put("requestId", requestId).put("approved", approved).toString()) ?: false
        statusView.text = if (!sent) "Could not send your decision. Reconnect and try again."
            else if (approved) "Pairing approved. Waiting for Android screen-sharing permission…"
            else "Pairing declined."
    }

    @Deprecated("Activity result callback retained for minimum SDK compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SCREEN_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            statusView.text = "Screen sharing cancelled. No screen is being shared."
            return
        }
        val serviceIntent = Intent(this, ScreenShareService::class.java).apply {
            putExtra(ScreenShareService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenShareService.EXTRA_RESULT_DATA, data)
            putExtra(ScreenShareService.EXTRA_CODE, currentCode)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
            else startService(serviceIntent)
            statusView.text = "Starting screen sharing. Use the persistent notification to stop."
        } catch (e: Exception) {
            statusView.text = "Could not start screen sharing: ${e.message ?: "unknown error"}"
        }
    }

    override fun onDestroy() {
        socket?.close(1000, "TARGET app closed")
        client.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}
