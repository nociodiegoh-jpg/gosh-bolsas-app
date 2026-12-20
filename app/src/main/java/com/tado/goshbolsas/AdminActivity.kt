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

    // Se refresca solo cada 30 s mientras se ve la lista de cuentas.
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var enLista = true
    private val refresco = object : Runnable { override fun run() { if (enLista) cargar(silencioso = true); h.postDelayed(this, 30_000) } }
    override fun onResume() { super.onResume(); h.postDelayed(refresco, 30_000) }
    override fun onPause() { h.removeCallbacks(refresco); super.onPause() }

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

    private fun pesos3h(o: JSONObject) = o.optDouble("mon_3h", 0.0) * Stats.COP_POR_MONEDA + o.optDouble("bc_3h", 0.0) * Stats.COP_POR_BC

    /** Pesos por hora que gana una cuenta mientras trabaja (últimas 3 h; si no, lo de hoy; si no, todo). */
    private fun porHora(o: JSONObject): Double {
        val h3 = o.optDouble("h_3h", 0.0); val hh = o.optDouble("h_hoy", 0.0); val ht = o.optDouble("h_tot", 0.0)
        return when {
            h3 >= 0.5 -> pesos3h(o) / h3
            hh >= 0.5 -> pesos(o, "hoy") / hh
            ht >= 0.5 -> pesos(o, "tot") / ht
            else -> 0.0
        }
    }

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

    private fun cargar(silencioso: Boolean = false) {
        enLista = true
        if (!silencioso) { encabezado("👥 Cuentas"); lista.addView(Ui.texto(this, "Cargando…", 15f, Ui.SUAVE)) }
        Thread {
            val r = try { Result.success(Cuenta.adminResumen(this)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread { if (enLista && !isFinishing) mostrar(r, silencioso) }
        }.start()
    }

    private fun mostrar(r: Result<org.json.JSONArray>, silencioso: Boolean = false) {
        val y = scroll.scrollY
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

        // Estimación entre todas las cuentas: tiene en cuenta cuánto tiempo trabaja cada una de verdad.
        val trabajando = cuentas.filter { minutos(it.optString("ultima_vez")) in 0L..10L }
        val ritmoAhora = trabajando.sumOf { porHora(it) }
        val ritmoTodas = cuentas.sumOf { porHora(it) }
        val con7 = cuentas.filter { it.optDouble("h_7d", 0.0) >= 0.25 }
        val alDia = con7.sumOf { pesos(it, "7d") / it.optDouble("dias_7d", 1.0).coerceAtLeast(1.0) }
        val horasDia = if (con7.isEmpty()) 0.0 else con7.sumOf { it.optDouble("h_7d", 0.0) / it.optDouble("dias_7d", 1.0).coerceAtLeast(1.0) } / con7.size
        val porHoraTrab = con7.sumOf { pesos(it, "7d") } / con7.sumOf { it.optDouble("h_7d", 0.0) }.coerceAtLeast(0.01)
        val est = Ui.tarjeta(c, borde = Ui.AMARILLO)
        est.addView(Ui.titulo(c, "📈 ¿CUÁNTO SE PUEDE GANAR?"))
        if (ritmoTodas <= 0.0 && alDia <= 0.0) {
            est.addView(Ui.texto(c, "Cuando las cuentas lleven un rato trabajando, aquí sale cuánto ganan al día, la semana, el mes y el año.", 15f, Ui.SUAVE))
        } else {
            if (trabajando.isNotEmpty()) {
                est.addView(Ui.texto(c, "Ahora mismo ${trabajando.size} ${if (trabajando.size == 1) "cuenta está" else "cuentas están"} trabajando y entre todas ganan", 15f))
                est.addView(Ui.texto(c, "${Ui.cop(ritmoAhora)} por hora", 30f, Ui.AMARILLO, true))
            }
            if (alDia > 0) {
                est.addView(Ui.texto(c, "Cada cuenta gana unos ${Ui.cop(porHoraTrab)} por hora trabajada y trabaja en promedio ${Ui.num(horasDia, 1)} h al día. Con ese tiempo, entre todas:", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
                est.addView(Ui.renglon(c, "☀️", "Al día", Ui.cop(alDia), Ui.VERDE))
                est.addView(Ui.renglon(c, "🗓️", "A la semana", Ui.cop(alDia * 7), Ui.VERDE))
                est.addView(Ui.renglon(c, "📅", "Al mes", Ui.cop(alDia * 30), Ui.VERDE))
                est.addView(Ui.renglon(c, "🏆", "Al año", Ui.cop(alDia * 365), Ui.VERDE))
            }
            if (ritmoTodas > 0) {
                est.addView(Ui.texto(c, "Si las ${cuentas.size} cuentas trabajaran 24 horas:", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
                est.addView(Ui.renglon(c, "☀️", "Al día", Ui.cop(ritmoTodas * 24)))
                est.addView(Ui.renglon(c, "🗓️", "A la semana", Ui.cop(ritmoTodas * 24 * 7)))
                est.addView(Ui.renglon(c, "📅", "Al mes", Ui.cop(ritmoTodas * 24 * 30)))
                est.addView(Ui.renglon(c, "🏆", "Al año", Ui.cop(ritmoTodas * 24 * 365)))
            }
            est.addView(Ui.texto(c, "Se calcula con lo que ganó cada cuenta y las horas que trabajó en los últimos 7 días. Es un aproximado.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
        }
        lista.addView(est)

        // Gráfico por hora del día + conclusión
        horasCaja = Ui.tarjeta(c, borde = Ui.AZUL)
        lista.addView(horasCaja)
        cargarHoras(diaElegido)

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
            val ph = porHora(o)
            if (ph > 0) t.addView(Ui.texto(c, "⚡ gana unos ${Ui.cop(ph)} por hora trabajando", 13f, Ui.AMARILLO))
            t.addView(Ui.texto(c, "🪙 ${Ui.num(o.optDouble("mon_hoy", 0.0))} monedas  ·  💎 ${Ui.num(o.optDouble("bc_hoy", 0.0), 3)} BC  ·  🎁 ${o.optLong("cap_hoy")} bolsas", 14f))
            t.addView(Ui.texto(c, "Total: ${Ui.cop(pesos(o, "tot"))} (${o.optLong("cap_tot")} bolsas)", 13f, Ui.SUAVE))
            t.addView(Ui.texto(c, "📱 ${o.optString("dispositivo", "")} · v${o.optString("version", "?")}", 12f, Ui.SUAVE))
            t.setOnClickListener { verEventos(o.optString("usuario")) }
            lista.addView(t)
        }
        lista.addView(Ui.texto(c, "Se actualiza solo cada 30 segundos.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
        scroll.post { scroll.scrollTo(0, if (silencioso) y else 0) }
    }

    // ---------- Gráfico por hora ----------
    private var horasCaja: LinearLayout? = null
    private var diaElegido = 0          // 0 = hoy, 1 = ayer
    private var horasCache: Pair<Int, JSONObject>? = null
    private var horasCacheAt = 0L

    private fun cargarHoras(dias: Int) {
        diaElegido = dias
        val caja = horasCaja ?: return
        val cache = horasCache
        // Hoy se pide de nuevo cada 2 min como mucho; ayer no cambia.
        if (cache != null && cache.first == dias && (dias > 0 || System.currentTimeMillis() - horasCacheAt < 120_000)) { pintarHoras(caja, dias, cache.second); return }
        caja.removeAllViews(); caja.addView(Ui.titulo(this, "📊 HORA POR HORA")); caja.addView(Ui.texto(this, "Cargando…", 14f, Ui.SUAVE))
        Thread {
            val r = try { Result.success(Cuenta.adminPorHora(this, dias)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                if (isFinishing || horasCaja !== caja) return@runOnUiThread
                r.onSuccess { horasCache = dias to it; horasCacheAt = System.currentTimeMillis(); pintarHoras(caja, dias, it) }
                r.onFailure { caja.removeAllViews(); caja.addView(Ui.titulo(this, "📊 HORA POR HORA")); caja.addView(Ui.texto(this, "No se pudo cargar: ${it.message}", 14f, Ui.ROJO)) }
            }
        }.start()
    }

    private data class Hora(val h: Int, val cop: Double, val mon: Double, val bc: Double, val cap: Int, val perd: Int, val horas: Double, val cuentas: Int)

    private fun pintarHoras(caja: LinearLayout, dias: Int, o: JSONObject) {
        val c = this
        val arr = o.optJSONArray("horas")
        val hs = (0 until 24).map { i ->
            val j = arr?.optJSONObject(i) ?: JSONObject()
            val mon = j.optDouble("mon", 0.0); val bc = j.optDouble("bc", 0.0)
            Hora(i, mon * Stats.COP_POR_MONEDA + bc * Stats.COP_POR_BC, mon, bc, j.optInt("cap"), j.optInt("perd"), j.optDouble("horas", 0.0), j.optInt("cuentas"))
        }
        caja.removeAllViews()
        caja.addView(Ui.titulo(c, "📊 HORA POR HORA · " + (if (dias == 0) "HOY" else "AYER")))
        caja.addView(Ui.fila(c,
            Ui.boton(c, "Hoy", if (dias == 0) Ui.AZUL else 0xFF2B3440.toInt(), if (dias == 0) 0xFF06202E.toInt() else Ui.TEXTO) { cargarHoras(0) }
                .apply { layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 42), 1f).apply { marginEnd = Ui.dp(c, 6) } },
            Ui.boton(c, "Ayer (día completo)", if (dias == 1) Ui.AZUL else 0xFF2B3440.toInt(), if (dias == 1) 0xFF06202E.toInt() else Ui.TEXTO) { cargarHoras(1) }
                .apply { layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 42), 1f) }))
        val total = hs.sumOf { it.cop }
        if (total <= 0) {
            caja.addView(Ui.texto(c, "Todavía no hay ganancias registradas en este día.", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
            return
        }
        val det = Ui.texto(c, "", 13f, Ui.TEXTO)
        fun detalle(i: Int): String { val x = hs[i]
            return "${BarrasHoras.rango(i)}:  ${Ui.cop(x.cop)}  ·  🎁 ${x.cap} bolsas" + (if (x.perd > 0) " (${x.perd} perdidas)" else "") +
                "\n🪙 ${Ui.num(x.mon)} monedas · 💎 ${Ui.num(x.bc, 3)} BC · ${x.cuentas} ${if (x.cuentas == 1) "cuenta" else "cuentas"}, ${Ui.num(x.horas, 1)} h trabajadas" }
        val g = BarrasHoras(c, hs.map { it.cop }.toDoubleArray()) { detalle(it) }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 12) }
            alElegir = { det.text = it }
        }
        caja.addView(g)
        val pico = hs.maxByOrNull { it.cop }!!
        det.text = detalle(pico.h)
        caja.addView(det.apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        caja.addView(Ui.texto(c, "Toca una barra para ver esa hora.", 11f, Ui.SUAVE))
        caja.addView(Ui.espacio(c, 10))
        caja.addView(Ui.titulo(c, "🧠 CONCLUSIÓN DEL DÍA"))
        caja.addView(Ui.texto(c, conclusion(hs, dias == 0), 14f).apply { setPadding(0, Ui.dp(c, 4), 0, 0) })
    }

    private fun conclusion(hs: List<Hora>, esHoy: Boolean): String {
        val sb = StringBuilder()
        val total = hs.sumOf { it.cop }; val cap = hs.sumOf { it.cap }; val perd = hs.sumOf { it.perd }
        val horasTrab = hs.sumOf { it.horas }
        val pico = hs.maxByOrNull { it.cop }!!
        sb.append("${if (esHoy) "Hoy van" else "Ayer se ganaron"} ${Ui.cop(total)} con $cap bolsas entre todas las cuentas")
        if (horasTrab > 0) sb.append(", en ${Ui.num(horasTrab, 1)} horas de trabajo sumando todas (${Ui.cop(total / horasTrab)} por hora trabajada)")
        sb.append(".\n\n⭐ La hora pico fue ${BarrasHoras.rango(pico.h)}: ${Ui.cop(pico.cop)} (${Math.round(pico.cop * 100 / total)} % del día) con ${pico.cap} bolsas.")
        // Mejor bloque de 3 horas seguidas.
        val bloques = (0..21).map { i -> i to hs.subList(i, i + 3).sumOf { it.cop } }
        val mejor = bloques.maxByOrNull { it.second }!!
        if (hs.count { it.cop > 0 } >= 4) sb.append("\n🔥 Las mejores 3 horas seguidas: de ${BarrasHoras.hora12(mejor.first)} a ${BarrasHoras.hora12((mejor.first + 3) % 24)} (${Ui.cop(mejor.second)}).")
        // Rendimiento por hora trabajada: la hora más rentable puede no ser la de más ganancia si había más cuentas.
        val conTiempo = hs.filter { it.horas >= 0.5 }
        val rentable = conTiempo.maxByOrNull { it.cop / it.horas }
        if (rentable != null && rentable.h != pico.h)
            sb.append("\n⚡ La hora más rentable por cuenta fue ${BarrasHoras.rango(rentable.h)}: ${Ui.cop(rentable.cop / rentable.horas)} por hora trabajada.")
        val flojas = conTiempo.filter { it.cop < (total / horasTrab.coerceAtLeast(0.1)) * it.horas * 0.4 }
        if (flojas.isNotEmpty()) sb.append("\n🐢 Horas flojas (se trabajó pero cayó poco): ${flojas.joinToString(", ") { BarrasHoras.hora12(it.h) }}.")
        val sinTrabajo = hs.filter { it.horas < 0.1 }.size
        if (sinTrabajo in 1..23 && !esHoy) sb.append("\n💤 Hubo $sinTrabajo horas sin ninguna cuenta trabajando.")
        if (cap + perd > 0) {
            val ef = Math.round(cap * 100.0 / (cap + perd))
            sb.append("\n🎯 Efectividad: $ef % ($cap atrapadas, $perd se las ganó otro primero).")
        }
        sb.append("\n\n👉 ")
        sb.append(when {
            hs.count { it.cop > 0 } < 3 -> "Todavía hay pocos datos; deja las cuentas trabajando más horas para ver bien las horas buenas."
            else -> "Lo que más conviene: tener todas las cuentas prendidas de ${BarrasHoras.hora12(mejor.first)} a ${BarrasHoras.hora12((mejor.first + 3) % 24)}, que es cuando más bolsas caen" +
                (if (flojas.isNotEmpty()) ", y si hay que cargar o descansar los celulares, hacerlo en las horas flojas." else ".")
        })
        if (esHoy) sb.append("\n\n(El día aún no termina: el gráfico se completa a medianoche. Toca \"Ayer\" para ver un día completo.)")
        return sb.toString()
    }

    private fun verEventos(u: String) {
        val c = this
        enLista = false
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
