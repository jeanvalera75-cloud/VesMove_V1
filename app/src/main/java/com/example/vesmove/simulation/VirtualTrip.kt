package com.example.vesmove.simulation

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import org.json.JSONArray
import org.maplibre.android.geometry.LatLng
import java.net.URL
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import com.example.vesmove.config.ApiConfig

class VirtualTrip {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var generation = 0
    private var closed = false
    fun stop() { generation++; handler.removeCallbacksAndMessages(null) }
    fun close() { closed = true; stop(); worker.shutdownNow() }
    fun plan(o: LatLng, d: LatLng, signals: JSONArray, callback: (Result<JSONObject>) -> Unit) {
        stop(); val token = generation
        fun point(p: LatLng) = JSONObject().put("lat",p.latitude).put("lon",p.longitude)
        val body = JSONObject().put("origen",point(o)).put("destino",point(d)).put("semaforos",signals).toString()
        worker.execute {
            val result = runCatching {
                val c = URL("${ApiConfig.BASE_URL}/simulation/trip").openConnection() as HttpURLConnection
                try {
                    c.requestMethod="POST"; c.doOutput=true; c.connectTimeout=5000; c.readTimeout=30000
                    c.setRequestProperty("Content-Type","application/json")
                    c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    check(c.responseCode==200) { "HTTP ${c.responseCode}: ${c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(300)}" }
                    JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                } finally { c.disconnect() }
            }
            handler.post { if (!closed && token==generation) callback(result) }
        }
    }
    fun points(route: JSONObject): List<LatLng> {
        val a=route.getJSONObject("geometria").getJSONArray("coordinates")
        return (0 until a.length()).map { val p=a.getJSONArray(it); LatLng(p.getDouble(1),p.getDouble(0)) }
    }
    fun play(route: JSONObject, factor: Int, update: (LatLng,String,Boolean,Double)->Unit) {
        stop(); val token=generation; val pts=points(route); if(pts.size<2) return
        val lengths=DoubleArray(pts.size)
        for(i in 1 until pts.size) lengths[i]=lengths[i-1]+pts[i-1].distanceTo(pts[i])
        val total=route.getDouble("tiempo_estimado_s"); val moving=route.getDouble("movimiento_s").coerceAtLeast(.001)
        val events=route.getJSONArray("eventos"); val start=SystemClock.elapsedRealtime()
        val task=object: Runnable { override fun run() {
            if(closed || token!=generation) return
            val t=((SystemClock.elapsedRealtime()-start)/1000.0*factor).coerceAtMost(total)
            var wait=0.0; var crossed=0; var stopped=false; var stops=0; var fractionAtSignal: Double? = null
            for(i in 0 until events.length()) {
                val e=events.getJSONObject(i); val a=e.getDouble("llegada_s"); val w=e.getDouble("espera_s")
                if(t>=a+w) { wait+=w; crossed++; if(w>0) stops++ }
                else if(t>=a) { wait+=t-a; stopped=true; fractionAtSignal=e.getDouble("fraccion"); stops++; break } else break
            }
            val f=(fractionAtSignal ?: ((t-wait)/moving)).coerceIn(0.0,1.0); val target=f*lengths.last()
            val i=(1 until pts.size).firstOrNull { lengths[it]>=target } ?: pts.lastIndex
            val k=((target-lengths[i-1])/(lengths[i]-lengths[i-1]).coerceAtLeast(.001)).coerceIn(0.0,1.0)
            val p=LatLng(pts[i-1].latitude+(pts[i].latitude-pts[i-1].latitude)*k,pts[i-1].longitude+(pts[i].longitude-pts[i-1].longitude)*k)
            val done=t>=total
            val speed=if(stopped||done) 0.0 else route.getDouble("distancia_m")*3.6/moving
            update(p,"%s · %.0f km/h\n%.2f km · %.0f s / %.0f s\nSemáforos %d/%d · Paradas %d · Espera %.0f s".format(if(done) "Finalizado" else if(stopped) "Esperando semáforo" else "Circulando",speed,route.getDouble("distancia_m")*f/1000,t,total,crossed,events.length(),stops,wait),done,t)
            if(!done) handler.postDelayed(this,33)
        }}; handler.post(task)
    }
}
