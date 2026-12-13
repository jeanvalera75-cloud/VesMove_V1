
package com.example.vesmove.routing

import android.os.Handler
import android.os.Looper
import com.example.vesmove.model.RouteData
import org.maplibre.android.geometry.LatLng
import java.util.concurrent.Executors

// ==========================================
// GESTOR DE RUTAS DE VESMOVE
// ==========================================

class RouteManager {

    private val osrmService = SmartRouteService()

    private val ejecutor =
        Executors.newSingleThreadExecutor()

    private val handlerPrincipal =
        Handler(Looper.getMainLooper())

    private var solicitudActual = 0L
    private var cerrado = false

    // ==========================================
    // CALCULAR RUTA
    // ==========================================

    fun calcularRuta(
        origen: LatLng,
        destino: LatLng,
        onSuccess: (RouteData) -> Unit,
        onError: (String) -> Unit
    ) {

        if (cerrado) return

        val solicitud = ++solicitudActual

        ejecutor.execute {

            try {

                val ruta = osrmService.obtenerRuta(
                    origen,
                    destino
                )

                handlerPrincipal.post {

                    if (!cerrado &&
                        solicitud == solicitudActual) {

                        onSuccess(ruta)
                    }
                }

            } catch (e: Exception) {

                handlerPrincipal.post {

                    if (!cerrado &&
                        solicitud == solicitudActual) {

                        onError(
                            e.message ?: "Error desconocido"
                        )
                    }
                }
            }
        }
    }

    // ==========================================
    // INVALIDAR SOLICITUDES ANTERIORES
    // ==========================================

    fun invalidarSolicitud() {
        solicitudActual++
    }

    // ==========================================
    // LIBERAR RECURSOS
    // ==========================================

    fun cerrar() {

        cerrado = true
        invalidarSolicitud()

        ejecutor.shutdownNow()
        handlerPrincipal.removeCallbacksAndMessages(null)
    }
}
