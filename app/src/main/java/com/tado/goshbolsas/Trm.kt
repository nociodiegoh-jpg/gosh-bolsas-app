package com.tado.goshbolsas

import android.content.Context
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * TRM (dólar oficial en Colombia) para pasar los BC a pesos. Sale de datos.gov.co, sin enviar ningún dato.
 * Si no hay internet se usa la última que se guardó.
 */
object Trm {
    private const val FUENTE = "https://www.datos.gov.co/resource/32sa-8pi3.json?\$limit=1&\$order=vigenciadesde%20DESC"
    @Volatile var pesos = 3386.60      // TRM del 28-dic-2026: solo se usa mientras llega la primera
        private set
    @Volatile private var trabajando = false
    private fun sp(c: Context) = c.getSharedPreferences("gosh_bolsas", 0)

    /** Carga la guardada y, si tiene más de 6 horas, pide la nueva en segundo plano (si falla, reintenta en 30 min). */
    fun actualizar(c: Context) {
        val app = c.applicationContext
        sp(app).getFloat("trm", 0f).toDouble().takeIf { valida(it) }?.let { pesos = it }
        val ahora = System.currentTimeMillis()
        if (trabajando || ahora - sp(app).getLong("trm_ts", 0) in 0..6 * 3_600_000L || ahora - sp(app).getLong("trm_intento", 0) in 0..30 * 60_000L) return
        trabajando = true
        sp(app).edit().putLong("trm_intento", ahora).apply()
        Thread {
            try {
                val con = (URL(FUENTE).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 15000 }
                val v = try {
                    if (con.responseCode != 200) 0.0
                    else JSONArray(con.inputStream.bufferedReader().use { it.readText() }).getJSONObject(0).getString("valor").toDouble()
                } finally { con.disconnect() }
                if (valida(v)) { pesos = v; sp(app).edit().putFloat("trm", v.toFloat()).putLong("trm_ts", ahora).apply() }
            } catch (_: Throwable) {
            } finally { trabajando = false }
        }.start()
    }

    /** Un valor absurdo (página dañada) nunca reemplaza al bueno. */
    private fun valida(v: Double) = v in 1500.0..10000.0
}
