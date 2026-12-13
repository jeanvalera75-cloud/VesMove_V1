package com.example.vesmove

import android.Manifest
import android.location.Location
import com.example.vesmove.location.LocationManager
import com.example.vesmove.map.MapManager
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.ImageButton
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.os.SystemClock
import com.example.vesmove.navigation.RouteTracker
import android.os.Handler
import android.os.Looper
import androidx.core.widget.doAfterTextChanged
import com.example.vesmove.model.SearchResult
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.vesmove.model.RouteData
import com.example.vesmove.navigation.NavigationManager
import com.example.vesmove.routing.RouteManager
import com.example.vesmove.search.SearchManager
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import com.example.vesmove.config.ApiConfig

class MainActivity : AppCompatActivity() {
    private val virtualTrip = com.example.vesmove.simulation.VirtualTrip()
    private var virtualSignals = org.json.JSONArray()
    private var seleccionarSemaforo: (() -> Unit)? = null
    private fun menuVirtual() {
        if (navigationManager.activa || simulationBusy) return
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("SIMULACIÓN TOTAL 2.0")
            .setItems(arrayOf("Configurar horario", "Agregar semáforo en mapa", "Limpiar semáforos", "Iniciar ruta simulada", "Detener recorrido")) { _, i ->
                when(i) {
                    0 -> abrirSimulacion()
                    1 -> seleccionarSemaforo?.invoke()
                    2 -> { virtualTrip.stop(); mapManager.quitarVehiculoVirtual(); virtualSignals=org.json.JSONArray(); mapManager.limpiarSemaforosVirtuales() }
                    3 -> iniciarVirtual()
                    4 -> { virtualTrip.stop(); mapManager.quitarVehiculoVirtual(); findViewById<TextView>(R.id.txtSimulacion).text="Recorrido detenido" }
                }
            }.show()
    }
    private fun agregarVirtual(p: LatLng) {
        val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        val fields=listOf("Rojo" to "45", "Verde" to "35", "Amarillo" to "3").map { (name,value) ->
            panel.addView(TextView(this).apply { text="$name (segundos)" })
            EditText(this).apply { inputType=2; setText(value); panel.addView(this) }
        }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Configurar semáforo virtual").setView(panel)
            .setNegativeButton("Cancelar",null).setPositiveButton("Agregar") { _,_ ->
                val r=fields[0].text.toString().toIntOrNull(); val g=fields[1].text.toString().toIntOrNull(); val y=fields[2].text.toString().toIntOrNull()
                if(r==null||g==null||y==null||r !in 5..180||g !in 5..180||y !in 2..10||virtualSignals.length()>=100) {
                    Toast.makeText(this,"Ciclos inválidos o límite alcanzado",Toast.LENGTH_LONG).show()
                } else {
                    invalidarPlan()
                    virtualSignals.put(org.json.JSONObject().put("lat",p.latitude).put("lon",p.longitude).put("rojo",r).put("verde",g).put("amarillo",y))
                    mapManager.agregarSemaforoVirtual(p)
                }
            }.show()
    }
    private fun iniciarVirtual() {
        val o=origenManual ?: ultimaUbicacion?.takeIf { locationManager.tieneUbicacionVigente() }
        val d=destinoSeleccionado
        if(o==null||d==null) { Toast.makeText(this,"Selecciona origen y destino",Toast.LENGTH_LONG).show(); return }
        if(simulationState?.activo!=true) { Toast.makeText(this,"Activa un horario primero",Toast.LENGTH_LONG).show(); return }
        invalidarPlan(); mapManager.quitarVehiculoVirtual()
        findViewById<TextView>(R.id.txtSimulacion).text="Calculando ruta simulada…"
        virtualTrip.plan(o,d,virtualSignals) { result ->
            result.fold({ data ->
                val routes=data.getJSONArray("rutas"); val route=routes.getJSONObject(0)
                val summary=(0 until routes.length()).joinToString("\n") { i -> val r=routes.getJSONObject(i); "Ruta ${i+1}: %.2f km · %.1f min".format(r.getDouble("distancia_m")/1000,r.getDouble("tiempo_estimado_s")/60) }
                mapManager.dibujarRuta(virtualTrip.points(route))
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Ruta recomendada · experimental")
                    .setTitle("Ruta recomendada · experimental\n"+summary+"\nSemáforos en ruta: ${route.getJSONArray("eventos").length()}")
                    .setNegativeButton("Cancelar",null).setItems(arrayOf("Iniciar x1","Iniciar x5","Iniciar x10","Iniciar x60")) { _,i ->
                        mapManager.mostrarVehiculoVirtual(virtualTrip.points(route).first())
                        virtualTrip.play(route,intArrayOf(1,5,10,60)[i]) { p,text,done,t ->
                            mapManager.actualizarSemaforosVirtuales(virtualSignals,t)
                            mapManager.mostrarVehiculoVirtual(p, text.startsWith("Esperando semáforo"))
                            findViewById<TextView>(R.id.txtSimulacion).text=text
                            if(done) androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Recorrido finalizado").setMessage(text).setPositiveButton("Aceptar",null).show()
                        }
                    }.show()
            },{ error -> findViewById<TextView>(R.id.txtSimulacion).text="Error: ${error.message}"; Toast.makeText(this,"No se pudo simular: ${error.message}",Toast.LENGTH_LONG).show() })
        }
    }

