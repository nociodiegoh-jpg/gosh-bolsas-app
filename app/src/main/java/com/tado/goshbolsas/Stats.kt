package com.tado.goshbolsas

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lleva la cuenta de monedas y BC capturados, y del tiempo que la app estuvo trabajando. */
object Stats {
    private const val NAME = "gosh_stats"
    // Valores que dio TADO: 7.000 monedas = 2.000 COP. Los BC se convierten a monedas en GOSH
    // con la tarifa que muestra "Convertir a monedas" (1 BC ≈ 305,43 monedas el 19-dic-2026).
    const val COP_POR_MONEDA = 2000.0 / 7000.0
    const val MONEDAS_POR_BC = 305.43492682
    const val COP_POR_BC = MONEDAS_POR_BC * COP_POR_MONEDA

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

    data class Resumen(
        val monHoy: Double, val bcHoy: Double, val capHoy: Long, val horasHoy: Double,
        val monTot: Double, val bcTot: Double, val capTot: Long, val horasTot: Double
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
            p.getLong("tot_mon_m", 0) / 1000.0, p.getLong("tot_bc_m", 0) / 1000.0, p.getLong("tot_capturas_v2", 0), p.getLong("tot_ms_v2", 0) / 3_600_000.0
        )
    }

    fun borrar(c: Context) = sp(c).edit().clear().apply()
}
