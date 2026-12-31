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
 *  3. (opcional) En la lista EN VIVO entra a los lives con la etiqueta "Recompensas"; si en un live no hay bolsa en 6 s, vuelve a la lista.
 *  4. Si un contador es largo, lo anota (agenda), busca otras bolsas y vuelve a tiempo.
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
    // Modo que elige el administrador para todos los celulares:
    //  medio    = revisa solo los primeros 40 lives y recarga.
    //  completo = baja hasta el final de la lista, sube del todo y recarga.
    private fun modoCompleto() = Prefs.modo(this) == "completo"
    private fun maxLives() = if (modoCompleto()) Int.MAX_VALUE else 40
    private fun maxSubir() = if (modoCompleto()) 400 else 30
    private var modoAntes = ""
    private val vistosDesdeRecarga = HashSet<String>()
    private var ultimaGananciaAt = 0L
    private var lastLogTap = 0L
    private var lastDumpKey = ""
    private val timerRx = Regex("(\\d{1,2}):(\\d{2})")
    private val liveMarkers = listOf("Rango", "Galería de regalos", "Di algo", "Solo seguidores")

    override fun onServiceConnected() {
        log("Servicio conectado")
        // Por qué se había cerrado la app (un celular se reinició 32 veces en una mañana y no se sabía la causa).
        if (android.os.Build.VERSION.SDK_INT >= 30) try {
            (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()?.let {
                log("CIERRE ANTERIOR: motivo ${it.reason}, ${it.description?.take(80) ?: "sin detalle"}, hace ${(System.currentTimeMillis() - it.timestamp) / 1000} s") }
        } catch (_: Throwable) {}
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
        h.postDelayed(capturaRunnable, 60_000)
        h.postDelayed(latidoRunnable, 5_000)
        try { bateria.iniciar() } catch (_: Throwable) {}
        equipo.iniciar()
        h.postDelayed(espacioRunnable, 90_000)
    }

    // Envía capturas y registro de la cuenta al servidor cada 2 minutos.
    private val envioRunnable = object : Runnable {
        override fun run() {
            try { Cuenta.enviar(this@BolsaService, try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Throwable) { "" }) } catch (_: Throwable) {}
            h.postDelayed(this, 120_000)
        }
    }

    // ---------- Capturas de pantalla para diagnóstico (opcional, apagado por defecto) ----------
    // Cada 5 minutos, solo si GOSH está en pantalla, guarda una foto pequeña (la mitad del tamaño, JPG) de lo que
    // se ve, hasta 250 (las más viejas se borran). Todo el trabajo pesado va en el hilo de archivos, no en el
    // principal, para no frenar los toques.
    private val capturaRunnable = object : Runnable {
        override fun run() {
            try { tomarCapturaDiag() } catch (_: Throwable) {}
            try { io.execute { try { Diagnostico.limpiar(this@BolsaService).let { if (it > 0) log("DIAGNÓSTICO: borré $it archivos ya enviados o de una función apagada") } } catch (_: Throwable) {} } } catch (_: Throwable) {}
            h.postDelayed(this, 5 * 60_000L)
        }
    }
    private fun tomarCapturaDiag() {
        if (!Prefs.capturas(this) || Build.VERSION.SDK_INT < 30) return
        if (System.currentTimeMillis() - lastGoshEvent > 10_000) return     // solo GOSH, nunca otras apps
        takeScreenshot(Display.DEFAULT_DISPLAY, io, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(res: AccessibilityService.ScreenshotResult) {
                try {
                    val hb = res.hardwareBuffer
                    val bmp = try { Bitmap.wrapHardwareBuffer(hb, res.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) } finally { hb.close() }
                    if (bmp != null && Prefs.capturas(this@BolsaService)) {      // la pudo apagar mientras se tomaba
                        val chica = Bitmap.createScaledBitmap(bmp, bmp.width / 2, bmp.height / 2, true)
                        val dir = File(filesDir, "capturas").apply { mkdirs() }
                        val nombre = "cap_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
                        File(dir, nombre).outputStream().use { chica.compress(Bitmap.CompressFormat.JPEG, 60, it) }
                        if (chica !== bmp) chica.recycle(); bmp.recycle()
                        dir.listFiles()?.filter { it.name.startsWith("cap_") }?.sortedBy { it.name }?.dropLast(250)?.forEach { it.delete() }
                        log("CAPTURA guardada: $nombre")
                    }
                } catch (t: Throwable) { log("ERROR captura diagnóstico: $t") }
            }
            override fun onFailure(code: Int) {}
        })
    }

    // ---------- Almacenamiento ----------
    // Cada 30 min. No se limpia con una bolsa abierta, ni si alguna abre en menos de 25 s; entonces se intenta al minuto.
    private val espacio by lazy { Espacio(this, { libre, total -> h.post { try { bateria.revisarEspacio(libre, total) } catch (_: Throwable) {} } }) { log(it) } }
    private val espacioRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val libre = System.currentTimeMillis() - lastPopupAt > 5_000 && (agenda.values + ceroAt).none { it - now in -5_000..25_000 }
            try { espacio.revisar(libre) } catch (_: Throwable) {}
            h.postDelayed(this, if (libre) 30 * 60_000L else 60_000L)
        }
    }

    // ---------- Latido ----------
    // La pantalla solo se revisaba cuando GOSH avisaba de un cambio. Si no avisaba (lista vacía por falta de
    // internet, aviso encima, pantalla quieta) el bot quedaba dormido: en los registros hubo ratos de varios
    // minutos sin hacer nada. Ahora, si lleva 4 s sin revisar, revisa. Si GOSH no está en pantalla, scan() no hace nada.
    private var ultimoScan = 0L
    private val latidoRunnable = object : Runnable {
        override fun run() {
            try {
                if (Prefs.auto(this@BolsaService) && SystemClock.uptimeMillis() - ultimoScan > 4000 &&
                    (getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive) requestScan(0)
            } catch (_: Throwable) {}
            h.postDelayed(this, 3_000)
        }
    }

    // ---------- Actualizador ----------
    // Revisa GitHub cada 20 min. Si hay versión nueva la descarga y abre el instalador
    // cuando no está trabajando en GOSH (botón en OFF o GOSH fuera de pantalla), para no cortar una captura.
    private var lastGoshEvent = 0L
    private var updAvisado = 0L
    private val updRunnable = object : Runnable {
        override fun run() {
            try { Trm.actualizar(this@BolsaService) } catch (_: Throwable) {}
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

    override fun onDestroy() { equipo.detener(); try { bateria.detener() } catch (_: Throwable) {}; log("Servicio detenido por Android"); io.shutdown(); h.removeCallbacks(updRunnable); h.removeCallbacks(instalarRunnable); h.removeCallbacks(envioRunnable); h.removeCallbacks(capturaRunnable); h.removeCallbacks(latidoRunnable); h.removeCallbacks(espacioRunnable); hideOverlay(); super.onDestroy() }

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
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false; var delBot = false; var downAt = 0L
        tv.setOnTouchListener { _, ev ->
            try {
            // Toque hecho por el propio bot (no por una persona): no apagar ni mover el botón.
            if (ev.action == MotionEvent.ACTION_DOWN) { downAt = SystemClock.uptimeMillis()
                // Es del bot solo si cae donde el bot acaba de tocar; si no, es una persona y la ráfaga le cede el paso.
                delBot = downAt < botTocaHasta && botZona.contains(ev.rawX, ev.rawY)
                if (!delBot) rafagaPausaHasta = downAt + 1000 }
            if (delBot) return@setOnTouchListener true
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { dx = ev.rawX; dy = ev.rawY; sx = lp.x; sy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(ev.rawX - dx) + Math.abs(ev.rawY - dy) > dp(8)) moved = true
                    lp.x = sx + (ev.rawX - dx).toInt(); lp.y = sy + (ev.rawY - dy).toInt()
                    wm.updateViewLayout(tv, lp)
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) sp.edit().putInt("ov_x", lp.x).putInt("ov_y", lp.y).apply()
                    else if (SystemClock.uptimeMillis() - downAt < 25) { /* toque instantáneo: no es una persona */ }
                    else {
                        Prefs.setAuto(this, !Prefs.auto(this)); paintOverlay()
                        log(if (Prefs.auto(this)) "Encendido desde el botón flotante" else "Apagado desde el botón flotante")
                        if (Prefs.auto(this)) { reiniciar(); requestScan(50) } else { pararRafaga(); intentarInstalar() }
                        bateria.revisar()
                    }
                }
            } } catch (t: Throwable) { log("ERROR botón: $t") }
            true
        }
        try { wm.addView(tv, lp); overlay = tv; paintOverlay() } catch (t: Throwable) { log("No pude mostrar el botón: $t") }
    }

    // ---------- Que los toques del bot no apaguen el botón ----------
    // Los toques que hace el bot (entrar a un live, deslizar la lista, la ráfaga en Capturar) son toques de
    // pantalla de verdad: si el botón ON/OFF estaba en ese lugar, el bot mismo lo apagaba o lo arrastraba.
    // En el diagnóstico salió "Apagado desde el botón flotante" 1,6 s después de entrar a un live.
    // Ahora: mientras el bot toca, el botón ignora toques, y si el toque cae encima del botón, el botón
    // se vuelve "transparente" un momento para que el toque llegue a GOSH.
    @Volatile private var botTocaHasta = 0L
    private val botZona = android.graphics.RectF()      // dónde está tocando el bot
    private var ovTransparenteHasta = 0L
    private fun protegerBoton(p: Path, ms: Long) {
        val ahora = SystemClock.uptimeMillis()
        val b = android.graphics.RectF(); p.computeBounds(b, true)
        val zona = android.graphics.RectF(b).apply { inset(-dp(24).toFloat(), -dp(24).toFloat()) }
        if (ahora < botTocaHasta) botZona.union(zona) else botZona.set(zona)
        botTocaHasta = maxOf(botTocaHasta, ahora + ms + 400)
        val v = overlay ?: return
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        val ov = android.graphics.RectF(lp.x.toFloat(), lp.y.toFloat(), (lp.x + v.width).toFloat(), (lp.y + v.height).toFloat())
        ov.inset(-dp(12).toFloat(), -dp(12).toFloat())
        val toca = android.graphics.RectF.intersects(ov, b) || ov.contains(b.left, b.top)
        if (!toca) return
        ovTransparenteHasta = ahora + ms + 700
        if (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp) } catch (_: Throwable) {}
        }
        h.removeCallbacks(ovRestaurar); h.postDelayed(ovRestaurar, ms + 750)
    }
    private val ovRestaurar = object : Runnable {
        override fun run() {
            val v = overlay ?: return
            val falta = ovTransparenteHasta - SystemClock.uptimeMillis()
            if (falta > 0) { h.postDelayed(this, falta + 20); return }
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            try { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp) } catch (_: Throwable) {}
        }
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
                    else -> { hideOverlay(); pararRafaga() }     // otra app en pantalla: no seguir tocando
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
        ultimoScan = SystemClock.uptimeMillis()
        if (!Prefs.auto(this)) { pararRafaga(); return }
        // Sin cuenta iniciada la app no trabaja (multicuentas).
        if (!Cuenta.activa(this)) { if (now0() - avisoSinCuenta > 600_000) { avisoSinCuenta = now0(); log("Sin cuenta: abre GOSH Bolsas y entra con tu usuario") }; return }
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != GOSH) { pararRafaga(); return }
        val nodes = ArrayList<AccessibilityNodeInfo>(256)
        flatten(root, nodes)
        val now = SystemClock.uptimeMillis()
        val screen = Rect().also { root.getBoundsInScreen(it) }
        val all = nodes.joinToString("\n") { txt(it) }
        if (ultimoTick > 0) Stats.tiempo(this, minOf(now - ultimoTick, 3000L))
        ultimoTick = now

        mirarAnuncio(nodes, screen, now)

        // ===== 1) Popup de la bolsa (GOSH es Flutter: el texto viene en desc) =====
        // (Con la ráfaga en marcha basta el título: GOSH redibuja la ventana justo al llegar a 0 y no se puede parar ahí.)
        val textos = nodes.map { txt(it) }
        val isPopup = Deteccion.esBolsa(textos) || (rafaga && Deteccion.hayTitulo(textos))
        if (isPopup) { lastPopupAt = System.currentTimeMillis(); pantallaConocida() }
        // Recién agendada, la ventana tarda en cerrarse: antes se leía otra vez, sin saber ya de qué live era,
        // y se deslizaba la pantalla mientras salía ("Varias bolsas en ''").
        if (now < saliendoHasta && (isPopup || nodes.any { n -> liveMarkers.any { txt(n).startsWith(it) } })) { requestScan(150); return }
        // Solo el popup de resultado de GOSH: "Depositado en tu saldo…" (ganada) o "…ha sido reclamado / Sé más rápido" (perdida).
        // Antes bastaba "Felicidades" u "Obtuviste" y un mensaje del chat con esas palabras dejaba al bot trabado
        // (en el diagnóstico: 115 resultados falsos en 13 s en el live de Dorainjs).
        // Con varias bolsas en el live, GOSH las pone una al lado de otra (como páginas). La que ya se reclamó
        // sigue en el árbol, fuera de la pantalla, con su "Depositado en…". Antes eso hacía creer que la página
        // nueva (con "Capturar") también era un resultado y no se tocaba. Ahora solo cuenta lo que está a la vista.
        val visTxt = if (isPopup) nodes.filter { enVista(it, screen) }.joinToString("\n") { txt(it) } else all
        val gano = visTxt.contains("Depositado en")
        val perdio = !gano && (visTxt.contains("ha sido reclamado") || visTxt.contains("Sé más rápido"))
        val resultado = gano || perdio
        if (!isPopup || resultado) { capturarDesde = 0L; pararRafaga() }
        if (resultado) {
            // Dos bolsas perdidas seguidas dicen exactamente lo mismo. Antes la segunda se tomaba por un redibujo de la primera y no se
            // anotaba (30 de diciembre: 210 de 210 tocadas sin resultado venían justo después de otra perdida). Si se tocó, es nueva.
            val nueva = tocadaAt > 0L
            tocadaAt = 0L; avisoGosh = ""; menorCero = 0L; volviAtras = false
            if (nueva || visTxt != lastResult) {
                lastResult = visTxt; resultadoAt = now
                // GOSH redibuja el resultado 2 o 3 veces: se anota una sola.
                val resumen = Deteccion.resumenResultado(visTxt)
                if (resumen != ultimoResumen || now - ultimoResumenAt > 6000) log("RESULTADO: $resumen")
                ultimoResumen = resumen; ultimoResumenAt = now
                if (perdio && now - ultimaPerdidaAt > 4000) {
                    ultimaPerdidaAt = now
                    Stats.perdida(this)
                    log("PERDIDA: otro la reclamó primero en '$lastLiveKey'")
                    equipo.resultado(lastLiveKey, false, null, null, fueLlamado())
                }
                if (gano) {
                    // El tipo solo se sabe cuando aparece "Depositado en … saldo BC / saldo de monedas".
                    // Si el popup aún no terminó de dibujarse, se espera al siguiente evento (no se cuenta dos veces).
                    val esBC = when {
                        Regex("saldo\\s+BC").containsMatchIn(visTxt) -> true
                        Regex("saldo de monedas").containsMatchIn(visTxt) -> false
                        else -> null
                    }
                    val cant = cantidadGanada(visTxt)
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
                            equipo.resultado(lastLiveKey, true, if (esBC) "bc" else "monedas", cant, fueLlamado())
                        }
                    }
                }
                // Si se abrió la bolsa y ya estaba reclamada sin que alcanzáramos a tocar, contamos.
                // GOSH redibuja el resultado 2-3 veces: antes cada redibujo contaba como "bolsa ya reclamada"
                // y a la segunda decía "No quedan bolsas" e ignoraba el ícono 30 s (se perdían las demás bolsas
                // del live). Ahora se cuenta una sola vez por bolsa, y solo si nunca se vio su botón.
                if (!resultadoContado) {
                    resultadoContado = true
                    if (tocoCapturar || vioBoton) sinCapturaSeguidos = 0 else sinCapturaSeguidos++
                }
                tocoCapturar = false
            }
            // Varias bolsas una al lado de otra: después de reclamar, pasar YA a la siguiente (antes se esperaba
            // 0,25 s + 0,7 s y, con 3 o más bolsas abiertas a la vez, otros las tomaban primero).
            // ¿Hay otra bolsa a la derecha? (su botón o su título están en el árbol, fuera de la pantalla)
            val hayOtra = nodes.any { n -> !enVista(n, screen) && Rect().also { n.getBoundsInScreen(it) }.centerX() > screen.centerX() &&
                (txt(n).contains("de la suerte") || (n.className?.endsWith("Button") == true && btnWords.containsMatchIn(txt(n)) && !txt(n).startsWith("Cerrar"))) }
            val leido = !gano || now - ultimaGananciaAt < 3000 || now - resultadoAt > 400   // que el monto quede anotado antes de pasar
            if (hayOtra && deslizadas < 25 && intentoDeslizarPara != lastResult && leido) {
                intentoDeslizarPara = lastResult; deslizadas++; resultadoContado = false; vioBoton = false
                pasarBolsa(nodes, screen, true)
                log("Paso a la siguiente bolsa del live (${deslizadas})")
                requestScan(250); return
            }
            val cerrar = nodes.firstOrNull { txt(it) == "Cerrar" }
            if (cerrar != null && now - lastClick > 600 && now - resultadoAt > (if (hayOtra) 900 else 450)) {
                lastClick = now; cerradaAt = now; tap(cerrar); deslizadas = 0; resultadoContado = false; vioBoton = false
                // Puede haber más bolsas en el mismo live: reiniciamos la espera y seguimos revisando.
                ultimaBolsa = now
                if (sinCapturaSeguidos >= 2) { doneLive = lastLiveKey; doneAt = now; log("No quedan bolsas por reclamar en '$lastLiveKey'") }
            }
            requestScan(300)
            return
        }
        if (all.contains("Transmisión finalizada")) {           // el live se acabó: salir y seguir buscando
            if (now - lastClick > 1000) {
                lastClick = now; marcarVisitado(lastLiveKey, now); agenda.remove(lastLiveKey)
                performGlobalAction(GLOBAL_ACTION_BACK)
                log("Transmisión finalizada en '$lastLiveKey', vuelvo a la lista")
                volviALista()
            }
            requestScan(600); return
        }
        // "Recogiendo..." es el botón de la bolsa mientras GOSH procesa el toque. Antes bastaba la palabra
        // en cualquier parte (había un live llamado "Recogiendo pal aguinaldo" que lo confundía).
        if (isPopup && nodes.any { n -> txt(n).lines().any { recogiendoRx.matches(it.trim()) } }) {
            // GOSH recibió el toque: el plazo para ver el resultado cuenta desde aquí (visto en cegar, 9:43 p. m.: pasó a la siguiente sin anotarse).
            pararRafaga(); ultimaBolsa = now; tocadaAt = now; requestScan(100); return
        }
        if (!isPopup) { volviAtras = false; ultSecs = null; ceroAt = 0L; popupRaroDesde = 0L; cambiosPagina = 0; menorCero = 0L }
        // Se tocó la bolsa y la ventana se cerró sin decir si se ganó o se perdió: se anota lo que haya dicho GOSH.
        if (tocadaAt > 0L) {
            nodes.firstOrNull { !it.isClickable && avisoGoshRx.containsMatchIn(txt(it)) }?.let { avisoGosh = txt(it).lines().first().take(60) }
            if (!isPopup && now - tocadaAt > 2500) {
                log("SIN RESULTADO en '$lastLiveKey' después de tocar la bolsa" + if (avisoGosh.isEmpty()) "" else ": $avisoGosh")
                tocadaAt = 0L; avisoGosh = ""
            }
        }
        if (isPopup) {
            ultimaBolsa = now; aperturasSinPopup = 0; intentoDeslizarPara = ""
            // Varias bolsas en el mismo live salen una al lado de otra: la de la derecha queda casi fuera de la
            // pantalla (ej. "Dibuja en 01:59" en [701..720]). Antes se elegía el botón más pequeño, que era ESE,
            // y el bot se quedaba esperando 2 minutos con "Capturar" a la vista sin tocarlo.
            // Ahora solo cuentan los botones que se ven completos, y "Capturar" (sin contador) va primero.
            val candidatos = nodes.filter { n -> val t = txt(n); n.className?.endsWith("Button") == true &&
                    btnWords.containsMatchIn(t) && !t.startsWith("Cerrar") && !t.startsWith("Responder") }
            val visibles = candidatos.filter { val r = Rect(); it.getBoundsInScreen(r)
                r.width() >= 100 && r.left >= screen.left - 2 && r.right <= screen.right + 2 && enVista(it, screen) }
            val btn = (visibles.ifEmpty { candidatos })
                .minWithOrNull(compareBy<AccessibilityNodeInfo> { if (parseSecs(txt(it)) == null) 0 else 1 }
                    .thenBy { val r = Rect(); it.getBoundsInScreen(r); r.width() * r.height() })
            if (btn != null) {
                popupRaroDesde = 0L
                val secs = parseSecs(txt(btn))
                val rb = Rect(); btn.getBoundsInScreen(rb); btnX = rb.exactCenterX()
                // Un poco arriba del centro: al salir el premio, "Ver lista de recompensas" queda justo donde estaba el centro
                // del botón, y el último toque de la ráfaga abría esa lista (visto en el diagnóstico).
                btnY = rb.top + rb.height() * 0.3f
                // En los lives que ya se siguen, GOSH entrega la tarjeta completa como un solo botón, tan alta como la pantalla:
                // ese 30 % caía por encima de la tarjeta y la ráfaga no tocaba "Capturar" (visto en el diagnóstico de la 0.22).
                if (Deteccion.hayTitulo(listOf(txt(btn)))) {
                    val imgs = (0 until btn.childCount).mapNotNull { i -> btn.getChild(i) }.map { c ->
                        val r = Rect(); c.getBoundsInScreen(r); Triple(r.exactCenterY(), r.width(), r.height()) }
                    btnY = Deteccion.alturaBoton(rb.exactCenterY(), rb.width(), imgs)
                }
                // Bolsas seguidas: al llegar a 0, GOSH a veces cambia solo a la siguiente, con su contador largo. Antes el bot la
                // agendaba y se salía en ese instante, sin ver el premio de la que acababa de abrir (42 casos el 30 de diciembre).
                // Ahora espera 2,5 s después del último toque y, si la anterior sigue al lado, vuelve a ella.
                if (secs != null && Deteccion.esperarResultado(secs, if (tocadaAt > 0L) now - tocadaAt else -1L)) {
                    pararRafaga()
                    if (!volviAtras && now - tocadaAt > 400 && pasador(nodes, false) != null) {
                        volviAtras = true; log("Bolsas seguidas en '$lastLiveKey': miro la que acaba de abrir")
                        pasarBolsa(nodes, screen, false)
                    }
                    requestScan(100); return
                }
                if (secs != null && secs > 5 && tocadaAt > 0L) {
                    log("SIN RESULTADO en '$lastLiveKey': GOSH pasó a la siguiente bolsa (abre en ${mmss(secs)}; miré la anterior: ${if (volviAtras) "sí" else "no estaba al lado"})")
                    tocadaAt = 0L; avisoGosh = ""
                }
                // Varias bolsas: GOSH a veces pone delante la que abre más tarde. Antes el bot solo miraba esa y se iba,
                // aunque la de al lado abriera en segundos (603 de unas 8.000 vueltas en 3 días).
                if (secs != null && !rafaga && cambiosPagina < 6) {
                    val otras = candidatos.filter { it !== btn && !enVista(it, screen) }.mapNotNull { n ->
                        val s = parseSecs(txt(n)) ?: if (txt(n).contains("Capturar")) 0 else null
                        val r = Rect(); n.getBoundsInScreen(r); s?.let { it to (r.centerX() > screen.centerX()) } }
                    // Los demás celulares también se enteran de las bolsas de al lado, cada una con su hora.
                    otras.forEach { if (it.first > 0) equipo.bolsa(lastLiveKey, entrandoA, it.first, if (iconoLive == lastLiveKey) iconoCuantas else 1) }
                    val hora = agenda.entries.firstOrNull { it.key == lastLiveKey || mismoLive(it.key, lastLiveKey) }?.value
                    // La que abre primero de todas las que se han visto en esta ventana. GOSH a veces cambia de página solo y la
                    // más pronta deja de verse: antes se anotaba la hora de la otra (visto: abría en 0:47 y se agendó a 2:54).
                    (otras.map { it.first } + secs).filter { it > 0 }.minOrNull()?.let { val z = now + it * 1000L
                        if (menorCero < now || z < menorCero) menorCero = z }
                    val adelante = Deteccion.otraPagina(secs, otras, hora?.let { ((it - now) / 1000).toInt() }, pasador(nodes, true) != null)
                        ?: if (secs > 5 && menorCero < now + (secs - 8) * 1000L) (when { pasador(nodes, false) != null -> false; pasador(nodes, true) != null -> true; else -> null }) else null
                    if (adelante != null) {
                        cambiosPagina++; ultSecs = null; ceroAt = 0L
                        log("Varias bolsas en '$lastLiveKey': esta abre en ${mmss(secs)}, paso a la de al lado")
                        pasarBolsa(nodes, screen, adelante)
                        requestScan(400); return
                    }
                }
                btnNodo = btn; vioBoton = true; resultadoContado = false
                // Ya estamos frente a la bolsa: deja de estar agendada (antes quedaba y decía "no alcancé a volver").
                if (lastLiveKey.isNotEmpty()) agenda.keys.filter { it == lastLiveKey || mismoLive(it, lastLiveKey) }.forEach { agenda.remove(it) }
                if (secs != null) {
                    // Momento exacto en que el contador cambia de número = ese número de segundos para llegar a 0.
                    if (secs != ultSecs) { ceroAt = now + secs * 1000L; ultSecs = secs }
                    equipo.bolsa(lastLiveKey, entrandoA, secs, if (iconoLive == lastLiveKey) iconoCuantas else 1)
                    // Contador largo: mejor ir a buscar otras bolsas y volver a tiempo (ver "agenda").
                    if (debeSalirAEsperar(now, secs)) {
                        val abre = if (menorCero > now + 5_000 && menorCero < ceroAt) menorCero else ceroAt
                        if (equipo.activo && soltada(lastLiveKey, now)) log("EQUIPO: salgo de '$lastLiveKey', voy a la otra bolsa")
                        else {
                            agenda[lastLiveKey] = abre
                            if (entrandoA.isNotEmpty()) aliasTarjeta[lastLiveKey] = entrandoA
                            log("AGENDA: '$lastLiveKey' abre en ${mmss(((abre - now) / 1000).toInt())}; busco otras bolsas y vuelvo a tiempo")
                        }
                        pararRafaga(); ultSecs = null; ceroAt = 0L; menorCero = 0L; saliendoHasta = now + 1200; tocadaAt = 0L
                        nodes.firstOrNull { txt(it) == "Cerrar" }?.let { tap(it) }
                        h.postDelayed({ try { if (Prefs.auto(this) && rootInActiveWindow?.packageName?.toString() == GOSH) performGlobalAction(GLOBAL_ACTION_BACK) } catch (_: Throwable) {} }, 350)
                        volviALista(); lastSwipe = now
                        requestScan(900); return
                    }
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
                        if (now - lastClick > 50) { lastClick = now; tocoCapturar = true; tocadaAt = now; avisoGosh = ""; tocarBolsa(btn); log("TOQUE: '${txt(btn).lines().last()}'") }
                        requestScan(50)
                    }
                    secs <= 4 -> {                          // desde 4 s antes: tocar seguido para no perder ni un segundo
                        if (now - lastClick > 90) { lastClick = now; tocoCapturar = true; if (secs <= 1) tocadaAt = now; tocarBolsa(btn) }
                        requestScan(if (secs <= 1) 20 else 40)
                    }
                    else -> requestScan(if (secs <= 8) 100 else if (secs <= 15) 300 else 1000)
                }
            } else {
                // Bolsa abierta sin un botón conocido (casi siempre es que GOSH aún la está dibujando). Antes se tocaba
                // el botón más grande de la pantalla a ciegas. Ahora se espera y, si sigue igual 4 s, se cierra con la X.
                // Al registro van solo los textos de los botones, nunca lo que dice el chat.
                if (popupRaroDesde == 0L) popupRaroDesde = now
                else if (now - popupRaroDesde > 4000) {
                    popupRaroDesde = 0L; pararRafaga()
                    val botones = nodes.filter { it.className?.endsWith("Button") == true }.map { txt(it).take(20) }.filter { it.isNotEmpty() }.take(6)
                    log("POPUP desconocido, lo cierro. Botones: ${botones.joinToString(" | ")}")
                    nodes.firstOrNull { txt(it) == "Cerrar" }?.let { tap(it) }
                    doneLive = lastLiveKey.ifEmpty { entrandoA }; doneAt = now
                    requestScan(500); return
                }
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
            // En la lista: lo que se sepa del live anterior ya no vale. Antes, al volver a un live agendado,
            // se seguía usando la hora de la primera visita y salía al instante ("SIN ICONO" con "Cargando…").
            if (enLista) { lastLiveKey = ""; saliendoHasta = 0L }
            // Recién reabierto GOSH por estar atascado: puede quedar en Inicio. Se toca EN VIVO sin esperar los 45 s de siempre.
            if (enLista) reabriendoHasta = 0L
            else if (now < reabriendoHasta && Prefs.saltar(this)) {
                if (tabVivo != null && !filtrosVivo && now - lastSwipe > 3_000) { lastSwipe = now; tap(tabVivo) }
                requestScan(700); return
            }
            if (enLista) { pantallaConocida(); if (Prefs.saltar(this)) scanList(nodes, screen, now) }
            else if (Prefs.saltar(this)) recuperar(nodes, screen, now, tabVivo, filtrosVivo)
            return
        }
        pantallaConocida()

        // ===== 2) Dentro de un live =====
        val live = liveName(nodes)
        if (live != lastLiveKey) {
            lastLiveKey = live; liveSince = now; ultimaBolsa = 0L
            sinCapturaSeguidos = 0; tocoCapturar = false; aperturasSinPopup = 0
            if (reaperturas > 0) log("DESTRABADO: ya abren los lives, después de reabrir GOSH $reaperturas ${if (reaperturas == 1) "vez" else "veces"}")
            noEntra.clear(); toquesFallidos = 0; atascos = 0; reaperturas = 0; reabriendoHasta = 0L
            noHallados.remove(normal(live))
            if (esDirecto(live, now)) { entrandoA = live; entroConEtiqueta = true; vinePorAgenda = true }
            accion = Accion.NADA                     // entramos bien: la lista empieza de cero al volver
        }
        // Este live está agendado para más tarde (contador largo): no esperar aquí, seguir buscando.
        val ag = agenda.entries.firstOrNull { mismoLive(it.key, live) || it.key == live }?.value
        if (ag != null && ag - now > volverMs() && Prefs.saltar(this) && !esDirecto(live, now)) {
            if (now - lastSwipe > 1500) {
                lastSwipe = now
                performGlobalAction(GLOBAL_ACTION_BACK); volviALista()
                log("'$live' está agendado (abre en ${mmss(((ag - now) / 1000).toInt())}), sigo buscando")
            }
            requestScan(600); return
        }
        // Ícono de la bolsa: View clicable arriba a la izquierda con el número de bolsas ("2") o, cuando GOSH
        // lo muestra, el contador y el número ("01:56\n1"). Antes solo se aceptaba el número y las bolsas
        // con contador en el ícono se ignoraban ("SIN ICONO").
        val icon = nodes.firstOrNull {
            val r = Rect(); it.getBoundsInScreen(r)
            it.isClickable && iconoRx.matches(txt(it)) &&
                r.left < screen.width() * 0.15 && r.top > screen.height() * 0.1 && r.top < screen.height() * 0.3 &&
                r.width() in 30..160
        }
        val yaHecho = live == doneLive && now - doneAt < 30000
        if (icon != null && !yaHecho) {
            ultimaBolsa = now; vacios.remove(live)
            // Recién cerrado un resultado puede haber otra bolsa a punto de abrir: se toca el ícono más pronto.
            if (now - lastClick > (if (lastClick == cerradaAt) 600 else 1200)) {
                lastClick = now
                if (++aperturasSinPopup > 4) {          // lo tocamos y no abre: no insistir
                    doneLive = live; doneAt = now; log("El ícono de bolsa no abre en '$live'")
                } else { tap(icon)
                    val cuantas = txt(icon).lines().last().trim().toIntOrNull() ?: 1
                    iconoLive = live; iconoCuantas = cuantas
                    log("Abriendo bolsa en '$live'" + if (cuantas > 1) " ($cuantas bolsas)" else "") }
            }
            requestScan(150)
            return
        }

        // Sin bolsa visible: los regalos tardan 4-5 s en cargar. Seguimos revisando cada 200 ms y
        // solo salimos cuando pasan 5 s seguidos sin ver ninguna bolsa (puede haber 2, 3, 4… en un live).
        val desde = maxOf(liveSince, ultimaBolsa)
        // Si entramos porque la tarjeta decía "Recompensas", hay bolsa: se espera más (hasta 12 s) antes de rendirse.
        // Pero si ese mismo live ya nos salió vacío hace poco, basta con 7,5 s: el 98 % de los íconos sale antes.
        val vacioReciente = vacios[live]?.let { now - it < 600_000 } == true
        // Medido el 30 de diciembre en 11 celulares: de 1.331 bolsas halladas así, solo 9 salieron después de 8 s; y tras un
        // resultado, las 666 bolsas siguientes salieron antes de 4 s. Antes se esperaban 12 s y 6 s.
        var espera = if (ultimaBolsa != 0L) 4000L else if (entroConEtiqueta) (if (vacioReciente) 7000L else 8000L) else 6000L
        // Si toca volver a una bolsa agendada en otro live, no esperar aquí.
        val toca = agendaDebida(now)
        val esToca = toca != null && (toca == live || mismoLive(toca, live))
        // Si vinimos por una bolsa que abrió hace unos segundos, se le da tiempo al ícono de cargar si la otra no apura
        // (antes entraba tarde y se salía sin mirar).
        if (toca != null && !esToca) espera = if (ultimaBolsa == 0L && vinePorAgenda && (agenda[toca] ?: now) - now > 15_000) 5000L else 0L
        if (esToca) espera = 12000L
        if (Prefs.saltar(this) && now - desde > espera && now - lastSwipe > 1500) {
            lastSwipe = now
            if (ultimaBolsa == 0L && entroConEtiqueta && espera > 5000L) {     // (si nos vamos por la agenda, no se sabe si estaba vacío)
                vacios[live] = now
                if (vacios.size > 200) vacios.entries.removeAll { now - it.value > 600_000 }
                // Para revisar a distancia: qué había arriba a la izquierda cuando no encontramos el ícono (sin lo ancho: chat y regalos).
                val arriba = nodes.filter { val r = Rect(); it.getBoundsInScreen(r); r.top < screen.height() * 0.4 && r.left < screen.width() * 0.4 && r.width() < screen.width() * 0.5 && txt(it).isNotEmpty() }
                    .take(12).joinToString(" | ") { val r = Rect(); it.getBoundsInScreen(r); "${txt(it).replace("\n", "/").take(25)}${if (it.isClickable) "*" else ""}@${r.left},${r.top},${r.width()}" }
                log("SIN ICONO en '$live': $arriba")
                equipo.vacio(live)
            }
            marcarVisitado(live, now)
            performGlobalAction(GLOBAL_ACTION_BACK)
            volviALista()
            log("Sin más bolsas en '$live', vuelvo a la lista")
        }
        requestScan(200)
    }

    // ---------- Recuperarse de una pantalla inesperada ----------
    private val vacios = HashMap<String, Long>()           // live -> última vez que decía "Recompensas" y no había bolsa
    private var raraDesde = 0L
    private var raraPorBot = false
    private var recuperaciones = 0
    private val dineroRx = Regex("(?i)(retir|convertir|billetera|cartera|saldo|recargar)")
    private fun pantallaConocida() { raraDesde = 0L; recuperaciones = 0 }

    /** Ni bolsa, ni live, ni lista con lives. Con la lista EN VIVO vacía, se recarga. En otra pantalla solo se
     *  actúa si llegó ahí el bot (no una persona usando GOSH), se espera 45 s y se intenta máximo 3 veces. */
    private fun recuperar(nodes: List<AccessibilityNodeInfo>, screen: Rect, now: Long, tabVivo: AccessibilityNodeInfo?, filtrosVivo: Boolean) {
        if (raraDesde == 0L) { raraDesde = now; 
            // Solo cuenta entrar o salir de un live; si el bot solo iba deslizando la lista, fue una persona quien cambió de pantalla.
            raraPorBot = now - maxOf(lastSwipe, lastClick, if (accion == Accion.ENTRAR) accionAt else 0L) < 6000 }
        if (tabVivo != null && filtrosVivo) {
            if (now - raraDesde > 15_000) {
                raraDesde = now
                log("La lista EN VIVO está vacía, la recargo")
                accion = Accion.RECARGAR; accionAt = now
                val cx = screen.width() / 2f
                gesture(Path().apply { moveTo(cx, screen.height() * 0.3f); lineTo(cx, screen.height() * 0.8f) }, 500)
            }
            return
        }
        if (!raraPorBot || recuperaciones >= 3 || now - raraDesde < 45_000) return
        // Retirando o convirtiendo monedas, o escribiendo: es una persona, no se toca nada.
        if (nodes.any { it.isEditable || dineroRx.containsMatchIn(txt(it)) }) return
        recuperaciones++; raraDesde = now
        val botones = nodes.filter { it.className?.endsWith("Button") == true }.map { txt(it).lines().first().take(20) }.filter { it.isNotEmpty() }.take(5)
        log("Pantalla inesperada, vuelvo a la lista. Botones: ${botones.joinToString(" | ")}")
        lastSwipe = now
        if (tabVivo != null) tap(tabVivo) else performGlobalAction(GLOBAL_ACTION_BACK)
        volviALista()
    }

    // ---------- Agenda: bolsas con contador largo ----------
    // Antes el bot se quedaba hasta 3 minutos mirando un solo contador mientras las bolsas de otros lives
    // se acababan sin que nadie las viera. Ahora, si el contador es largo, anota a qué hora abre, se va a
    // buscar otras y vuelve unos segundos antes. Se puede apagar en Ajustes.
    private val agenda = HashMap<String, Long>()           // nombre del live -> momento (uptime) en que abre
    private val aliasTarjeta = HashMap<String, String>()   // nombre del live -> nombre en la tarjeta de la lista
    private val LARGO_MS = 75_000L                         // contadores de más de esto: salir a buscar otras
    private val VOLVER_MS = 40_000L                        // volver cuando falten estos segundos
    private var avisoBuscando = 0L
    /** En equipo se empieza a buscar 10 s antes: hay otros celulares descubriendo bolsas y 1 de cada 10 búsquedas no alcanzaba en 40 s. */
    private fun volverMs() = if (equipo.activo) 50_000L else VOLVER_MS

    /** Live agendado al que ya toca volver (el que abre primero), o null. Borra los que ya se pasaron. */
    private fun agendaDebida(now: Long): String? {
        // En equipo, si no hay otra bolsa esperando, se sigue hasta 15 s después de abrir: muchas veces todavía queda una parte.
        val gracia = if (equipo.activo && agenda.none { it.value > now - 5_000 && it.value - now <= volverMs() }) 15_000 else 5_000
        val vencidos = agenda.filter { now - it.value > gracia }.keys
        vencidos.forEach { agenda.remove(it); aliasTarjeta.remove(it); noHallados[normal(it)] = (noHallados[normal(it)] ?: 0) + 1; log("AGENDA: no alcancé a volver a '$it'") }
        return agenda.filter { it.value - now <= volverMs() }.minByOrNull { it.value }?.key
    }

    // ---------- Anuncio de otro live ----------
    // Dentro de cualquier live, GOSH muestra unos segundos "¡Fulano envió Monedas de la Suerte! ¡Consíguelas AHORA!".
    // Medido con 404 anuncios: esa bolsa abre unos 176 s después. Se anota y se avisa al equipo sin tener que hallarla en la lista;
    // la hora exacta se corrige sola al abrir la bolsa.
    private val anuncios = HashMap<String, Long>()         // streamer -> última vez que se vio su anuncio
    private val noHallados = HashMap<String, Int>()        // lives a los que no se alcanzó a volver, veces seguidas: con 2 se deja pasar un anuncio
    private fun mirarAnuncio(nodes: List<AccessibilityNodeInfo>, screen: Rect, now: Long) {
        if (lastLiveKey.isEmpty()) return                                         // recién entrando: falta saber en qué live estamos
        val cintas = nodes.filter { n -> Deteccion.anuncio(txt(n)) != null && Rect().also { n.getBoundsInScreen(it) }.top < screen.top + screen.height() * 0.35 }
        val quien = cintas.firstOrNull()?.let { Deteccion.anuncio(txt(it)) } ?: return
        val k = normal(quien)
        // Tocar el anuncio lleva directo a ese live, sin buscarlo en la lista. Quedarse allí cuesta casi 3 minutos sin buscar otras, así que
        // solo se hace con un live que este celular no encontró la última vez, si no está atendiendo una bolsa ni tiene otra cerca.
        if ((noHallados[k] ?: 0) >= 1 && directoA != k && !mismoLive(lastLiveKey, quien) && Prefs.saltar(this) && Prefs.agenda(this) && !soltada(quien, now) &&
            now - maxOf(liveSince, ultimaBolsa) > 1500 && !Deteccion.hayTitulo(nodes.map { txt(it) }) &&
            agenda.none { !mismoLive(it.key, quien) && it.value - now < 200_000 }) {
            directoA = k; directoHasta = now + 200_000
            log("ANUNCIO: entro directo a '$quien' por el anuncio, porque no lo encontraba en la lista")
            tap(cintas.firstOrNull { it.isClickable } ?: cintas.first())
        } else if (now > directoHasta) directoA = ""
        val antes = anuncios.put(k, now)
        if (anuncios.size > 100) anuncios.values.removeAll { now - it > 60_000 }
        if (antes != null && now - antes < 15_000) return                         // sigue siendo el mismo anuncio
        if (!Prefs.saltar(this) || !Prefs.agenda(this) || soltada(quien, now)) return
        if (mismoLive(lastLiveKey, quien)) return          // es de este mismo live: aquí ya sale el ícono
        if (directoA != k && (noHallados[k] ?: 0) >= 2) { noHallados[k] = 1; log("ANUNCIO: '$quien' envió una bolsa, pero este celular no lo encuentra en la lista"); return }
        val abre = now + ANUNCIO_S * 1000L
        val ya = agenda.entries.firstOrNull { mismoLive(it.key, quien) }
        if (ya != null && Math.abs(ya.value - abre) < 15_000) return
        if (equipo.activo && !equipo.anuncio(quien, ANUNCIO_S)) return
        if (ya == null) agenda[quien] = abre                                      // si ya hay otra de ese live, abre antes: se va por esa
        log("ANUNCIO: '$quien' envió una bolsa, abre en ${mmss(ANUNCIO_S)} más o menos")
    }
    private val ANUNCIO_S = 176
    private var directoA = ""; private var directoHasta = 0L                     // live al que se entró tocando su anuncio: ahí se espera la bolsa
    private fun esDirecto(live: String, now: Long) = directoA.isNotEmpty() && now < directoHasta && normal(live) == directoA

    // ---------- Celulares en equipo ----------
    // Una llamada de otro celular entra en la agenda como si este hubiera visto la bolsa: va por el mismo camino
    // de siempre (volver 40 s antes). Con el sistema apagado nada de esto se usa.
    private var iconoLive = ""; private var iconoCuantas = 1      // cuántas bolsas mostraba el ícono de este live
    private val llamadas = HashMap<String, Long>()         // live al que lo llamaron -> hora en que abre
    private val equipo by lazy { Equipo(this, h, { log(it) },
        trabajando = { Prefs.auto(this) && Prefs.saltar(this) && System.currentTimeMillis() - lastGoshEvent < 30_000 },
        libre = { System.currentTimeMillis() - lastPopupAt > 5_000 },
        ocupado = { val now = SystemClock.uptimeMillis(); (agenda.values + ceroAt).filter { it > now }.map { ((it - now) / 1000).toInt() } },
        alLlamar = { live, tarjeta, abre ->
            if (agenda.keys.none { mismoLive(it, live) } && !soltada(live, SystemClock.uptimeMillis())) {
                llamadas.values.removeAll { SystemClock.uptimeMillis() - it > 60_000 }
                agenda[live] = abre; llamadas[live] = abre
                if (tarjeta.isNotEmpty()) aliasTarjeta[live] = tarjeta
                log("EQUIPO: me llaman a '$live' (abre en ${mmss(((abre - SystemClock.uptimeMillis()) / 1000).toInt())})")
            }
        },
        alSoltar = { live, abre ->
            // Solo si de verdad tiene la otra anotada: dejar una bolsa para quedarse sin ninguna no sirve.
            val hayOtra = agenda.any { !mismoLive(it.key, live) && it.value > abre - 5_000 && it.value < abre + 40_000 }
            val enEse = lastLiveKey.isNotEmpty() && mismoLive(lastLiveKey, live) && Math.abs(ceroAt - abre) < 15_000   // ya está frente a ella
            val k = agenda.entries.firstOrNull { mismoLive(it.key, live) && Math.abs(it.value - abre) < 15_000 }?.key ?: if (enEse) lastLiveKey else null
            if (hayOtra && k != null) {
                agenda.remove(k); llamadas.remove(k); soltadas[normal(k)] = abre; aliasTarjeta[k]?.let { soltadas[normal(it)] = abre }
                log("EQUIPO: dejo '$k' (abre en ${mmss(((abre - SystemClock.uptimeMillis()) / 1000).toInt())}): van otros y yo voy a la siguiente")
            }
        },
        alApagar = { llamadas.keys.forEach { agenda.remove(it); aliasTarjeta.remove(it) }; llamadas.clear(); soltadas.clear() }) }
    private val soltadas = HashMap<String, Long>()         // lives que el equipo pidió dejar -> hora en que abre esa bolsa
    private fun soltada(nombre: String, now: Long): Boolean {
        if (soltadas.isEmpty()) return false
        soltadas.values.removeAll { now > it + 3_000 }
        return soltadas.containsKey(normal(nombre))
    }
    /** ¿La bolsa que se acaba de abrir es la de una llamada? */
    private fun fueLlamado(): Boolean {
        val now = SystemClock.uptimeMillis()
        val k = llamadas.entries.firstOrNull { mismoLive(it.key, lastLiveKey) && Math.abs(now - it.value) < 30_000 }?.key ?: return false
        llamadas.remove(k); return true
    }

    /** ¿Conviene dejar esta bolsa para después? Solo si el contador es largo y no hay otra agendada que choque. */
    private fun debeSalirAEsperar(now: Long, secs: Int): Boolean {
        if (!Prefs.agenda(this) || !Prefs.saltar(this) || lastLiveKey.isEmpty()) return false
        val z = now + secs * 1000L
        if (equipo.activo && secs > 15 && soltada(lastLiveKey, now)) return true      // el equipo la dejó para otros
        val otra = agenda.filterKeys { it != lastLiveKey }.values.minOrNull()
        if (otra != null && otra < z - 30_000) return true                // otra abre bastante antes: ir por esa
        // En equipo: si la otra abre aunque sea 10 s antes y hay tiempo de llegar, se va por esa y se vuelve a esta.
        // Antes se quedaba esperando aquí y perdía la otra (visto: 76 s en un live, dos bolsas perdidas).
        if (equipo.activo && otra != null && otra < z - 10_000 && otra > now + 20_000) return true
        if (esDirecto(lastLiveKey, now)) return false                     // si se sale, no lo vuelve a encontrar
        return secs * 1000L > LARGO_MS && (otra == null || otra - now > LARGO_MS)
    }

    private fun normal(s: String) = s.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
    private fun mismoLive(clave: String, nombreTarjeta: String): Boolean {
        val t = normal(nombreTarjeta); if (t.isEmpty()) return false
        return normal(clave) == t || aliasTarjeta[clave]?.let { normal(it) == t } == true
    }
    /** Nodo que está a la vista (no la bolsa de al lado que asoma en el borde). */
    private fun enVista(n: AccessibilityNodeInfo, screen: Rect): Boolean {
        val r = Rect(); n.getBoundsInScreen(r)
        val cx = r.centerX()
        return cx >= screen.left + screen.width() * 0.15 && cx <= screen.right - screen.width() * 0.15
    }
    private fun mmss(s: Int) = "%d:%02d".format(s / 60, s % 60)
    private val iconoRx = Regex("(\\d{1,2}:\\d{2}\\s*\\n\\s*)?\\d{1,2}")
    private val recogiendoRx = Regex("^Recogiendo[.…]*$")
    private var ultimaPerdidaAt = 0L
    private var cambiosPagina = 0
    private var saliendoHasta = 0L                         // se acaba de agendar la bolsa y se está saliendo del live
    private var menorCero = 0L                             // la bolsa que abre primero entre las vistas en esta ventana
    private var tocadaAt = 0L                              // último toque a la bolsa que aún no tiene resultado
    private var avisoGosh = ""
    private var volviAtras = false                         // ya se regresó a ver la bolsa que acababa de abrir
    private val avisoGoshRx = Regex("^(No puedes reclamar|No se pudo|Sin conexión|Ya has reclamado|Ya reclamaste)")   // los mensajes del chat son tocables: no cuentan
    private var ultimoResumen = ""; private var ultimoResumenAt = 0L
    private var cerradaAt = 0L

    /** El "pasador" de bolsas: el nodo desplazable que contiene los popups (no la lista ni el live), si aún puede moverse hacia ese lado. */
    private fun pasador(nodes: List<AccessibilityNodeInfo>, adelante: Boolean): AccessibilityNodeInfo? {
        val id = (if (adelante) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD).id
        return nodes.firstOrNull { n ->
            n.className?.contains("ScrollView") != true && n.actionList?.any { it.id == id } == true &&
                (0 until n.childCount).any { i -> n.getChild(i)?.let { txt(it).contains("de la suerte") } == true }
        }
    }
    private fun pasarBolsa(nodes: List<AccessibilityNodeInfo>, screen: Rect, adelante: Boolean) {
        val accion = if (adelante) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (pasador(nodes, adelante)?.performAction(accion) == true) return
        val y = screen.height() * 0.45f; val a = screen.width() * 0.85f; val b = screen.width() * 0.15f
        gesture(Path().apply { moveTo(if (adelante) a else b, y); lineTo(if (adelante) b else a, y) }, 160)
    }

    // ---------- Ráfaga de toques en "Capturar" ----------
    private var btnNodo: AccessibilityNodeInfo? = null
    private var rafagaN = 0; private var rafagaLive = ""; private var rafagaLog = 0L
    private var btnX = 0f; private var btnY = 0f
    private var ultSecs: Int? = null
    private var ceroAt = 0L
    private var rafaga = false
    private var rafagaHasta = 0L
    private var rafagaPausaHasta = 0L
    private var popupRaroDesde = 0L
    private val rafagaRunnable = object : Runnable {
        override fun run() {
            if (!rafaga) return
            if (!Prefs.auto(this@BolsaService)) { pararRafaga(); return }     // se apagó: ni un toque más
            val now = SystemClock.uptimeMillis()
            if (now < rafagaPausaHasta) { h.postDelayed(this, 35); return }   // una persona está tocando el botón ON/OFF
            if (now > rafagaHasta || btnX <= 0f) { pararRafaga(); return }
            try { gesture(Path().apply { moveTo(btnX, btnY) }, 1) } catch (_: Throwable) {}
            // Además, cada 3 toques, el clic directo de accesibilidad sobre el botón (llega sin pasar por la pantalla).
            if (++rafagaN % 3 == 0) try { btnNodo?.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) {}
            tocoCapturar = true; tocadaAt = now
            h.postDelayed(this, 35)
        }
    }
    private fun iniciarRafaga() {
        rafaga = true; rafagaHasta = SystemClock.uptimeMillis() + 4500
        if (lastLiveKey != rafagaLive || SystemClock.uptimeMillis() - rafagaLog > 10_000) {     // una línea por bolsa: antes no quedaba rastro de estos toques
            rafagaLive = lastLiveKey; rafagaLog = SystemClock.uptimeMillis(); log("RÁFAGA en '$lastLiveKey'") }
        h.removeCallbacks(rafagaRunnable); h.post(rafagaRunnable)
    }
    private fun pararRafaga() { if (rafaga) { rafaga = false; h.removeCallbacks(rafagaRunnable) }; btnNodo = null }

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
        accion = Accion.NADA; claveAntes = ""; pasosSubiendo = 0; finIntentos = 0; agenda.clear(); aliasTarjeta.clear(); llamadas.clear(); soltadas.clear(); mapa.olvidarTodo(); noEntra.clear(); toquesFallidos = 0; atascos = 0; reaperturas = 0; reabriendoHasta = 0L
        capturarDesde = 0L; tocadaAt = 0L; menorCero = 0L; saliendoHasta = 0L; lastResult = ""; lastLiveKey = ""; intentosEntrar.clear(); deslizadas = 0; ultimoTick = 0L; vistosDesdeRecarga.clear(); vacios.clear(); anuncios.clear(); noHallados.clear(); directoA = ""; directoHasta = 0L; volviAtras = false; pantallaConocida()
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
    private var vinePorAgenda = false
    private val intentosEntrar = HashMap<String, Int>()
    private var ultimaBolsa = 0L
    private var sinCapturaSeguidos = 0
    private var resultadoContado = false
    private var vioBoton = false
    private var tocoCapturar = false
    private var aperturasSinPopup = 0
    private val visitados = HashMap<String, Long>()
    private val mapa = MapaLista()                         // por dónde va cada live en la lista (solo se usa en equipo)

    private data class Tarjeta(val r: Rect, val nombre: String, val etiqueta: Boolean, val vTop: Int, val vBot: Int, val nodo: AccessibilityNodeInfo)

    private fun scanList(nodes: List<AccessibilityNodeInfo>, screen: Rect, now: Long) {
        if (visitados.size > 200) visitados.entries.removeAll { now - it.value > 120000 }
        val navTop = (nodes.firstOrNull { txt(it) == "Inicio" }?.let { Rect().also { r -> it.getBoundsInScreen(r) }.top }) ?: (screen.height() * 0.93).toInt()
        // La lista de lives (ScrollView de Flutter). Flutter solo ofrece "desplazar hacia adelante/atrás"
        // cuando de verdad se puede: así sabemos con certeza si estamos al final o arriba del todo.
        val lista = nodes.firstOrNull { it.className?.endsWith("ScrollView") == true && it.className?.contains("Horizontal") != true }
        val listaTop = lista?.let { Rect().also { r -> it.getBoundsInScreen(r) }.top }?.takeIf { it > 0 } ?: (screen.height() * 0.15).toInt()
        val premios = nodes.filter { txt(it) == "Recompensas" }.map { Rect().also { r -> it.getBoundsInScreen(r) } }
        // Antes solo contaban las tarjetas con la parte de arriba a la vista: al deslizar, las que quedaban
        // cortadas arriba o abajo se saltaban aunque tuvieran bolsa. Ahora cuenta cualquier tarjeta de la que
        // se vea un pedazo, y la etiqueta "Recompensas" basta con que se vea.
        val cards = nodes.filter { esTarjeta(it) }.mapNotNull { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            val vTop = maxOf(r.top, listaTop); val vBot = minOf(r.bottom, navTop)
            if (vBot - vTop < 50 || r.width() < 100) return@mapNotNull null
            Tarjeta(r, txt(n).lines().last().trim(),
                premios.any { p -> r.contains(p.centerX(), p.centerY()) && p.centerY() in vTop..vBot }, vTop, vBot, n)
        }
        val cargando = nodes.any { txt(it).startsWith("Cargando") }

        if (equipo.activo) mapa.ver(cards.map { it.nombre to it.r.top })

        // Esperar a que termine la acción anterior antes de decidir otra; pero si mientras la lista se mueve
        // ya se ve una bolsa, se entra de una vez (no se espera a que pare).
        val espera = when (accion) { Accion.BAJAR -> 650L; Accion.SUBIR -> 350L; Accion.RECARGAR -> 2500L; Accion.ENTRAR -> 2500L; Accion.ESPERAR -> 1000L; Accion.NADA -> 0L }
        if (now - accionAt < espera) {
            val yaSeVe = accion != Accion.ENTRAR && agendaDebida(now) == null &&
                now - accionAt > (if (accion == Accion.RECARGAR) 900 else 320) && cards.any { it.etiqueta && libre(it.nombre, now) }
            if (!yaSeVe) { requestScan(minOf(espera - (now - accionAt) + 20, 150)); return }
        }

        // ¿Intentamos entrar a un live y seguimos en la lista? El toque no funcionó.
        if (accion == Accion.ENTRAR) {
            val n = (intentosEntrar[entrandoA] ?: 0) + 1
            intentosEntrar[entrandoA] = n
            if (n >= 2) { visitados[entrandoA] = now; intentosEntrar.remove(entrandoA); log("No pude entrar a '$entrandoA', lo salto") }
            accion = Accion.NADA
            if (equipo.activo && noEntro(nodes, now)) { requestScan(1500); return }
        }

        // La búsqueda por color (captura de pantalla) se quitó: en el diagnóstico entró 67 veces por color
        // y solo 1 tenía bolsa (~8 min perdidos por sesión). La etiqueta "Recompensas" es la que funciona.
        decidirLista(cards, cargando, screen, navTop, lista)
    }

    // Hubo celulares hasta una hora tocando lives sin que ninguno abriera (29 y 30 de diciembre), y nadie se enteraba.
    private val noEntra = HashSet<String>(); private var toquesFallidos = 0; private var avisoNoEntra = 0L
    private var atascos = 0; private var reaperturas = 0; private var reabriendoHasta = 0L
    /** Un toque a un live no abrió. Devuelve true si se tocó la pestaña y hay que esperar. */
    private fun noEntro(nodes: List<AccessibilityNodeInfo>, now: Long): Boolean {
        toquesFallidos++; noEntra.add(entrandoA)
        // Una bolsa agendada: tras 4 toques seguidos (10 s) se deja, para que vaya otro. Antes insistía 40 s y perdía también la siguiente.
        val toca = agendaDebida(now)
        if (toquesFallidos >= 4 && toca != null && mismoLive(toca, entrandoA)) {
            agenda.remove(toca); llamadas.remove(toca); aliasTarjeta.remove(toca); visitados[entrandoA] = now
            equipo.noPude(toca)
            log("EQUIPO: no puedo entrar a '$toca', que vaya otro")
            if (noEntra.size < 2) toquesFallidos = 0
        }
        if (toquesFallidos >= 6 && noEntra.size >= 2 && (atascos == 0 || now - avisoNoEntra > (if (atascos == 1) 25_000L else if (atascos <= 4) 180_000L else 1_200_000L))) {
            avisoNoEntra = now; atascos++
            // El 30 de diciembre volver a la pestaña no sirvió ninguna de las 7 veces (patrona, 17 minutos): se reabre GOSH.
            if (atascos >= 2 && reabrirGosh(now)) return true
            // Solo textos de botones que no son lives, para saber qué hay en pantalla.
            val botones = nodes.filter { it.className?.endsWith("Button") == true && !esTarjeta(it) }.map { txt(it).lines().first().take(20) }.filter { it.isNotEmpty() }.take(6)
            log("ATASCADO: toqué ${noEntra.size} lives y ninguno abre. Vuelvo a la pestaña EN VIVO. Botones: ${botones.joinToString(" | ")}")
            pasosSubiendo = 0; mapa.olvidarTodo(); vistosDesdeRecarga.clear()
            nodes.firstOrNull { txt(it).startsWith("EN VIVO") && txt(it).contains("Pestaña") }?.let { tap(it) }
            return true
        }
        return false
    }

    /** Vuelve a abrir GOSH desde cero, como si la persona lo cerrara y lo abriera. No pasa antes por el inicio del celular:
     *  si el celular no deja abrir apps solas, GOSH se queda donde estaba y no se pierde nada. */
    private fun reabrirGosh(now: Long): Boolean {
        val abrir = try { packageManager.getLaunchIntentForPackage(GOSH) } catch (_: Throwable) { null }
        if (abrir == null) { log("ATASCADO: no pude reabrir GOSH (no encuentro la app)"); return false }
        try { startActivity(abrir.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
        catch (t: Throwable) { log("ATASCADO: no pude reabrir GOSH: ${t.javaClass.simpleName}"); return false }
        reaperturas++
        log("ATASCADO: siguen sin abrir los lives (${noEntra.size}). Reabro GOSH, intento $reaperturas")
        pararRafaga(); volviALista(); pasosSubiendo = 0; mapa.olvidarTodo(); vistosDesdeRecarga.clear(); visitados.clear(); intentosEntrar.clear()
        noEntra.clear(); toquesFallidos = 0; lastSwipe = now; reabriendoHasta = now + 40_000
        // Al arrancar puede no llegar ningún evento de GOSH: se mira igual.
        for (s in longArrayOf(6_000, 12_000, 20_000)) h.postDelayed({ if (Prefs.auto(this)) requestScan(15) }, s)
        return true
    }

    private fun libre(nombre: String, now: Long) =
        (visitados[nombre]?.let { now - it > 60000 } ?: true) && agenda.keys.none { mismoLive(it, nombre) } && !equipo.saltar(nombre) && !soltada(nombre, now)

    private fun decidirLista(cards: List<Tarjeta>, cargando: Boolean, screen: Rect, navTop: Int, lista: AccessibilityNodeInfo?) {
        val now = SystemClock.uptimeMillis()
        // ¿Ya casi abre una bolsa agendada? Entonces solo se busca ese live (y no se entra a otros).
        val toca = agendaDebida(now)
        val objetivo = if (toca != null) cards.firstOrNull { mismoLive(toca, it.nombre) }
            else cards.firstOrNull { it.etiqueta && libre(it.nombre, now) }
        if (toca != null && objetivo == null && now - avisoBuscando > 5000) { avisoBuscando = now; log("AGENDA: buscando '$toca' en la lista para volver") }
        if (objetivo != null) {
            // Toque real en la tarjeta (las de GOSH no siempre aceptan el clic de accesibilidad).
            val y = (objetivo.vTop + objetivo.vBot) / 2f          // en la parte de la tarjeta que se ve
            // Si el toque anterior no abrió, se prueba con el clic directo en la tarjeta (alternando), y no otra vez lo mismo.
            if (!(equipo.activo && toquesFallidos % 2 == 1 && objetivo.nodo.performAction(AccessibilityNodeInfo.ACTION_CLICK)))
                gesture(Path().apply { moveTo(objetivo.r.exactCenterX(), y) }, 50)
            accion = Accion.ENTRAR; accionAt = now; entrandoA = objetivo.nombre; entroConEtiqueta = objetivo.etiqueta; vinePorAgenda = toca != null
            pasosSubiendo = 0
            log(if (toca != null) "AGENDA: vuelvo a '${objetivo.nombre}' (abre en ${mmss(((agenda[toca] ?: now) - now).coerceAtLeast(0).toInt() / 1000)})"
                else "Bolsa en '${objetivo.nombre}' (Recompensas), entrando")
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
                Accion.SUBIR -> if (puedeSubir && pasosSubiendo < maxSubir()) Accion.SUBIR else Accion.RECARGAR
                else -> if (puedeBajar) Accion.BAJAR
                        else if (cargando || accion == Accion.RECARGAR) { finIntentos++; if (finIntentos >= 3) Accion.SUBIR else Accion.ESPERAR }
                        else Accion.SUBIR
            }
        } else {
            when (accion) {
                Accion.SUBIR -> if ((clave == claveAntes && pasosSubiendo >= 2) || pasosSubiendo >= maxSubir()) Accion.RECARGAR else Accion.SUBIR
                else -> {
                    finIntentos = if (accion == Accion.BAJAR && clave == claveAntes && !cargando) finIntentos + 1 else 0
                    if (finIntentos >= 3) Accion.SUBIR else Accion.BAJAR
                }
            }
        }
        // En equipo: si ya se sabe por dónde va en la lista el live agendado, se busca hacia ese lado. Antes siempre bajaba hasta
        // el final aunque estuviera más arriba (1 de cada 4 búsquedas tardaba más de 20 s).
        var dirigido = false
        if (equipo.activo && conAcciones && toca != null && cards.isNotEmpty()) {
            val nombre = aliasTarjeta[toca] ?: toca
            when (mapa.hacia(nombre, cards.minOf { it.vTop }, cards.maxOf { it.vBot })) {
                true -> if (puedeBajar) { siguiente = Accion.BAJAR; dirigido = true } else mapa.olvidar(nombre)
                false -> if (puedeSubir && pasosSubiendo < maxSubir()) { siguiente = Accion.SUBIR; dirigido = true } else mapa.olvidar(nombre)
                null -> {}
            }
        }
        // Modo medio: solo los primeros 40 lives de arriba; si ya se vieron sin bolsa, subir y recargar.
        // Modo completo: sin límite, baja hasta que la lista no da más.
        val modo = Prefs.modo(this)
        if (modo != modoAntes) { if (modoAntes.isNotEmpty()) log("MODO: ahora $modo (lo cambió el administrador)"); modoAntes = modo }
        cards.forEach { vistosDesdeRecarga.add(it.nombre) }
        if (siguiente == Accion.BAJAR && !dirigido && vistosDesdeRecarga.size >= maxLives()) {
            log("Revisados ${vistosDesdeRecarga.size} lives de arriba sin bolsa, subiendo a recargar")
            siguiente = Accion.SUBIR
        }
        if (siguiente != Accion.ESPERAR && siguiente != Accion.SUBIR) finIntentos = if (siguiente == Accion.BAJAR && conAcciones) 0 else finIntentos
        if (siguiente == Accion.SUBIR && accion != Accion.SUBIR && !dirigido) { log("Final de la lista, subiendo para recargar"); finIntentos = 0 }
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
            Accion.RECARGAR -> { pasosSubiendo = 0; mapa.olvidarTodo(); vistosDesdeRecarga.clear(); gesture(Path().apply { moveTo(cx, h * 0.22f); lineTo(cx, h * 0.8f) }, 500) }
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

    /** Nombre del streamer: el desc clicable arriba a la izquierda junto a la foto. */
    private fun liveName(nodes: List<AccessibilityNodeInfo>): String {
        val n = nodes.firstOrNull {
            val r = Rect(); it.getBoundsInScreen(r)
            val t = txt(it)
            // Ni números sueltos ("2" salió como nombre y dejó al bot entrando y saliendo de un live) ni textos de varias líneas.
            r.top < 150 && r.left in 80..300 && t.isNotEmpty() && it.isClickable && !t.contains('\n') && !t.matches(Regex("[\\d.,]+[KkMm]?"))
        }
        return n?.let { txt(it) } ?: entrandoA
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

    /** Toca el botón de la bolsa: clic directo si GOSH lo acepta; si no, justo sobre el botón naranja. */
    private fun tocarBolsa(n: AccessibilityNodeInfo) {
        if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
        gesture(Path().apply { moveTo(btnX, btnY) }, 40)
    }

    private fun swipeUp(s: Rect) {
        val x = s.width() / 2f
        gesture(Path().apply { moveTo(x, s.height() * 0.5f); lineTo(x, s.height() * 0.12f) }, 160)
    }

    private fun gesture(p: Path, ms: Long) {
        protegerBoton(p, ms)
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
                if (!Prefs.diag(this)) return@execute
                val dir = File(filesDir, "dumps").apply { mkdirs() }
                File(dir, "pantalla_${System.currentTimeMillis()}.txt").writeText(texto)
                dir.listFiles()?.filter { it.name.startsWith("pantalla_") }?.sortedBy { it.name }?.dropLast(120)?.forEach { it.delete() }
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
