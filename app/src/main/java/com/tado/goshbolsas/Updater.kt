package com.tado.goshbolsas

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualizador: revisa la versión publicada en GitHub (release "ultima"), descarga el APK nuevo
 * y abre el instalador de Android. Android siempre pide un toque en "Instalar" (sin root no se puede evitar).
 */
object Updater {
    private const val BASE = "https://github.com/nociodiegoh-jpg/gosh-bolsas-app/releases/download/ultima/"
    @Volatile private var trabajando = false
    @Volatile var ultimoEstado = ""
    @Volatile var ultimoAviso = 0L

    fun versionActual(c: Context): Long {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    private fun apk(c: Context) = File(File(c.cacheDir, "update").apply { mkdirs() }, "GoshBolsas.apk")
    private fun sp(c: Context) = c.getSharedPreferences("gosh_bolsas", 0)

    /** ¿Hay un APK nuevo ya descargado esperando instalarse? */
    fun pendiente(c: Context): Boolean =
        apk(c).exists() && sp(c).getLong("upd_code", 0) > versionActual(c)

    private fun get(url: String): HttpURLConnection {
        var u = URL(url)
        repeat(5) {
            val con = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", "GoshBolsas")
            }
            val code = con.responseCode
            if (code in 300..399) { u = URL(u, con.getHeaderField("Location")); con.disconnect() }
            else if (code == 200) return con
            else { con.disconnect(); throw RuntimeException("HTTP $code") }
        }
        throw RuntimeException("demasiadas redirecciones")
    }

    /** Revisa y descarga en segundo plano. Al terminar llama a listo(true) si hay APK nuevo listo para instalar. */
    fun revisar(c: Context, listo: (Boolean) -> Unit) {
        if (trabajando) return
        trabajando = true
        val app = c.applicationContext
        Thread {
            var ok = false
            try {
                val info = JSONObject(get(BASE + "version.json").inputStream.bufferedReader().use { it.readText() })
                val code = info.getLong("code"); val name = info.optString("name")
                if (code <= versionActual(app)) {
                    ultimoEstado = "Tienes la última versión"
                } else if (pendiente(app) && sp(app).getLong("upd_code", 0) == code) {
                    ok = true; ultimoEstado = "Versión $name lista para instalar"
                } else if (sp(app).getLong("upd_mala", 0) == code && System.currentTimeMillis() - sp(app).getLong("upd_mala_ts", 0) in 0..sp(app).getLong("upd_mala_ms", 3_600_000)) {
                    ultimoEstado = "La versión $name no se pudo instalar; se vuelve a descargar en un rato"
                } else {
                    ultimoEstado = "Descargando versión $name…"
                    val tmp = File(apk(app).parentFile, "descarga.apk")
                    get(BASE + "GoshBolsas.apk").inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    if (tmp.length() < 100_000) throw RuntimeException("APK incompleto")
                    // Android tiene que poder leerlo y ser de verdad esta app en la versión anunciada (o más nueva).
                    val pi = app.packageManager.getPackageArchiveInfo(tmp.path, 0)
                    val v = if (pi == null) -1L else if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
                    if (pi?.packageName != app.packageName || v < code) { tmp.delete(); throw RuntimeException("APK dañado o de otra versión") }
                    tmp.renameTo(apk(app))
                    sp(app).edit().putLong("upd_code", code).putString("upd_name", name).apply()
                    ok = true; ultimoEstado = "Versión $name lista para instalar"
                }
            } catch (t: Throwable) {
                ultimoEstado = "No pude revisar actualizaciones ($t)"
            } finally { trabajando = false }
            try { listo(ok) } catch (_: Throwable) {}
        }.start()
    }

    /** Android rechazó el archivo: se borra y se descarga de nuevo dentro de una hora (antes se reintentaba el mismo para siempre). */
    fun descartar(c: Context, esperar: Long = 3_600_000) {
        sp(c).edit().putLong("upd_mala", sp(c).getLong("upd_code", 0)).putLong("upd_mala_ts", System.currentTimeMillis()).putLong("upd_mala_ms", esperar).remove("upd_code").apply()
        apk(c).delete()
    }

    /** Borra el instalador de una versión que ya está puesta (se quedaba guardado para siempre). */
    fun borrarInstalado(c: Context) { if (!trabajando && !pendiente(c)) apk(c).delete() }

    fun puedeInstalar(c: Context) = Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()

    /** Abre el permiso "Instalar apps desconocidas" para esta app. */
    fun pedirPermiso(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Momento en que se pidió instalar sin preguntar (el servicio toca "Instalar" solo durante 3 minutos). */
    @Volatile var instalandoDesde = 0L
    fun instalando() = System.currentTimeMillis() - instalandoDesde < 180_000

    /**
     * Instala con PackageInstaller. En Android 12+ y cuando esta app ya se instaló a sí misma antes,
     * no pide nada. Si Android pide confirmar, se abre su ventana y el servicio toca "Instalar".
     */
    fun instalarSolo(c: Context): Boolean {
        if (!pendiente(c) || !puedeInstalar(c)) return false
        return try {
            val pi = c.packageManager.packageInstaller
            val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(c.packageName)
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                val f = apk(c)
                s.openWrite("GoshBolsas.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
                val pend = android.app.PendingIntent.getBroadcast(c, id, Intent(c, InstalarReceiver::class.java), flags)
                instalandoDesde = System.currentTimeMillis(); ultimoAviso = instalandoDesde
                s.commit(pend.intentSender)
            }
            true
        } catch (t: Throwable) { ultimoEstado = "No pude instalar solo ($t)"; false }
    }

    /** Abre el instalador de Android con el APK descargado. Devuelve false si falta permiso o archivo. */
    fun instalar(c: Context): Boolean {
        if (!pendiente(c) || !puedeInstalar(c)) return false
        ultimoAviso = System.currentTimeMillis()
        val uri = FileProvider.getUriForFile(c, "com.tado.goshbolsas.files", apk(c))
        c.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        return true
    }
}
