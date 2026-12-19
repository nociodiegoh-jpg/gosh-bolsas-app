package com.tado.goshbolsas

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.os.Build
import android.view.Display
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lee la pantalla de GOSH (árbol de accesibilidad, sin capturas) y:
 *  1. Si el popup de Lucky Drop está abierto, lee "Dibuja en 01:12" y toca el botón apenas se habilita.
 *  2. Si solo está el ícono con el contador arriba a la izquierda, lo toca para abrir el popup.
 *  3. (opcional) En la lista EN VIVO busca el paracaídas naranja (captura de color) y entra; si en un live no hay bolsa en 5 s, vuelve a la lista.
 *  Modo diagnóstico: guarda lo que ve en pantalla para ajustar la detección.
 */
class BolsaService : AccessibilityService() {

    companion object { const val GOSH = "com.zyracore.live" }

    private val h = Handler(Looper.getMainLooper())
    private var lastDump = 0L
    private var lastClick = 0L
    private var liveSince = 0L
    private var lastSwipe = 0L
    private var lastLiveKey = ""

    private val btnWords = Regex("(?i)(capturar|atrapar|dibuja|abrir|reclamar|recoger|agarrar|obtener|toca)")
    private var lastResult = ""
    private var ultimaGanancia = ""
    private val MAX_LIVES = 30
    private val vistosDesdeRecarga = HashSet<String>()
    private var ultimaGananciaAt = 0L
    private var lastLogTap = 0L
    private var lastDumpKey = ""
    private val timerRx = Regex("(\\d{1,2}):(\\d{2})")
    private val liveMarkers = listOf("Rango", "Galería de regalos", "Di algo", "Solo seguidores")

