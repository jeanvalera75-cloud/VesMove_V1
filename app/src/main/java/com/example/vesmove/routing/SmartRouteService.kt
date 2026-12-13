package com.example.vesmove.routing

import com.example.vesmove.model.RouteData
import org.maplibre.android.geometry.LatLng
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import com.example.vesmove.config.ApiConfig

// Experimental: no fallback silencioso a una ruta sin tráfico.
class SmartRouteService {
    fun obtenerRuta(origen: LatLng, destino: LatLng): RouteData {
        fun punto(p: LatLng) = JSONObject().put("lon", p.longitude).put("lat", p.latitude)
        val body = JSONObject().put("origen", punto(origen)).put("destino", punto(destino))
        val conn = URL("${ApiConfig.BASE_URL}/routes/optimize").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 5000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            check(conn.responseCode == 200) { "Servidor de rutas: HTTP ${conn.responseCode}" }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            check(!json.isNull("recomendada")) { "No hay ruta experimental con tiempo estimable" }
            val ruta = json.getJSONArray("rutas").getJSONObject(json.getInt("recomendada"))
            val coords = ruta.getJSONObject("geometria").getJSONArray("coordinates")
            val puntos = (0 until coords.length()).map { i ->
                val p = coords.getJSONArray(i)
                LatLng(p.getDouble(1), p.getDouble(0))
            }
            check(puntos.size >= 2) { "Geometría inválida" }
            return RouteData(puntos, ruta.getDouble("distancia_m"), ruta.getDouble("tiempo_estimado_s"))
        } finally { conn.disconnect() }
    }
}
