package com.ryuko.target

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val serverUrl = "wss://ryuko-remote-server.onrender.com/"

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var socket: WebSocket? = null
    private lateinit var codeView: TextView
    private lateinit var statusView: TextView
    private lateinit var reconnectButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        connectTarget()
    }

    private fun buildUi() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 36, 32, 36)
        }

        val title = TextView(this).apply {
            text = "RYUKO TARGET"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        codeView = TextView(this).apply {
            text = "------"
            textSize = 38f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 16)
        }

        statusView = TextView(this).apply {
            text = "Connecting to secure pairing server…"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 24)
        }

        reconnectButton = Button(this).apply {
            text = "Reconnect"
            isEnabled = false
            setOnClickListener { connectTarget() }
        }

        val note = TextView(this).apply {
            text = "Keep this screen open. Every HOST request requires your approval. Pairing does not share your screen or control your phone."
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 28, 0, 0)
        }

        layout.addView(title)
        layout.addView(codeView)
        layout.addView(statusView)
        layout.addView(reconnectButton)
        layout.addView(note)
        setContentView(layout)
    }

    private fun connectTarget() {
        runOnUiThread {
            codeView.text = "------"
            statusView.text = "Connecting to secure pairing server…"
            reconnectButton.isEnabled = false
        }

        socket?.close(1000, "Reconnecting")

        val request = Request.Builder()
            .url(serverUrl)
            .build()

        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("type", "target_register").toString())
                runOnUiThread {
                    statusView.text = "Connected. Registering this device…"
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = try {
                    JSONObject(text)
                } catch (_: Exception) {
                    return
                }

                when (message.optString("type")) {
                    "registered" -> {
                        val code = message.optString("code", "------")
                        runOnUiThread {
                            codeView.text = code
                            statusView.text = "Ready. Share this code with the HOST."
                            reconnectButton.isEnabled = true
                        }
                    }

                    "host_request" -> {
                        val requestId = message.optString("requestId")
                        runOnUiThread {
                            showApprovalDialog(requestId)
                        }
                    }

                    "pairing_result" -> {
                        runOnUiThread {
                            statusView.text =
                                "Pairing result: ${message.optString("result")}"
                        }
                    }

                    "error" -> {
                        runOnUiThread {
                            statusView.text =
                                "Server error: ${message.optString("message")}"
                            reconnectButton.isEnabled = true
                        }
                    }
                }
            }

            override fun onFailure(
                webSocket: WebSocket,
                t: Throwable,
                response: Response?
            ) {
                runOnUiThread {
                    statusView.text =
                        "Connection failed: ${t.message ?: "unknown error"}"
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

    private fun showApprovalDialog(requestId: String) {
        AlertDialog.Builder(this)
            .setTitle("HOST pairing request")
            .setMessage(
                "A HOST wants to pair with this TARGET. Pairing does not grant " +
                    "screen viewing, device control, or file access. Do you approve?"
            )
            .setCancelable(false)
            .setPositiveButton("Approve") { _, _ ->
                sendDecision(requestId, approved = true)
            }
            .setNegativeButton("Decline") { _, _ ->
                sendDecision(requestId, approved = false)
            }
            .show()

        statusView.text = "A HOST is requesting permission. Choose Approve or Decline."
    }

    private fun sendDecision(requestId: String, approved: Boolean) {
        val payload = JSONObject()
            .put("type", "target_decision")
            .put("requestId", requestId)
            .put("approved", approved)

        val sent = socket?.send(payload.toString()) ?: false

        statusView.text = when {
            !sent -> "Could not send your decision. Reconnect and try again."
            approved -> "Pairing approved."
            else -> "Pairing declined."
        }
    }

    override fun onDestroy() {
        socket?.close(1000, "TARGET app closed")
        client.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}
