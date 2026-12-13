package com.example.vesmove.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

// Gestión del GPS. Invocar desde el hilo principal.
class LocationManager(
    context: Context,
    private val onLocation: (Location) -> Unit,
    private val onError: (String) -> Unit,
    private val onEstado: (EstadoGPS) -> Unit = {}
) {
    enum class EstadoGPS { INACTIVO, BUSCANDO, DISPONIBLE, SIN_SENAL }

    private val handler = Handler(Looper.getMainLooper())
    var estado = EstadoGPS.INACTIVO
        private set
    private var inicioNanos = 0L
    private val vigilancia = object : Runnable {
        override fun run() {
            if (!activo) return
            val referencia = ultimaAceptada?.elapsedRealtimeNanos ?: inicioNanos
            if (SystemClock.elapsedRealtimeNanos() - referencia >= antiguedadMaxima) {
                cambiarEstado(EstadoGPS.SIN_SENAL)
            }
            if (activo) handler.postDelayed(this, 1000L)
        }
    }

    private fun cambiarEstado(nuevo: EstadoGPS) {
        if (estado == nuevo) return
        estado = nuevo
        onEstado(nuevo)
    }

    fun tieneUbicacionVigente(): Boolean {
        val ultima = ultimaAceptada ?: return false
        val edad = SystemClock.elapsedRealtimeNanos() - ultima.elapsedRealtimeNanos
        return activo && tienePermiso() && edad in 0L until antiguedadMaxima
    }

    private val contexto = context.applicationContext
    private val cliente = LocationServices.getFusedLocationProviderClient(contexto)
    private var activo = false
    private var generacion = 0L
    private var callback: LocationCallback? = null

    // Umbrales iniciales para navegación urbana.
    private val precisionMaxima = 35f // metros
    private val antiguedadMaxima = 10_000_000_000L // 10 segundos en nanosegundos
    private var ultimaAceptada: Location? = null

    // Límite de plausibilidad para desplazamientos urbanos (144 km/h).
    private val velocidadMaxima = 40.0 // m/s

    private fun esDesplazamientoCoherente(actual: Location, anterior: Location): Boolean {
        val segundos = (actual.elapsedRealtimeNanos - anterior.elapsedRealtimeNanos) / 1e9
        if (segundos <= 0.0) return false

        val distancia = anterior.distanceTo(actual).toDouble()
        // Considerar la incertidumbre de ambas mediciones.
        val tolerancia = anterior.accuracy.toDouble() + actual.accuracy.toDouble()
        val distanciaMaxima = velocidadMaxima * segundos + tolerancia
        return distancia.isFinite() && distancia <= distanciaMaxima
    }

    private fun esUbicacionValida(location: Location): Boolean {
        if (!location.latitude.isFinite() || !location.longitude.isFinite() ||
            location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return false
        if (!location.hasAccuracy() || !location.accuracy.isFinite() ||
            location.accuracy <= 0f || location.accuracy > precisionMaxima) return false

        // Reloj monotónico: no depende de cambios de fecha u hora.
        val edad = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
        if (edad < 0L || edad > antiguedadMaxima) return false
        val anterior = ultimaAceptada
        if (anterior != null && location.elapsedRealtimeNanos <= anterior.elapsedRealtimeNanos) return false
        if (anterior != null && !esDesplazamientoCoherente(location, anterior)) return false
        return true
    }

    fun tienePermiso(): Boolean =
        ContextCompat.checkSelfPermission(contexto, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(contexto, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun iniciar() {
        if (activo || !tienePermiso()) return
        val id = ++generacion
        val receptor = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (activo && id == generacion) {
                    result.lastLocation?.let { location ->
                        if (esUbicacionValida(location)) {
                            ultimaAceptada = Location(location)
                            cambiarEstado(EstadoGPS.DISPONIBLE)
                            onLocation(location)
                        }
                    }
                }
            }
        }
        callback = receptor
        activo = true
        inicioNanos = SystemClock.elapsedRealtimeNanos()
        cambiarEstado(EstadoGPS.BUSCANDO)
        handler.postDelayed(vigilancia, 1000L)
        val solicitud = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
            .setMinUpdateIntervalMillis(1500L)
            .build()
        try {
            cliente.requestLocationUpdates(solicitud, receptor, Looper.getMainLooper())
                .addOnSuccessListener {
                    if (id != generacion) cliente.removeLocationUpdates(receptor)
                }
                .addOnFailureListener { error ->
                    if (id == generacion) {
                        detener()
                        onError(error.message ?: "No se pudo iniciar el GPS")
                    }
                }
        } catch (error: SecurityException) {
            detener()
            onError(error.message ?: "Permiso de ubicación no disponible")
        }
    }

    fun detener() {
        generacion++
        activo = false
        ultimaAceptada = null
        callback?.let { cliente.removeLocationUpdates(it) }
        callback = null
        handler.removeCallbacks(vigilancia)
        cambiarEstado(EstadoGPS.INACTIVO)
    }
}

