package com.example.vesmove.model

import org.maplibre.android.geometry.LatLng

// ==========================================
// MODELO DE DATOS DE LA RUTA
// ==========================================

data class RouteData(
    val puntos: List<LatLng>,
    val distanciaMetros: Double,
    val duracionSegundos: Double
) {

    val distanciaKilometros: Double
        get() = distanciaMetros / 1000.0

    val duracionMinutos: Double
        get() = duracionSegundos / 60.0
}