    override fun onServiceConnected() {
        log("Servicio conectado")
        // Si algo falla sin capturar, lo dejamos anotado en el registro antes de que Android reinicie el servicio.
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, ex ->
            // Se escribe directo (el proceso va a morir) y queda en la cola para enviarse al volver.
            val m = "CRASH: $ex ${ex.stackTrace.take(5)}"
            try { File(filesDir, "registro.txt").appendText("${stamp()} $m\n") } catch (_: Throwable) {}
            try { Cuenta.encolar(this, "log", m) } catch (_: Throwable) {}
            prev?.uncaughtException(t, ex)
        }
        h.postDelayed(updRunnable, 20_000)
        h.postDelayed(envioRunnable, 30_000)
        try { bateria.iniciar() } catch (_: Throwable) {}
    }

    // Envía capturas y registro de la cuenta al servidor cada 2 minutos.
    private val envioRunnable = object : Runnable {
        override fun run() {
            try { Cuenta.enviar(this@BolsaService, try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Throwable) { "" }) } catch (_: Throwable) {}
            h.postDelayed(this, 120_000)
        }
    }

    // ---------- Actualizador ----------
    // Revisa GitHub cada 20 min. Si hay versión nueva la descarga y abre el instalador
    // cuando no está trabajando en GOSH (botón en OFF o GOSH fuera de pantalla), para no cortar una captura.
    private var lastGoshEvent = 0L
    private var updAvisado = 0L
    private val updRunnable = object : Runnable {
        override fun run() {
            try { Updater.revisar(this@BolsaService) { listo -> if (listo) h.post { intentarInstalar() } } } catch (_: Throwable) {}
            h.postDelayed(this, 10 * 60_000L)
        }
    }
    private val bateria by lazy { Bateria(this) { log(it) } }
    private val instalarRunnable = Runnable { intentarInstalar() }
    private var lastPopupAt = 0L
    private fun intentarInstalar() {
        try {
            if (!Updater.pendiente(this) || Updater.instalando()) return
            val ahora = System.currentTimeMillis()
            if (!Updater.puedeInstalar(this)) {
                if (ahora - updAvisado > 3_600_000) { updAvisado = ahora; log("Hay actualización pero falta permiso de instalar apps (ábrelo desde GOSH Bolsas)") }
                return
            }
            if (Prefs.autoUpdate(this)) {
                // Actualizar solo: se espera a que no haya una bolsa abierta (para no perderla) y se instala.
                if (ahora - lastPopupAt < 8_000) { h.removeCallbacks(instalarRunnable); h.postDelayed(instalarRunnable, 5_000); return }
                log("Instalando la versión nueva sola")
                if (Updater.instalarSolo(this)) return
            }
            val ocupado = Prefs.auto(this) && ahora - lastGoshEvent < 15_000
            if (ocupado) { h.removeCallbacks(instalarRunnable); h.postDelayed(instalarRunnable, 60_000); return }
            log("Abriendo instalador de la versión nueva")
            Updater.instalar(this)
        } catch (t: Throwable) { log("ERROR actualizador: $t") }
    }

    // Cuando Android muestra su ventana de instalación de NUESTRA actualización, se toca el botón solo.
    private val instaladores = setOf("com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.miui.packageinstaller", "com.samsung.android.packageinstaller", "com.oplus.appdetail", "com.coloros.safecenter",
        "com.vivo.secime.service", "com.android.permissioncontroller")
    private val botonesInstalar = Regex("(?i)^(instalar|actualizar|install|update|continuar|continue|listo|hecho|done|ok|aceptar)$")
    private var ultimoToqueInstalador = 0L
    private fun tocarInstalador() {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimoToqueInstalador < 700) return
        val root = rootInActiveWindow ?: return
        val nodos = ArrayList<AccessibilityNodeInfo>(128); flatten(root, nodos)
        // Solo si la ventana habla de GOSH Bolsas (nuestra app), nunca de otra.
        if (nodos.none { txt(it).contains("GOSH Bolsas") }) return
        val b = nodos.firstOrNull { botonesInstalar.matches(txt(it)) && it.isEnabled } ?: return
        ultimoToqueInstalador = ahora
        var n: AccessibilityNodeInfo? = b
        while (n != null && !n.isClickable) n = n.parent
        val ok = n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (!ok) { val r = Rect(); b.getBoundsInScreen(r); gesture(Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, 50) }
        log("Instalador: toqué '${txt(b)}'")
    }

    override fun onDestroy() { try { bateria.detener() } catch (_: Throwable) {}; log("Servicio detenido por Android"); io.shutdown(); h.removeCallbacks(updRunnable); h.removeCallbacks(instalarRunnable); h.removeCallbacks(envioRunnable); hideOverlay(); super.onDestroy() }

    // ---------- Botón flotante (encender / apagar) ----------
    private var overlay: TextView? = null
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun paintOverlay() {
        val on = Prefs.auto(this)
        overlay?.apply {
            text = if (on) "ON" else "OFF"
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL
                setColor(if (on) Color.parseColor("#CC1FA84A") else Color.parseColor("#CC555555"))
                setStroke(dp(2), Color.WHITE) }
        }
    }

    private fun showOverlay() {
        if (overlay != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val sp = getSharedPreferences("gosh_bolsas", 0)
        val lp = WindowManager.LayoutParams(dp(46), dp(46), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sp.getInt("ov_x", 0); y = sp.getInt("ov_y", (resources.displayMetrics.heightPixels * 0.55).toInt())
        }
        val tv = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER }
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false
        tv.setOnTouchListener { _, ev ->
            try { when (ev.action) {
                MotionEvent.ACTION_DOWN -> { dx = ev.rawX; dy = ev.rawY; sx = lp.x; sy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(ev.rawX - dx) + Math.abs(ev.rawY - dy) > dp(8)) moved = true
                    lp.x = sx + (ev.rawX - dx).toInt(); lp.y = sy + (ev.rawY - dy).toInt()
                    wm.updateViewLayout(tv, lp)
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) sp.edit().putInt("ov_x", lp.x).putInt("ov_y", lp.y).apply()
                    else {
                        Prefs.setAuto(this, !Prefs.auto(this)); paintOverlay()
                        log(if (Prefs.auto(this)) "Encendido desde el botón flotante" else "Apagado desde el botón flotante")
                        if (Prefs.auto(this)) { reiniciar(); requestScan(50) } else intentarInstalar()
                        bateria.revisar()
                    }
                }
            } } catch (t: Throwable) { log("ERROR botón: $t") }
            true
        }
        try { wm.addView(tv, lp); overlay = tv; paintOverlay() } catch (t: Throwable) { log("No pude mostrar el botón: $t") }
    }

    private fun hideOverlay() {
        val v = overlay ?: return
        overlay = null
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Throwable) {}
    }
    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        try {
            val pkg = e.packageName?.toString() ?: return
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                // El botón flotante solo se ve mientras GOSH está en pantalla.
                when (pkg) {
                    GOSH -> showOverlay()
                    packageName, "com.android.systemui" -> {}
                    else -> hideOverlay()
                }
            }
            if ((pkg in instaladores || pkg.contains("packageinstaller")) && Updater.instalando()) { tocarInstalador(); return }
            if (pkg != GOSH) return
            lastGoshEvent = System.currentTimeMillis()
            if (overlay == null) showOverlay()
            if (Prefs.diag(this)) maybeDump(pkg)
            if (Prefs.auto(this)) requestScan(15)
        } catch (t: Throwable) { log("ERROR evento: $t") }
    }

    private var scanAt = Long.MAX_VALUE
    private val scanRunnable = Runnable { scanAt = Long.MAX_VALUE; try { scan() } catch (t: Throwable) { log("ERROR: $t") } }
    private var doneLive = ""
    private var capturarDesde = 0L
    private var doneAt = 0L

    /** Agenda un solo escaneo; si ya hay uno más pronto, no hace nada. Evita saturar con cada evento del chat. */
    private fun requestScan(delay: Long) {
        val at = SystemClock.uptimeMillis() + delay
        if (at >= scanAt) return
        h.removeCallbacks(scanRunnable)
        scanAt = at
        h.postAtTime(scanRunnable, at)
    }

    private fun scan() {
        if (!Prefs.auto(this)) return
        // Sin cuenta iniciada la app no trabaja (multicuentas).
        if (!Cuenta.activa(this)) { if (now0() - avisoSinCuenta > 600_000) { avisoSinCuenta = now0(); log("Sin cuenta: abre GOSH Bolsas y entra con tu usuario") }; return }
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != GOSH) return
        val nodes = ArrayList<AccessibilityNodeInfo>(256)
        flatten(root, nodes)
        val now = SystemClock.uptimeMillis()
        val screen = Rect().also { root.getBoundsInScreen(it) }
        val all = nodes.joinToString("\n") { txt(it) }
        if (ultimoTick > 0) Stats.tiempo(this, minOf(now - ultimoTick, 3000L))
        ultimoTick = now

        // ===== 1) Popup de la bolsa (GOSH es Flutter: el texto viene en desc) =====
        val isPopup = all.contains("de la suerte") || all.contains("Lucky Drop")
        if (isPopup) lastPopupAt = System.currentTimeMillis()
        val resultado = all.contains("reclamado") || all.contains("próxima vez") || all.contains("Felicidades") ||
                all.contains("Has obtenido") || all.contains("Obtuviste")
        if (!isPopup || resultado) { capturarDesde = 0L; pararRafaga() }
        if (resultado) {
            if (all != lastResult) {
                lastResult = all; resultadoAt = now
                log("RESULTADO: ${all.lines().filter { it.isNotBlank() }.take(6).joinToString(" | ")}")
                if (all.contains("Obtuviste") || all.contains("Has obtenido") || all.contains("Felicidades")) {
                    // El tipo solo se sabe cuando aparece "Depositado en … saldo BC / saldo de monedas".
                    // Si el popup aún no terminó de dibujarse, se espera al siguiente evento (no se cuenta dos veces).
                    val esBC = when {
                        Regex("saldo\\s+BC").containsMatchIn(all) -> true
                        Regex("saldo de monedas").containsMatchIn(all) -> false
                        else -> null
                    }
                    val cant = cantidadGanada(all)
                    if (esBC == null || cant == null) {
                        // Cuando termine de dibujarse, el texto cambia y se vuelve a evaluar.
                        if (cant == null && esBC != null) log("GANADO: no pude leer la cantidad")
                    } else {
                        val clave = "${if (esBC) "bc" else "mon"}:$cant"
                        if (clave == ultimaGanancia && now - ultimaGananciaAt < 6000) {
                            // Mismo resultado visto otra vez (GOSH redibuja el popup): no se suma de nuevo.
                        } else {
                            ultimaGanancia = clave; ultimaGananciaAt = now
                            Stats.sumar(this, esBC, cant)
                            io.execute { Cuenta.encolar(this, "captura", null, if (esBC) "bc" else "monedas", cant) }
                            log("GANADO: ${Stats.fmt(cant)} ${if (esBC) "BC" else "monedas"}")
                        }
                    }
                }
                // Si se abrió la bolsa y ya estaba reclamada sin que alcanzáramos a tocar, contamos.
                if (tocoCapturar) sinCapturaSeguidos = 0 else sinCapturaSeguidos++
                tocoCapturar = false
            }
            // Puede haber varias bolsas una al lado de otra: después de reclamar, pasar a la de la derecha.
            if (deslizadas < 25 && intentoDeslizarPara != lastResult && now - resultadoAt > 250) {
                intentoDeslizarPara = lastResult; deslizadas++
                val pager = nodes.firstOrNull { n ->
                    n.className?.contains("ScrollView") != true &&
                    n.actionList?.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id } == true &&
                    Rect().also { n.getBoundsInScreen(it) }.let { it.width() > screen.width() / 2 && it.height() < screen.height() * 0.95 }
                }
                if (pager == null || !pager.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    val y = screen.height() * 0.45f
                    gesture(Path().apply { moveTo(screen.width() * 0.85f, y); lineTo(screen.width() * 0.15f, y) }, 220)
                }
                requestScan(700); return
            }
            val cerrar = nodes.firstOrNull { txt(it) == "Cerrar" }
            if (cerrar != null && now - lastClick > 600 && now - resultadoAt > 900) {
                lastClick = now; tap(cerrar); deslizadas = 0
                // Puede haber más bolsas en el mismo live: reiniciamos la espera y seguimos revisando.
                ultimaBolsa = now
                if (sinCapturaSeguidos >= 2) { doneLive = lastLiveKey; doneAt = now; log("No quedan bolsas por reclamar en '$lastLiveKey'") }
            }
            requestScan(300)
            return
        }
        if (all.contains("Transmisión finalizada")) {           // el live se acabó: salir y seguir buscando
            if (now - lastClick > 1000) {
                lastClick = now; marcarVisitado(lastLiveKey, now)
                performGlobalAction(GLOBAL_ACTION_BACK)
                volviALista()
                log("Transmisión finalizada en '$lastLiveKey', vuelvo a la lista")
            }
            requestScan(600); return
        }
        if (all.contains("Recogiendo")) { pararRafaga(); ultimaBolsa = now; requestScan(100); return }
        if (!isPopup) { ultSecs = null; ceroAt = 0L }
        if (isPopup) {
            ultimaBolsa = now; aperturasSinPopup = 0; intentoDeslizarPara = ""
            val btn = nodes.filter { n -> val t = txt(n); n.className?.endsWith("Button") == true &&
                    btnWords.containsMatchIn(t) && !t.startsWith("Cerrar") && !t.startsWith("Responder") }
                .minByOrNull { val r = Rect(); it.getBoundsInScreen(r); r.width() * r.height() }
            if (btn != null) {
                val secs = parseSecs(txt(btn))
                val rb = Rect(); btn.getBoundsInScreen(rb); btnX = rb.exactCenterX(); btnY = rb.exactCenterY()
                if (secs != null) {
                    // Momento exacto en que el contador cambia de número = ese número de segundos para llegar a 0.
                    if (secs != ultSecs) { ceroAt = now + secs * 1000L; ultSecs = secs }
                    // Ráfaga de toques en el botón desde 1,2 s antes de llegar a 0 (sin esperar a leer la pantalla).
                    if (ceroAt - now < 1200 && !rafaga) iniciarRafaga()
                } else if (!rafaga) iniciarRafaga()
                when {
                    secs == null -> {                       // "Capturar": tocar YA
                        if (capturarDesde == 0L) capturarDesde = now
                        if (now - capturarDesde > 2500) {   // no pasa nada (live terminado): cerrar con la X y seguir
                            capturarDesde = 0L
                            nodes.firstOrNull { txt(it) == "Cerrar" }?.let { tap(it) }
                            marcarVisitado(lastLiveKey, now); doneLive = lastLiveKey; doneAt = now
                            ultimaBolsa = now - 4000
                            log("Capturar no respondió en '$lastLiveKey', cierro con la X")
                            requestScan(500); return
                        }
                        if (now - lastClick > 50) { lastClick = now; tocoCapturar = true; tap(btn); log("TOQUE: '${txt(btn).lines().last()}'") }
                        requestScan(50)
                    }
                    secs <= 4 -> {                          // desde 4 s antes: tocar seguido para no perder ni un segundo
                        if (now - lastClick > 90) { lastClick = now; tocoCapturar = true; tap(btn) }
                        requestScan(if (secs <= 1) 20 else 40)
                    }
                    else -> requestScan(if (secs <= 8) 100 else if (secs <= 15) 300 else 1000)
                }
            } else {
                if (all != lastResult) { lastResult = all; log("POPUP desconocido: ${all.replace("\n", " | ").take(300)}") }
                // Sin conteo ni botón conocido: tocar el botón grande de la bolsa de todas formas.
                val otro = nodes.filter { n -> val t = txt(n); n.className?.endsWith("Button") == true &&
                        !t.startsWith("Cerrar") && !t.startsWith("Responder") && !t.startsWith("Seguir") && parseSecs(t) == null }
                    .maxByOrNull { val r = Rect(); it.getBoundsInScreen(r); r.width() * r.height() }
                if (otro != null && now - lastClick > 120) { lastClick = now; tocoCapturar = true; tap(otro) }
                requestScan(80)
            }
            return
        }

        val inLive = nodes.any { n -> liveMarkers.any { txt(n).startsWith(it) } }
        val tabVivo = nodes.firstOrNull { txt(it).startsWith("EN VIVO") && txt(it).contains("Pestaña") }
        // Solo la sección EN VIVO: pestaña EN VIVO + sus filtros (Recientes / Todos) + tarjetas de lives.
        val filtrosVivo = nodes.any { txt(it) == "Recientes" } && nodes.any { txt(it) == "Todos" }
        val enLista = tabVivo != null && (tabVivo.isSelected || filtrosVivo) && nodes.any { esTarjeta(it) }
        if (!inLive) {
            if (enLista && Prefs.saltar(this)) scanList(nodes, screen, now)
            return
        }

        // ===== 2) Dentro de un live =====
        val live = liveName(nodes)
        if (live != lastLiveKey) {
            lastLiveKey = live; liveSince = now; ultimaBolsa = 0L
            sinCapturaSeguidos = 0; tocoCapturar = false; aperturasSinPopup = 0
            accion = Accion.NADA                     // entramos bien: la lista empieza de cero al volver
        }
        // Ícono de la bolsa: View clicable con solo un número, arriba a la izquierda.
        val icon = nodes.firstOrNull {
            val r = Rect(); it.getBoundsInScreen(r)
            it.isClickable && txt(it).matches(Regex("\\d{1,2}")) &&
                r.left < screen.width() * 0.15 && r.top > screen.height() * 0.1 && r.top < screen.height() * 0.3 &&
                r.width() in 30..160
        }
        val yaHecho = live == doneLive && now - doneAt < 30000
        if (icon != null && !yaHecho) {
            ultimaBolsa = now
            if (now - lastClick > 1200) {
                lastClick = now
                if (++aperturasSinPopup > 4) {          // lo tocamos y no abre: no insistir
                    doneLive = live; doneAt = now; log("El ícono de bolsa no abre en '$live'")
                } else { tap(icon); log("Abriendo bolsa en '$live'") }
            }
            requestScan(150)
            return
        }

        // Sin bolsa visible: los regalos tardan 4-5 s en cargar. Seguimos revisando cada 200 ms y
        // solo salimos cuando pasan 5 s seguidos sin ver ninguna bolsa (puede haber 2, 3, 4… en un live).
        val desde = maxOf(liveSince, ultimaBolsa)
        // Si entramos porque la tarjeta decía "Recompensas", hay bolsa: se espera más (hasta 12 s) antes de rendirse.
        val espera = if (ultimaBolsa == 0L && entroConEtiqueta) 12000 else 6000
        if (Prefs.saltar(this) && now - desde > espera && now - lastSwipe > 1500) {
            lastSwipe = now
            if (ultimaBolsa == 0L && entroConEtiqueta) {
                // Para revisar a distancia: qué había arriba a la izquierda cuando no encontramos el ícono.
                val arriba = nodes.filter { val r = Rect(); it.getBoundsInScreen(r); r.top < screen.height() * 0.4 && r.left < screen.width() * 0.4 && txt(it).isNotEmpty() }
                    .take(12).joinToString(" | ") { val r = Rect(); it.getBoundsInScreen(r); "${txt(it).replace("\n", "/").take(25)}${if (it.isClickable) "*" else ""}@${r.left},${r.top},${r.width()}" }
                log("SIN ICONO en '$live': $arriba")
            }
            marcarVisitado(live, now)
            performGlobalAction(GLOBAL_ACTION_BACK)
            volviALista()
            log("Sin más bolsas en '$live', vuelvo a la lista")
        }
        requestScan(200)
    }

    // ---------- Ráfaga de toques en "Capturar" ----------
    private var btnX = 0f; private var btnY = 0f
    private var ultSecs: Int? = null
    private var ceroAt = 0L
    private var rafaga = false
    private var rafagaHasta = 0L
    private val rafagaRunnable = object : Runnable {
        override fun run() {
            if (!rafaga) return
            val now = SystemClock.uptimeMillis()
            if (now > rafagaHasta || btnX <= 0f) { pararRafaga(); return }
            try { gesture(Path().apply { moveTo(btnX, btnY) }, 1) } catch (_: Throwable) {}
            tocoCapturar = true
            h.postDelayed(this, 35)
        }
    }
    private fun iniciarRafaga() {
        rafaga = true; rafagaHasta = SystemClock.uptimeMillis() + 4500
        h.removeCallbacks(rafagaRunnable); h.post(rafagaRunnable)
    }
    private fun pararRafaga() { if (rafaga) { rafaga = false; h.removeCallbacks(rafagaRunnable) } }

    private fun volviALista() { accion = Accion.NADA; claveAntes = ""; lastLiveKey = ""; deslizadas = 0 }

    /** Marca el live como visitado por su nombre dentro del live Y por el nombre de la tarjeta por la que entramos,
     *  así no vuelve a entrar al mismo live una y otra vez aunque los nombres no coincidan exactamente. */
    private fun marcarVisitado(nombre: String, now: Long) {
        if (nombre.isNotEmpty()) visitados[nombre] = now
        if (entrandoA.isNotEmpty()) visitados[entrandoA] = now
    }

    /** Lee la cantidad ganada del resultado ("Obtuviste … 10 …"). */
    /** GOSH escribe los números al estilo inglés: "1,756" = mil setecientos; "0.261" = cero coma 261 (BC con decimales). */
    private fun cantidadGanada(all: String): Double? {
        val num = "\\d[\\d,]*(?:\\.\\d+)?"
        val tras = Regex("(?:Obtuviste|Has obtenido|Felicidades)[^\\d]{0,60}?($num)").find(all)?.groupValues?.get(1)
        val linea = all.lines().map { it.trim().removePrefix("+").removePrefix("x").removePrefix("×").trim() }
            .firstOrNull { it.matches(Regex(num)) }
        val s = (tras ?: linea) ?: return null
        return s.replace(",", "").toDoubleOrNull()?.takeIf { it > 0 && it <= 10_000_000 }
    }

    /** Deja todo listo para empezar de cero (al encender desde el botón flotante). */
    private fun reiniciar() {
        accion = Accion.NADA; claveAntes = ""; pasosSubiendo = 0; shotBusy = false; finIntentos = 0
        capturarDesde = 0L; lastResult = ""; lastLiveKey = ""; intentosEntrar.clear(); deslizadas = 0; ultimoTick = 0L; vistosDesdeRecarga.clear()
    }

    // ===== 3) Lista "EN VIVO" =====
    private enum class Accion { NADA, BAJAR, SUBIR, RECARGAR, ENTRAR, ESPERAR }
    private var finIntentos = 0
    private var ultimoTick = 0L
    private var resultadoAt = 0L
    private var deslizadas = 0
    private var intentoDeslizarPara = ""
    private var accion = Accion.NADA
    private var accionAt = 0L
    private var claveAntes = ""
    private var pasosSubiendo = 0
    private var entrandoA = ""
    private var entroConEtiqueta = false
    private val intentosEntrar = HashMap<String, Int>()
    private var ultimaBolsa = 0L
    private var sinCapturaSeguidos = 0
    private var tocoCapturar = false
    private var aperturasSinPopup = 0
    private val visitados = HashMap<String, Long>()
    private var shotBusy = false
    private var shotAt = 0L

    private data class Tarjeta(val r: Rect, val nombre: String, val etiqueta: Boolean)

    private fun scanList(nodes: List<AccessibilityNodeInfo>, screen: Rect, now: Long) {
        if (visitados.size > 200) visitados.entries.removeAll { now - it.value > 120000 }
        // Esperar a que termine la acción anterior (deslizar, recargar, entrar) antes de decidir otra.
        val espera = when (accion) { Accion.BAJAR -> 650L; Accion.SUBIR -> 350L; Accion.RECARGAR -> 2500L; Accion.ENTRAR -> 2500L; Accion.ESPERAR -> 1000L; Accion.NADA -> 0L }
        if (now - accionAt < espera) { requestScan(espera - (now - accionAt) + 20); return }

        val navTop = (nodes.firstOrNull { txt(it) == "Inicio" }?.let { Rect().also { r -> it.getBoundsInScreen(r) }.top }) ?: (screen.height() * 0.93).toInt()
        val premios = nodes.filter { txt(it) == "Recompensas" }.map { Rect().also { r -> it.getBoundsInScreen(r) } }
        val cards = nodes.filter { esTarjeta(it) }.mapNotNull { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.top < screen.height() * 0.15 || r.top + 60 > navTop || r.width() < 100) return@mapNotNull null
            Tarjeta(r, txt(n).lines().last().trim(), premios.any { p -> r.contains(p.centerX(), p.centerY()) })
        }
        val cargando = nodes.any { txt(it).startsWith("Cargando") }
        // La lista de lives (ScrollView de Flutter). Flutter solo ofrece "desplazar hacia adelante/atrás"
        // cuando de verdad se puede: así sabemos con certeza si estamos al final o arriba del todo.
        val lista = nodes.firstOrNull { it.className?.endsWith("ScrollView") == true && it.className?.contains("Horizontal") != true }

        // ¿Intentamos entrar a un live y seguimos en la lista? El toque no funcionó.
        if (accion == Accion.ENTRAR) {
            val n = (intentosEntrar[entrandoA] ?: 0) + 1
            intentosEntrar[entrandoA] = n
            if (n >= 2) { visitados[entrandoA] = now; intentosEntrar.remove(entrandoA); log("No pude entrar a '$entrandoA', lo salto") }
            accion = Accion.NADA
        }

        // Captura de pantalla solo como respaldo para tarjetas sin la etiqueta "Recompensas".
        // (pesada: copia toda la pantalla en memoria; como mucho una vez cada 4 s)
        if (Build.VERSION.SDK_INT >= 30 && cards.none { it.etiqueta && libre(it.nombre, now) } && (shotBusy || now - shotAt > 4000)) {
            if (shotBusy && now - shotAt < 2000) { requestScan(100); return }
            shotBusy = true; shotAt = now
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(res: AccessibilityService.ScreenshotResult) {
                    shotBusy = false
                    var conColor: Tarjeta? = null
                    try {
                        val hb = res.hardwareBuffer
                        val bmp = try { Bitmap.wrapHardwareBuffer(hb, res.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) } finally { hb.close() }
                        if (bmp != null) {
                            conColor = cards.firstOrNull { c ->
                                libre(c.nombre, SystemClock.uptimeMillis()) &&
                                    naranjas(bmp, c.r.right - 62, c.r.top + 2, c.r.right - 4, c.r.top + 62).also {
                                        if (Prefs.diag(this@BolsaService) && it >= 100) log("lista: '${c.nombre}' naranja=$it")
                                    } >= 300
                            }
                            bmp.recycle()
                        }
                    } catch (t: Throwable) { log("ERROR captura: $t") }
                    try { if (Prefs.auto(this@BolsaService)) decidirLista(cards, conColor, cargando, screen, navTop, lista) }
                    catch (t: Throwable) { log("ERROR lista: $t") }
                }
                override fun onFailure(code: Int) {
                    shotBusy = false
                    try { if (Prefs.auto(this@BolsaService)) decidirLista(cards, null, cargando, screen, navTop, lista) }
                    catch (t: Throwable) { log("ERROR lista: $t") }
                }
            })
        } else decidirLista(cards, null, cargando, screen, navTop, lista)
    }

    private fun libre(nombre: String, now: Long) = visitados[nombre]?.let { now - it > 60000 } ?: true

    private fun decidirLista(cards: List<Tarjeta>, conColor: Tarjeta?, cargando: Boolean, screen: Rect, navTop: Int, lista: AccessibilityNodeInfo?) {
        val now = SystemClock.uptimeMillis()
        val objetivo = cards.firstOrNull { it.etiqueta && libre(it.nombre, now) } ?: conColor
        if (objetivo != null) {
            // Toque real en la tarjeta (las de GOSH no siempre aceptan el clic de accesibilidad).
            val y = minOf(objetivo.r.top + objetivo.r.height() * 0.35f, navTop - 30f)
            gesture(Path().apply { moveTo(objetivo.r.exactCenterX(), y) }, 50)
            accion = Accion.ENTRAR; accionAt = now; entrandoA = objetivo.nombre; entroConEtiqueta = objetivo.etiqueta
            pasosSubiendo = 0
            log("Bolsa en '${objetivo.nombre}' (${if (objetivo.etiqueta) "Recompensas" else "color"}), entrando")
            requestScan(2520L)
            return
        }

        val cx = screen.width() / 2f
        val h = screen.height().toFloat()
        lista?.refresh()
        val acciones = lista?.actionList?.map { it.id } ?: emptyList()
        val puedeBajar = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id in acciones
        val puedeSubir = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id in acciones
        val conAcciones = lista != null && (puedeBajar || puedeSubir)

        // Si la lista ya no puede bajar más (y no está cargando más lives), llegamos al final.
        // Sin datos de la lista usamos la comparación de antes, pero exigiendo 3 intentos seguidos.
        val clave = cards.joinToString("|") { "${it.nombre}@${it.r.top}" }
        var siguiente: Accion = if (conAcciones) {
            when (accion) {
                Accion.SUBIR -> if (puedeSubir && pasosSubiendo < 30) Accion.SUBIR else Accion.RECARGAR
                else -> if (puedeBajar) Accion.BAJAR
                        else if (cargando || accion == Accion.RECARGAR) { finIntentos++; if (finIntentos >= 3) Accion.SUBIR else Accion.ESPERAR }
                        else Accion.SUBIR
            }
        } else {
            when (accion) {
                Accion.SUBIR -> if ((clave == claveAntes && pasosSubiendo >= 2) || pasosSubiendo >= 25) Accion.RECARGAR else Accion.SUBIR
                else -> {
                    finIntentos = if (accion == Accion.BAJAR && clave == claveAntes && !cargando) finIntentos + 1 else 0
                    if (finIntentos >= 3) Accion.SUBIR else Accion.BAJAR
                }
            }
        }
        // Solo se revisan los primeros 30 lives de arriba: si ya se vieron 30 sin bolsa, subir y recargar.
        cards.forEach { vistosDesdeRecarga.add(it.nombre) }
        if (siguiente == Accion.BAJAR && vistosDesdeRecarga.size >= MAX_LIVES) {
            log("Revisados ${vistosDesdeRecarga.size} lives de arriba sin bolsa, subiendo a recargar")
            siguiente = Accion.SUBIR
        }
        if (siguiente != Accion.ESPERAR && siguiente != Accion.SUBIR) finIntentos = if (siguiente == Accion.BAJAR && conAcciones) 0 else finIntentos
        if (siguiente == Accion.SUBIR && accion != Accion.SUBIR) { log("Final de la lista, subiendo para recargar"); finIntentos = 0 }
        if (siguiente == Accion.RECARGAR) log("Arriba del todo, recargando lista")
        claveAntes = clave
        accion = siguiente; accionAt = now
        when (siguiente) {
            Accion.BAJAR -> {
                pasosSubiendo = 0
                if (!(conAcciones && lista!!.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)))
                    gesture(Path().apply { moveTo(cx, h * 0.72f); lineTo(cx, h * 0.32f) }, 280)
            }
            Accion.SUBIR -> {
                pasosSubiendo++
                if (!(conAcciones && lista!!.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)))
                    gesture(Path().apply { moveTo(cx, h * 0.25f); lineTo(cx, h * 0.9f) }, 110)
            }
            Accion.RECARGAR -> { pasosSubiendo = 0; vistosDesdeRecarga.clear(); gesture(Path().apply { moveTo(cx, h * 0.22f); lineTo(cx, h * 0.8f) }, 500) }
            else -> {}
        }
        requestScan(when (siguiente) { Accion.BAJAR -> 670L; Accion.SUBIR -> 370L; Accion.ESPERAR -> 1020L; else -> 2520L })
    }

    /** Tarjeta de live en la lista: Button con "EN VIVO" en su descripción (o el formato viejo "N viendo"). */
    private fun esTarjeta(n: AccessibilityNodeInfo): Boolean {
        if (n.className?.endsWith("Button") != true) return false
        val l = txt(n).lines()
        return l.size >= 3 && (l.any { it.startsWith("EN VIVO") } || l[0].contains(" viendo"))
    }

    /** Cuenta píxeles naranja-amarillo (paracaídas) en una zona; excluye el rosa/rojo del ícono PK. */
    private fun naranjas(b: Bitmap, x1: Int, y1: Int, x2: Int, y2: Int): Int {
        var c = 0
        val hsv = FloatArray(3)
        for (y in maxOf(0, y1) until minOf(b.height, y2) step 2)
            for (x in maxOf(0, x1) until minOf(b.width, x2) step 2) {
                android.graphics.Color.colorToHSV(b.getPixel(x, y), hsv)
                if (hsv[0] in 25f..48f && hsv[1] > 0.55f && hsv[2] > 0.75f) c++
            }
        return c * 4
    }

    /** Nombre del streamer: el desc clicable arriba a la izquierda junto a la foto. */
    private fun liveName(nodes: List<AccessibilityNodeInfo>): String {
        val n = nodes.firstOrNull {
            val r = Rect(); it.getBoundsInScreen(r)
            r.top < 150 && r.left in 80..300 && txt(it).isNotEmpty() && it.isClickable
        }
        return n?.let { txt(it) } ?: ""
    }

    // ---------- utilidades ----------

    private val invisibles = Regex("[\u200B-\u200D\uFEFF]")
    private fun txt(n: AccessibilityNodeInfo): String =
        (n.text?.toString() ?: n.contentDescription?.toString() ?: "").replace(invisibles, "").trim()

    private fun parseSecs(s: String): Int? {
        val m = timerRx.find(s) ?: return null
        return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }

    private fun flatten(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (n == null) return
        out.add(n)
        for (i in 0 until n.childCount) flatten(n.getChild(i), out)
    }

    private fun tap(n: AccessibilityNodeInfo) {
        if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
        val r = Rect(); n.getBoundsInScreen(r)
        gesture(Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, 40)
    }

    private fun swipeUp(s: Rect) {
        val x = s.width() / 2f
        gesture(Path().apply { moveTo(x, s.height() * 0.5f); lineTo(x, s.height() * 0.12f) }, 160)
    }

    private fun gesture(p: Path, ms: Long) {
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null)
    }

    private fun maybeDump(pkg: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastDump < 1500) return
        lastDump = now
        val root = rootInActiveWindow ?: return
        val body = StringBuilder()
        dumpNode(root, 0, body)
        val key = body.toString().replace(Regex("\\d"), "")
        if (key == lastDumpKey) return
        lastDumpKey = key
        val texto = "=== ${stamp()} paquete=$pkg ===\n$body"
        try { io.execute {
            try {
                val dir = File(filesDir, "dumps").apply { mkdirs() }
                File(dir, "pantalla_${System.currentTimeMillis()}.txt").writeText(texto)
                dir.listFiles()?.sortedBy { it.name }?.dropLast(120)?.forEach { it.delete() }
            } catch (_: Throwable) {}
        } } catch (_: Throwable) {}
    }

    private fun dumpNode(n: AccessibilityNodeInfo?, d: Int, sb: StringBuilder) {
        if (n == null || d > 40) return
        val r = Rect(); n.getBoundsInScreen(r)
        sb.append("  ".repeat(d)).append(n.className?.toString()?.substringAfterLast('.'))
        n.viewIdResourceName?.let { sb.append(" id=").append(it) }
        n.text?.let { sb.append(" text='").append(it).append("'") }
        n.contentDescription?.let { sb.append(" desc='").append(it).append("'") }
        if (n.isClickable) sb.append(" [click]")
        n.actionList?.let { l ->
            if (l.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id }) sb.append(" [baja]")
            if (l.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id }) sb.append(" [sube]")
        }
        sb.append(" ").append(r.toShortString()).append('\n')
        for (i in 0 until n.childCount) dumpNode(n.getChild(i), d + 1, sb)
    }

    // Todo lo que escribe archivos va en un hilo aparte: si el hilo principal se traba,
    // Android marca el servicio como "No funciona" y lo apaga.
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun log(msg: String) {
        val linea = "${stamp()} $msg\n"
        try {
            io.execute {
                try {
                    val f = File(filesDir, "registro.txt")
                    // Que el registro no crezca sin límite toda la noche: se queda con lo último.
                    if (f.length() > 300_000) { val t = f.readText(); f.writeText(t.substring(t.length - 150_000)) }
                    f.appendText(linea)
                } catch (_: Throwable) {}
                Cuenta.encolar(this, "log", msg)
            }
        } catch (_: Throwable) {}
    }

    private var avisoSinCuenta = 0L
    private fun now0() = System.currentTimeMillis()

    private fun stamp() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
}
