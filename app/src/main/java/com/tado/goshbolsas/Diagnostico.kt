package com.tado.goshbolsas

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Archivos de diagnóstico que guarda nuestra app: las capturas (carpeta "capturas") y las pantallas leídas ("dumps/pantalla_").
 * No se quedan ocupando espacio: se borran 15 minutos después de enviarlos y al apagar su función.
 * Android solo dice qué app se eligió en "Compartir", no si el envío terminó: por eso se esperan esos minutos, y si se
 * cierra "Compartir" sin elegir no se borra nada. El registro.txt se conserva: nunca pasa de 0,3 MB. No toca nada de GOSH.
 */
object Diagnostico {
    enum class Tipo(val carpeta: String, val prefijo: String, val copia: String) {
        CAPTURAS("capturas", "cap_", "capturas_"), PANTALLAS("dumps", "pantalla_", "diagnostico_")
    }
    private const val ESPERA = 15 * 60_000L
    private const val DIA = 86_400_000L
    private fun p(c: Context) = c.getSharedPreferences("diagnostico", 0)

    fun archivos(c: Context, t: Tipo): List<File> =
        File(c.filesDir, t.carpeta).listFiles()?.filter { it.name.startsWith(t.prefijo) }?.sortedBy { it.name } ?: emptyList()

    fun sinEnviar(c: Context, t: Tipo): List<File> { val hasta = p(c).getString("${t}_hasta", "") ?: ""; return archivos(c, t).filter { it.name > hasta } }

    /** Copia nueva para compartir. Nombre distinto cada vez, para no pisar una que otra app todavía esté leyendo. */
    fun copia(c: Context, t: Tipo, ext: String): File =
        File(File(c.filesDir, "dumps").apply { mkdirs() }, t.copia + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ext)

    /** Ventana "Compartir" que avisa cuando se elige una app. [ultimo] es el archivo más nuevo que va en la copia. */
    fun compartir(c: Context, t: Tipo, copia: File, mime: String, titulo: String, ultimo: String?): Intent {
        val envio = Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(c, "com.tado.goshbolsas.files", copia)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val aviso = Intent(c, CompartidoReceiver::class.java).putExtra("tipo", t.name).putExtra("ultimo", ultimo ?: "")
        // Mutable: Android tiene que poder agregarle la app elegida. Es interno y va dirigido a nuestro receptor.
        val pi = PendingIntent.getBroadcast(c, 40 + t.ordinal, aviso, PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
        return Intent.createChooser(envio, titulo, pi.intentSender)
    }

    fun enviado(c: Context, t: Tipo, ultimo: String) {
        p(c).edit().apply { if (ultimo.isNotEmpty()) putString("${t}_hasta", ultimo) }.putLong("${t}_at", System.currentTimeMillis()).apply()
    }

    fun borrar(c: Context, t: Tipo) = archivos(c, t).forEach { it.delete() }

    private fun encendida(c: Context, t: Tipo) = if (t == Tipo.CAPTURAS) Prefs.capturas(c) else Prefs.diag(c)

    /** Borra lo ya enviado, las copias viejas y lo que quedó de una función apagada. Se llama cada 5 min y al abrir la app.
     *  @return cuántos archivos borró */
    fun limpiar(c: Context, ahora: Long = System.currentTimeMillis()): Int {
        var n = 0
        fun quitar(f: File) { if (f.delete()) n++ }
        for (t in Tipo.values()) {
            val hasta = p(c).getString("${t}_hasta", "") ?: ""; val at = p(c).getLong("${t}_at", 0L)
            // Si el reloj del celular se atrasó, no esperar de más.
            val pasado = at > 0 && (ahora - at >= ESPERA || ahora < at)
            if (pasado) archivos(c, t).filter { it.name <= hasta }.forEach { quitar(it) }
            // Apagada y sin nada nuevo en un día: nadie lo va a enviar.
            if (!encendida(c, t)) archivos(c, t).let { l -> if (l.isNotEmpty() && l.all { ahora - it.lastModified() > DIA }) l.forEach { quitar(it) } }
            // Copias para compartir (también las de versiones anteriores, sin fecha en el nombre).
            File(c.filesDir, "dumps").listFiles()?.filter { it.name.startsWith(t.copia.dropLast(1)) }
                ?.filter { val edad = ahora - it.lastModified(); edad > DIA || (pasado && it.lastModified() <= at && edad >= ESPERA) }?.forEach { quitar(it) }
        }
        return n
    }
}

/** Android lo llama cuando la persona elige con qué app compartir. */
class CompartidoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try { Diagnostico.enviado(c, Diagnostico.Tipo.valueOf(i.getStringExtra("tipo") ?: return), i.getStringExtra("ultimo") ?: "") } catch (_: Throwable) {}
    }
}
