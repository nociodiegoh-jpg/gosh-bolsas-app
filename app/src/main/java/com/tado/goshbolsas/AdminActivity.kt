package com.tado.goshbolsas

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Panel del administrador, en 5 pestañas:
 *  🏠 Hoy        lo que van ganando hoy, cuánto se puede ganar y la gráfica de hoy.
 *  📅 Calendario elegir un día del último mes y ver todo de ese día; y el resumen de cada mes.
 *  👥 Cuentas    cada celular, cuánto lleva y lo que ha hecho.
 *  💵 Retiro     pone en 0 el conteo de hoy sin borrar nada (el calendario guarda el día completo).
 *  ⚙️ Modo       medio o completo, para todos los celulares a la vez.
 */
class AdminActivity : Activity() {
    private lateinit var lista: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var pestanas: LinearLayout
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val bogota: TimeZone = TimeZone.getTimeZone("America/Bogota")
    private val ymd = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = bogota }

    private enum class Tab(val icono: String, val nombre: String) { HOY("🏠", "Hoy"), CAL("📅", "Calendario"), CUENTAS("👥", "Cuentas"), RETIRO("💵", "Retiro"), MODO("⚙️", "Modo") }
    private var tab = Tab.HOY
    private var viendoEventos = false

    // Las pestañas Hoy y Cuentas se refrescan solas cada 30 s.
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private val refresco = object : Runnable {
        override fun run() {
            if (!viendoEventos && (tab == Tab.HOY || tab == Tab.CUENTAS)) abrir(tab, silencioso = true)
            h.postDelayed(this, 30_000)
        }
    }
    override fun onResume() { super.onResume(); h.postDelayed(refresco, 30_000) }
    override fun onPause() { h.removeCallbacks(refresco); super.onPause() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Ui.FONDO
        Trm.actualizar(this)
        val c = this
        val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FONDO) }
        val cab = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 16), Ui.dp(c, 34), Ui.dp(c, 16), Ui.dp(c, 4)) }
        cab.addView(Ui.texto(c, "👑 Panel del jefe", 24f, Ui.TEXTO, true))
        cab.addView(Ui.texto(c, "Todo lo que hacen tus celulares, explicado fácil.\n💵 Los pesos ya tienen descontado el 10 % del retiro.", 13f, Ui.SUAVE))
        raiz.addView(cab)
        pestanas = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 4)) }
        raiz.addView(pestanas)
        lista = Ui.pantalla(c).apply { setPadding(Ui.dp(c, 16), Ui.dp(c, 4), Ui.dp(c, 16), Ui.dp(c, 32)) }
        scroll = ScrollView(c).apply { setBackgroundColor(Ui.FONDO); addView(lista) }
        raiz.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        abrir(Tab.HOY)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (viendoEventos) abrir(Tab.CUENTAS) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun pintarPestanas() {
        val c = this
        pestanas.removeAllViews()
        Tab.values().forEach { t ->
            val sel = t == tab
            pestanas.addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = Ui.fondoRedondo(if (sel) Ui.VERDE else 0xFF1B2128.toInt(), Ui.dp(c, 14).toFloat())
                setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 8))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = Ui.dp(c, 2); marginEnd = Ui.dp(c, 2) }
                addView(Ui.texto(c, t.icono, 20f).apply { gravity = Gravity.CENTER })
                addView(Ui.texto(c, t.nombre, 10.5f, if (sel) 0xFF052E16.toInt() else Ui.SUAVE, true).apply { gravity = Gravity.CENTER; maxLines = 1 })
                setOnClickListener { abrir(t) }
            })
        }
    }

    private fun abrir(t: Tab, silencioso: Boolean = false) {
        tab = t; viendoEventos = false
        pintarPestanas()
        when (t) {
            Tab.HOY, Tab.CUENTAS -> cargarResumen(silencioso)
            Tab.CAL -> cargarCalendario()
            Tab.RETIRO -> cargarRetiro()
            Tab.MODO -> cargarModo()
        }
    }

    private fun limpiar() = lista.removeAllViews()
    private fun cargando() { limpiar(); lista.addView(Ui.texto(this, "Cargando…", 15f, Ui.SUAVE).apply { setPadding(0, Ui.dp(this@AdminActivity, 16), 0, 0) }) }
    private fun error(t: Throwable) {
        val c = this
        lista.addView(Ui.tarjeta(c, borde = Ui.ROJO).apply {
            addView(Ui.texto(c, "😕 No se pudo cargar", 17f, Ui.ROJO, true))
            val lento = t.message?.contains("timeout", ignoreCase = true) == true
            addView(Ui.texto(c, (if (lento) "El servidor se demoró mucho en contestar. Tus datos están guardados." else "Revisa el internet.") +
                " Vuelve a tocar la pestaña.\n(${t.message})", 13f, Ui.SUAVE))
        })
    }

    /** Recuadro de ayuda: un "¿qué es esto?" corto, en palabras sencillas. */
    private fun ayuda(s: String) {
        val c = this
        lista.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.fondoRedondo(0xFF15202B.toInt(), Ui.dp(c, 14).toFloat())
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 10) }
            addView(Ui.texto(c, "💡", 18f).apply { setPadding(0, 0, Ui.dp(c, 10), 0) })
            addView(Ui.texto(c, s, 13f, 0xFFB9D7F0.toInt()).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        })
    }

    // ======================= Datos de las cuentas =======================

    private fun pesos(o: JSONObject, cuando: String) =
        pesosMonBc(o.optDouble("mon_$cuando", 0.0), o.optDouble("bc_$cuando", 0.0))

    /** ÚNICO lugar del panel donde se pasa a pesos y se descuenta el 10 % del retiro (así nunca se descuenta dos veces). */
    private fun pesosMonBc(mon: Double, bc: Double) = (mon * Stats.COP_POR_MONEDA + bc * Stats.COP_POR_BC) * Stats.NETO_RETIRO

    /** Pesos por hora que gana una cuenta mientras trabaja (últimas 3 h; si no, lo de hoy; si no, todo). */
    private fun porHora(o: JSONObject): Double {
        val h3 = o.optDouble("h_3h", 0.0); val hh = o.optDouble("h_hoy", 0.0); val ht = o.optDouble("h_tot", 0.0)
        return when {
            h3 >= 0.5 -> pesos(o, "3h") / h3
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

    private fun cargarResumen(silencioso: Boolean) {
        val quien = tab
        if (!silencioso) cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminResumen(this)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                if (isFinishing || tab != quien || viendoEventos) return@runOnUiThread
                // Si falla una actualización automática, se deja lo que ya se veía; en 30 s se intenta otra vez.
                if (silencioso && r.isFailure) return@runOnUiThread
                val y = scroll.scrollY
                limpiar()
                r.onFailure { error(it) }
                r.onSuccess { arr ->
                    val cuentas = (0 until arr.length()).map { arr.getJSONObject(it) }.sortedByDescending { pesos(it, "hoy") }
                    if (quien == Tab.HOY) pintarHoy(cuentas) else pintarCuentas(cuentas)
                }
                scroll.post { scroll.scrollTo(0, if (silencioso) y else 0) }
            }
        }.start()
    }

    // ======================= 🏠 HOY =======================

    private fun pintarHoy(cuentas: List<JSONObject>) {
        val c = this
        val enLinea = cuentas.count { minutos(it.optString("ultima_vez")) in 0..3 }

        val retiro = horaRetiro(cuentas)
        val desde = if (retiro == null) "hoy" else "desde el retiro"
        val res = Ui.tarjeta(c, borde = Ui.VERDE)
        res.addView(Ui.titulo(c, if (retiro == null) "💰 LO QUE VAN GANANDO HOY (TODOS JUNTOS)" else "💰 LO QUE VAN DESDE EL RETIRO DE LAS ${retiro.uppercase()}"))
        res.addView(Ui.texto(c, Ui.cop(cuentas.sumOf { pesos(it, "hoy") }), 40f, Ui.VERDE, true))
        res.addView(Ui.fila(c,
            Ui.cuadro(c, "🟢", "$enLinea de ${cuentas.size}", "celulares trabajando ahora", Ui.VERDE),
            Ui.cuadro(c, "🎁", Ui.num(cuentas.sumOf { it.optDouble("cap_hoy", 0.0) }), "bolsas $desde")))
        res.addView(Ui.fila(c,
            Ui.cuadro(c, "🪙", Ui.num(cuentas.sumOf { it.optDouble("mon_hoy", 0.0) }), "monedas $desde", Ui.AMARILLO),
            Ui.cuadro(c, "💎", Ui.num(cuentas.sumOf { it.optDouble("bc_hoy", 0.0) }, 3), "BC $desde", Ui.AZUL)))
        if (retiro != null) res.addView(Ui.renglon(c, "📅", "Todo el día de hoy", Ui.cop(cuentas.sumOf { pesos(it, "dia") }), Ui.VERDE))
        res.addView(Ui.texto(c, "Desde el primer día: ${Ui.cop(cuentas.sumOf { pesos(it, "tot") })}", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
        lista.addView(res)
        ayuda("Todos los pesos de este panel ya tienen descontado el 10 % que cobran al retirar: es más o menos lo que te llega. 7.000 monedas = \$2.000 y 1 BC = ${Ui.cop(Stats.COP_POR_BC)} antes del descuento (0,0311 dólares, con el dólar a ${Ui.cop(Trm.pesos)}).")

        // Estimación: tiene en cuenta cuánto tiempo trabaja cada una de verdad.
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
            est.addView(Ui.texto(c, "Cuando los celulares lleven un rato trabajando, aquí sale cuánto ganan al día, la semana, el mes y el año.", 15f, Ui.SUAVE))
        } else {
            if (trabajando.isNotEmpty()) {
                est.addView(Ui.texto(c, "Ahora mismo ${trabajando.size} ${if (trabajando.size == 1) "celular está" else "celulares están"} trabajando y entre todos ganan", 15f))
                est.addView(Ui.texto(c, "${Ui.cop(ritmoAhora)} por hora", 30f, Ui.AMARILLO, true))
            }
            if (alDia > 0) {
                est.addView(Ui.texto(c, "Cada celular gana unos ${Ui.cop(porHoraTrab)} por cada hora que trabaja, y trabaja unas ${Ui.num(horasDia, 1)} h al día. Si siguen así, entre todos:", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
                est.addView(Ui.renglon(c, "☀️", "Al día", Ui.cop(alDia), Ui.VERDE))
                est.addView(Ui.renglon(c, "🗓️", "A la semana", Ui.cop(alDia * 7), Ui.VERDE))
                est.addView(Ui.renglon(c, "📅", "Al mes", Ui.cop(alDia * 30), Ui.VERDE))
                est.addView(Ui.renglon(c, "🏆", "Al año", Ui.cop(alDia * 365), Ui.VERDE))
            }
            if (ritmoTodas > 0) {
                est.addView(Ui.texto(c, "Y si los ${cuentas.size} celulares trabajaran las 24 horas sin parar:", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
                est.addView(Ui.renglon(c, "☀️", "Al día", Ui.cop(ritmoTodas * 24)))
                est.addView(Ui.renglon(c, "📅", "Al mes", Ui.cop(ritmoTodas * 24 * 30)))
                est.addView(Ui.renglon(c, "🏆", "Al año", Ui.cop(ritmoTodas * 24 * 365)))
            }
            est.addView(Ui.texto(c, "Se calcula con lo que ganó cada celular y las horas que de verdad trabajó en los últimos 7 días.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
        }
        lista.addView(est)

        // Gráfica de hoy
        val caja = Ui.tarjeta(c, borde = Ui.AZUL)
        lista.addView(caja)
        cargarDia(caja, hoy(), conCuentas = false)
        lista.addView(Ui.boton(c, "📅  Ver otros días en el Calendario", Ui.AZUL, 0xFF06202E.toInt()) { abrir(Tab.CAL) })
        lista.addView(Ui.texto(c, "Esta pestaña se actualiza sola cada 30 segundos.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
    }

    /** Hora del último retiro de hoy ("2:45 p. m."), o null si hoy no hubo. */
    private fun horaRetiro(cuentas: List<JSONObject>): String? =
        cuentas.firstOrNull()?.let { if (it.isNull("retiro")) null else hora(it.optString("retiro")) }

    private val horaCorta = SimpleDateFormat("h:mm a", Locale("es", "CO")).apply { timeZone = bogota }
    private fun hora(s: String): String? = try { horaCorta.format(iso.parse(s.replace(' ', 'T').take(19))!!) } catch (_: Throwable) { null }

    // ======================= 💵 RETIRO =======================

    private fun cargarRetiro(aviso: String? = null) {
        cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminDia(this, hoy())) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread { if (!isFinishing && tab == Tab.RETIRO) pintarRetiro(r, aviso) }
        }.start()
    }

    private fun pintarRetiro(r: Result<JSONObject>, aviso: String?) {
        val c = this
        limpiar()
        if (aviso != null) lista.addView(Ui.tarjeta(c, 0xFF0F2A1C.toInt(), Ui.VERDE).apply { addView(Ui.texto(c, aviso, 15f, Ui.VERDE, true)) })
        r.onFailure { error(it); return }
        val dia = r.getOrThrow()
        val horas = dia.optJSONArray("horas") ?: JSONArray()
        val total = (0 until horas.length()).sumOf { i -> horas.getJSONObject(i).let { pesosMonBc(it.optDouble("mon", 0.0), it.optDouble("bc", 0.0)) } }
        val tramos = dia.optJSONArray("tramos") ?: JSONArray()
        val ultimo = if (tramos.length() > 0) tramos.getJSONObject(tramos.length() - 1) else null
        val van = ultimo?.let { pesosMonBc(it.optDouble("mon", 0.0), it.optDouble("bc", 0.0)) } ?: total

        val t = Ui.tarjeta(c, borde = Ui.VERDE)
        t.addView(Ui.titulo(c, if (ultimo == null) "💵 LO QUE VAN HOY" else "💵 LO QUE VAN DESDE EL ÚLTIMO RETIRO (${hora(ultimo.optString("desde"))?.uppercase() ?: ""})"))
        t.addView(Ui.texto(c, Ui.cop(van), 40f, Ui.VERDE, true))
        t.addView(Ui.boton(c, "💵  Hacer retiro (empezar de 0)", Ui.VERDE, 0xFF052E16.toInt()) { confirmarRetiro(van) })
        lista.addView(t)
        ayuda("Al hacer un retiro, el conteo de HOY vuelve a 0 y sigue contando desde ahí. No se borra nada: en el Calendario queda el total del día, lo de antes y lo de después. Esto solo cambia las cuentas de este panel, no mueve monedas en GOSH.")
        if (ultimo != null) lista.addView(Ui.tarjeta(c, borde = Ui.AZUL).apply {
            addView(Ui.titulo(c, "📅 HOY COMPLETO"))
            addView(Ui.texto(c, Ui.cop(total), 28f, Ui.VERDE, true))
            pintarTramos(this, tramos, true)
        })
    }

    private fun confirmarRetiro(van: Double) {
        android.app.AlertDialog.Builder(this)
            .setTitle("¿Hacer el retiro?")
            .setMessage("El conteo de hoy va en ${Ui.cop(van)} y vuelve a empezar de 0.\n\nLo que ya se hizo queda guardado en el Calendario.")
            .setPositiveButton("Sí, empezar de 0") { _, _ -> hacerRetiro() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun hacerRetiro() {
        cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminRetiro(this)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (r.isSuccess) diaCache.clear()
                if (tab != Tab.RETIRO) return@runOnUiThread
                r.onSuccess { cargarRetiro("✅ Listo: el conteo de hoy empezó de 0. Lo de antes quedó guardado en el Calendario.") }
                // Si se cortó el internet, puede que sí haya quedado: se manda a mirar antes de repetir.
                r.onFailure { limpiar(); error(it); lista.addView(Ui.boton(this, "Ver si quedó hecho") { cargarRetiro() }) }
            }
        }.start()
    }

    /** Lo de antes, entre y después de los retiros de un día. */
    private fun pintarTramos(caja: LinearLayout, tramos: JSONArray, esHoy: Boolean) {
        val c = this
        val n = tramos.length()
        for (i in 0 until n) {
            val o = tramos.getJSONObject(i)
            val v = pesosMonBc(o.optDouble("mon", 0.0), o.optDouble("bc", 0.0))
            val a = hora(o.optString("desde")) ?: ""; val b = hora(o.optString("hasta")) ?: ""
            val nombre = when (i) {
                0 -> "Antes del retiro de las $b"
                n - 1 -> "Después del retiro de las $a" + if (esHoy) " (va corriendo)" else ""
                else -> "Entre las $a y las $b"
            }
            caja.addView(Ui.renglon(c, if (i == n - 1) "🟢" else "💵", nombre, Ui.cop(v), if (i == n - 1) Ui.VERDE else Ui.AMARILLO))
            caja.addView(Ui.texto(c, "🎁 ${o.optInt("cap")} bolsas · 🪙 ${Ui.num(o.optDouble("mon", 0.0))} monedas · 💎 ${Ui.num(o.optDouble("bc", 0.0), 3)} BC", 12f, Ui.SUAVE).apply { setPadding(Ui.dp(c, 14), Ui.dp(c, 4), 0, 0) })
        }
    }

    // ======================= 👥 CUENTAS =======================

    private fun pintarCuentas(cuentas: List<JSONObject>) {
        val c = this
        val retiro = horaRetiro(cuentas)
        lista.addView(Ui.texto(c, "${cuentas.size} cuentas", 20f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
        ayuda("🟢 verde = trabajando ahora · 🟡 amarillo = se conectó hace menos de 1 hora · ⚪ gris = apagado. Toca una cuenta para ver sus bolsas y lo que hizo.")
        for (o in cuentas) {
            val m = minutos(o.optString("ultima_vez"))
            val color = if (m in 0L..3L) Ui.VERDE else if (m in 0L..60L) Ui.AMARILLO else Ui.SUAVE
            val t = Ui.tarjeta(c, borde = if (m in 0L..3L) 0xFF1F5135.toInt() else null)
            val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            cab.addView(Ui.punto(c, color))
            cab.addView(Ui.texto(c, o.optString("usuario"), 19f, Ui.TEXTO, true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            cab.addView(Ui.texto(c, hace(m), 13f, color))
            t.addView(cab)
            t.addView(Ui.texto(c, "${if (retiro == null) "Hoy" else "Desde el retiro"}: ${Ui.cop(pesos(o, "hoy"))}", 24f, Ui.VERDE, true).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            val ph = porHora(o)
            if (ph > 0) t.addView(Ui.texto(c, "⚡ gana unos ${Ui.cop(ph)} por hora trabajando", 13f, Ui.AMARILLO))
            t.addView(Ui.texto(c, "🪙 ${Ui.num(o.optDouble("mon_hoy", 0.0))} monedas  ·  💎 ${Ui.num(o.optDouble("bc_hoy", 0.0), 3)} BC  ·  🎁 ${o.optLong("cap_hoy")} bolsas", 14f))
            if (retiro != null) t.addView(Ui.texto(c, "Todo el día de hoy: ${Ui.cop(pesos(o, "dia"))} (${o.optLong("cap_dia")} bolsas)", 13f, Ui.VERDE))
            t.addView(Ui.texto(c, "Desde el inicio: ${Ui.cop(pesos(o, "tot"))} (${o.optLong("cap_tot")} bolsas)", 13f, Ui.SUAVE))
            t.addView(Ui.texto(c, "📱 ${o.optString("dispositivo", "")} · versión ${o.optString("version", "?")}", 12f, Ui.SUAVE))
            t.addView(Ui.texto(c, "Ver detalle  ›", 13f, Ui.AZUL, true).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            t.setOnClickListener { verEventos(o.optString("usuario")) }
            lista.addView(t)
        }
    }

    private fun verEventos(u: String) {
        val c = this
        viendoEventos = true
        cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminEventos(c, u)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                if (isFinishing || !viendoEventos) return@runOnUiThread
                limpiar()
                lista.addView(Ui.boton(c, "←  Volver a las cuentas") { abrir(Tab.CUENTAS) })
                lista.addView(Ui.texto(c, "📋 $u", 22f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
                r.onFailure { error(it) }
                r.onSuccess { arr ->
                    val local = SimpleDateFormat("dd/MM h:mm:ss a", Locale("es", "CO")).apply { timeZone = bogota }
                    val capt = Ui.tarjeta(c); capt.addView(Ui.titulo(c, "🎁 BOLSAS ATRAPADAS (LAS MÁS NUEVAS ARRIBA)"))
                    val reg = Ui.tarjeta(c); reg.addView(Ui.titulo(c, "🔧 LO QUE HIZO LA APP (PARA REVISAR ERRORES)"))
                    val sbReg = StringBuilder(); var n = 0
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val t = try { local.format(iso.parse(o.getString("ts").replace(' ', 'T').take(19))!!) } catch (_: Throwable) { o.optString("ts") }
                        if (o.optString("tipo") == "captura") {
                            val bc = o.optString("moneda") == "bc"
                            val cant = o.optDouble("cantidad", 0.0)
                            val p = if (bc) pesosMonBc(0.0, cant) else pesosMonBc(cant, 0.0)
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

    // ======================= ⚙️ MODO =======================

    private fun cargarModo() {
        cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminModo(this, null)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread { if (!isFinishing && tab == Tab.MODO) pintarModo(r) }
        }.start()
    }

    private fun pintarModo(r: Result<JSONObject>, aviso: String? = null) {
        val c = this
        limpiar()
        r.onFailure { error(it); return }
        val actual = r.getOrThrow().optString("modo", "medio")
        lista.addView(Ui.texto(c, "¿Cómo buscan las bolsas tus celulares?", 20f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
        ayuda("Lo que elijas aquí se aplica a TODOS los celulares a la vez. Cada celular lo recibe en menos de 2 minutos y sigue trabajando normal, sin apagarse.")
        if (aviso != null) lista.addView(Ui.tarjeta(c, 0xFF0F2A1C.toInt(), Ui.VERDE).apply { addView(Ui.texto(c, aviso, 15f, Ui.VERDE, true)) })

        fun opcion(modo: String, icono: String, nombre: String, que: String, cuando: String) {
            val sel = modo == actual
            val t = Ui.tarjeta(c, if (sel) 0xFF0F2A1C.toInt() else Ui.TARJETA, if (sel) Ui.VERDE else 0xFF2B3440.toInt())
            val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            cab.addView(Ui.texto(c, icono, 30f).apply { setPadding(0, 0, Ui.dp(c, 10), 0) })
            cab.addView(Ui.texto(c, nombre, 21f, Ui.TEXTO, true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            if (sel) cab.addView(TextView(c).apply {
                text = "✓ ACTIVO"; textSize = 12f; setTextColor(0xFF052E16.toInt()); typeface = Typeface.DEFAULT_BOLD
                background = Ui.fondoRedondo(Ui.VERDE, Ui.dp(c, 10).toFloat())
                setPadding(Ui.dp(c, 10), Ui.dp(c, 4), Ui.dp(c, 10), Ui.dp(c, 4))
            })
            t.addView(cab)
            t.addView(Ui.texto(c, que, 15f).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
            t.addView(Ui.texto(c, cuando, 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            if (!sel) t.addView(Ui.boton(c, "Poner a todos en $nombre", Ui.VERDE, 0xFF052E16.toInt()) { cambiarModo(modo, nombre) })
            lista.addView(t)
        }
        opcion("medio", "⚡", "Modo medio",
            "Revisa solo los primeros 40 lives de la lista, bajando con calma, y vuelve arriba a recargar.",
            "👍 Bueno para: cuando hay muchos lives. Las bolsas nuevas casi siempre salen arriba, así que da vueltas más rápido y llega antes.")
        opcion("completo", "🌊", "Modo completo",
            "Baja por TODA la lista hasta el final. Cuando ya no baja más, sube hasta arriba y vuelve a empezar.",
            "👍 Bueno para: la madrugada o cuando hay pocos lives, para no dejar ninguna bolsa escondida abajo. Cada vuelta tarda más.")
        val m = minutos(r.getOrThrow().optString("cambiado"))
        if (m >= 0) lista.addView(Ui.texto(c, "Último cambio: ${if (m < 4) "hace un momento" else hace(m)}.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
        tarjetaCoordinacion()
    }

    // ---------- 🤝 Celulares en equipo (prender / apagar) ----------
    private fun tarjetaCoordinacion() {
        val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lista.addView(caja)
        pedirEquipo(caja, null)
    }

    private fun pedirEquipo(caja: LinearLayout, activar: Boolean?) {
        caja.removeAllViews()
        caja.addView(Ui.texto(this, "Consultando celulares en equipo…", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(this@AdminActivity, 14), 0, 0) })
        Thread {
            val r = try { Result.success(Cuenta.adminEquipo(this, activar)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread { if (!isFinishing && caja.parent != null) pintarEquipo(caja, r) }
        }.start()
    }

    private fun pintarEquipo(caja: LinearLayout, r: Result<JSONObject>) {
        val c = this
        caja.removeAllViews()
        val j = r.getOrNull()
        val on = j?.optBoolean("activo") == true
        val t = Ui.tarjeta(c, if (on) 0xFF0F2A1C.toInt() else Ui.TARJETA, if (on) Ui.VERDE else 0xFF2B3440.toInt())
        t.addView(Ui.texto(c, "🤝 Celulares en equipo: ${if (j == null) "no disponible" else if (on) "PRENDIDO" else "APAGADO"}", 19f, if (on) Ui.VERDE else Ui.TEXTO, true))
        t.addView(Ui.texto(c, "Cada celular les avisa a los demás dónde hay bolsa y cuánto falta. Los que están libres van a la que más deja, y si hay varias a la vez se reparten.", 15f).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        if (j == null) {
            t.addView(Ui.texto(c, "No se pudo consultar: ${r.exceptionOrNull()?.message ?: "sin conexión"}. Los celulares siguen trabajando como siempre.", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            t.addView(Ui.boton(c, "Volver a intentar", Ui.VERDE, 0xFF052E16.toInt()) { pedirEquipo(caja, null) })
        } else {
            if (on) {
                val ajuste = when (j.optInt("nivel")) {
                    0 -> "no está llamando a nadie, porque llamar rendía menos que buscar solo. En un rato vuelve a probar"
                    1 -> "llama hasta 2 celulares a cada bolsa"
                    2 -> "llama hasta 4 celulares a cada bolsa"
                    else -> "llama a todos los que estén libres"
                }
                t.addView(Ui.texto(c, "Ajuste automático: ahora $ajuste.", 14f).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
                t.addView(Ui.texto(c, "Últimas 24 horas: ${j.optInt("llamadas")} llamadas y ${j.optInt("ganadas")} bolsas ganadas por esas llamadas.", 14f).apply { setPadding(0, Ui.dp(c, 4), 0, 0) })
            } else t.addView(Ui.texto(c, "Apagado, cada celular busca por su cuenta, como siempre.", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            t.addView(Ui.boton(c, if (on) "Apagar" else "Prender en todos", if (on) 0xFF374151.toInt() else Ui.VERDE, if (on) Ui.TEXTO else 0xFF052E16.toInt()) { pedirEquipo(caja, !on) })
            t.addView(Ui.texto(c, "El cambio llega a todos en unos 2 minutos.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        }
        caja.addView(t)
    }

    private fun cambiarModo(modo: String, nombre: String) {
        cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminModo(this, modo)) } catch (t: Throwable) { Result.failure(t) }
            if (r.isSuccess) Prefs.setModo(this, modo)   // este celular también, al instante
            runOnUiThread { if (!isFinishing && tab == Tab.MODO) pintarModo(r, if (r.isSuccess) "✅ Listo: todos los celulares pasan a $nombre en menos de 2 minutos." else null) }
        }.start()
    }

    // ======================= 📅 CALENDARIO =======================

    private var cal: JSONObject? = null
    private var mesVisto: Calendar? = null
    private var diaVisto: String? = null

    private fun hoy() = ymd.format(java.util.Date())

    private fun cargarCalendario() {
        cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminCalendario(this)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                if (isFinishing || tab != Tab.CAL) return@runOnUiThread
                r.onFailure { limpiar(); error(it) }
                r.onSuccess { cal = it; if (mesVisto == null) mesVisto = inicioMes(it.optString("hoy", hoy())); pintarCalendario() }
            }
        }.start()
    }

    private fun inicioMes(dia: String): Calendar = Calendar.getInstance(bogota).apply {
        time = ymd.parse(dia)!!; set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private val meses = listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")

    /** $12.300 → "12,3 mil"; $1.250.000 → "1,25 M" (para que quepa en la casilla). */
    private fun corto(v: Double) = when {
        v >= 1_000_000 -> Ui.num(v / 1_000_000, 2) + " M"
        v >= 1000 -> Ui.num(v / 1000, 1) + " mil"
        v > 0 -> Ui.num(v)
        else -> ""
    }

    private fun pintarCalendario() {
        val c = this
        val datos = cal ?: return
        val mes = mesVisto ?: return
        limpiar()
        val dias = HashMap<String, JSONObject>()
        datos.optJSONArray("dias")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { dias[it.optString("dia")] = it } }
        val hoyS = datos.optString("hoy", hoy())
        val limiteS = ymd.format(Calendar.getInstance(bogota).apply { time = ymd.parse(hoyS)!!; add(Calendar.DAY_OF_MONTH, -31) }.time)
        val maxDia = dias.values.maxOfOrNull { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) } ?: 0.0

        ayuda("Toca un día para ver cuánto se hizo, la gráfica por hora, la conclusión y lo que hizo cada celular. Entre más verde la casilla, más se ganó. El detalle se guarda 1 mes; los meses anteriores quedan como resumen más abajo. El 💵 marca los días con retiro.")

        val t = Ui.tarjeta(c, borde = Ui.AZUL)
        // Mes con flechas (solo entre el mes de hace 31 días y el mes actual)
        val nav = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val clave = ymd.format(mes.time).take(7)
        val puedeAtras = clave > limiteS.take(7); val puedeAdelante = clave < hoyS.take(7)
        fun flecha(s: String, activa: Boolean, f: () -> Unit) = Ui.texto(c, s, 28f, if (activa) Ui.TEXTO else 0xFF3A4350.toInt(), true).apply {
            setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 4)); if (activa) setOnClickListener { f() }
        }
        nav.addView(flecha("‹", puedeAtras) { mes.add(Calendar.MONTH, -1); pintarCalendario() })
        nav.addView(Ui.texto(c, "${meses[mes.get(Calendar.MONTH)]} ${mes.get(Calendar.YEAR)}", 20f, Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        nav.addView(flecha("›", puedeAdelante) { mes.add(Calendar.MONTH, 1); pintarCalendario() })
        t.addView(nav)

        // Encabezado de días
        val sem = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 4)) }
        listOf("L", "M", "M", "J", "V", "S", "D").forEach { sem.addView(Ui.texto(c, it, 12f, Ui.SUAVE, true).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }) }
        t.addView(sem)

        // Casillas
        val desplaza = (mes.get(Calendar.DAY_OF_WEEK) + 5) % 7    // lunes = 0
        val total = mes.getActualMaximum(Calendar.DAY_OF_MONTH)
        var fila = LinearLayout(c)
        var celdas = 0
        fun nuevaFila() { fila = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }; t.addView(fila); celdas = 0 }
        fun vacia() { fila.addView(View(c).apply { layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 54), 1f) }); celdas++ }
        nuevaFila()
        repeat(desplaza) { vacia() }
        for (d in 1..total) {
            if (celdas == 7) nuevaFila()
            val ds = clave + "-" + (if (d < 10) "0$d" else "$d")
            val o = dias[ds]
            val v = o?.let { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) } ?: 0.0
            val futuro = ds > hoyS
            val viejo = ds < limiteS
            val sel = ds == diaVisto
            val esHoy = ds == hoyS
            val nivel = if (maxDia > 0) (v / maxDia).coerceIn(0.0, 1.0) else 0.0
            val fondo = when {
                sel -> Ui.AMARILLO
                v > 0 -> mezcla(0xFF1E3A2A.toInt(), Ui.VERDE, 0.2 + nivel * 0.8)
                futuro || viejo -> 0xFF14191E.toInt()
                else -> 0xFF222A33.toInt()
            }
            val colorTxt = if (sel) 0xFF2A2000.toInt() else if (futuro || viejo) 0xFF3A4350.toInt() else Ui.TEXTO
            val celda = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = Ui.fondoRedondo(fondo, Ui.dp(c, 10).toFloat(), if (esHoy && !sel) Ui.AZUL else null, c)
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 54), 1f).apply { setMargins(Ui.dp(c, 2), Ui.dp(c, 2), Ui.dp(c, 2), Ui.dp(c, 2)) }
                addView(Ui.texto(c, if ((o?.optInt("ret") ?: 0) > 0) "$d 💵" else "$d", if ((o?.optInt("ret") ?: 0) > 0) 12f else 15f, colorTxt, true).apply { gravity = Gravity.CENTER })
                if (v > 0) addView(Ui.texto(c, corto(v), 9f, if (sel) 0xFF2A2000.toInt() else 0xFFE6FFE9.toInt()).apply { gravity = Gravity.CENTER; maxLines = 1 })
                if (!futuro && !viejo) setOnClickListener { diaVisto = ds; pintarCalendario() }
            }
            fila.addView(celda); celdas++
        }
        while (celdas < 7) vacia()
        val delMes = dias.filterKeys { it.startsWith(clave) }.values
        val totMes = delMes.sumOf { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) }
        if (totMes > 0) t.addView(Ui.texto(c, "En este mes (días guardados): ${Ui.cop(totMes)}", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        lista.addView(t)

        // Detalle del día elegido
        val ds = diaVisto
        if (ds == null) {
            lista.addView(Ui.tarjeta(c).apply { addView(Ui.texto(c, "👆 Toca un día del calendario para ver todo lo de ese día.", 15f, Ui.SUAVE)) })
        } else {
            val caja = Ui.tarjeta(c, borde = Ui.AMARILLO)
            lista.addView(caja)
            cargarDia(caja, ds, conCuentas = true)
        }

        pintarMeses(datos)
    }

    private fun mezcla(a: Int, b: Int, t: Double): Int {
        fun ch(x: Int, s: Int) = (x shr s) and 0xFF
        fun m(s: Int) = (ch(a, s) + (ch(b, s) - ch(a, s)) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
    }

    /** Resumen de cada mes (los viejos quedan solo así) y cuánto daría el año. */
    private fun pintarMeses(datos: JSONObject) {
        val c = this
        val arr = datos.optJSONArray("meses") ?: JSONArray()
        val ms = (0 until arr.length()).map { arr.getJSONObject(it) }
        val t = Ui.tarjeta(c, borde = Ui.NARANJA)
        t.addView(Ui.titulo(c, "🗂️ RESUMEN POR MES (ÚLTIMO AÑO)"))
        if (ms.isEmpty()) { t.addView(Ui.texto(c, "Todavía no hay meses guardados.", 14f, Ui.SUAVE)); lista.addView(t); return }
        val valores = ms.map { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) }
        val max = valores.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val hoyS = datos.optString("hoy", hoy())
        val actual = hoyS.take(7)
        ms.forEachIndexed { i, o ->
            val k = o.optString("mes")
            val nombre = meses[((k.takeLast(2).toIntOrNull() ?: 1) - 1).coerceIn(0, 11)] + " " + k.take(4)
            val v = valores[i]
            val fila = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(c, 10), 0, 0) }
            val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            cab.addView(Ui.texto(c, nombre + if (k == actual) " (va corriendo)" else "", 14f, Ui.TEXTO, true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            cab.addView(Ui.texto(c, Ui.cop(v), 15f, Ui.VERDE, true))
            fila.addView(cab)
            fila.addView(LinearLayout(c).apply {
                background = Ui.fondoRedondo(0xFF252C35.toInt(), Ui.dp(c, 6).toFloat())
                layoutParams = LinearLayout.LayoutParams(-1, Ui.dp(c, 10)).apply { topMargin = Ui.dp(c, 4) }
                weightSum = 1f
                addView(View(c).apply {
                    background = Ui.fondoRedondo(Ui.NARANJA, Ui.dp(c, 6).toFloat())
                    layoutParams = LinearLayout.LayoutParams(0, -1, (v / max).toFloat().coerceIn(0.02f, 1f))
                })
            })
            fila.addView(Ui.texto(c, "🎁 ${Ui.num(o.optDouble("cap"))} bolsas · ⏱️ ${Ui.num(o.optDouble("horas"))} h de celular trabajando", 12f, Ui.SUAVE))
            t.addView(fila)
        }
        t.addView(Ui.renglon(c, "🧾", "Suma del último año", Ui.cop(valores.sum()), Ui.VERDE).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(c, 14) })
        // Proyección del año: promedio de los meses ya terminados (si no hay, el mes actual llevado a 30 días).
        val completos = ms.indices.filter { ms[it].optString("mes") != actual }
        val porMes = if (completos.isNotEmpty()) completos.sumOf { valores[it] } / completos.size
            else {
                val diaDelMes = (hoyS.takeLast(2).toIntOrNull() ?: 1).coerceAtLeast(1)
                (valores.lastOrNull() ?: 0.0) / diaDelMes * 30
            }
        if (porMes > 0) {
            t.addView(Ui.renglon(c, "📅", "Un mes normal", Ui.cop(porMes), Ui.AMARILLO))
            t.addView(Ui.renglon(c, "🏆", "El año, a este ritmo", Ui.cop(porMes * 12), Ui.AMARILLO))
            t.addView(Ui.texto(c, if (completos.isNotEmpty()) "Sale del promedio de los meses ya terminados." else "Todavía no hay un mes completo: se calcula con lo que va de este mes.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        }
        lista.addView(t)
    }

    // ======================= Un día: gráfica, conclusión y cada celular =======================

    private val diaCache = HashMap<String, Pair<Long, JSONObject>>()

    private fun cargarDia(caja: LinearLayout, fecha: String, conCuentas: Boolean) {
        val esHoy = fecha == hoy()
        val cache = diaCache[fecha]
        // Hoy se pide de nuevo cada 2 min como mucho; los otros días ya no cambian.
        if (cache != null && (!esHoy || System.currentTimeMillis() - cache.first < 120_000)) { pintarDia(caja, fecha, cache.second, conCuentas); return }
        caja.removeAllViews(); caja.addView(Ui.titulo(this, "📊 " + tituloDia(fecha))); caja.addView(Ui.texto(this, "Cargando…", 14f, Ui.SUAVE))
        Thread {
            val r = try { Result.success(Cuenta.adminDia(this, fecha)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                if (isFinishing || caja.parent == null) return@runOnUiThread
                r.onSuccess { diaCache[fecha] = System.currentTimeMillis() to it; pintarDia(caja, fecha, it, conCuentas) }
                r.onFailure { caja.removeAllViews(); caja.addView(Ui.titulo(this, "📊 " + tituloDia(fecha))); caja.addView(Ui.texto(this, "No se pudo cargar: ${it.message}", 14f, Ui.ROJO)) }
            }
        }.start()
    }

    private val diasSemana = listOf("domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado")
    private fun tituloDia(fecha: String): String {
        val ayer = ymd.format(java.util.Date(System.currentTimeMillis() - 86_400_000))
        val cl = Calendar.getInstance(bogota).apply { time = ymd.parse(fecha)!! }
        val nombre = "${diasSemana[cl.get(Calendar.DAY_OF_WEEK) - 1]} ${cl.get(Calendar.DAY_OF_MONTH)} de ${meses[cl.get(Calendar.MONTH)].lowercase()}"
        return when (fecha) { hoy() -> "HOY · $nombre"; ayer -> "AYER · $nombre"; else -> nombre }.uppercase()
    }

    private data class Hora(val h: Int, val cop: Double, val mon: Double, val bc: Double, val cap: Int, val perd: Int, val horas: Double, val cuentas: Int)

    private fun pintarDia(caja: LinearLayout, fecha: String, o: JSONObject, conCuentas: Boolean) {
        val c = this
        val esHoy = fecha == hoy()
        val arr = o.optJSONArray("horas")
        val hs = (0 until 24).map { i ->
            val j = arr?.optJSONObject(i) ?: JSONObject()
            val mon = j.optDouble("mon", 0.0); val bc = j.optDouble("bc", 0.0)
            Hora(i, pesosMonBc(mon, bc), mon, bc, j.optInt("cap"), j.optInt("perd"), j.optDouble("horas", 0.0), j.optInt("cuentas"))
        }
        caja.removeAllViews()
        caja.addView(Ui.titulo(c, "📊 " + tituloDia(fecha)))
        val total = hs.sumOf { it.cop }
        if (total <= 0) {
            caja.addView(Ui.texto(c, if (esHoy) "Todavía no hay ganancias hoy." else "Ese día no se registraron ganancias.", 15f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
            return
        }
        caja.addView(Ui.texto(c, Ui.cop(total), 34f, Ui.VERDE, true))
        val tramos = o.optJSONArray("tramos") ?: JSONArray()
        if (tramos.length() > 1) {
            caja.addView(Ui.texto(c, "Total de todo el día. Hubo ${if (tramos.length() == 2) "1 retiro" else "${tramos.length() - 1} retiros"}:", 13f, Ui.SUAVE))
            pintarTramos(caja, tramos, esHoy)
        }
        caja.addView(Ui.fila(c,
            Ui.cuadro(c, "🎁", Ui.num(hs.sumOf { it.cap }.toDouble()), "bolsas"),
            Ui.cuadro(c, "🪙", Ui.num(hs.sumOf { it.mon }), "monedas", Ui.AMARILLO),
            Ui.cuadro(c, "💎", Ui.num(hs.sumOf { it.bc }, 2), "BC", Ui.AZUL)))

        caja.addView(Ui.texto(c, "Cada barra es una hora del día: entre más alta, más se ganó. La verde es la mejor hora.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
        val det = Ui.texto(c, "", 13f, Ui.TEXTO)
        fun detalle(i: Int): String { val x = hs[i]
            return "${BarrasHoras.rango(i)}:  ${Ui.cop(x.cop)}  ·  🎁 ${x.cap} bolsas" + (if (x.perd > 0) " (${x.perd} se escaparon)" else "") +
                "\n🪙 ${Ui.num(x.mon)} monedas · 💎 ${Ui.num(x.bc, 3)} BC · ${x.cuentas} ${if (x.cuentas == 1) "celular" else "celulares"}, ${Ui.num(x.horas, 1)} h trabajadas" }
        val g = BarrasHoras(c, hs.map { it.cop }.toDoubleArray()) { detalle(it) }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 8) }
            alElegir = { det.text = it }
        }
        caja.addView(g)
        val pico = hs.maxByOrNull { it.cop }!!
        det.text = detalle(pico.h)
        caja.addView(det.apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        caja.addView(Ui.texto(c, "👆 Toca una barra para ver esa hora.", 11f, Ui.SUAVE))
        caja.addView(Ui.espacio(c, 12))
        caja.addView(Ui.titulo(c, "🧠 CONCLUSIÓN DEL DÍA"))
        caja.addView(Ui.texto(c, conclusion(hs, esHoy), 14f).apply { setPadding(0, Ui.dp(c, 4), 0, 0) })

        if (conCuentas) {
            val cs = o.optJSONArray("cuentas") ?: JSONArray()
            val lst = (0 until cs.length()).map { cs.getJSONObject(it) }
                .sortedByDescending { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) }
            caja.addView(Ui.espacio(c, 14))
            caja.addView(Ui.titulo(c, "👥 CADA CELULAR ESE DÍA"))
            if (lst.isEmpty()) caja.addView(Ui.texto(c, "Sin datos por celular.", 13f, Ui.SUAVE))
            lst.forEachIndexed { i, x ->
                val v = pesosMonBc(x.optDouble("mon"), x.optDouble("bc"))
                val hrs = x.optDouble("horas")
                val medalla = when (i) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "📱" }
                val f = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Ui.fondoRedondo(0xFF252C35.toInt(), Ui.dp(c, 14).toFloat())
                    setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 8) }
                }
                val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                cab.addView(Ui.texto(c, "$medalla ${x.optString("usuario")}", 16f, Ui.TEXTO, true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
                cab.addView(Ui.texto(c, Ui.cop(v), 18f, Ui.VERDE, true))
                f.addView(cab)
                val intentos = x.optInt("cap") + x.optInt("perd")
                f.addView(Ui.texto(c, "🎁 ${x.optInt("cap")} bolsas · ⏱️ ${Ui.num(hrs, 1)} h" +
                    (if (hrs >= 0.25) " · ${Ui.cop(v / hrs)}/hora" else "") +
                    (if (intentos > 0) " · 🎯 ${Math.round(x.optInt("cap") * 100.0 / intentos)} %" else ""), 12f, Ui.SUAVE))
                caja.addView(f)
            }
            if (lst.isNotEmpty()) caja.addView(Ui.texto(c, "🎯 = de cada 100 bolsas que intentó, cuántas atrapó.", 11f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        }
    }

    private fun conclusion(hs: List<Hora>, esHoy: Boolean): String {
        val sb = StringBuilder()
        val total = hs.sumOf { it.cop }; val cap = hs.sumOf { it.cap }; val perd = hs.sumOf { it.perd }
        val horasTrab = hs.sumOf { it.horas }
        val pico = hs.maxByOrNull { it.cop }!!
        sb.append("${if (esHoy) "Hoy van" else "Ese día se ganaron"} ${Ui.cop(total)} con $cap bolsas entre todos los celulares")
        if (horasTrab > 0) sb.append(", en ${Ui.num(horasTrab, 1)} horas de trabajo sumando todos (${Ui.cop(total / horasTrab)} por cada hora de celular)")
        sb.append(".\n\n⭐ La mejor hora fue ${BarrasHoras.rango(pico.h)}: ${Ui.cop(pico.cop)} (${Math.round(pico.cop * 100 / total)} % del día) con ${pico.cap} bolsas.")
        // Mejor bloque de 3 horas seguidas.
        val bloques = (0..21).map { i -> i to hs.subList(i, i + 3).sumOf { it.cop } }
        val mejor = bloques.maxByOrNull { it.second }!!
        if (hs.count { it.cop > 0 } >= 4) sb.append("\n🔥 Las mejores 3 horas seguidas: de ${BarrasHoras.hora12(mejor.first)} a ${BarrasHoras.hora12((mejor.first + 3) % 24)} (${Ui.cop(mejor.second)}).")
        // Rendimiento por hora trabajada: la hora más rentable puede no ser la de más ganancia si había más celulares.
        val conTiempo = hs.filter { it.horas >= 0.5 }
        val rentable = conTiempo.maxByOrNull { it.cop / it.horas }
        if (rentable != null && rentable.h != pico.h)
            sb.append("\n⚡ La hora que más dejó por celular fue ${BarrasHoras.rango(rentable.h)}: ${Ui.cop(rentable.cop / rentable.horas)} por hora.")
        val flojas = conTiempo.filter { it.cop < (total / horasTrab.coerceAtLeast(0.1)) * it.horas * 0.4 }
        if (flojas.isNotEmpty()) sb.append("\n🐢 Horas flojas (se trabajó pero cayó poco): ${flojas.joinToString(", ") { BarrasHoras.hora12(it.h) }}.")
        val sinTrabajo = hs.filter { it.horas < 0.1 }.size
        if (sinTrabajo in 1..23 && !esHoy) sb.append("\n💤 Hubo $sinTrabajo horas sin ningún celular trabajando.")
        if (cap + perd > 0) {
            val ef = Math.round(cap * 100.0 / (cap + perd))
            sb.append("\n🎯 Puntería: de cada 100 bolsas se atraparon $ef ($cap atrapadas, $perd se las ganó otro primero).")
        }
        sb.append("\n\n👉 ")
        sb.append(when {
            hs.count { it.cop > 0 } < 3 -> "Todavía hay pocos datos; deja los celulares trabajando más horas para ver bien las horas buenas."
            else -> "Lo que más conviene: tener todos los celulares prendidos de ${BarrasHoras.hora12(mejor.first)} a ${BarrasHoras.hora12((mejor.first + 3) % 24)}, que es cuando más bolsas caen" +
                (if (flojas.isNotEmpty()) ", y si hay que cargar o descansar los celulares, hacerlo en las horas flojas." else ".")
        })
        if (esHoy) sb.append("\n\n(El día aún no termina: la gráfica se completa a medianoche.)")
        return sb.toString()
    }
}
