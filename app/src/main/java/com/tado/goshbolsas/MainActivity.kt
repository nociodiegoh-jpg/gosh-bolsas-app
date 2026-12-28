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
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : Activity() {
    private lateinit var estado: LinearLayout
    private lateinit var ganancias: LinearLayout
    private lateinit var estimado: LinearLayout
    private lateinit var swAuto: Switch
    private lateinit var upd: TextView
    private lateinit var saludo: TextView
    private lateinit var btnAdmin: View

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (!Cuenta.activa(this)) { startActivity(Intent(this, CuentaActivity::class.java)); finish(); return }
        window.statusBarColor = Ui.FONDO
        Trm.actualizar(this)
        val c = this
        val l = Ui.pantalla(c)

        l.addView(Ui.texto(c, "💰 GOSH Bolsas", 26f, Ui.TEXTO, true))
        saludo = Ui.texto(c, "", 14f, Ui.SUAVE)
        l.addView(saludo)
        btnAdmin = Ui.boton(c, "👥  Ver todas las cuentas (administrador)", Ui.AZUL, 0xFF06202E.toInt()) {
            startActivity(Intent(c, AdminActivity::class.java))
        }
        l.addView(btnAdmin)

        estado = Ui.tarjeta(c); l.addView(estado)
        ganancias = Ui.tarjeta(c); l.addView(ganancias)
        estimado = Ui.tarjeta(c); l.addView(estimado)

        // Ajustes
        val aj = Ui.tarjeta(c)
        aj.addView(Ui.titulo(c, "AJUSTES"))
        swAuto = sw("Atrapar bolsas automáticamente", Prefs.auto(c)) { Prefs.setAuto(c, it); pintar() }
        aj.addView(swAuto)
        aj.addView(sw("Buscar bolsas en la lista EN VIVO", Prefs.saltar(c)) { Prefs.setSaltar(c, it) })
        aj.addView(sw("Mientras un contador es largo, buscar otras bolsas y volver a tiempo", Prefs.agenda(c)) { Prefs.setAgenda(c, it) })
        aj.addView(sw("Alarma \"¡Cárgame!\" con menos de 15 % de batería", Prefs.alarmaBateria(c)) { Prefs.setAlarmaBateria(c, it) })
        aj.addView(sw("Actualizarse sola (sin preguntar)", Prefs.autoUpdate(c)) { Prefs.setAutoUpdate(c, it) })
        aj.addView(sw("Modo diagnóstico (solo si te lo piden)", Prefs.diag(c)) { Prefs.setDiag(c, it) })
        aj.addView(sw("Capturas de pantalla para diagnóstico (cada 5 min, máx. 250)", Prefs.capturas(c)) { Prefs.setCapturas(c, it) })
        aj.addView(Ui.boton(c, "🔋  Quitar ahorro de batería") {
            try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
            catch (_: Throwable) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        })
        aj.addView(Ui.boton(c, "📤  Enviar diagnóstico") { share() })
        aj.addView(Ui.boton(c, "🖼️  Enviar capturas de diagnóstico") { compartirCapturas() })
        l.addView(aj)

        // Actualización
        val ac = Ui.tarjeta(c)
        ac.addView(Ui.titulo(c, "ACTUALIZACIÓN"))
        upd = Ui.texto(c, "", 14f, Ui.SUAVE); ac.addView(upd)
        ac.addView(Ui.boton(c, "🔄  Buscar actualización") { revisarUpd(true) })
        l.addView(ac)

        // Cuenta
        val cu = Ui.tarjeta(c)
        cu.addView(Ui.titulo(c, "MI CUENTA"))
        cu.addView(Ui.boton(c, "Reiniciar mi contador de ganancias (mantén presionado)") {
            Toast.makeText(c, "Mantén presionado para reiniciar", Toast.LENGTH_SHORT).show()
        }.apply { setOnLongClickListener { Stats.borrar(c); pintar(); true } })
        cu.addView(Ui.boton(c, "Cerrar sesión") {
            Cuenta.salir(c); startActivity(Intent(c, CuentaActivity::class.java)); finish()
        })
        cu.addView(Ui.boton(c, "Borrar mi cuenta y mis datos (mantén presionado)", 0xFF3A1D1D.toInt(), 0xFFFCA5A5.toInt()) {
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
        saludo.text = "Hola, ${Cuenta.usuario(c)} · versión ${versionName()}"
        btnAdmin.visibility = if (Cuenta.esAdmin(c)) View.VISIBLE else View.GONE

        // ----- Estado -----
        estado.removeAllViews()
        val on = servicioActivo(); val auto = Prefs.auto(c)
        val icono: String; val frase: String; val color: Int; val ayuda: String
        when {
            on && servicioCaido() -> { icono = "⚠️"; frase = "Android la marcó como \"No funciona\""; color = Ui.ROJO; ayuda = "Toca el botón, entra a GOSH Bolsas, apágala y vuélvela a prender." }
            !on -> { icono = "⚠️"; frase = "Falta activar la app"; color = Ui.NARANJA; ayuda = "Toca el botón de abajo, busca GOSH Bolsas y actívala." }
            !auto -> { icono = "⏸️"; frase = "Apagada"; color = Ui.SUAVE; ayuda = "Préndela con el interruptor de Ajustes o con el botón redondo dentro de GOSH." }
            else -> { icono = "✅"; frase = "Lista para atrapar bolsas"; color = Ui.VERDE; ayuda = "Abre GOSH en la pestaña EN VIVO y déjala trabajando." }
        }
        estado.background = Ui.fondoRedondo(Ui.TARJETA, Ui.dp(c, 18).toFloat(), color, c)
        estado.addView(Ui.texto(c, "$icono  $frase", 20f, color, true))
        estado.addView(Ui.texto(c, ayuda, 14f, Ui.SUAVE))
        if (!on || servicioCaido()) estado.addView(Ui.boton(c, if (on) "Arreglar en Accesibilidad" else "Activar GOSH Bolsas", Ui.NARANJA, 0xFF2A1200.toInt()) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        // ----- Ganancias -----
        val r = Stats.resumen(c)
        ganancias.removeAllViews()
        ganancias.addView(Ui.titulo(c, "HOY GANASTE"))
        ganancias.addView(Ui.texto(c, Ui.cop(r.copHoy), 40f, Ui.VERDE, true))
        ganancias.addView(Ui.texto(c, "pesos colombianos, aproximado", 13f, Ui.SUAVE))
        ganancias.addView(Ui.fila(c,
            Ui.cuadro(c, "🪙", Ui.num(r.monHoy), "monedas", Ui.AMARILLO),
            Ui.cuadro(c, "💎", Ui.num(r.bcHoy, 3), "BC", Ui.AZUL),
            Ui.cuadro(c, "🎁", Ui.num(r.capHoy.toDouble()), "bolsas")))
        val intentos = r.capHoy + r.perdidasHoy
        if (intentos > 0) ganancias.addView(Ui.texto(c, "🎯 Efectividad hoy: ${r.capHoy} de $intentos bolsas (${Math.round(r.capHoy * 100.0 / intentos)} %)", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        ganancias.addView(Ui.espacio(c, 14))
        ganancias.addView(Ui.titulo(c, "DESDE QUE EMPEZASTE"))
        ganancias.addView(Ui.texto(c, Ui.cop(r.copTot), 24f, Ui.TEXTO, true))
        ganancias.addView(Ui.texto(c, "🪙 ${Ui.num(r.monTot)} monedas  ·  💎 ${Ui.num(r.bcTot, 3)} BC  ·  🎁 ${Ui.num(r.capTot.toDouble())} bolsas", 13f, Ui.SUAVE))

        // ----- Estimado (tiene en cuenta el tiempo que de verdad trabaja) -----
        estimado.removeAllViews()
        estimado.addView(Ui.titulo(c, "¿CUÁNTO PUEDES GANAR?"))
        val pr = Stats.proyeccion(c)
        if (pr.horas >= 0.25 && pr.copPorHora > 0) {
            estimado.addView(Ui.texto(c, "Gana unos ${Ui.cop(pr.copPorHora)} por cada hora que trabaja.", 15f))
            estimado.addView(Ui.texto(c, "En los últimos días trabaja en promedio ${Ui.num(pr.horasPorDia, 1)} h al día. Si sigue igual:", 14f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
            estimado.addView(Ui.renglon(c, "☀️", "Al día", Ui.cop(pr.dia), Ui.VERDE))
            estimado.addView(Ui.renglon(c, "🗓️", "A la semana", Ui.cop(pr.semana), Ui.VERDE))
            estimado.addView(Ui.renglon(c, "📅", "Al mes", Ui.cop(pr.mes), Ui.VERDE))
            estimado.addView(Ui.renglon(c, "🏆", "Al año", Ui.cop(pr.anio), Ui.VERDE))
            estimado.addView(Ui.texto(c, "Si trabajara 24 h al día: ${Ui.cop(pr.copPorHora * 24)} al día · ${Ui.cop(pr.copPorHora * 24 * 30)} al mes", 13f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
            estimado.addView(Ui.texto(c, "Calculado con ${Ui.num(pr.horas, 1)} horas de trabajo en ${Ui.num(pr.dias, 1)} días. Mientras más trabaje, más exacto.", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
        } else estimado.addView(Ui.texto(c, "Déjala trabajar al menos 15 minutos y aquí te digo cuánto puedes ganar al día, la semana, el mes y el año.", 15f, Ui.SUAVE))
        estimado.addView(Ui.texto(c, "💡 7.000 monedas = \$2.000 · 1 BC = ${Ui.cop(Stats.COP_POR_BC)} (dólar a ${Ui.cop(Trm.pesos)})", 12f, Ui.SUAVE).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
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
        text = t; isChecked = v; textSize = 16f; setTextColor(Ui.TEXTO)
        setPadding(0, Ui.dp(this@MainActivity, 10), 0, Ui.dp(this@MainActivity, 10))
        setOnCheckedChangeListener { _, ch -> f(ch) }
    }

    /** Junta las capturas de diagnóstico en un .zip y abre "Compartir". */
    private fun compartirCapturas() {
        val c = this
        val fotos = File(filesDir, "capturas").listFiles()?.filter { it.name.startsWith("cap_") }?.sortedBy { it.name } ?: emptyList()
        if (fotos.isEmpty()) {
            Toast.makeText(c, if (Prefs.capturas(c)) "Aún no hay capturas: se toma una cada 5 min con GOSH abierto" else "Primero activa \"Capturas de pantalla para diagnóstico\"", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(c, "Preparando ${fotos.size} capturas…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val dir = File(filesDir, "dumps").apply { mkdirs() }
                val zip = File(dir, "capturas.zip")
                java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { z ->
                    File(filesDir, "registro.txt").takeIf { it.exists() }?.let { z.putNextEntry(java.util.zip.ZipEntry("registro.txt")); it.inputStream().use { i -> i.copyTo(z) }; z.closeEntry() }
                    for (f in fotos) { z.putNextEntry(java.util.zip.ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
                }
                val uri = FileProvider.getUriForFile(c, "com.tado.goshbolsas.files", zip)
                runOnUiThread {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Enviar capturas"))
                }
            } catch (t: Throwable) { runOnUiThread { Toast.makeText(c, "No se pudo: ${t.message}", Toast.LENGTH_LONG).show() } }
        }.start()
    }

    private fun share() {
        val dir = File(filesDir, "dumps").apply { mkdirs() }
        val out = File(dir, "diagnostico.txt")
        val sb = StringBuilder()
        File(filesDir, "registro.txt").takeIf { it.exists() }?.let { sb.append("### REGISTRO\n").append(it.readText()).append('\n') }
        dir.listFiles()?.filter { it.name.startsWith("pantalla_") }?.sortedBy { it.name }?.forEach { sb.append(it.readText()).append('\n') }
        out.writeText(sb.toString())
        val uri = FileProvider.getUriForFile(this, "com.tado.goshbolsas.files", out)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Enviar diagnóstico"))
    }
}
