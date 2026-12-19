package com.tado.goshbolsas

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Panel del administrador: todas las cuentas, cuánto llevan y su registro. */
class AdminActivity : Activity() {
    private lateinit var lista: LinearLayout
    private lateinit var scroll: ScrollView
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Ui.FONDO
        lista = Ui.pantalla(this)
        scroll = ScrollView(this).apply { setBackgroundColor(Ui.FONDO); addView(lista) }
        setContentView(scroll)
        cargar()
    }

    private fun pesos(o: JSONObject, cuando: String) =
        o.optDouble("mon_$cuando", 0.0) * Stats.COP_POR_MONEDA + o.optDouble("bc_$cuando", 0.0) * Stats.COP_POR_BC

    /** Minutos desde la última conexión (o -1 si nunca). */
    private fun minutos(s: String?): Long = try {
        if (s.isNullOrBlank() || s == "null") -1 else (System.currentTimeMillis() - iso.parse(s.replace(' ', 'T').take(19))!!.time) / 60000
    } catch (_: Throwable) { -1 }

    private fun hace(m: Long) = when {
        m < 0 -> "nunca se conectó"; m < 4 -> "trabajando ahora"; m < 60 -> "hace $m min"
        m < 1440 -> "hace ${m / 60} h"; else -> "hace ${m / 1440} días"
    }

    private fun encabezado(titulo: String) {
        lista.removeAllViews()
        lista.addView(Ui.texto(this, titulo, 26f, Ui.TEXTO, true))
    }

    private fun cargar() {
        encabezado("👥 Cuentas")
        lista.addView(Ui.texto(this, "Cargando…", 15f, Ui.SUAVE))
        Thread {
            val r = try { Result.success(Cuenta.adminResumen(this)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread { mostrar(r) }
        }.start()
    }

    private fun mostrar(r: Result<org.json.JSONArray>) {
        val c = this
        encabezado("👥 Cuentas")
        lista.addView(Ui.boton(c, "🔄  Actualizar") { cargar() })
        r.onFailure { lista.addView(Ui.texto(c, "No se pudo cargar: ${it.message}", 15f, Ui.ROJO)); return }
        val arr = r.getOrThrow()
        val cuentas = (0 until arr.length()).map { arr.getJSONObject(it) }.sortedByDescending { pesos(it, "hoy") }
        val enLinea = cuentas.count { minutos(it.optString("ultima_vez")) in 0..3 }

        // Resumen general
        val res = Ui.tarjeta(c, borde = Ui.VERDE)
        res.addView(Ui.titulo(c, "ENTRE TODAS LAS CUENTAS, HOY"))
        res.addView(Ui.texto(c, Ui.cop(cuentas.sumOf { pesos(it, "hoy") }), 38f, Ui.VERDE, true))
        res.addView(Ui.fila(c,
            Ui.cuadro(c, "🟢", "$enLinea de ${cuentas.size}", "trabajando ahora", Ui.VERDE),
            Ui.cuadro(c, "🎁", Ui.num(cuentas.sumOf { it.optDouble("cap_hoy", 0.0) }), "bolsas hoy")))
        res.addView(Ui.fila(c,
            Ui.cuadro(c, "🪙", Ui.num(cuentas.sumOf { it.optDouble("mon_hoy", 0.0) }), "monedas hoy", Ui.AMARILLO),
            Ui.cuadro(c, "💎", Ui.num(cuentas.sumOf { it.optDouble("bc_hoy", 0.0) }, 3), "BC hoy", Ui.AZUL)))
        res.addView(Ui.texto(c, "Desde el inicio: ${Ui.cop(cuentas.sumOf { pesos(it, "tot") })}", 15f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
        lista.addView(res)

        lista.addView(Ui.texto(c, "Toca una cuenta para ver lo que ha hecho.", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 14), 0, 0) })
        for (o in cuentas) {
            val m = minutos(o.optString("ultima_vez"))
            val color = if (m in 0L..3L) Ui.VERDE else if (m in 0L..60L) Ui.AMARILLO else Ui.SUAVE
            val t = Ui.tarjeta(c)
            val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            cab.addView(Ui.punto(c, color))
            cab.addView(Ui.texto(c, o.optString("usuario"), 19f, Ui.TEXTO, true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            cab.addView(Ui.texto(c, hace(m), 13f, color))
            t.addView(cab)
            t.addView(Ui.texto(c, "Hoy: ${Ui.cop(pesos(o, "hoy"))}", 24f, Ui.VERDE, true).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            t.addView(Ui.texto(c, "🪙 ${Ui.num(o.optDouble("mon_hoy", 0.0))} monedas  ·  💎 ${Ui.num(o.optDouble("bc_hoy", 0.0), 3)} BC  ·  🎁 ${o.optLong("cap_hoy")} bolsas", 14f))
            t.addView(Ui.texto(c, "Total: ${Ui.cop(pesos(o, "tot"))} (${o.optLong("cap_tot")} bolsas)", 13f, Ui.SUAVE))
            t.addView(Ui.texto(c, "📱 ${o.optString("dispositivo", "")} · v${o.optString("version", "?")}", 12f, Ui.SUAVE))
            t.setOnClickListener { verEventos(o.optString("usuario")) }
            lista.addView(t)
        }
        scroll.scrollTo(0, 0)
    }

    private fun verEventos(u: String) {
        val c = this
        encabezado("📋 $u")
        lista.addView(Ui.texto(c, "Cargando…", 15f, Ui.SUAVE))
        Thread {
            val r = try { Result.success(Cuenta.adminEventos(c, u)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                encabezado("📋 $u")
                lista.addView(Ui.boton(c, "←  Volver a las cuentas") { cargar() })
                r.onFailure { lista.addView(Ui.texto(c, "No se pudo cargar: ${it.message}", 15f, Ui.ROJO)) }
                r.onSuccess { arr ->
                    val local = SimpleDateFormat("dd/MM h:mm:ss a", Locale("es", "CO"))
                    val capt = Ui.tarjeta(c); capt.addView(Ui.titulo(c, "BOLSAS ATRAPADAS (MÁS RECIENTES PRIMERO)"))
                    val reg = Ui.tarjeta(c); reg.addView(Ui.titulo(c, "LO QUE HIZO LA APP"))
                    val sbReg = StringBuilder(); var n = 0
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val t = try { local.format(iso.parse(o.getString("ts").replace(' ', 'T').take(19))!!) } catch (_: Throwable) { o.optString("ts") }
                        if (o.optString("tipo") == "captura") {
                            val bc = o.optString("moneda") == "bc"
                            val cant = o.optDouble("cantidad", 0.0)
                            val p = cant * (if (bc) Stats.COP_POR_BC else Stats.COP_POR_MONEDA)
                            capt.addView(Ui.texto(c, (if (bc) "💎 ${Ui.num(cant, 3)} BC" else "🪙 ${Ui.num(cant)} monedas") + "  ≈ ${Ui.cop(p)}", 15f, if (bc) Ui.AZUL else Ui.AMARILLO, true))
                            capt.addView(Ui.texto(c, t, 12f, Ui.SUAVE)); n++
                        } else sbReg.append(t).append("  ").append(o.optString("texto")).append('\n')
                    }
                    if (n == 0) capt.addView(Ui.texto(c, "Todavía no hay bolsas en lo último que envió.", 14f, Ui.SUAVE))
                    reg.addView(Ui.texto(c, if (sbReg.isEmpty()) "Sin registro." else sbReg, 11f, Ui.SUAVE).apply { setTextIsSelectable(true) })
                    lista.addView(capt); lista.addView(reg)
                }
                scroll.scrollTo(0, 0)
            }
        }.start()
    }
}
