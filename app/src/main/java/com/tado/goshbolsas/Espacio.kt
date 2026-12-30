package com.tado.goshbolsas

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.storage.StorageManager
import java.io.File
import java.util.Locale

/**
 * Almacenamiento del celular. El bot entra a unos mil lives al día y cada live deja archivos en GOSH.
 * Android no deja que una app borre los archivos de otra, pero sí deja pedir espacio: con allocateBytes() es el
 * propio Android el que borra cachés (archivos temporales). Nunca toca los datos ni la sesión de ninguna app.
 * No pide permisos y no abre Ajustes ni saca a GOSH de la pantalla. Puede borrar también la caché de otras apps.
 *  - Cada 30 min mira el espacio y cada 6 h lo anota en el registro, para saber qué celular se está llenando.
 *  - Si queda poco (menos de 10 GB), avisa en voz alta con [avisar]; nunca borra datos.
 *  - Si queda menos del 20 % libre y hay caché que borrar, la pide; máximo una vez cada 6 h.
 */
class Espacio(private val c: Context, private val avisar: (Long, Long) -> Unit = { _, _ -> }, private val log: (String) -> Unit) {
    private val SEIS_HORAS = 6 * 3_600_000L
    private val MB = 1_048_576L
    private var anotadoAt = 0L
    private var limpiadoAt = 0L
    @Volatile private var trabajando = false

    /** borrable = solo la caché que pasa de la reserva de Android, no toda la que hay. La reserva va del 2 % del celular
     *  (casi lleno) al 10 % (con 20 % libre o más): en uno de 107 GB, hasta 10,7 GB de caché pueden salir como 0. */
    private class Medida(val total: Long, val libre: Long, val borrable: Long, val pedible: Long)

    private fun medir(): Medida {
        val total = c.filesDir.totalSpace; val libre = c.filesDir.usableSpace
        if (Build.VERSION.SDK_INT < 26) return Medida(total, libre, 0, 0)
        val pedible = c.getSystemService(StorageManager::class.java).getAllocatableBytes(StorageManager.UUID_DEFAULT)
        // Android aparta un mínimo (5 % o 500 MB, lo menor) que no presta: se suma para saber cuánto es caché.
        val apartado = minOf(total / 20, 500 * MB)
        return Medida(total, libre, (pedible + apartado - libre).coerceAtLeast(0), pedible)
    }

    /** momentoLibre: false si hay una bolsa abierta o a punto de abrir; en ese caso no se limpia y se mira en la próxima vuelta. */
    fun revisar(momentoLibre: Boolean) {
        if (trabajando) return
        trabajando = true
        Thread {
            try {
                limpiarPropios()
                val ahora = SystemClock.elapsedRealtime()
                val m = medir()
                val poco = m.libre < m.total / 5
                if (anotadoAt == 0L || ahora - anotadoAt > SEIS_HORAS) {
                    anotadoAt = ahora
                    log("ESPACIO: libres ${gb(m.libre)} de ${gb(m.total)} GB; caché por encima de la reserva de Android ${gb(m.borrable)} GB; GOSH Bolsas ocupa ${propio() / MB} MB")
                    if (poco && m.borrable < 300 * MB) log("ESPACIO: queda poco y Android no presta más caché; puede haber varios GB en su reserva. Mirar GOSH en Ajustes")
                }
                if (poco && momentoLibre && m.borrable >= 300 * MB && (limpiadoAt == 0L || ahora - limpiadoAt > SEIS_HORAS) && Build.VERSION.SDK_INT >= 26) {
                    limpiadoAt = ahora
                    c.getSystemService(StorageManager::class.java).allocateBytes(StorageManager.UUID_DEFAULT, m.pedible)
                    val d = c.filesDir.usableSpace
                    log("ESPACIO: le pedí a Android borrar caché; libres antes ${gb(m.libre)} GB, ahora ${gb(d)} GB")
                }
                avisar(c.filesDir.usableSpace, m.total)
            } catch (t: Throwable) { log("ESPACIO: no se pudo revisar ($t)") } finally { trabajando = false }
        }.start()
    }

    /** Sobras de nuestra app: el instalador de una versión ya puesta y las copias que se armaron para compartir. */
    private fun limpiarPropios() {
        try {
            Updater.borrarInstalado(c)
            Diagnostico.limpiar(c)
        } catch (_: Throwable) {}
    }

    private fun propio() = listOf(c.filesDir, c.cacheDir).sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    private fun gb(b: Long) = "%.1f".format(Locale.US, b / 1_073_741_824.0)
}