    private val simulation = com.example.vesmove.simulation.SimulationManager(ApiConfig.BASE_URL)
    private var simulationBusy = false
    private var simulationState: com.example.vesmove.simulation.SimulationManager.State? = null

    private fun mostrarEstadoSimulacion(state: com.example.vesmove.simulation.SimulationManager.State) {
        simulationState = state
        findViewById<TextView>(R.id.txtSimulacion).text = if (state.activo)
            "Simulación · %02d:00 · %s".format(state.hora, state.dia) else "Simulación desactivada"
    }

    private fun abrirSimulacion() {
        if (simulationBusy || navigationManager.activa) {
            Toast.makeText(this, "Finaliza la navegación o espera la consulta", Toast.LENGTH_SHORT).show()
            return
        }
        simulationBusy = true
        simulation.status { result ->
            simulationBusy = false
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@status
            result.fold({ state ->
                mostrarEstadoSimulacion(state)
                val panel = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    val pad = (20 * resources.displayMetrics.density).toInt()
                    setPadding(pad, pad, pad, pad)
                }
                val activo = android.widget.CheckBox(this).apply { text = "Activar simulación total"; isChecked = state.activo }
                val dias = arrayOf("laboral", "sabado", "domingo")
                val dia = android.widget.Spinner(this).apply {
                    adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, arrayOf("Laborable", "Sábado", "Domingo"))
                    setSelection(dias.indexOf(state.dia).coerceAtLeast(0))
                }
                val hora = android.widget.Spinner(this).apply {
                    adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Array(24) { "%02d:00".format(it) })
                    setSelection(state.hora.coerceIn(0, 23))
                }
                panel.addView(activo)
                panel.addView(TextView(this).apply { text = "Tipo de día" })
                panel.addView(dia)
                panel.addView(TextView(this).apply { text = "Hora virtual" })
                panel.addView(hora)
                panel.addView(TextView(this).apply { text = "Tráfico experimental · ${state.tramos} tramos" })
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle("SIMULACIÓN TOTAL")
                    .setView(panel).setNegativeButton("Cancelar", null)
                    .setPositiveButton("Aplicar") { _, _ ->
                        simulationBusy = true
                        invalidarPlan()
                        simulation.select(state.copy(activo = activo.isChecked, dia = dias[dia.selectedItemPosition], hora = hora.selectedItemPosition)) { applied ->
                            simulationBusy = false
                            applied.fold({ nuevo ->
                                mostrarEstadoSimulacion(nuevo)
                                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                                    trafficManager.detener(); trafficManager.iniciar()
                                    Toast.makeText(this, "Horario aplicado. Pulsa Cómo llegar para recalcular.", Toast.LENGTH_LONG).show()
                                }
                            }, { error ->
                                findViewById<TextView>(R.id.txtSimulacion).text = "Horario sin confirmar"
                                Toast.makeText(this, "No se confirmó el horario: ${error.message}", Toast.LENGTH_LONG).show()
                            })
                        }
                    }.show()
            }, { error -> Toast.makeText(this, "Servidor no disponible: ${error.message}", Toast.LENGTH_LONG).show() })
        }
    }


    private lateinit var trafficManager: com.example.vesmove.traffic.TrafficManager
    private var traficoConectado: Boolean? = null
    private lateinit var mapManager: MapManager
    private lateinit var locationManager: LocationManager

    private var ultimaUbicacion: LatLng? = null
    private var avisoPerdidaGPS = false

    private fun procesarEstadoGPS(estado: LocationManager.EstadoGPS) {
        when (estado) {
            LocationManager.EstadoGPS.SIN_SENAL -> {
                avisoPerdidaGPS = true
                cancelarRecalculo()
                navigationManager.invalidarMediciones()
                Toast.makeText(this, "Sin ubicación GPS válida. Esperando señal...", Toast.LENGTH_LONG).show()
            }
            LocationManager.EstadoGPS.DISPONIBLE -> {
                if (avisoPerdidaGPS) {
                    Toast.makeText(this, "Señal GPS recuperada", Toast.LENGTH_SHORT).show()
                }
                avisoPerdidaGPS = false
            }
            LocationManager.EstadoGPS.INACTIVO -> {
                cancelarRecalculo()
                avisoPerdidaGPS = false
                navigationManager.invalidarMediciones()
            }
            LocationManager.EstadoGPS.BUSCANDO -> Unit
        }
    }

    // ==========================================
    // GESTIÓN DE RUTAS
    // ==========================================

    private val routeManager = RouteManager()

    private var rutaActual: RouteData? = null
    private val routeTracker = RouteTracker()
    private var recalculando = false
    private var ultimoRecalculo: Long? = null

    private fun cancelarRecalculo() {
        if (recalculando) routeManager.invalidarSolicitud()
        recalculando = false
        routeTracker.reiniciar()
        ultimoRecalculo = null
    }

    private fun comprobarDesvio(location: Location, posicion: LatLng) {
        val ruta = rutaActual ?: return
        val destino = destinoSeleccionado ?: return
        if (!navigationManager.activa || recalculando ||
            !locationManager.tieneUbicacionVigente()) return
        if (!routeTracker.confirmarDesvio(location, ruta.puntos)) return
        val ahora = SystemClock.elapsedRealtime()
        if (ultimoRecalculo?.let { ahora - it < 15_000L } == true) return
        ultimoRecalculo = ahora
        recalculando = true
        routeTracker.reiniciar()
        Toast.makeText(this, "Recalculando ruta...", Toast.LENGTH_SHORT).show()
        routeManager.calcularRuta(posicion, destino,
            onSuccess = { nueva ->
                recalculando = false
                routeTracker.reiniciar()
                if (navigationManager.activa && destinoSeleccionado == destino &&
                    locationManager.tieneUbicacionVigente() && nueva.puntos.size >= 2) {
                    rutaActual = nueva
                    mapManager.dibujarRuta(nueva.puntos, encuadrar = false)
                    Toast.makeText(this, "Ruta actualizada", Toast.LENGTH_SHORT).show()
                }
            },
            onError = {
                recalculando = false
                routeTracker.reiniciar()
                Toast.makeText(this, "No se pudo recalcular. Se conserva la ruta.", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // ==========================================
    // VARIABLES DE NAVEGACIÓN GPS
    // ==========================================

    private val navigationManager = NavigationManager()

    private lateinit var btnIniciarNavegacion: Button
    private lateinit var btnFinalizarNavegacion: Button


    // ==========================================
    // INICIAR NAVEGACIÓN
    // ==========================================

    private fun iniciarNavegacion() {
        val posicion = ultimaUbicacion
        if (origenManual != null) {
            Toast.makeText(this, "Usa Mi ubicación para iniciar navegación GPS", Toast.LENGTH_LONG).show()
            return
        }

        if (!locationManager.tieneUbicacionVigente() || posicion == null ||
            !navigationManager.iniciar(posicion, destinoSeleccionado, rutaActual)) {

            Toast.makeText(
                this,
                "Ubicación, destino o ruta no disponible",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        cancelarRecalculo()
        btnIniciarNavegacion.visibility = View.GONE
        btnFinalizarNavegacion.visibility = View.VISIBLE

        mapManager.actualizarDireccion(navigationManager.direccionActual)
        mapManager.cambiarModoNavegacion(true)
        actualizarCamaraNavegacion(posicion)

        Toast.makeText(
            this,
            "Navegación iniciada",
            Toast.LENGTH_SHORT
        ).show()
    }

    // ==========================================
    // FINALIZAR NAVEGACIÓN
    // ==========================================

    private fun finalizarNavegacion() {

        cancelarRecalculo()
        navigationManager.finalizar()
        mapManager.cambiarModoNavegacion(false)

        btnIniciarNavegacion.visibility = if (rutaActual != null) View.VISIBLE else View.GONE
        btnFinalizarNavegacion.visibility = View.GONE

        val posicion = ultimaUbicacion ?: return

        mapManager.restaurarCamara(posicion)

        Toast.makeText(
            this,
            "Navegación finalizada",
            Toast.LENGTH_SHORT
        ).show()
    }

    // ==========================================
    // CÁMARA DE NAVEGACIÓN
    // ==========================================

    private fun actualizarCamaraNavegacion(posicion: LatLng) {
        if (navigationManager.activa) {
            mapManager.camaraNavegacion(posicion, navigationManager.direccionActual)
        }
    }

    private var destinoSeleccionado: LatLng? = null
    private var origenManual: LatLng? = null
    private var nombreOrigen = "Mi ubicación"
    private var nombreDestino = ""
    private fun invalidarPlan() {
        virtualTrip.stop(); mapManager.quitarVehiculoVirtual()
        if (navigationManager.activa) finalizarNavegacion()
        cancelarRecalculo()
        routeManager.invalidarSolicitud()
        rutaActual = null
        mapManager.limpiarRuta()
        btnIniciarNavegacion.visibility = View.GONE
    }

    private lateinit var searchManager: SearchManager

    // ==========================================
    // CALCULAR RUTA
    // ==========================================

    private fun calcularRuta(
        origen: LatLng,
        destino: LatLng
    ) {

        if (navigationManager.activa) finalizarNavegacion()
        btnIniciarNavegacion.visibility = View.GONE

        rutaActual = null
        mapManager.limpiarRuta()

        Toast.makeText(
            this,
            "Calculando ruta...",
            Toast.LENGTH_SHORT
        ).show()

        routeManager.calcularRuta(
            origen = origen,
            destino = destino,

            onSuccess = { ruta ->

                rutaActual = ruta

                mapManager.dibujarRuta(ruta.puntos)
                mostrarInformacionRuta()

                if (ruta.puntos.size >= 2 &&
                    !navigationManager.activa && origenManual == null) {

                    btnIniciarNavegacion.visibility =
                        View.VISIBLE
                }
            },

            onError = { mensaje ->

                Toast.makeText(
                    this,
                    "Error al calcular ruta: $mensaje",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }

    // ==========================================
    // MOSTRAR INFORMACIÓN DE LA RUTA
    // ==========================================

    private fun mostrarInformacionRuta() {

        val ruta = rutaActual ?: return

        val mensaje = String.format(
            java.util.Locale.getDefault(),
            "Distancia: %.2f km\nTiempo estimado: %.0f min",
            ruta.distanciaKilometros,
            ruta.duracionMinutos
        )

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Ruta encontrada")
            .setMessage(mensaje)
            .setPositiveButton("Aceptar", null)
            .show()
    }

    // ==========================================
    // BÚSQUEDA DE DESTINOS
    // ==========================================

    private val esperaBusqueda = Handler(Looper.getMainLooper())
    private var consultaPendiente: Runnable? = null

    private fun cancelarBusqueda() {
        consultaPendiente?.let { esperaBusqueda.removeCallbacks(it) }
        consultaPendiente = null
        searchManager.invalidar()
    }

    private fun mostrarDestino(

        posicion: LatLng,
        nombre: String
    ) {

        routeManager.invalidarSolicitud()
        rutaActual = null
        mapManager.limpiarRuta()

        if (navigationManager.activa) {
            finalizarNavegacion()
        }

        btnIniciarNavegacion.visibility = View.GONE
        if (!mapManager.listo) return
        mapManager.mostrarDestino(posicion, nombre)
        destinoSeleccionado = posicion
        nombreDestino = nombre
    }

    private val permisoUbicacion =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permisos ->

            val autorizado =
                permisos[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                        permisos[Manifest.permission.ACCESS_COARSE_LOCATION] == true

            if (autorizado) {
                iniciarGPS()
            } else {
                Toast.makeText(
                    this,
                    "Se necesita permiso para mostrar tu ubicación",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    // ==========================================
    // SEGUIMIENTO GPS EN TIEMPO REAL
    // ==========================================

    private fun procesarUbicacion(location: Location) {
        val posicion = LatLng(location.latitude, location.longitude)
        ultimaUbicacion = posicion
        mapManager.actualizarMarcador(posicion)

        navigationManager.actualizarUbicacion(location)
        mapManager.actualizarDireccion(navigationManager.direccionActual)

        if (navigationManager.activa) {
            actualizarCamaraNavegacion(posicion)
            comprobarDesvio(location, posicion)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        MapLibre.getInstance(this)
        setContentView(R.layout.activity_main)

        // Mantener los controles fuera de las barras del sistema y del teclado.
        val controles = findViewById<View>(R.id.controlesMapa)
        val margen = (12 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(controles) { vista, insets ->
            val seguro = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            vista.setPadding(margen + seguro.left, margen + seguro.top,
                margen + seguro.right, margen + seguro.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(controles)

        searchManager = SearchManager(this)

        locationManager = LocationManager(
            context = this,
            onLocation = ::procesarUbicacion,
            onEstado = ::procesarEstadoGPS,
            onError = { mensaje ->
                Toast.makeText(this, mensaje, Toast.LENGTH_LONG).show()
            }
        )

        mapManager = MapManager(this, findViewById<MapView>(R.id.mapView))
        trafficManager = com.example.vesmove.traffic.TrafficManager(
            ApiConfig.BASE_URL,
            mostrar = { datos ->
                mapManager.mostrarTrafico(datos)
                if (traficoConectado != true) Toast.makeText(this, "Tráfico experimental conectado", Toast.LENGTH_SHORT).show()
                traficoConectado = true
            },
            error = {
                mapManager.mostrarTrafico(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList<org.maplibre.geojson.Feature>()))
                if (traficoConectado != false) Toast.makeText(this, "Servidor de tráfico no disponible", Toast.LENGTH_SHORT).show()
                traficoConectado = false
            }
        )
        mapManager.iniciar(savedInstanceState) {
            ultimaUbicacion?.let { mapManager.actualizarMarcador(it) }
            solicitarPermisos()
        }

        findViewById<ImageButton>(R.id.btnUbicacion)
            .setOnClickListener {

                if (!tienePermiso()) {
                    solicitarPermisos()
                } else {
                    ultimaUbicacion?.let { posicion ->
                        mapManager.centrarMapa(posicion)
                    } ?: run {
                        Toast.makeText(
                            this,
                            "Esperando señal GPS...",
                            Toast.LENGTH_SHORT
                        ).show()
                        iniciarGPS()
                    }

                }

            }

        val etBuscar = findViewById<EditText>(R.id.etBuscar)
        val btnBuscar = findViewById<ImageButton>(R.id.btnBuscar)
        val btnRuta = findViewById<Button>(R.id.btnRuta)
        findViewById<ImageButton>(R.id.btnMenuSimulacion).setOnClickListener { v ->
            android.widget.PopupMenu(this, v).apply {
                menu.add("SIMULACIÓN TOTAL")
                setOnMenuItemClickListener { menuVirtual(); true }
                show()
            }
        }

        findViewById<ImageButton>(R.id.btnZoomMas).setOnClickListener {
            mapManager.cambiarZoom(1.0)
        }
        findViewById<ImageButton>(R.id.btnZoomMenos).setOnClickListener {
            mapManager.cambiarZoom(-1.0)
        }
        val panel = findViewById<LinearLayout>(R.id.panelSugerencias)
        val scroll = findViewById<View>(R.id.scrollSugerencias)
        val limpiar = findViewById<ImageButton>(R.id.btnLimpiarBusqueda)
        var seleccionando = false
        var buscandoOrigen = false
        var cursorOrigen: Boolean? = null
        var cursorSemaforo = false
        val origenBoton = findViewById<Button>(R.id.btnOrigen)
        val cursor = findViewById<View>(R.id.cursorMapa)
        val confirmar = findViewById<Button>(R.id.btnConfirmarPunto)
        val cancelar = findViewById<Button>(R.id.btnCancelarPunto)
        val barra = findViewById<View>(R.id.barraSelector)
        fun textoBusqueda(texto: String) {
            seleccionando = true
            etBuscar.setText(texto)
            seleccionando = false
        }
        fun refrescarOrigen() { origenBoton.text = "Desde: $nombreOrigen" }
        fun asignarOrigen(p: LatLng?, nombre: String) {
            invalidarPlan()
            origenManual = p
            nombreOrigen = nombre
            mapManager.marcarOrigen(p)
            refrescarOrigen()
        }
        fun cerrarCursor() {
            cursorOrigen = null
            cursorSemaforo = false
            cursor.visibility = View.GONE
            confirmar.visibility = View.GONE
            cancelar.visibility = View.GONE
            barra.visibility = View.VISIBLE
            findViewById<View>(R.id.filaBusqueda).visibility = View.VISIBLE
            btnIniciarNavegacion.visibility = if (rutaActual != null && origenManual == null) View.VISIBLE else View.GONE
            btnRuta.visibility = View.VISIBLE
        }
        fun ocultarPanel() {
            panel.removeAllViews()
            panel.visibility = View.GONE
            scroll.visibility = View.GONE
        }
        fun abrirCursor(esOrigen: Boolean, esSemaforo: Boolean = false) {
            if (!mapManager.listo) return
            if (navigationManager.activa) finalizarNavegacion()
            routeManager.invalidarSolicitud()
            cancelarBusqueda(); ocultarPanel()
            buscandoOrigen = false
            etBuscar.hint = "Elegir destino"
            textoBusqueda(nombreDestino)
            etBuscar.clearFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(etBuscar.windowToken, 0)
            cursorOrigen = esOrigen
            cursorSemaforo = esSemaforo
            cursor.visibility = View.VISIBLE
            confirmar.text = if (esSemaforo) "Confirmar semáforo" else if (esOrigen) "Confirmar origen" else "Confirmar destino"
            confirmar.visibility = View.VISIBLE
            cancelar.visibility = View.VISIBLE
            barra.visibility = View.GONE
            findViewById<View>(R.id.filaBusqueda).visibility = View.GONE
            btnIniciarNavegacion.visibility = View.GONE
            btnRuta.visibility = View.GONE
        }
        seleccionarSemaforo = { abrirCursor(false, true) }
        origenBoton.setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Punto de partida")
                .setItems(arrayOf("Mi ubicación", "Buscar dirección", "Seleccionar en mapa")) { _, i ->
                    when(i) {
                        0 -> { cancelarBusqueda(); ocultarPanel(); buscandoOrigen = false; asignarOrigen(null, "Mi ubicación"); textoBusqueda(nombreDestino); etBuscar.hint = "Elegir destino" }
                        1 -> { cancelarBusqueda(); ocultarPanel(); buscandoOrigen = true; textoBusqueda(""); etBuscar.hint = "Buscar origen"; etBuscar.requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(etBuscar, InputMethodManager.SHOW_IMPLICIT) }
                        2 -> abrirCursor(true)
                    }
                }.show()
        }
        findViewById<Button>(R.id.btnDestinoMapa).setOnClickListener { abrirCursor(false) }
        confirmar.setOnClickListener {
            val p = mapManager.puntoCentral() ?: return@setOnClickListener
            if (cursorSemaforo) {
                cerrarCursor()
                agregarVirtual(p)
                return@setOnClickListener
            }
            val nombre = String.format(java.util.Locale.US, "%.5f, %.5f", p.latitude, p.longitude)
            if (cursorOrigen == true) asignarOrigen(p, nombre) else { mostrarDestino(p, nombre); textoBusqueda(nombre) }
            cerrarCursor()
        }
        cancelar.setOnClickListener { cerrarCursor() }
        findViewById<Button>(R.id.btnIntercambiar).setOnClickListener {
            val o = origenManual ?: ultimaUbicacion?.takeIf { locationManager.tieneUbicacionVigente() }
            val d = destinoSeleccionado
            if (o == null || d == null) { Toast.makeText(this, "Selecciona ambos puntos", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            val anterior = nombreOrigen
            asignarOrigen(d, nombreDestino)
            mostrarDestino(o, anterior)
            buscandoOrigen = false; cancelarBusqueda(); ocultarPanel(); textoBusqueda(nombreDestino); etBuscar.hint = "Elegir destino"
        }
        findViewById<Button>(R.id.btnLimpiarPlan).setOnClickListener {
            cancelarBusqueda(); ocultarPanel(); asignarOrigen(null, "Mi ubicación")
            destinoSeleccionado = null; nombreDestino = ""; mapManager.quitarDestino()
            buscandoOrigen = false; textoBusqueda(""); etBuscar.hint = "Elegir destino"
        }
        fun mensaje(texto: String) {
            panel.removeAllViews()
            panel.addView(TextView(this).apply {
                text = texto
                setTextColor(android.graphics.Color.DKGRAY)
                setPadding(margen, margen, margen, margen)
            })
            panel.visibility = View.VISIBLE
            scroll.visibility = View.VISIBLE
        }
        fun mostrarResultados(resultados: List<SearchResult>) {
            if (resultados.isEmpty()) { mensaje("No se encontraron resultados"); return }
            panel.removeAllViews()
            resultados.forEach { resultado ->
                val fila = layoutInflater.inflate(R.layout.item_search_result, panel, false)
                fila.findViewById<TextView>(R.id.nombreResultado).text = resultado.nombre
                fila.findViewById<TextView>(R.id.direccionResultado).text = resultado.direccion
                fila.setOnClickListener {
                    if (!mapManager.listo) {
                        Toast.makeText(this, "Esperando mapa...", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    cancelarBusqueda()
                    seleccionando = true
                    etBuscar.setText(resultado.nombre)
                    etBuscar.setSelection(etBuscar.text.length)
                    seleccionando = false
                    ocultarPanel()
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                        .hideSoftInputFromWindow(etBuscar.windowToken, 0)
                    etBuscar.clearFocus()
                    if (buscandoOrigen) {
                        asignarOrigen(resultado.posicion, resultado.nombre)
                        mapManager.centrarMapa(resultado.posicion)
                        buscandoOrigen = false
                        etBuscar.hint = "Elegir destino"
                        textoBusqueda(nombreDestino)
                    } else mostrarDestino(resultado.posicion, resultado.nombre)
                }
                panel.addView(fila)
            }
            panel.visibility = View.VISIBLE
            scroll.visibility = View.VISIBLE
        }
        fun ejecutarBusqueda() {
            cancelarBusqueda()
            val texto = etBuscar.text.toString().trim()
            if (texto.length < 3) { ocultarPanel(); return }
            mensaje("Buscando...")
            searchManager.buscar(texto, ::mostrarResultados, ::mensaje)
        }
        etBuscar.doAfterTextChanged {
            limpiar.visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE
            if (!seleccionando) {
                cancelarBusqueda()
                ocultarPanel()
                if ((it?.toString()?.trim()?.length ?: 0) >= 3) {
                    val tarea = Runnable { ejecutarBusqueda() }
                    consultaPendiente = tarea
                    esperaBusqueda.postDelayed(tarea, 500L)
                }
            }
        }
        limpiar.setOnClickListener { etBuscar.text.clear(); cancelarBusqueda(); ocultarPanel() }
        btnBuscar.setOnClickListener { ejecutarBusqueda() }
        etBuscar.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { ejecutarBusqueda(); true } else false
        }

        btnRuta.setOnClickListener {
            if (simulationBusy) return@setOnClickListener

            val origen = origenManual ?: ultimaUbicacion
            val destino = destinoSeleccionado

            if (destino == null) {
                Toast.makeText(
                    this,
                    "Primero selecciona un destino",
                    Toast.LENGTH_SHORT
                ).show()

            } else if (origen == null || (origenManual == null && !locationManager.tieneUbicacionVigente())) {
                Toast.makeText(
                    this,
                    "Esperando ubicación GPS...",
                    Toast.LENGTH_SHORT
                ).show()

            } else {
                calcularRuta(origen, destino)
            }
        }

        // ==========================================
        // BOTONES DE NAVEGACIÓN
        // ==========================================

        btnIniciarNavegacion =
            findViewById(R.id.btnIniciarNavegacion)

        btnFinalizarNavegacion =
            findViewById(R.id.btnFinalizarNavegacion)

        btnIniciarNavegacion.setOnClickListener {
            iniciarNavegacion()
        }

        btnFinalizarNavegacion.setOnClickListener {
            finalizarNavegacion()
        }

    }

    private fun tienePermiso(): Boolean = locationManager.tienePermiso()

    private fun solicitarPermisos() {
        if (tienePermiso()) {
            iniciarGPS()
        } else {
            permisoUbicacion.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun iniciarGPS() = locationManager.iniciar()

    override fun onStart() {
        super.onStart()
        mapManager.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapManager.onResume()
        trafficManager.iniciar()
        if (!simulationBusy) simulation.status { result ->
            result.onSuccess { mostrarEstadoSimulacion(it) }.onFailure {
                findViewById<TextView>(R.id.txtSimulacion).text = "Horario no disponible"
            }
        }

        if (mapManager.listo && tienePermiso()) {
            iniciarGPS()
        }
    }

    override fun onPause() {
        virtualTrip.stop()
        trafficManager.detener()
        cancelarBusqueda()
        findViewById<View>(R.id.scrollSugerencias).visibility = View.GONE
        detenerGPS()
        mapManager.onPause()
        super.onPause()
    }

    override fun onStop() {
        detenerGPS()
        mapManager.onStop()
        super.onStop()
    }

    private fun detenerGPS() = locationManager.detener()

    override fun onSaveInstanceState(outState: Bundle) {
        mapManager.onSaveInstanceState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapManager.onLowMemory()
    }

    override fun onDestroy() {
        virtualTrip.close()
        simulation.close()
        trafficManager.cerrar()
        navigationManager.finalizar()
        detenerGPS()
        mapManager.onDestroy()
        super.onDestroy()
        routeManager.cerrar()

        esperaBusqueda.removeCallbacksAndMessages(null)
        searchManager.cerrar()
    }
}
