package com.example.vesmove.simulation

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class SimulationManager(private val baseUrl: String) {
    data class State(val activo: Boolean, val dia: String, val hora: Int, val tramos: Int)
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    fun status(callback: (Result<State>) -> Unit) = request(null, callback)
    fun select(state: State, callback: (Result<State>) -> Unit) = request(state, callback)
    private fun request(state: State?, callback: (Result<State>) -> Unit) {
        if (closed) return
        executor.execute {
            val result = runCatching {
                val path = if (state == null) "status" else "select"
                val conn = URL("$baseUrl/simulation/$path").openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 5000
                    conn.readTimeout = 15000
                    if (state != null) {
                        conn.requestMethod = "POST"
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "application/json")
                        val body = JSONObject().put("activo", state.activo).put("dia", state.dia).put("hora", state.hora)
                        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                    }
                    check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    State(json.getBoolean("activo"), json.getString("dia"), json.getInt("hora"), json.getInt("tramos"))
                } finally { conn.disconnect() }
            }
            handler.post { if (!closed) callback(result) }
        }
    }
    fun close() { closed = true; executor.shutdownNow(); handler.removeCallbacksAndMessages(null) }
}
