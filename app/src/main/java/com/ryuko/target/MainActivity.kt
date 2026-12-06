package com.ryuko.target

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val wsUrl = "wss://ryuko-remote-server.onrender.com/"
    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var socket: WebSocket? = null
    private var code = ""
    private var approved = false
    private lateinit var codeText: TextView
    private lateinit var status: TextView
    private lateinit var share: Button
    private val captureRequest = 701

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 30, 28, 30)
        }
        root.addView(TextView(this).apply { text = "RYUKO TARGET"; textSize = 26f; gravity = Gravity.CENTER })
        codeText = TextView(this).apply { text = "------"; textSize = 38f; gravity = Gravity.CENTER; setPadding(0,24,0,18) }
        status = TextView(this).apply { text = "Connecting…"; gravity = Gravity.CENTER }
        share = Button(this).apply { text = "Start screen sharing"; isEnabled = false; setOnClickListener { askAndroidPermission() } }
        root.addView(codeText); root.addView(status); root.addView(share)
        root.addView(Button(this).apply {
            text = "Stop screen sharing"
            setOnClickListener { stopService(Intent(this@MainActivity, ScreenShareService::class.java)); status.text = "Sharing stopped."; share.isEnabled = approved }
        })
        root.addView(TextView(this).apply {
            text = "Pairing does not share your screen. You must separately approve Android's screen-capture prompt. A visible notification stays active during sharing."
            gravity = Gravity.CENTER; textSize = 13f; setPadding(0,22,0,0)
        })
        setContentView(root)
        connect()
    }

    private fun connect() {
        socket = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("type","target_register").toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = try { JSONObject(text) } catch (_: Exception) { return }
                when (m.optString("type")) {
                    "registered" -> runOnUiThread { code = m.optString("code"); codeText.text = code; status.text = "Ready. Give this code to the HOST." }
                    "host_request" -> runOnUiThread { approvalDialog(m.optString("requestId")) }
                    "pairing_result" -> runOnUiThread {
                        approved = m.optString("result") == "approved"
                        share.isEnabled = approved
                        status.text = if (approved) "HOST paired. Start sharing when ready." else "Pairing ${m.optString("result")}."
                    }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                runOnUiThread { status.text = "Connection failed: ${t.message}" }
            }
        })
    }

    private fun approvalDialog(id: String) {
        AlertDialog.Builder(this).setTitle("HOST pairing request")
            .setMessage("Allow pairing? This does not grant screen access. Screen sharing requires a separate Android system approval.")
            .setPositiveButton("Approve") { _, _ -> decide(id, true) }
            .setNegativeButton("Decline") { _, _ -> decide(id, false) }
            .setCancelable(false).show()
    }

    private fun decide(id: String, yes: Boolean) {
        socket?.send(JSONObject().put("type","target_decision").put("requestId",id).put("approved",yes).toString())
    }

    private fun askAndroidPermission() {
        if (!approved || code.isBlank()) return
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mgr.createScreenCaptureIntent(), captureRequest)
    }

    @Deprecated("Compatibility callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == captureRequest) {
            if (resultCode == RESULT_OK && data != null) {
                val i = Intent(this, ScreenShareService::class.java)
                    .putExtra("resultCode", resultCode)
                    .putExtra("projectionData", data)
                    .putExtra("serverUrl", wsUrl)
                    .putExtra("pairingCode", code)
                startForegroundService(i)
                share.isEnabled = false
                status.text = "Sharing active. Stop it at any time using the button."
            } else status.text = "Android screen-sharing permission was not granted."
        }
    }

    override fun onDestroy() {
        socket?.close(1000, "TARGET closed")
        super.onDestroy()
    }
}
