
package com.example.vesmove.routing

import com.example.vesmove.model.RouteData
import org.maplibre.android.geometry.LatLng
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// ==========================================
// SERVICIO DE CONEXIÓN CON OSRM
// ==========================================

class OsrmService {

    private val baseUrl =
        "https://router.project-osrm.org/route/v1/driving/"

    fun obtenerRuta(
        origen: LatLng,
        destino: LatLng
    ): RouteData {

        var conexion: HttpURLConnection? = null

        try {

            // Construir URL de la ruta
            val urlRuta = baseUrl +
                    "${origen.longitude},${origen.latitude};" +
                    "${destino.longitude},${destino.latitude}" +
                    "?overview=full&geometries=geojson"

            conexion = URL(urlRuta).openConnection()
                    as HttpURLConnection

            conexion.requestMethod = "GET"
            conexion.connectTimeout = 10000
            conexion.readTimeout = 15000

            // Identificación de VesMove
            conexion.setRequestProperty(
                "User-Agent",
                "VesMove/1.0 (Android; com.example.vesmove)"
            )

            conexion.setRequestProperty(
                "Accept",
                "application/json"
            )

            // Validar respuesta HTTP
            if (conexion.responseCode != 200) {
                throw Exception(
                    "Respuesta HTTP ${conexion.responseCode}"
                )
            }

            val respuesta = conexion.inputStream
                .bufferedReader()
                .use { it.readText() }

            val json = JSONObject(respuesta)

            if (json.optString("code") != "Ok") {
                throw Exception(
                    "No se encontró una ruta"
                )
            }

            val rutas = json.getJSONArray("routes")

            if (rutas.length() == 0) {
                throw Exception(
                    "No hay rutas disponibles"
                )
            }

            val ruta = rutas.getJSONObject(0)

            val distancia = ruta.getDouble("distance")
            val duracion = ruta.getDouble("duration")

            val coordenadas = ruta
                .getJSONObject("geometry")
                .getJSONArray("coordinates")

            val puntos = mutableListOf<LatLng>()

            // Convertir coordenadas de OSRM
            for (i in 0 until coordenadas.length()) {

                val punto = coordenadas.getJSONArray(i)

                puntos.add(
                    LatLng(
                        punto.getDouble(1),
                        punto.getDouble(0)
                    )
                )
            }

            if (puntos.size < 2) {
                throw Exception("Geometría de ruta inválida")
            }

            // Devolver información de la ruta
            return RouteData(
                puntos = puntos.toList(),
                distanciaMetros = distancia,
                duracionSegundos = duracion
            )

        } finally {
            conexion?.disconnect()
        }
    }
}
