package com.example.vesmove.search

import android.content.Context
import android.location.Geocoder
import android.os.Handler
import android.os.Looper
import com.example.vesmove.model.SearchResult
import org.maplibre.android.geometry.LatLng
import java.util.concurrent.Executors
import java.util.concurrent.Future

// Consultas fuera del hilo principal; solo se entrega la solicitud vigente.
class SearchManager(context: Context) {
    private val contexto = context.applicationContext
    private val ejecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var solicitudActual = 0L
    private var tarea: Future<*>? = null
    private var cerrado = false

    fun invalidar() {
        solicitudActual++
        tarea?.cancel(true)
        tarea = null
    }

    fun buscar(texto: String, onSuccess: (List<SearchResult>) -> Unit, onError: (String) -> Unit) {
        if (cerrado) return
        invalidar()
        val id = solicitudActual
        val consulta = texto.trim()
        if (consulta.length < 3) { onSuccess(emptyList()); return }
        tarea = ejecutor.submit {
            try {
                @Suppress("DEPRECATION")
                val resultados = Geocoder(contexto).getFromLocationName(
                    "$consulta, Villa El Salvador, Lima, Perú", 5,
                    -12.30, -77.02, -12.15, -76.85
                ).orEmpty().filter { it.hasLatitude() && it.hasLongitude() &&
                        it.latitude in -12.30..-12.15 && it.longitude in -77.02..-76.85
                }.map { lugar ->
                    val direccion = lugar.getAddressLine(0).orEmpty()
                    val nombre = lugar.featureName?.takeIf { it.isNotBlank() }
                        ?: lugar.thoroughfare ?: direccion.ifBlank { consulta }
                    SearchResult(nombre, direccion.ifBlank { "Lima, Perú" }, LatLng(lugar.latitude, lugar.longitude))
                }.distinctBy { it.posicion }
                handler.post { if (!cerrado && id == solicitudActual) onSuccess(resultados) }
            } catch (e: Exception) {
                handler.post { if (!cerrado && id == solicitudActual) onError("No se pudo consultar el buscador") }
            }
        }
    }

    fun cerrar() {
        cerrado = true
        invalidar()
        ejecutor.shutdownNow()
        handler.removeCallbacksAndMessages(null)
    }
}
