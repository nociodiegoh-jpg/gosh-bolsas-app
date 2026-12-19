package com.tado.goshbolsas

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lleva la cuenta de monedas y BC capturados, y del tiempo que la app estuvo trabajando. */
object Stats {
    private const val NAME = "gosh_stats"
    // Valores que dio TADO: 7.000 monedas = 2.000 COP; 270 BC = 20.000 COP.
    const val COP_POR_MONEDA = 2000.0 / 7000.0
    const val COP_POR_BC = 20000.0 / 270.0

    private fun hoy() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    private fun sp(c: Context) = c.getSharedPreferences(NAME, 0)

    fun sumar(c: Context, esBC: Boolean, cantidad: Long) {
        val k = if (esBC) "bc" else "mon"
        val d = hoy()
        val p = sp(c)
        p.edit()
            .putLong("tot_$k", p.getLong("tot_$k", 0) + cantidad)
            .putLong("${d}_$k", p.getLong("${d}_$k", 0) + cantidad)
            .putLong("tot_capturas", p.getLong("tot_capturas", 0) + 1)
            .putLong("${d}_capturas", p.getLong("${d}_capturas", 0) + 1)
            .apply()
    }

    /** Suma tiempo activo (solo mientras el modo automático trabaja dentro de GOSH). */
    fun tiempo(c: Context, ms: Long) {
        if (ms <= 0) return
        val d = hoy()
        val p = sp(c)
        p.edit().putLong("tot_ms", p.getLong("tot_ms", 0) + ms).putLong("${d}_ms", p.getLong("${d}_ms", 0) + ms).apply()
    }

    data class Resumen(
        val monHoy: Long, val bcHoy: Long, val capHoy: Long, val horasHoy: Double,
        val monTot: Long, val bcTot: Long, val capTot: Long, val horasTot: Double
    ) {
        val copHoy get() = monHoy * COP_POR_MONEDA + bcHoy * COP_POR_BC
        val copTot get() = monTot * COP_POR_MONEDA + bcTot * COP_POR_BC
        /** Pesos por hora activa (usa todo el historial; si no hay, el de hoy). */
        val copPorHora get() = if (horasTot > 0.05) copTot / horasTot else 0.0
    }

    fun resumen(c: Context): Resumen {
        val p = sp(c); val d = hoy()
        return Resumen(
            p.getLong("${d}_mon", 0), p.getLong("${d}_bc", 0), p.getLong("${d}_capturas", 0), p.getLong("${d}_ms", 0) / 3_600_000.0,
            p.getLong("tot_mon", 0), p.getLong("tot_bc", 0), p.getLong("tot_capturas", 0), p.getLong("tot_ms", 0) / 3_600_000.0
        )
    }

    fun borrar(c: Context) = sp(c).edit().clear().apply()
}
