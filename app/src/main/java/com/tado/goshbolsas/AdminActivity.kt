package com.tado.goshbolsas

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Panel del administrador: todas las cuentas, lo que llevan y su registro. */
class AdminActivity : Activity() {
    private lateinit var lista: LinearLayout
    private val n = NumberFormat.getIntegerInstance(Locale("es", "CO"))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 96, 40, 40) }
        l.addView(TextView(this).apply { text = "Panel de cuentas"; textSize = 24f })
        l.addView(Button(this).apply { text = "Actualizar"; setOnClickListener { cargar() } })
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        l.addView(lista)
        setContentView(ScrollView(this).apply { addView(l) })
        cargar()
    }

    private fun cop(mon: Long, bc: Long) = "$" + n.format(Math.round(mon * Stats.COP_POR_MONEDA + bc * Stats.COP_POR_BC))

    private fun hace(iso: String?): String {
        if (iso.isNullOrBlank() || iso == "null") return "nunca"
        return try {
            val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val t = f.parse(iso.take(19))!!.time
            val m = (System.currentTimeMillis() - t) / 60000
            when { m < 3 -> "ahora (en línea)"; m < 60 -> "hace $m min"; m < 1440 -> "hace ${m / 60} h"; else -> "hace ${m / 1440} días" }
        } catch (_: Throwable) { iso }
    }

    private fun texto(s: String, size: Float = 14f) = TextView(this).apply { text = s; textSize = size; setPadding(0, 8, 0, 8) }

    private fun cargar() {
        lista.removeAllViews(); lista.addView(texto("Cargando…"))
        Thread {
            val r = try { Result.success(Cuenta.adminResumen(this)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                lista.removeAllViews()
                r.onFailure { lista.addView(texto("No se pudo cargar: ${it.message}")) }
                r.onSuccess { arr ->
                    var monT = 0L; var bcT = 0L; var monH = 0L; var bcH = 0L
                    for (i in 0 until arr.length()) { val o = arr.getJSONObject(i)
                        monT += o.optLong("mon_tot"); bcT += o.optLong("bc_tot"); monH += o.optLong("mon_hoy"); bcH += o.optLong("bc_hoy") }
                    lista.addView(texto("${arr.length()} cuentas\nHoy: ${n.format(monH)} monedas · ${n.format(bcH)} BC ≈ ${cop(monH, bcH)}\n" +
                        "Total: ${n.format(monT)} monedas · ${n.format(bcT)} BC ≈ ${cop(monT, bcT)}", 16f).apply {
                        setBackgroundColor(0xFFF1F8F3.toInt()); setPadding(24, 24, 24, 24) })
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i); val u = o.getString("usuario")
                        lista.addView(Button(this).apply {
                            isAllCaps = false; textSize = 14f; gravity = android.view.Gravity.START
                            text = "$u · ${hace(o.optString("ultima_vez"))}\n" +
                                "Hoy: ${n.format(o.optLong("mon_hoy"))} mon · ${n.format(o.optLong("bc_hoy"))} BC (${o.optLong("cap_hoy")} bolsas) ≈ ${cop(o.optLong("mon_hoy"), o.optLong("bc_hoy"))}\n" +
                                "Total: ${n.format(o.optLong("mon_tot"))} mon · ${n.format(o.optLong("bc_tot"))} BC ≈ ${cop(o.optLong("mon_tot"), o.optLong("bc_tot"))}\n" +
                                "v${o.optString("version", "?")} · ${o.optString("dispositivo", "")}"
                            setOnClickListener { verEventos(u) }
                        })
                    }
                }
            }
        }.start()
    }

    private fun verEventos(u: String) {
        lista.removeAllViews(); lista.addView(texto("Registro de $u (cargando…)", 16f))
        Thread {
            val r = try { Result.success(Cuenta.adminEventos(this, u)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                lista.removeAllViews()
                lista.addView(Button(this).apply { text = "← Volver a la lista"; setOnClickListener { cargar() } })
                r.onFailure { lista.addView(texto("No se pudo cargar: ${it.message}")) }
                r.onSuccess { arr ->
                    val local = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
                    val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                    val sb = StringBuilder("Registro de $u (últimos ${arr.length()})\n\n")
                    for (i in 0 until arr.length()) { val o = arr.getJSONObject(i)
                        val t = try { local.format(iso.parse(o.getString("ts").take(19))!!) } catch (_: Throwable) { o.optString("ts") }
                        if (o.optString("tipo") == "captura") sb.append("$t  ★ ${n.format(o.optLong("cantidad"))} ${if (o.optString("moneda") == "bc") "BC" else "monedas"}\n")
                        else sb.append("$t  ${o.optString("texto")}\n")
                    }
                    lista.addView(texto(sb.toString(), 12f).apply { setTextIsSelectable(true) })
                }
            }
        }.start()
    }
}
