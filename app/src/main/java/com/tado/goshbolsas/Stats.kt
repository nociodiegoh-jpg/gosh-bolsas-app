package com.tado.goshbolsas

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lleva la cuenta de monedas y BC capturados, y del tiempo que la app estuvo trabajando. */
object Stats {
    private const val NAME = "gosh_stats"
    // Valores que dio TADO: 7.000 monedas = 2.000 COP y 1 BC = 0,0311 dólares (a pesos con la TRM del día).
    const val COP_POR_MONEDA = 2000.0 / 7000.0
    const val USD_POR_BC = 0.0311
    val COP_POR_BC get() = USD_POR_BC * Trm.pesos
    /** Lo que queda después de lo que cobran al retirar (TADO: 10 %). Solo lo usa el panel del administrador. */
    const val NETO_RETIRO = 0.90

    private fun hoy() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    private fun sp(c: Context) = c.getSharedPreferences(NAME, 0)

    /** Número al estilo colombiano: 1.756 · 0,261 (hasta 3 decimales). */
    fun fmt(v: Double): String = Ui.num(v, 3)

    // Las cantidades se guardan en milésimas (los BC llegan con 3 decimales). Claves nuevas "_m":
    // las de versiones anteriores contaban mal los BC y quedan sin usar.
    fun sumar(c: Context, esBC: Boolean, cantidad: Double) {
        val k = if (esBC) "bc_m" else "mon_m"
        val mil = Math.round(cantidad * 1000)
        val d = hoy()
        val p = sp(c)
        p.edit()
            .putLong("tot_$k", p.getLong("tot_$k", 0) + mil)
            .putLong("${d}_$k", p.getLong("${d}_$k", 0) + mil)
            .putLong("tot_capturas_v2", p.getLong("tot_capturas_v2", 0) + 1)
            .putLong("${d}_capturas_v2", p.getLong("${d}_capturas_v2", 0) + 1)
            .apply()
    }

    /** Suma tiempo activo (solo mientras el modo automático trabaja dentro de GOSH). */
    fun tiempo(c: Context, ms: Long) {
        if (ms <= 0) return
        val d = hoy()
        val p = sp(c)
        p.edit().putLong("tot_ms_v2", p.getLong("tot_ms_v2", 0) + ms).putLong("${d}_ms", p.getLong("${d}_ms", 0) + ms).apply()
    }

    /** Bolsa perdida (otro la reclamó primero). Sirve para ver la efectividad. */
    fun perdida(c: Context) {
        val d = hoy(); val p = sp(c)
        p.edit().putLong("${d}_perdidas", p.getLong("${d}_perdidas", 0) + 1).putLong("tot_perdidas", p.getLong("tot_perdidas", 0) + 1).apply()
    }

    /**
     * Proyección que SÍ tiene en cuenta el tiempo: con los últimos 7 días calcula cuánto gana por hora
     * trabajando y cuántas horas trabaja de verdad al día (en promedio). Así "al día / semana / mes / año"
     * es lo que pasaría si sigue trabajando las mismas horas que viene trabajando, no 24 h.
     */
    data class Proyeccion(val copPorHora: Double, val horasPorDia: Double, val dias: Double, val horas: Double) {
        val dia get() = copPorHora * horasPorDia
        val semana get() = dia * 7
        val mes get() = dia * 30
        val anio get() = dia * 365
    }

    fun proyeccion(c: Context): Proyeccion {
        val p = sp(c)
        val f = SimpleDateFormat("yyyyMMdd", Locale.US)
        val cal = java.util.Calendar.getInstance()
        var cop = 0.0; var ms = 0L; var primero = -1
        for (i in 0 until 7) {
            val d = f.format(cal.time)
            val m = p.getLong("${d}_ms", 0)
            if (m > 0) {
                ms += m; primero = i
                cop += p.getLong("${d}_mon_m", 0) / 1000.0 * COP_POR_MONEDA + p.getLong("${d}_bc_m", 0) / 1000.0 * COP_POR_BC
            }
            cal.add(java.util.Calendar.DAY_OF_MONTH, -1)
        }
        if (ms <= 0) return Proyeccion(0.0, 0.0, 0.0, 0.0)
        // Días transcurridos desde el primer día con actividad (hoy cuenta solo lo que va del día).
        val ahora = java.util.Calendar.getInstance()
        val hoyFrac = (ahora.get(java.util.Calendar.HOUR_OF_DAY) * 60 + ahora.get(java.util.Calendar.MINUTE)) / 1440.0
        val dias = maxOf(1.0, primero + hoyFrac)
        val horas = ms / 3_600_000.0
        return Proyeccion(cop / horas, minOf(24.0, horas / dias), dias, horas)
    }

    data class Resumen(
        val monHoy: Double, val bcHoy: Double, val capHoy: Long, val horasHoy: Double,
        val monTot: Double, val bcTot: Double, val capTot: Long, val horasTot: Double,
        val perdidasHoy: Long = 0
    ) {
        val copHoy get() = monHoy * COP_POR_MONEDA + bcHoy * COP_POR_BC
        val copTot get() = monTot * COP_POR_MONEDA + bcTot * COP_POR_BC
        /** Pesos por hora activa (usa todo el historial; si no hay, el de hoy). */
        val copPorHora get() = if (horasTot > 0.05) copTot / horasTot else 0.0
    }

    fun resumen(c: Context): Resumen {
        val p = sp(c); val d = hoy()
        return Resumen(
            p.getLong("${d}_mon_m", 0) / 1000.0, p.getLong("${d}_bc_m", 0) / 1000.0, p.getLong("${d}_capturas_v2", 0), p.getLong("${d}_ms", 0) / 3_600_000.0,
            p.getLong("tot_mon_m", 0) / 1000.0, p.getLong("tot_bc_m", 0) / 1000.0, p.getLong("tot_capturas_v2", 0), p.getLong("tot_ms_v2", 0) / 3_600_000.0,
            p.getLong("${d}_perdidas", 0)
        )
    }

    fun borrar(c: Context) = sp(c).edit().clear().apply()
}
