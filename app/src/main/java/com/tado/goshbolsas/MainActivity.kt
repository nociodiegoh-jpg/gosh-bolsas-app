package com.tado.goshbolsas

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.NumberFormat
import java.util.Locale
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var panel: TextView
    private lateinit var swAuto: Switch
    private lateinit var upd: TextView
    private lateinit var btnUpd: Button

    private lateinit var cuenta: TextView
    private lateinit var btnAdmin: Button

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (!Cuenta.activa(this)) { startActivity(Intent(this, CuentaActivity::class.java)); finish(); return }
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        l.addView(TextView(this).apply { text = "GOSH Bolsas"; textSize = 26f })
        cuenta = TextView(this).apply { textSize = 14f; setPadding(0, 8, 0, 0) }
        l.addView(cuenta)
        btnAdmin = Button(this).apply { text = "Panel de cuentas (administrador)"; setOnClickListener { startActivity(Intent(this@MainActivity, AdminActivity::class.java)) } }
        l.addView(btnAdmin)
        status = TextView(this).apply { textSize = 15f; setPadding(0, 24, 0, 24) }
        l.addView(status)
        panel = TextView(this).apply {
            textSize = 15f; setPadding(32, 24, 32, 24); setBackgroundColor(0xFFF1F8F3.toInt()); setTextColor(0xFF1B3A26.toInt())
        }
        l.addView(panel)
        upd = TextView(this).apply { textSize = 14f; setPadding(0, 24, 0, 8) }
        l.addView(upd)
        btnUpd = Button(this).apply { text = "Buscar actualización"; setOnClickListener { revisarUpd(true) } }
        l.addView(btnUpd)
        l.addView(Button(this).apply {
            text = "Reiniciar contador de ganancias"
            setOnLongClickListener { Stats.borrar(this@MainActivity); pintarPanel(); true }
            setOnClickListener { android.widget.Toast.makeText(this@MainActivity, "Mantén presionado para reiniciar", android.widget.Toast.LENGTH_SHORT).show() }
        })
        l.addView(Button(this).apply {
            text = "1. Activar servicio de accesibilidad"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        l.addView(Button(this).apply {
            text = "2. Quitar ahorro de batería (evita que se apague)"
            setOnClickListener {
                try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                catch (_: Throwable) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
        })
        l.addView(sw("Modo diagnóstico (guardar lo que ve)", Prefs.diag(this)) { Prefs.setDiag(this, it) })
        swAuto = sw("Atrapar bolsas automáticamente", Prefs.auto(this)) { Prefs.setAuto(this, it) }
        l.addView(swAuto)
        l.addView(sw("Buscar bolsas en la lista EN VIVO", Prefs.saltar(this)) { Prefs.setSaltar(this, it) })
        l.addView(Button(this).apply {
            text = "Compartir diagnóstico y registro"
            setOnClickListener { share() }
        })
        l.addView(Button(this).apply {
            text = "Cerrar sesión"
            setOnClickListener { Cuenta.salir(this@MainActivity); startActivity(Intent(this@MainActivity, CuentaActivity::class.java)); finish() }
        })
        l.addView(Button(this).apply {
            text = "Borrar mi cuenta y mis datos del servidor"
            setOnClickListener { android.widget.Toast.makeText(this@MainActivity, "Mantén presionado para borrar tu cuenta", android.widget.Toast.LENGTH_SHORT).show() }
            setOnLongClickListener {
                Thread {
                    val err = try { Cuenta.borrarCuenta(this@MainActivity); null } catch (t: Throwable) { t.message ?: "Sin conexión" }
                    runOnUiThread {
                        if (err == null) { startActivity(Intent(this@MainActivity, CuentaActivity::class.java)); finish() }
                        else android.widget.Toast.makeText(this@MainActivity, "No se pudo borrar: $err", android.widget.Toast.LENGTH_LONG).show()
                    }
                }.start(); true
            }
        })
        setContentView(ScrollView(this).apply { addView(l) })
    }

    override fun onResume() {
        super.onResume()
        if (!Cuenta.activa(this)) { startActivity(Intent(this, CuentaActivity::class.java)); finish(); return }
        Cuenta.enviar(this, versionName() ?: "")
        val ue = Cuenta.ultimoEnvio(this)
        cuenta.text = "Cuenta: ${Cuenta.usuario(this)}" + if (ue > 0) " · enviado hace ${(System.currentTimeMillis() - ue) / 60000} min" else ""
        btnAdmin.visibility = if (Cuenta.esAdmin(this)) android.view.View.VISIBLE else android.view.View.GONE
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains(packageName) == true
        val n = File(filesDir, "dumps").listFiles()?.size ?: 0
        status.text = (if (on) "Servicio: ACTIVO" else "Servicio: apagado (actívalo en el botón 1)") +
            "\nPantallas guardadas: $n" +
            "\nEn GOSH aparece un botón redondo ON/OFF que puedes arrastrar."
        swAuto.isChecked = Prefs.auto(this)
        pintarPanel()
        revisarUpd(false)
    }

    private fun versionName() = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Throwable) { "?" }

    private fun revisarUpd(manual: Boolean) {
        upd.text = "Versión instalada: ${versionName()}\nBuscando actualización…"
        Updater.revisar(this) { listo -> runOnUiThread {
            if (isFinishing) return@runOnUiThread
            upd.text = "Versión instalada: ${versionName()}\n${Updater.ultimoEstado}"
            if (listo) {
                if (!Updater.puedeInstalar(this)) {
                    upd.append("\nDale permiso a GOSH Bolsas para instalar apps y vuelve aquí.")
                    Updater.pedirPermiso(this)
                } else if (manual || System.currentTimeMillis() - Updater.ultimoAviso > 10 * 60_000) Updater.instalar(this)
                else upd.append("\nToca \"Buscar actualización\" para instalarla.")
            }
        } }
        if (manual) android.widget.Toast.makeText(this, "Buscando…", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun pintarPanel() {
        val r = Stats.resumen(this)
        val n = NumberFormat.getIntegerInstance(Locale("es", "CO"))
        fun cop(v: Double) = "$" + n.format(Math.round(v))
        val dia = r.copPorHora * 24
        panel.text = buildString {
            append("GANANCIAS\n\n")
            append("Hoy: ${Stats.fmt(r.monHoy)} monedas · ${Stats.fmt(r.bcHoy)} BC (${r.capHoy} bolsas)\n")
            append("     ≈ ${cop(r.copHoy)} COP en ${"%.1f".format(r.horasHoy)} h activa\n\n")
            append("Total: ${Stats.fmt(r.monTot)} monedas · ${Stats.fmt(r.bcTot)} BC (${r.capTot} bolsas)\n")
            append("     ≈ ${cop(r.copTot)} COP en ${"%.1f".format(r.horasTot)} h activa\n\n")
            if (r.horasTot >= 0.05) {
                append("Promedio: ${cop(r.copPorHora)} COP por hora activa\n")
                append("Estimado si trabaja 24 h: ${cop(dia)} al día · ${cop(dia * 30)} al mes\n")
                append("Estimado si trabaja 8 h: ${cop(r.copPorHora * 8)} al día · ${cop(r.copPorHora * 8 * 30)} al mes\n")
            } else append("Las estimaciones aparecen cuando la app lleve un rato trabajando.\n")
            append("\n(7.000 monedas = \$2.000 · 270 BC = \$20.000)")
        }
    }

    private fun sw(t: String, v: Boolean, f: (Boolean) -> Unit) = Switch(this).apply {
        text = t; isChecked = v; textSize = 16f; setPadding(0, 24, 0, 24)
        setOnCheckedChangeListener { _, c -> f(c) }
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
