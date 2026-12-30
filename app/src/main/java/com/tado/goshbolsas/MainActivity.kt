package com.tado.goshbolsas

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    private lateinit var estado: LinearLayout
    private lateinit var ganancias: LinearLayout
    private lateinit var estimado: LinearLayout
    private lateinit var swAuto: Switch
    private lateinit var upd: TextView
    private lateinit var saludo: TextView
    private lateinit var btnAdmin: View
    private var copAntes = -1.0      // lo que mostraba el aro antes de repintarse

    override fun attachBaseContext(b: android.content.Context) = super.attachBaseContext(Ui.ajustar(b))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (!Cuenta.activa(this)) { startActivity(Intent(this, CuentaActivity::class.java)); finish(); return }
        window.statusBarColor = Ui.FONDO; window.navigationBarColor = Ui.FONDO
        Trm.actualizar(this)
        val c = this
        val l = Ui.pantalla(c)

        saludo = Ui.texto(c, "", 13f, Ui.SUAVE)
        l.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            addView(Logo(c, 58))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(c, 12), 0, 0, 0)
                addView(Ui.texto(c, "GOSH Bolsas", 24f, Ui.TEXTO, true)); addView(saludo)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        btnAdmin = Ui.boton(c, Icono.CELULAR, "Abrir el panel del jefe", Ui.AMARILLO, Ui.TINTA) {
            startActivity(Intent(c, AdminActivity::class.java))
        }
        l.addView(btnAdmin)

        estado = Ui.tarjeta(c); l.addView(estado)
        ganancias = Ui.tarjeta(c); l.addView(ganancias)
        estimado = Ui.tarjeta(c); l.addView(estimado)

        // Ajustes
        val aj = Ui.tarjeta(c)
        aj.addView(Ui.titulo(c, Icono.MODO, "Ajustes", Ui.MORADO))
        swAuto = sw("Atrapar bolsas automáticamente", Prefs.auto(c)) { Prefs.setAuto(c, it); pintar() }
        aj.addView(swAuto)
        aj.addView(sw("Buscar bolsas en la lista EN VIVO", Prefs.saltar(c)) { Prefs.setSaltar(c, it) })
        aj.addView(sw("Mientras un contador es largo, buscar otras bolsas y volver a tiempo", Prefs.agenda(c)) { Prefs.setAgenda(c, it) })
        aj.addView(sw("Avisos de batería: \"¡Cárgame!\" con menos de 15 % y \"¡Desconéctame!\" al llegar a 95 %", Prefs.alarmaBateria(c)) { Prefs.setAlarmaBateria(c, it) })
        aj.addView(sw("Aviso de voz cuando GOSH esté por llenar el almacenamiento", Prefs.alarmaEspacio(c)) { Prefs.setAlarmaEspacio(c, it) })
        aj.addView(sw("Actualizarse sola (sin preguntar)", Prefs.autoUpdate(c)) { Prefs.setAutoUpdate(c, it) })
        lateinit var swDiag: Switch; lateinit var swCap: Switch
        swDiag = sw("Modo diagnóstico (solo si te lo piden)", Prefs.diag(c)) { Prefs.setDiag(c, it); if (!it) alApagar(Diagnostico.Tipo.PANTALLAS, swDiag) }
        aj.addView(swDiag)
        swCap = sw("Capturas de pantalla para diagnóstico (cada 5 min, máx. 250)", Prefs.capturas(c)) { Prefs.setCapturas(c, it); if (!it) alApagar(Diagnostico.Tipo.CAPTURAS, swCap) }
        aj.addView(swCap)
        aj.addView(Ui.boton(c, Icono.BATERIA, "Quitar ahorro de batería") {
            try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
            catch (_: Throwable) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        })
        aj.addView(Ui.boton(c, Icono.ALERTA, "Liberar espacio de GOSH") {
            Toast.makeText(c, "Entra a Almacenamiento y toca Borrar caché. No toques Borrar datos.", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${BolsaService.GOSH}"))) }
            catch (_: Throwable) { Toast.makeText(c, "No pude abrir los ajustes de GOSH", Toast.LENGTH_LONG).show() }
        })
        aj.addView(Ui.boton(c, Icono.ENVIAR, "Enviar diagnóstico") { share() })
        aj.addView(Ui.boton(c, Icono.IMAGEN, "Enviar capturas de diagnóstico") { compartirCapturas() })
        l.addView(aj)

        // Actualización
        val ac = Ui.tarjeta(c)
        ac.addView(Ui.titulo(c, Icono.ACTUALIZAR, "Actualización", Ui.AZUL))
        upd = Ui.texto(c, "", 14f, Ui.SUAVE); ac.addView(upd)
        ac.addView(Ui.boton(c, Icono.ACTUALIZAR, "Buscar actualización") { revisarUpd(true) })
        l.addView(ac)

        // Cuenta
        val cu = Ui.tarjeta(c)
        cu.addView(Ui.titulo(c, Icono.PERSONA, "Mi cuenta", Ui.NARANJA))
        cu.addView(Ui.boton(c, "Reiniciar mi contador de ganancias (mantén presionado)") {
            Toast.makeText(c, "Mantén presionado para reiniciar", Toast.LENGTH_SHORT).show()
        }.apply { setOnLongClickListener { Stats.borrar(c); pintar(); true } })
        cu.addView(Ui.boton(c, "Cerrar sesión") {
            Cuenta.salir(c); startActivity(Intent(c, CuentaActivity::class.java)); finish()
        })
        cu.addView(Ui.boton(c, "Borrar mi cuenta y mis datos (mantén presionado)", 0xFF4A1745.toInt(), 0xFFFFB3C6.toInt()) {
            Toast.makeText(c, "Mantén presionado para borrar tu cuenta", Toast.LENGTH_SHORT).show()
        }.apply {
            setOnLongClickListener {
                Thread {
                    val err = try { Cuenta.borrarCuenta(c); null } catch (t: Throwable) { t.message ?: "Sin conexión" }
                    runOnUiThread {
                        if (err == null) { startActivity(Intent(c, CuentaActivity::class.java)); finish() }
                        else Toast.makeText(c, "No se pudo borrar: $err", Toast.LENGTH_LONG).show()
                    }
                }.start(); true
            }
        })
        l.addView(cu)

        setContentView(ScrollView(c).apply { setBackgroundColor(Ui.FONDO); addView(l) })
    }

    // Las ganancias se repintan solas cada 10 s mientras la pantalla está abierta.
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private val repintar = object : Runnable { override fun run() { try { pintar() } catch (_: Throwable) {}; h.postDelayed(this, 10_000) } }
    override fun onPause() { h.removeCallbacks(repintar); super.onPause() }

    override fun onResume() {
        super.onResume()
        h.removeCallbacks(repintar); h.postDelayed(repintar, 10_000)
        if (!Cuenta.activa(this)) { startActivity(Intent(this, CuentaActivity::class.java)); finish(); return }
        Cuenta.enviar(this, versionName() ?: "")
        swAuto.isChecked = Prefs.auto(this)
        pintar()
        revisarUpd(false)
        Thread { try { Diagnostico.limpiar(this) } catch (_: Throwable) {} }.start()
    }

    private fun versionName() = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Throwable) { "?" }

    /** Activada en Ajustes pero Android no la está corriendo (sale "No funciona"). */
    private fun servicioCaido(): Boolean = try {
        val am = getSystemService(ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
        servicioActivo() && am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .none { it.resolveInfo?.serviceInfo?.packageName == packageName }
    } catch (_: Throwable) { false }

    private fun servicioActivo() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?.contains(packageName) == true

    private fun pintar() {
        val c = this
        saludo.text = "Hola, ${Cuenta.usuario(c)}. Versión ${versionName()}"
        btnAdmin.visibility = if (Cuenta.esAdmin(c)) View.VISIBLE else View.GONE

        // ----- Estado -----
        estado.removeAllViews()
        val on = servicioActivo(); val auto = Prefs.auto(c)
        val icono: Icono; val frase: String; val color: Int; val ayuda: String
        when {
            on && servicioCaido() -> { icono = Icono.ALERTA; frase = "Android la marcó como \"No funciona\""; color = Ui.ROJO; ayuda = "Toca el botón, entra a GOSH Bolsas, apágala y vuélvela a prender." }
            !on -> { icono = Icono.ALERTA; frase = "Falta activar la app"; color = Ui.NARANJA; ayuda = "Toca el botón de abajo, busca GOSH Bolsas y actívala." }
            !auto -> { icono = Icono.PAUSA; frase = "Apagada"; color = Ui.SUAVE; ayuda = "Préndela con el interruptor de Ajustes o con el botón redondo dentro de GOSH." }
            else -> { icono = Icono.RAYO; frase = "Lista para atrapar bolsas"; color = Ui.VERDE; ayuda = "Abre GOSH en la pestaña EN VIVO y déjala trabajando." }
        }
        estado.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            addView(Ui.ficha(c, icono, color, 48))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(Ui.texto(c, frase, 17f, Ui.TEXTO, true)); addView(Ui.texto(c, ayuda, 13f, Ui.SUAVE))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        if (!on || servicioCaido()) estado.addView(Ui.boton(c, if (on) "Arreglar en Accesibilidad" else "Activar GOSH Bolsas", Ui.NARANJA, Ui.TINTA) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        // ----- Ganancias -----
        val r = Stats.resumen(c)
        ganancias.removeAllViews()
        val pr = Stats.proyeccion(c)
        val hayMeta = pr.horas >= 0.25 && pr.dia > 0
        // El aro se llena según lo que gana en un día normal. Solo se anima cuando el número cambió.
        val nueva = copAntes < 0 || r.copHoy - copAntes >= 1
        ganancias.addView(Aro(c, "Hoy ganaste", r.copHoy, pr.dia,
            if (hayMeta) "${Math.round(r.copHoy * 100 / pr.dia)} % de un día normal" else "aproximado, en pesos", copAntes.coerceIn(0.0, r.copHoy), nueva))
        copAntes = r.copHoy
        ganancias.addView(Ui.fila(c,
            Ui.cuadro(c, Icono.BOLSA, Ui.num(r.capHoy.toDouble()), "bolsas", Ui.NARANJA),
            Ui.cuadro(c, Icono.MONEDA, Ui.num(r.monHoy), "monedas", Ui.AMARILLO),
            Ui.cuadro(c, Icono.GEMA, Ui.num(r.bcHoy, 3), "BC", Ui.AZUL)))
        val intentos = r.capHoy + r.perdidasHoy
        if (intentos > 0) ganancias.addView(Ui.renglon(c, Icono.PUNTERIA, "Atrapó ${r.capHoy} de $intentos bolsas", "${Math.round(r.capHoy * 100.0 / intentos)} %", Ui.TEXTO, Ui.AZUL))
        ganancias.addView(Ui.renglon(c, Icono.COPA, "Desde que empezaste", Ui.cop(r.copTot)))
        ganancias.addView(Ui.texto(c, "${Ui.num(r.capTot.toDouble())} bolsas, ${Ui.num(r.monTot)} monedas y ${Ui.num(r.bcTot, 3)} BC en total. Los pesos son aproximados.", 12.5f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })

        // ----- Estimado (tiene en cuenta el tiempo que de verdad trabaja) -----
        if (!nueva && estimado.childCount > 0) return      // sin cambios no se vuelve a armar (así tampoco se pierde el toque)
        estimado.removeAllViews()
        estimado.addView(Ui.titulo(c, Icono.SUBE, "¿Cuánto puedes ganar?", Ui.VERDE))
        if (pr.horas >= 0.25 && pr.copPorHora > 0) {
            estimado.addView(Ui.proyeccion(c, pr.dia, pr.copPorHora * 24, "Si trabajara 24 horas sin parar", true))
            estimado.addView(Ui.fila(c,
                Ui.cuadro(c, Icono.RAYO, Ui.cop(pr.copPorHora), "por cada hora", Ui.AMARILLO),
                Ui.cuadro(c, Icono.RELOJ, "${Ui.num(pr.horasPorDia, 1)} h", "trabaja al día", Ui.AZUL)).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(c, 16) })
            estimado.addView(Ui.nota(c, "Calculado con ${Ui.num(pr.horas, 1)} horas de trabajo en ${Ui.num(pr.dias, 1)} ${if (pr.dias < 1.05) "día" else "días"}. Mientras más trabaje, más exacto."))
        } else estimado.addView(Ui.texto(c, "Déjala trabajar al menos 15 minutos y aquí te digo cuánto puedes ganar al día, la semana, el mes y el año.", 15f, Ui.SUAVE))
        estimado.addView(Ui.nota(c, "7.000 monedas = \$2.000 y 1 BC = ${Ui.cop(Stats.COP_POR_BC)} (dólar a ${Ui.cop(Trm.pesos)})", Icono.MONEDA))
    }

    private fun revisarUpd(manual: Boolean) {
        upd.text = "Tienes la versión ${versionName()}. Buscando…"
        Updater.revisar(this) { listo -> runOnUiThread {
            if (isFinishing) return@runOnUiThread
            upd.text = "Tienes la versión ${versionName()}. ${Updater.ultimoEstado}"
            if (listo) {
                if (!Updater.puedeInstalar(this)) {
                    // Los Ajustes se abren solo si la persona toca el botón: antes se abrían cada vez que se entraba a la app.
                    if (manual) { upd.append("\nDale permiso a GOSH Bolsas para instalar apps y vuelve aquí."); Updater.pedirPermiso(this) }
                    else upd.append("\nFalta el permiso para instalarla: toca \"Buscar actualización\" y actívalo.")
                } else if (manual || System.currentTimeMillis() - Updater.ultimoAviso > 10 * 60_000) {
                    if (!(Prefs.autoUpdate(this) && Updater.instalarSolo(this))) Updater.instalar(this)
                }
                else upd.append("\nToca \"Buscar actualización\" para instalarla.")
            }
        } }
    }

    private fun sw(t: String, v: Boolean, f: (Boolean) -> Unit) = Switch(this).apply {
        text = t; isChecked = v; textSize = 14.5f; setTextColor(Ui.TEXTO); typeface = Ui.letra(this@MainActivity)
        val est = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = android.content.res.ColorStateList(est, intArrayOf(Ui.AMARILLO, Ui.SUAVE))
        trackTintList = android.content.res.ColorStateList(est, intArrayOf(Ui.AMARILLO, Ui.SUAVE))
        setPadding(0, Ui.dp(this@MainActivity, 10), 0, Ui.dp(this@MainActivity, 10))
        setOnCheckedChangeListener { _, ch -> f(ch) }
    }

    /** Junta las capturas de diagnóstico en un .zip y abre "Compartir". */
    private fun compartirCapturas() {
        val c = this
        val fotos = Diagnostico.archivos(c, Diagnostico.Tipo.CAPTURAS)
        if (fotos.isEmpty()) {
            Toast.makeText(c, if (Prefs.capturas(c)) "Aún no hay capturas: se toma una cada 5 min con GOSH abierto" else "Primero activa \"Capturas de pantalla para diagnóstico\"", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(c, "Preparando ${fotos.size} capturas…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val zip = Diagnostico.copia(c, Diagnostico.Tipo.CAPTURAS, ".zip")
                java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { z ->
                    File(filesDir, "registro.txt").takeIf { it.exists() }?.let { z.putNextEntry(java.util.zip.ZipEntry("registro.txt")); it.inputStream().use { i -> i.copyTo(z) }; z.closeEntry() }
                    for (f in fotos) { if (!f.exists()) continue; z.putNextEntry(java.util.zip.ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
                }
                val abrir = Diagnostico.compartir(c, Diagnostico.Tipo.CAPTURAS, zip, "application/zip", "Enviar capturas", fotos.last().name)
                runOnUiThread { try { startActivity(abrir) } catch (_: Throwable) {} }
            } catch (t: Throwable) { runOnUiThread { Toast.makeText(c, "No se pudo: ${t.message}", Toast.LENGTH_LONG).show() } }
        }.start()
    }

    private fun share() {
        val t = Diagnostico.Tipo.PANTALLAS; val pantallas = Diagnostico.archivos(this, t)
        val out = Diagnostico.copia(this, t, ".txt")
        val sb = StringBuilder()
        File(filesDir, "registro.txt").takeIf { it.exists() }?.let { sb.append("### REGISTRO\n").append(it.readText()).append('\n') }
        pantallas.forEach { try { sb.append(it.readText()).append('\n') } catch (_: java.io.IOException) {} }
        out.writeText(sb.toString())
        startActivity(Diagnostico.compartir(this, t, out, "text/plain", "Enviar diagnóstico", pantallas.lastOrNull()?.name))
    }

    /** Al apagar el diagnóstico o las capturas se borra lo guardado. Si hay algo sin enviar, primero pregunta. */
    private fun alApagar(t: Diagnostico.Tipo, s: Switch) {
        val n = Diagnostico.sinEnviar(this, t).size
        if (n == 0) { Diagnostico.borrar(this, t); return }
        val que = if (t == Diagnostico.Tipo.CAPTURAS) "capturas" else "pantallas de diagnóstico"
        android.app.AlertDialog.Builder(this).setCancelable(false)
            .setTitle("Hay $n $que sin enviar").setMessage("Al apagar esta función se borran del celular para no ocupar espacio.")
            .setPositiveButton("Enviar antes") { _, _ -> if (t == Diagnostico.Tipo.CAPTURAS) compartirCapturas() else share() }
            .setNegativeButton("Borrar") { _, _ -> Diagnostico.borrar(this, t); Toast.makeText(this, "Listo, borradas", Toast.LENGTH_SHORT).show() }
            .setNeutralButton("Dejar prendida") { _, _ -> s.isChecked = true }
            .show()
    }
}
