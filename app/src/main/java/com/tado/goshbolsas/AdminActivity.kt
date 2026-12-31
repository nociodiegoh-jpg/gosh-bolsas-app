package com.tado.goshbolsas

import android.app.Activity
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
 *  Hoy        lo que van ganando hoy, cuánto se puede ganar y la gráfica de hoy.
 *  Calendario elegir un día del último mes y ver todo de ese día; y el resumen de cada mes.
 *  Cuentas    cada celular, cuánto lleva y lo que ha hecho.
 *  Retiro     pone en 0 el conteo de hoy sin borrar nada (el calendario guarda el día completo).
 *  Modo       medio o completo, para todos los celulares a la vez.
 */
class AdminActivity : Activity() {
    private lateinit var lista: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var pestanas: LinearLayout
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val bogota: TimeZone = TimeZone.getTimeZone("America/Bogota")
    private val ymd = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = bogota }

    private enum class Tab(val icono: Icono, val nombre: String) {
        HOY(Icono.HOY, "Hoy"), CAL(Icono.CALENDARIO, "Calendario"), CUENTAS(Icono.CELULAR, "Cuentas"), RETIRO(Icono.BILLETE, "Retiro"), MODO(Icono.MODO, "Modo")
    }
    private var tab = Tab.HOY
    private var viendoEventos = false
    private var quieto = false          // en las actualizaciones automáticas nada se vuelve a animar
    private var hoyAntes = -1.0         // lo que mostraba el aro antes de actualizarse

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

    override fun attachBaseContext(b: android.content.Context) = super.attachBaseContext(Ui.ajustar(b))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Ui.FONDO; window.navigationBarColor = Ui.TARJETA
        Trm.actualizar(this)
        val c = this
        val raiz = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.FONDO) }
        val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 8)) }
        cab.addView(Logo(c, 46))
        cab.addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 12), 0, 0, 0)
            addView(Ui.texto(c, "Panel del jefe", 21f, Ui.TEXTO, true))
            addView(Ui.texto(c, "Con el 10 % del retiro ya descontado.", 12f, Ui.SUAVE))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        raiz.addView(cab)
        lista = Ui.pantalla(c).apply { setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 28)) }
        scroll = ScrollView(c).apply { setBackgroundColor(Ui.FONDO); isVerticalScrollBarEnabled = false; addView(lista) }
        raiz.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        // Las pestañas van abajo, al alcance del pulgar.
        pestanas = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Ui.TARJETA); setPadding(Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6)) }
        raiz.addView(pestanas)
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
                background = Ui.tocable(0, Ui.dp(c, 14).toFloat())
                setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 4)); isSelected = sel
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                addView(LinearLayout(c).apply {
                    gravity = Gravity.CENTER
                    if (sel) background = Ui.fondoRedondo(Ui.AMARILLO, Ui.dp(c, 15).toFloat())
                    addView(Ui.icono(c, t.icono, 21, if (sel) Ui.TINTA else Ui.SUAVE))
                }, LinearLayout.LayoutParams(Ui.dp(c, 52), Ui.dp(c, 30)))
                addView(Ui.texto(c, t.nombre, if (Ui.angosta(c)) 9.5f else 11f, if (sel) Ui.TEXTO else Ui.SUAVE, sel).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, Ui.dp(c, 3), 0, 0) })
                setOnClickListener { abrir(t) }
            })
        }
    }

    private fun abrir(t: Tab, silencioso: Boolean = false) {
        if (t != tab || !silencioso) pestanas.removeAllViews()
        tab = t; viendoEventos = false; quieto = silencioso
        if (pestanas.childCount == 0) pintarPestanas()
        when (t) {
            Tab.HOY, Tab.CUENTAS -> cargarResumen(silencioso)
            Tab.CAL -> cargarCalendario()
            Tab.RETIRO -> cargarRetiro()
            Tab.MODO -> cargarModo()
        }
    }

    private fun limpiar() = lista.removeAllViews()
    private fun cargando() {
        limpiar()
        lista.addView(Ui.texto(this, "Cargando…", 15f, Ui.SUAVE).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@AdminActivity, 48), 0, 0) })
    }
    private fun error(t: Throwable) {
        val c = this
        lista.addView(Ui.tarjeta(c, borde = Ui.ROJO).apply {
            addView(Ui.titulo(c, Icono.ALERTA, "No se pudo cargar", Ui.ROJO))
            val lento = t.message?.contains("timeout", ignoreCase = true) == true
            addView(Ui.texto(c, (if (lento) "El servidor se demoró mucho en contestar. Tus datos están guardados." else "Revisa el internet.") +
                " Vuelve a tocar la pestaña.\n(${t.message})", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        })
    }

    private fun exito(s: String) {
        val c = this
        lista.addView(Ui.tarjeta(c, 0xFF14403F.toInt()).apply { addView(Ui.conIcono(Ui.texto(c, s, 14f, Ui.TEXTO), Icono.LISTO, Ui.VERDE, 22, 12)) })
    }

    /** El mismo color en todo el panel: verde trabajando, amarillo hace menos de 1 hora, gris apagado. */
    private fun colorEstado(m: Long) = if (m in 0L..3L) Ui.VERDE else if (m in 0L..60L) Ui.AMARILLO else 0xFF75689F.toInt()

    /** Una explicación corta, en palabras sencillas. */
    private fun ayuda(s: String) { lista.addView(Ui.nota(this, s)) }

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

    // ======================= HOY =======================

    private fun pintarHoy(cuentas: List<JSONObject>) {
        val c = this
        val estados = cuentas.map { minutos(it.optString("ultima_vez")) }
        val enLinea = estados.count { it in 0L..3L }

        // Estimación: tiene en cuenta cuánto tiempo trabaja cada una de verdad.
        val trabajando = cuentas.filter { minutos(it.optString("ultima_vez")) in 0L..10L }
        val ritmoAhora = trabajando.sumOf { porHora(it) }
        val ritmoTodas = cuentas.sumOf { porHora(it) }
        val con7 = cuentas.filter { it.optDouble("h_7d", 0.0) >= 0.25 }
        val alDia = con7.sumOf { pesos(it, "7d") / it.optDouble("dias_7d", 1.0).coerceAtLeast(1.0) }
        val horasDia = if (con7.isEmpty()) 0.0 else con7.sumOf { it.optDouble("h_7d", 0.0) / it.optDouble("dias_7d", 1.0).coerceAtLeast(1.0) } / con7.size
        val porHoraTrab = con7.sumOf { pesos(it, "7d") } / con7.sumOf { it.optDouble("h_7d", 0.0) }.coerceAtLeast(0.01)

        // ----- El aro: cuánto van y cuánto falta para un día normal -----
        val retiro = horaRetiro(cuentas)
        val van = cuentas.sumOf { pesos(it, "hoy") }
        val delDia = if (retiro == null) van else cuentas.sumOf { pesos(it, "dia") }
        val res = Ui.tarjeta(c)
        val porc = if (alDia > 0) Math.round(delDia * 100 / alDia) else 0
        val antes = if (quieto && hoyAntes in 0.0..van) hoyAntes else -1.0
        res.addView(Aro(c, if (retiro == null) "Hoy llevan" else "Desde el retiro de las $retiro", van, if (retiro == null) alDia else delDia, when {
            retiro != null -> "de ${Ui.cop(delDia)} en todo el día"
            alDia <= 0 -> "entre todos los celulares"
            porc >= 100 -> "¡$porc % de un día normal!"
            else -> "$porc % de un día normal"
        }, maxOf(antes, 0.0), !quieto || (antes >= 0 && van - antes >= 1)))
        if (antes >= 0 && van - antes >= 1) res.addView(Ui.texto(c, "+ ${Ui.cop(van - antes)} recién llegados", 14f, Ui.VERDE, true).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 4)) })
        hoyAntes = van
        val desde = if (retiro == null) "hoy" else "desde el retiro"
        res.addView(Ui.fila(c,
            Ui.cuadro(c, Icono.BOLSA, Ui.num(cuentas.sumOf { it.optDouble("cap_hoy", 0.0) }), "bolsas", Ui.NARANJA),
            Ui.cuadro(c, Icono.MONEDA, Ui.num(cuentas.sumOf { it.optDouble("mon_hoy", 0.0) }), "monedas", Ui.AMARILLO),
            Ui.cuadro(c, Icono.GEMA, Ui.num(cuentas.sumOf { it.optDouble("bc_hoy", 0.0) }, 2), "BC", Ui.AZUL)))
        if (retiro != null) res.addView(Ui.texto(c, "Bolsas, monedas y BC contados $desde.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        res.addView(Ui.renglon(c, Icono.COPA, "Desde el primer día", Ui.cop(cuentas.sumOf { pesos(it, "tot") })))
        lista.addView(res)

        // ----- Celulares: uno dibujado por cada cuenta -----
        val cel = Ui.tarjeta(c)
        cel.addView(Ui.titulo(c, "$enLinea de ${cuentas.size} celulares trabajando"))
        cel.addView(Celulares(c, estados.sorted().sortedBy { if (it in 0L..3L) 0 else if (it in 0L..60L) 1 else 2 }.map { colorEstado(it) }.toIntArray(), !quieto))
        val poco = estados.count { it in 4L..60L }; val off = cuentas.size - enLinea - poco
        cel.addView(LinearLayout(c).apply {
            orientation = if (Ui.angosta(c)) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; setPadding(0, Ui.dp(c, 12), 0, 0)
            fun clave(col: Int, s: String) = addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; addView(Ui.punto(c, col)); addView(Ui.texto(c, s, 12f, Ui.SUAVE).apply { setPadding(0, 0, Ui.dp(c, 14), 0) }) })
            clave(Ui.VERDE, "$enLinea ahora"); clave(Ui.AMARILLO, "$poco hace poco"); clave(colorEstado(-1), "$off apagados")
        })
        if (ritmoAhora > 0) cel.addView(Ui.renglon(c, Icono.RAYO, "Ahora mismo ganan, por hora", Ui.cop(ritmoAhora)))
        // Quién va ganando más.
        val mejores = cuentas.filter { pesos(it, "hoy") > 0 }.take(3)
        if (mejores.isNotEmpty()) {
            cel.addView(Ui.titulo(c, "Los que más llevan $desde").apply { textSize = 14f; setPadding(0, Ui.dp(c, 18), 0, 0) })
            val tope = pesos(mejores[0], "hoy")
            mejores.forEach { cel.addView(barraNombre(it.optString("usuario"), Ui.cop(pesos(it, "hoy")), pesos(it, "hoy") / tope, Ui.AMARILLO)) }
        }
        cel.addView(Ui.boton(c, Icono.CELULAR, "Ver cada celular") { abrir(Tab.CUENTAS) })
        lista.addView(cel)

        // ----- Gráfica de hoy -----
        val caja = Ui.tarjeta(c)
        lista.addView(caja)
        cargarDia(caja, hoy(), conCuentas = false)

        // ----- Cuánto se puede ganar -----
        val est = Ui.tarjeta(c)
        est.addView(Ui.titulo(c, Icono.SUBE, "¿Cuánto se puede ganar?", Ui.VERDE))
        if (ritmoTodas <= 0.0 && alDia <= 0.0) {
            est.addView(Ui.texto(c, "Cuando los celulares lleven un rato trabajando, aquí sale cuánto ganan al día, la semana, el mes y el año.", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        } else {
            est.addView(Ui.proyeccion(c, alDia, ritmoTodas * 24, "Si los ${cuentas.size} trabajaran 24 horas sin parar", !quieto))
            if (alDia > 0) est.addView(Ui.fila(c,
                Ui.cuadro(c, Icono.RAYO, Ui.cop(porHoraTrab), "por hora, cada celular", Ui.AMARILLO),
                Ui.cuadro(c, Icono.RELOJ, "${Ui.num(horasDia, 1)} h", "trabaja al día cada uno", Ui.AZUL)).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(c, 16) })
            est.addView(Ui.nota(c, "Se calcula con lo que ganó cada celular y las horas que de verdad trabajó en los últimos 7 días."))
        }
        lista.addView(est)

        lista.addView(Ui.boton(c, Icono.CALENDARIO, "Ver otros días en el Calendario") { abrir(Tab.CAL) })
        ayuda("Todos los pesos de este panel ya tienen descontado el 10 % que cobran al retirar: es más o menos lo que te llega. 7.000 monedas = \$2.000 y 1 BC = ${Ui.cop(Stats.COP_POR_BC)} antes del descuento (0,0311 dólares, con el dólar a ${Ui.cop(Trm.pesos)}).")
        lista.addView(Ui.nota(c, "Actualizado a las ${horaCorta.format(java.util.Date()).trimEnd('.')}. Se actualiza solo cada 30 segundos.", Icono.ACTUALIZAR))
    }

    /** Nombre, valor y una barra para comparar de un vistazo. */
    private fun barraNombre(nombre: String, valor: String, parte: Double, color: Int): View {
        val c = this
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(c, 10), 0, 0)
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(Ui.texto(c, nombre, 14f, Ui.TEXTO).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(c, 8) } })
                addView(Ui.texto(c, valor, 14f, Ui.TEXTO, true))
            })
            addView(Barra(c, parte.toFloat(), color, !quieto, 8).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(c, 5) })
        }
    }

    /** Hora del último retiro de hoy ("2:45 p. m."), o null si hoy no hubo. */
    private fun horaRetiro(cuentas: List<JSONObject>): String? =
        cuentas.firstOrNull()?.let { if (it.isNull("retiro")) null else hora(it.optString("retiro")) }

    private val horaCorta = SimpleDateFormat("h:mm a", Locale("es", "CO")).apply { timeZone = bogota }
    private fun hora(s: String): String? = try { horaCorta.format(iso.parse(s.replace(' ', 'T').take(19))!!) } catch (_: Throwable) { null }

    // ======================= RETIRO =======================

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
        if (aviso != null) exito(aviso)
        r.onFailure { error(it); return }
        val dia = r.getOrThrow()
        val horas = dia.optJSONArray("horas") ?: JSONArray()
        val total = (0 until horas.length()).sumOf { i -> horas.getJSONObject(i).let { pesosMonBc(it.optDouble("mon", 0.0), it.optDouble("bc", 0.0)) } }
        val tramos = dia.optJSONArray("tramos") ?: JSONArray()
        val ultimo = if (tramos.length() > 0) tramos.getJSONObject(tramos.length() - 1) else null
        val van = ultimo?.let { pesosMonBc(it.optDouble("mon", 0.0), it.optDouble("bc", 0.0)) } ?: total

        val t = Ui.tarjeta(c)
        t.addView(Aro(c, if (ultimo == null) "Hoy llevan" else "Desde las ${hora(ultimo.optString("desde")) ?: ""}", van, total, if (ultimo == null) "para retirar" else "de ${Ui.cop(total)} en todo el día"))
        t.addView(Ui.boton(c, Icono.BILLETE, "Hacer retiro (empezar de 0)", Ui.AMARILLO, Ui.TINTA) { confirmarRetiro(van) })
        lista.addView(t)
        if (ultimo != null) lista.addView(Ui.tarjeta(c).apply {
            addView(Ui.titulo(c, Icono.CALENDARIO, "Hoy completo", Ui.AZUL))
            addView(Ui.texto(c, Ui.cop(total), 28f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            pintarTramos(this, tramos, true)
        })
        ayuda("Al hacer un retiro, el conteo de hoy vuelve a 0 y sigue contando desde ahí. No se borra nada: en el Calendario queda el total del día, lo de antes y lo de después.")
        lista.addView(Ui.nota(c, "Esto solo cambia las cuentas de este panel, no mueve monedas en GOSH.", Icono.ALERTA, Ui.AMARILLO))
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
                r.onSuccess { cargarRetiro("Listo: el conteo de hoy empezó de 0. Lo de antes quedó guardado en el Calendario.") }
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
            caja.addView(Ui.renglon(c, Icono.BILLETE, nombre, Ui.cop(v), Ui.TEXTO, if (i == n - 1) Ui.VERDE else Ui.SUAVE))
            caja.addView(cantidades(o.optDouble("cap", 0.0), o.optDouble("mon", 0.0), o.optDouble("bc", 0.0)).apply { setPadding(Ui.dp(c, 14), Ui.dp(c, 6), 0, 0) })
        }
    }

    // ======================= CUENTAS =======================

    /** Bolsas, monedas y BC en un solo renglón, cada uno con su ícono. */
    private fun cantidades(cap: Double, mon: Double, bc: Double, tam: Float = 12.5f): LinearLayout {
        val c = this
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            fun u(i: Icono, s: String, col: Int) = addView(Ui.conIcono(Ui.texto(c, s, tam, Ui.TEXTO), i, col, 15, 5).apply { setPadding(0, 0, Ui.dp(c, 14), 0); maxLines = 1 })
            u(Icono.BOLSA, Ui.num(cap), Ui.NARANJA); u(Icono.MONEDA, Ui.num(mon), Ui.AMARILLO); u(Icono.GEMA, "${Ui.num(bc, 3)} BC", Ui.AZUL)
        }
    }

    private fun pintarCuentas(cuentas: List<JSONObject>) {
        val c = this
        val retiro = horaRetiro(cuentas)
        lista.addView(Ui.texto(c, "${cuentas.size} cuentas", 22f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
        lista.addView(Ui.texto(c, "De la que más lleva ${if (retiro == null) "hoy" else "desde el retiro"} a la que menos. Toca una para ver sus bolsas y lo que hizo.", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 2), 0, 0) })
        val tope = cuentas.maxOfOrNull { pesos(it, "hoy") }?.coerceAtLeast(1.0) ?: 1.0
        for (o in cuentas) {
            val m = minutos(o.optString("ultima_vez"))
            val color = colorEstado(m)
            val t = Ui.tarjeta(c)
            val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            cab.addView(Ui.ficha(c, Icono.CELULAR, color, 44))
            cab.addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(c, 8) }
                addView(Ui.texto(c, o.optString("usuario"), 16f, Ui.TEXTO, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(Ui.texto(c, hace(m).replaceFirstChar { it.uppercase() }, 12.5f, if (m in 0L..60L) color else Ui.SUAVE))
            })
            cab.addView(Ui.texto(c, Ui.cop(pesos(o, "hoy")), 21f, Ui.TEXTO, true))
            t.addView(cab)
            t.addView(Barra(c, (pesos(o, "hoy") / tope).toFloat(), Ui.AMARILLO, !quieto, 8).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(c, 12) })
            t.addView(cantidades(o.optDouble("cap_hoy", 0.0), o.optDouble("mon_hoy", 0.0), o.optDouble("bc_hoy", 0.0)).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
            val ph = porHora(o)
            fun dato(s: String) = t.addView(Ui.texto(c, s, 12.5f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
            if (ph > 0) dato("Gana unos ${Ui.cop(ph)} por hora trabajando")
            if (retiro != null) dato("Todo el día de hoy: ${Ui.cop(pesos(o, "dia"))} (${o.optLong("cap_dia")} bolsas)")
            dato("Desde el inicio: ${Ui.cop(pesos(o, "tot"))} (${o.optLong("cap_tot")} bolsas)")
            t.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, Ui.dp(c, 6), 0, 0)
                addView(Ui.texto(c, "${o.optString("dispositivo", "")}, versión ${o.optString("version", "?")}", 11.5f, Ui.SUAVE).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
                addView(Ui.icono(c, Icono.ADELANTE, 22, Ui.AMARILLO))
            })
            t.background = Ui.tocable(Ui.TARJETA, Ui.dp(c, 22).toFloat())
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
                lista.addView(Ui.boton(c, Icono.ATRAS, "Volver a las cuentas") { abrir(Tab.CUENTAS) })
                lista.addView(Ui.texto(c, u, 22f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 14), 0, 0) })
                r.onFailure { error(it) }
                r.onSuccess { arr ->
                    val local = SimpleDateFormat("dd/MM h:mm:ss a", Locale("es", "CO")).apply { timeZone = bogota }
                    val capt = Ui.tarjeta(c); capt.addView(Ui.titulo(c, Icono.BOLSA, "Bolsas atrapadas", Ui.NARANJA)); capt.addView(Ui.texto(c, "Las más nuevas arriba.", 12.5f, Ui.SUAVE))
                    val reg = Ui.tarjeta(c); reg.addView(Ui.titulo(c, Icono.LISTA, "Lo que hizo la app", Ui.AZUL)); reg.addView(Ui.texto(c, "Sirve para revisar errores.", 12.5f, Ui.SUAVE).apply { setPadding(0, 0, 0, Ui.dp(c, 10)) })
                    val sbReg = StringBuilder(); var n = 0
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val t = try { local.format(iso.parse(o.getString("ts").replace(' ', 'T').take(19))!!) } catch (_: Throwable) { o.optString("ts") }
                        if (o.optString("tipo") == "captura") {
                            val bc = o.optString("moneda") == "bc"
                            val cant = o.optDouble("cantidad", 0.0)
                            val p = if (bc) pesosMonBc(0.0, cant) else pesosMonBc(cant, 0.0)
                            capt.addView(LinearLayout(c).apply {
                                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, Ui.dp(c, 12), 0, 0)
                                addView(Ui.ficha(c, if (bc) Icono.GEMA else Icono.MONEDA, if (bc) Ui.AZUL else Ui.AMARILLO, 36))
                                addView(LinearLayout(c).apply {
                                    orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                                    addView(Ui.texto(c, if (bc) "${Ui.num(cant, 3)} BC" else "${Ui.num(cant)} monedas", 15f, Ui.TEXTO, true))
                                    addView(Ui.texto(c, t, 12f, Ui.SUAVE))
                                })
                                addView(Ui.texto(c, Ui.cop(p), 15f, Ui.TEXTO, true))
                            }); n++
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

    // ======================= MODO =======================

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
        lista.addView(Ui.texto(c, "¿Cómo buscan las bolsas?", 22f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
        lista.addView(Ui.texto(c, "Lo que elijas se aplica a todos los celulares a la vez, en menos de 2 minutos y sin apagarse.", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 2), 0, 0) })
        if (aviso != null) exito(aviso)

        fun opcion(modo: String, icono: Icono, nombre: String, que: String, cuando: String) {
            val sel = modo == actual
            val t = Ui.tarjeta(c, borde = if (sel) Ui.VERDE else null)
            val cab = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            cab.addView(Ui.ficha(c, icono, if (sel) Ui.VERDE else Ui.SUAVE, 44))
            cab.addView(Ui.texto(c, nombre, 18f, Ui.TEXTO, true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            if (sel) cab.addView(Ui.conIcono(Ui.texto(c, "Activo", 13f, Ui.TINTA, true), Icono.LISTO, Ui.TINTA, 15, 4).apply {
                background = Ui.fondoRedondo(Ui.VERDE, Ui.dp(c, 12).toFloat())
                setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 12), Ui.dp(c, 5))
            })
            t.addView(cab)
            t.addView(Ui.texto(c, que, 14f).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
            t.addView(Ui.texto(c, cuando, 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
            if (!sel) t.addView(Ui.boton(c, "Poner a todos en ${nombre.lowercase()}", Ui.AMARILLO, Ui.TINTA) { cambiarModo(modo, nombre) })
            lista.addView(t)
        }
        opcion("medio", Icono.RAYO, "Modo medio",
            "Revisa solo los primeros 40 lives de la lista, bajando con calma, y vuelve arriba a recargar.",
            "Bueno cuando hay muchos lives. Las bolsas nuevas casi siempre salen arriba, así que da vueltas más rápido y llega antes.")
        opcion("completo", Icono.LISTA, "Modo completo",
            "Baja por toda la lista hasta el final. Cuando ya no baja más, sube hasta arriba y vuelve a empezar.",
            "Bueno en la madrugada o cuando hay pocos lives, para no dejar ninguna bolsa escondida abajo. Cada vuelta tarda más.")
        val m = minutos(r.getOrThrow().optString("cambiado"))
        if (m >= 0) lista.addView(Ui.nota(c, "Último cambio: ${if (m < 4) "hace un momento" else hace(m)}.", Icono.RELOJ))
        tarjetaCoordinacion()
    }

    // ---------- Celulares en equipo (prender / apagar) ----------
    private fun tarjetaCoordinacion() {
        val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lista.addView(caja)
        pedirEquipo(caja, null)
        val medida = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lista.addView(medida)
        Thread {
            // Si el servidor todavía no la tiene o falla, simplemente no sale: el resto de la pantalla sigue igual.
            val j = try { Cuenta.adminEfectividad(this) } catch (t: Throwable) { null }
            if (j != null) runOnUiThread { if (!isFinishing && medida.parent != null) pintarEfectividad(medida, j) }
        }.start()
    }

    /** Cuántas bolsas disponibles se ganaron y cuánto dejó cada una, separando las horas en que GOSH manda más. */
    private fun pintarEfectividad(caja: LinearLayout, j: JSONObject) {
        val c = this
        val semana = j.optJSONObject("semana") ?: return
        val horas = j.optJSONArray("horas_pico")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
        fun h(x: Int) = "${if (x % 12 == 0) 12 else x % 12} ${if (x < 12) "a. m." else "p. m."}"
        // Horas seguidas en un solo tramo, aunque pasen por la medianoche.
        val tramos = horas.filter { (it + 23) % 24 !in horas }.map { ini -> var f = ini; while ((f + 1) % 24 in horas && (f + 1) % 24 != ini) f = (f + 1) % 24; "de ${h(ini)} a ${h((f + 1) % 24)}" }
        val t = Ui.tarjeta(c)
        t.addView(Ui.texto(c, "Efectividad según la hora", 18f, Ui.TEXTO, true))
        t.addView(Ui.texto(c, (if (tramos.isEmpty()) "Todavía no se ven horas pico claras." else "GOSH manda más bolsas ${tramos.joinToString(" y ")}".trimEnd('.') + ".") +
            " Se mide por bolsa disponible, para que un día con pocas bolsas no parezca un mal día del equipo.", 14f).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        fun parte(d: JSONObject?, nombre: String) {
            val n = d?.optInt("bolsas") ?: 0
            if (d == null || n == 0) return
            fun pct(k: String, de: Int) = if (de > 0) "${Math.round(100.0 * d.optInt(k) / de)} %" else "0 %"
            t.addView(Ui.texto(c, "$nombre: ${Ui.num(n.toDouble())} bolsas", 15f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 14), 0, 0) })
            t.addView(Ui.texto(c, "${pct("con_premio", n)} las ganó al menos uno y ${pct("sin_nadie", n)} se fue sin nadie. Llegó el ${pct("llegaron", d.optInt("puestos"))} de los celulares que iban. " +
                "Cada bolsa dejó ${Ui.cop(pesosMonBc(d.optDouble("valor", 0.0), 0.0) / n)}.", 13f, Ui.SUAVE))
        }
        for ((k, cuando) in listOf("dia" to "últimas 24 h", "semana" to "últimos 7 días")) {
            val x = (if (k == "semana") semana else j.optJSONObject(k)) ?: continue
            parte(x.optJSONObject("pico"), "En pico, $cuando"); parte(x.optJSONObject("resto"), "Fuera de pico, $cuando")
        }
        t.addView(Ui.nota(c, "Pesos con el 10 % del retiro ya descontado.", Icono.BILLETE))
        caja.addView(t)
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
        val t = Ui.tarjeta(c, borde = if (on) Ui.VERDE else null)
        t.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(Ui.ficha(c, Icono.CELULAR, if (on) Ui.VERDE else Ui.SUAVE, 44))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(Ui.texto(c, "Celulares en equipo", 18f, Ui.TEXTO, true))
                addView(Ui.texto(c, if (j == null) "No disponible" else if (on) "Prendido" else "Apagado", 13f, if (on) Ui.VERDE else Ui.SUAVE, on))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        t.addView(Ui.texto(c, "Cada celular les avisa a los demás dónde hay bolsa y cuánto falta. Si hay bolsas en muchos lives se reparten; si un live tiene muchas, llama a más.", 14f).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
        if (j == null) {
            t.addView(Ui.nota(c, "No se pudo consultar en este momento. Revisa el internet y vuelve a intentar en un minuto. Los celulares siguen trabajando como siempre.", Icono.ALERTA, Ui.AMARILLO))
            t.addView(Ui.boton(c, "Volver a intentar") { pedirEquipo(caja, null) })
        } else {
            if (on) {
                val ajuste = when (j.optInt("nivel")) {
                    0 -> "no está llamando a nadie, porque llamar rendía menos que buscar solo. En un rato vuelve a probar"
                    1 -> "llama hasta 2 celulares por cada bolsa"
                    2 -> "llama hasta 4 celulares por cada bolsa"
                    else -> "llama a todos los que estén libres"
                }
                fun n(k: String, uno: String, varios: String) = j.optInt(k).let { "$it " + if (it == 1) uno else varios }
                t.addView(Ui.nota(c, "En este momento: ${n("bolsas", "bolsa conocida", "bolsas conocidas")} en ${n("lives", "live", "lives")} y ${n("celulares", "celular conectado", "celulares conectados")}.", Icono.BOLSA, Ui.NARANJA))
                t.addView(Ui.fila(c,
                    Ui.cuadro(c, Icono.ENVIAR, Ui.num(j.optInt("llamadas").toDouble()), "llamadas en 24 h", Ui.AZUL),
                    Ui.cuadro(c, Icono.BOLSA, Ui.num(j.optInt("ganadas").toDouble()), "bolsas ganadas así", Ui.NARANJA)))
                t.addView(Ui.nota(c, "Ajuste automático cada 10 minutos: ahora $ajuste.", Icono.MODO, Ui.VERDE))
            } else t.addView(Ui.texto(c, "Apagado, cada celular busca por su cuenta, como siempre.", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
            t.addView(Ui.boton(c, if (on) "Apagar" else "Prender en todos", if (on) Ui.REALCE else Ui.AMARILLO, if (on) Ui.TEXTO else Ui.TINTA) { pedirEquipo(caja, !on) })
            t.addView(Ui.nota(c, "El cambio llega a todos en unos 2 minutos.", Icono.RELOJ))
        }
        caja.addView(t)
    }

    private fun cambiarModo(modo: String, nombre: String) {
        cargando()
        Thread {
            val r = try { Result.success(Cuenta.adminModo(this, modo)) } catch (t: Throwable) { Result.failure(t) }
            if (r.isSuccess) Prefs.setModo(this, modo)   // este celular también, al instante
            runOnUiThread { if (!isFinishing && tab == Tab.MODO) pintarModo(r, if (r.isSuccess) "Listo: todos los celulares pasan a $nombre en menos de 2 minutos." else null) }
        }.start()
    }

    // ======================= CALENDARIO =======================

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

        val t = Ui.tarjeta(c)
        // Mes con flechas (solo entre el mes de hace 31 días y el mes actual)
        val nav = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val clave = ymd.format(mes.time).take(7)
        val puedeAtras = clave > limiteS.take(7); val puedeAdelante = clave < hoyS.take(7)
        fun flecha(i: Icono, que: String, activa: Boolean, f: () -> Unit) = LinearLayout(c).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44)); contentDescription = que
            addView(Ui.icono(c, i, 26, if (activa) Ui.AMARILLO else Ui.LINEA))
            if (activa) { background = Ui.tocable(Ui.REALCE, Ui.dp(c, 14).toFloat()); setOnClickListener { f() } }
        }
        nav.addView(flecha(Icono.ATRAS, "Mes anterior", puedeAtras) { mes.add(Calendar.MONTH, -1); pintarCalendario() })
        nav.addView(Ui.texto(c, "${meses[mes.get(Calendar.MONTH)]} ${mes.get(Calendar.YEAR)}", 18f, Ui.TEXTO, true).apply {
            gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        nav.addView(flecha(Icono.ADELANTE, "Mes siguiente", puedeAdelante) { mes.add(Calendar.MONTH, 1); pintarCalendario() })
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
                v > 0 -> calor(nivel)
                futuro || viejo -> Ui.TARJETA
                else -> Ui.REALCE
            }
            // Sobre las casillas claras la letra va oscura para que se lea bien.
            val colorTxt = if (v > 0 && nivel > 0.55) Ui.TINTA else if (futuro || viejo) 0xFF6A5CA6.toInt() else Ui.TEXTO
            val conRetiro = (o?.optInt("ret") ?: 0) > 0
            val celda = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = Ui.fondoRedondo(fondo, Ui.dp(c, 12).toFloat(), if (sel) Ui.TEXTO else if (esHoy) Ui.ROSA else null, c)
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 54), 1f).apply { setMargins(Ui.dp(c, 2), Ui.dp(c, 2), Ui.dp(c, 2), Ui.dp(c, 2)) }
                addView(LinearLayout(c).apply {
                    gravity = Gravity.CENTER
                    addView(Ui.texto(c, "$d", 14f, colorTxt, true))
                    if (conRetiro) addView(Ui.icono(c, Icono.BILLETE, 12, colorTxt).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = Ui.dp(c, 3) })
                })
                if (v > 0) addView(Ui.texto(c, corto(v), 9.5f, colorTxt).apply { gravity = Gravity.CENTER; maxLines = 1 })
                if (!futuro && !viejo) {
                    contentDescription = "$d: ${Ui.cop(v)}" + (if (conRetiro) ", con retiro" else "")
                    setOnClickListener { diaVisto = ds; pintarCalendario() }
                }
            }
            fila.addView(celda); celdas++
        }
        while (celdas < 7) vacia()
        val delMes = dias.filterKeys { it.startsWith(clave) }.values
        val totMes = delMes.sumOf { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) }
        if (totMes > 0) t.addView(Ui.renglon(c, Icono.CALENDARIO, "En este mes (días guardados)", Ui.cop(totMes)))
        t.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, Ui.dp(c, 12), 0, 0)
            addView(Ui.texto(c, "Menos", 11.5f, Ui.SUAVE))
            for (i in 0..4) addView(View(c).apply {
                background = Ui.fondoRedondo(calor(i / 4.0), Ui.dp(c, 4).toFloat())
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 12)).apply { marginStart = Ui.dp(c, if (i == 0) 8 else 3) }
            })
            addView(Ui.texto(c, "Más", 11.5f, Ui.SUAVE).apply { setPadding(Ui.dp(c, 8), 0, Ui.dp(c, 18), 0) })
            if (!Ui.angosta(c)) addView(Ui.conIcono(Ui.texto(c, "Hubo retiro", 11.5f, Ui.SUAVE), Icono.BILLETE, Ui.SUAVE, 14, 6))
        })
        if (Ui.angosta(c)) t.addView(Ui.conIcono(Ui.texto(c, "Hubo retiro", 11.5f, Ui.SUAVE), Icono.BILLETE, Ui.SUAVE, 14, 6).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        lista.addView(t)

        // Detalle del día elegido
        val ds = diaVisto
        if (ds == null) {
            ayuda("Toca un día para ver cuánto se hizo, la gráfica por hora, la conclusión y lo que hizo cada celular. El detalle se guarda 1 mes; los meses anteriores quedan como resumen aquí abajo.")
        } else {
            val caja = Ui.tarjeta(c)
            lista.addView(caja)
            cargarDia(caja, ds, conCuentas = true)
        }

        pintarMeses(datos)
    }

    /** De violeta (poco) a oro (mucho), pasando por los colores del aro. */
    private fun calor(t: Double): Int {
        val col = intArrayOf(0xFF3A2A86.toInt(), 0xFFA23C8E.toInt(), 0xFFFF8A3D.toInt(), Ui.AMARILLO)
        val p = t.coerceIn(0.0, 1.0) * 3; val i = p.toInt().coerceAtMost(2)
        return mezcla(col[i], col[i + 1], p - i)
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
        val t = Ui.tarjeta(c)
        t.addView(Ui.titulo(c, Icono.BARRAS, "Resumen de cada mes", Ui.NARANJA))
        if (ms.isEmpty()) { t.addView(Ui.texto(c, "Todavía no hay meses guardados.", 14f, Ui.SUAVE)); lista.addView(t); return }
        val valores = ms.map { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) }
        val max = valores.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val hoyS = datos.optString("hoy", hoy())
        val actual = hoyS.take(7)
        ms.forEachIndexed { i, o ->
            val k = o.optString("mes")
            val nombre = meses[((k.takeLast(2).toIntOrNull() ?: 1) - 1).coerceIn(0, 11)] + " " + k.take(4)
            val v = valores[i]
            t.addView(barraNombre(nombre + if (k == actual) " (va corriendo)" else "", Ui.cop(v), v / max, if (k == actual) Ui.AMARILLO else Ui.NARANJA))
            t.addView(Ui.texto(c, "${Ui.num(o.optDouble("cap"))} bolsas en ${Ui.num(o.optDouble("horas"))} horas de trabajo", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 5), 0, 0) })
        }
        t.addView(Ui.renglon(c, Icono.BILLETE, "Suma del último año", Ui.cop(valores.sum())).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(c, 14) })
        // Proyección del año: promedio de los meses ya terminados (si no hay, el mes actual llevado a 30 días).
        val completos = ms.indices.filter { ms[it].optString("mes") != actual }
        val porMes = if (completos.isNotEmpty()) completos.sumOf { valores[it] } / completos.size
            else {
                val diaDelMes = (hoyS.takeLast(2).toIntOrNull() ?: 1).coerceAtLeast(1)
                (valores.lastOrNull() ?: 0.0) / diaDelMes * 30
            }
        if (porMes > 0) {
            t.addView(Ui.renglon(c, Icono.CALENDARIO, "Un mes normal", Ui.cop(porMes)))
            t.addView(Ui.renglon(c, Icono.COPA, "El año, a este ritmo", Ui.cop(porMes * 12)))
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
        caja.removeAllViews(); caja.addView(Ui.titulo(this, Icono.BARRAS, tituloDia(fecha), Ui.MORADO)); caja.addView(Ui.texto(this, "Cargando…", 14f, Ui.SUAVE))
        Thread {
            val r = try { Result.success(Cuenta.adminDia(this, fecha)) } catch (t: Throwable) { Result.failure(t) }
            runOnUiThread {
                if (isFinishing || caja.parent == null) return@runOnUiThread
                r.onSuccess { diaCache[fecha] = System.currentTimeMillis() to it; pintarDia(caja, fecha, it, conCuentas) }
                r.onFailure { caja.removeAllViews(); caja.addView(Ui.titulo(this, Icono.BARRAS, tituloDia(fecha), Ui.MORADO)); caja.addView(Ui.texto(this, "No se pudo cargar: ${it.message}", 14f, Ui.ROJO)) }
            }
        }.start()
    }

    private val diasSemana = listOf("domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado")
    private fun tituloDia(fecha: String): String {
        val ayer = ymd.format(java.util.Date(System.currentTimeMillis() - 86_400_000))
        val cl = Calendar.getInstance(bogota).apply { time = ymd.parse(fecha)!! }
        val nombre = "${diasSemana[cl.get(Calendar.DAY_OF_WEEK) - 1]} ${cl.get(Calendar.DAY_OF_MONTH)} de ${meses[cl.get(Calendar.MONTH)].lowercase()}"
        return when (fecha) { hoy() -> "Hoy, $nombre"; ayer -> "Ayer, $nombre"; else -> nombre.replaceFirstChar { it.uppercase() } }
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
        caja.addView(Ui.titulo(c, Icono.BARRAS, tituloDia(fecha), Ui.MORADO))
        val total = hs.sumOf { it.cop }
        if (total <= 0) {
            caja.addView(Ui.texto(c, if (esHoy) "Todavía no hay ganancias hoy." else "Ese día no se registraron ganancias.", 15f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
            return
        }
        // En la pestaña Hoy el total y las cantidades ya están arriba, en el aro.
        if (conCuentas) caja.addView(Ui.texto(c, Ui.cop(total), 34f, Ui.TEXTO, true).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        val tramos = o.optJSONArray("tramos") ?: JSONArray()
        if (tramos.length() > 1) {
            caja.addView(Ui.texto(c, "Total de todo el día. Hubo ${if (tramos.length() == 2) "1 retiro" else "${tramos.length() - 1} retiros"}:", 13f, Ui.SUAVE))
            pintarTramos(caja, tramos, esHoy)
        }
        if (conCuentas) caja.addView(Ui.fila(c,
            Ui.cuadro(c, Icono.BOLSA, Ui.num(hs.sumOf { it.cap }.toDouble()), "bolsas", Ui.NARANJA),
            Ui.cuadro(c, Icono.MONEDA, Ui.num(hs.sumOf { it.mon }), "monedas", Ui.AMARILLO),
            Ui.cuadro(c, Icono.GEMA, Ui.num(hs.sumOf { it.bc }, 2), "BC", Ui.AZUL)))

        caja.addView(Ui.texto(c, "Lo ganado en cada hora. Toca una barra para ver el detalle; la dorada es la mejor.", 12.5f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        val det = Ui.texto(c, "", 13f, Ui.TEXTO)
        fun detalle(i: Int): String { val x = hs[i]
            return "${BarrasHoras.rango(i)}: ${Ui.cop(x.cop)}\n${x.cap} ${if (x.cap == 1) "bolsa" else "bolsas"}" + (if (x.perd > 0) " (${x.perd} se escaparon)" else "") +
                ", ${Ui.num(x.mon)} monedas y ${Ui.num(x.bc, 3)} BC\n${x.cuentas} ${if (x.cuentas == 1) "celular" else "celulares"}, ${Ui.num(x.horas, 1)} h trabajadas" }
        val g = BarrasHoras(c, hs.map { it.cop }.toDoubleArray(), !quieto) { detalle(it) }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 8) }
            alElegir = { det.text = it }
        }
        caja.addView(g)
        val pico = hs.maxByOrNull { it.cop }!!
        det.text = detalle(pico.h)
        caja.addView(det.apply {
            minLines = 3; background = Ui.fondoRedondo(Ui.REALCE, Ui.dp(c, 14).toFloat()); setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(c, 8) }
        })
        caja.addView(Ui.titulo(c, "Conclusión del día").apply { setPadding(0, Ui.dp(c, 20), 0, 0) })
        conclusion(hs, esHoy).forEach { (i, col, s) ->
            caja.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, Ui.dp(c, 12), 0, 0)
                addView(Ui.ficha(c, i, col, 32))
                addView(Ui.texto(c, s, 13.5f).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            })
        }

        if (conCuentas) {
            val cs = o.optJSONArray("cuentas") ?: JSONArray()
            val lst = (0 until cs.length()).map { cs.getJSONObject(it) }
                .sortedByDescending { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) }
            caja.addView(Ui.titulo(c, "Cada celular ese día").apply { setPadding(0, Ui.dp(c, 22), 0, 0) })
            if (lst.isEmpty()) caja.addView(Ui.texto(c, "Sin datos por celular.", 13f, Ui.SUAVE))
            val tope = lst.firstOrNull()?.let { pesosMonBc(it.optDouble("mon"), it.optDouble("bc")) }?.coerceAtLeast(1.0) ?: 1.0
            lst.forEachIndexed { i, x ->
                val v = pesosMonBc(x.optDouble("mon"), x.optDouble("bc"))
                val hrs = x.optDouble("horas")
                caja.addView(barraNombre("${i + 1}. ${x.optString("usuario")}", Ui.cop(v), v / tope, if (i == 0) Ui.AMARILLO else 0xFF7C5FE0.toInt()))
                val intentos = x.optInt("cap") + x.optInt("perd")
                caja.addView(Ui.texto(c, "${x.optInt("cap")} bolsas en ${Ui.num(hrs, 1)} h" +
                    (if (hrs >= 0.25) ", ${Ui.cop(v / hrs)} por hora" else "") +
                    (if (intentos > 0) ", puntería ${Math.round(x.optInt("cap") * 100.0 / intentos)} %" else ""), 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 5), 0, 0) })
            }
            if (lst.isNotEmpty()) caja.addView(Ui.nota(c, "Puntería: de cada 100 bolsas que intentó, cuántas atrapó.", Icono.PUNTERIA))
        }
    }

    /** La conclusión en frases cortas: ícono, color y texto. */
    private fun conclusion(hs: List<Hora>, esHoy: Boolean): List<Triple<Icono, Int, String>> {
        val r = ArrayList<Triple<Icono, Int, String>>()
        fun di(i: Icono, color: Int, s: String) { r.add(Triple(i, color, s)) }
        val total = hs.sumOf { it.cop }; val cap = hs.sumOf { it.cap }; val perd = hs.sumOf { it.perd }
        val horasTrab = hs.sumOf { it.horas }
        val pico = hs.maxByOrNull { it.cop }!!
        di(Icono.BILLETE, Ui.VERDE, "${if (esHoy) "Hoy van" else "Ese día se ganaron"} ${Ui.cop(total)} con $cap bolsas entre todos los celulares" +
            (if (horasTrab > 0) ", en ${Ui.num(horasTrab, 1)} horas de trabajo sumando todos (${Ui.cop(total / horasTrab)} por cada hora de celular)" else "") + ".")
        di(Icono.COPA, Ui.AMARILLO, "La mejor hora fue ${BarrasHoras.rango(pico.h)}: ${Ui.cop(pico.cop)} (${Math.round(pico.cop * 100 / total)} % del día) con ${pico.cap} bolsas.")
        // Mejor bloque de 3 horas seguidas.
        val bloques = (0..21).map { i -> i to hs.subList(i, i + 3).sumOf { it.cop } }
        val mejor = bloques.maxByOrNull { it.second }!!
        val tramo = "de ${horaTexto(mejor.first)} a ${horaTexto((mejor.first + 3) % 24)}"
        if (hs.count { it.cop > 0 } >= 4) di(Icono.SUBE, Ui.NARANJA, "Las mejores 3 horas seguidas: $tramo (${Ui.cop(mejor.second)}).")
        // Rendimiento por hora trabajada: la hora más rentable puede no ser la de más ganancia si había más celulares.
        val conTiempo = hs.filter { it.horas >= 0.5 }
        val rentable = conTiempo.maxByOrNull { it.cop / it.horas }
        if (rentable != null && rentable.h != pico.h)
            di(Icono.RAYO, Ui.AMARILLO, "La hora que más dejó por celular fue ${BarrasHoras.rango(rentable.h)}: ${Ui.cop(rentable.cop / rentable.horas)} por hora.")
        val flojas = conTiempo.filter { it.cop < (total / horasTrab.coerceAtLeast(0.1)) * it.horas * 0.4 }
        if (flojas.isNotEmpty()) di(Icono.BAJA, Ui.ROJO, "Horas flojas (se trabajó pero cayó poco): ${flojas.joinToString(", ") { horaTexto(it.h) }.trimEnd('.')}.")
        val sinTrabajo = hs.filter { it.horas < 0.1 }.size
        if (sinTrabajo in 1..23 && !esHoy) di(Icono.PAUSA, Ui.SUAVE, "Hubo $sinTrabajo horas sin ningún celular trabajando.")
        if (cap + perd > 0) {
            val ef = Math.round(cap * 100.0 / (cap + perd))
            di(Icono.PUNTERIA, Ui.AZUL, "Puntería: de cada 100 bolsas se atraparon $ef ($cap atrapadas, $perd se las ganó otro primero).")
        }
        di(Icono.LISTO, Ui.VERDE, when {
            hs.count { it.cop > 0 } < 3 -> "Todavía hay pocos datos; deja los celulares trabajando más horas para ver bien las horas buenas."
            else -> "Lo que más conviene: tener todos los celulares prendidos $tramo, que es cuando más bolsas caen" +
                (if (flojas.isNotEmpty()) ", y si hay que cargar o descansar los celulares, hacerlo en las horas flojas." else ".")
        })
        if (esHoy) di(Icono.RELOJ, Ui.SUAVE, "El día aún no termina: la gráfica se completa a medianoche.")
        return r
    }

    private fun horaTexto(h: Int) = BarrasHoras.hora12(h).replace("a", " a. m.").replace("p", " p. m.")
}
