package com.tado.goshbolsas

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Multicuentas: cada usuario crea una cuenta (usuario + clave propia de esta app, NUNCA la de GOSH).
 * Lo que se envía al servidor: bolsas capturadas (tipo y cantidad), el registro de actividad de la app,
 * la versión de la app y el modelo del celular. El usuario lo acepta al crear la cuenta.
 */
object Cuenta {
    private const val URL_BASE = "https://rkmrgjahathpvydgpyeo.supabase.co/rest/v1/rpc/"
    private const val KEY = "sb_publishable_P3JUtaDmucwHHQ0CuKN3Wg_jowEevQD"
    const val AVISO = "Al crear tu cuenta aceptas que GOSH Bolsas envíe al administrador de la app:\n" +
        "• Las bolsas que captures (monedas o BC y la cantidad).\n" +
        "• El registro de actividad de la app (lives a los que entra, toques, errores).\n" +
        "• La versión de la app, el modelo de tu celular y la última vez que la usaste.\n\n" +
        "No se envía tu clave de GOSH, ni tus mensajes, ni nada fuera de esta app. " +
        "Nunca escribas aquí la clave de tu cuenta de GOSH: crea una clave nueva solo para esta app. " +
        "Puedes borrar tu cuenta y todos sus datos cuando quieras desde la app."

    private fun sp(c: Context) = c.getSharedPreferences("gosh_cuenta", 0)
    fun token(c: Context): String? = sp(c).getString("token", null)
    fun usuario(c: Context): String = sp(c).getString("usuario", "") ?: ""
    fun esAdmin(c: Context) = sp(c).getBoolean("admin", false)
    fun activa(c: Context) = token(c) != null
    fun salir(c: Context) { sp(c).edit().clear().apply(); cola(c).delete() }

    fun dispositivo() = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"

    class Error(msg: String) : Exception(msg)

    /** Llama una función del servidor. Lanza Error con el mensaje del servidor si falla. Bloquea: usar fuera del hilo principal. */
    fun rpc(fn: String, body: JSONObject): String {
        val con = (URL(URL_BASE + fn).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("apikey", KEY)
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            con.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = con.responseCode
            val txt = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val m = try { JSONObject(txt).optString("message", txt) } catch (_: Throwable) { txt }
                throw Error(if (m.isBlank()) "Error del servidor ($code)" else m)
            }
            return txt
        } finally { con.disconnect() }
    }

    private fun guardarSesion(c: Context, r: String) {
        val j = JSONObject(r)
        sp(c).edit().putString("token", j.getString("token")).putString("usuario", j.getString("usuario"))
            .putBoolean("admin", j.optBoolean("admin")).apply()
    }

    fun registrar(c: Context, usuario: String, clave: String) =
        guardarSesion(c, rpc("registrar", JSONObject().put("p_usuario", usuario).put("p_clave", clave).put("p_dispositivo", dispositivo())))

    fun entrar(c: Context, usuario: String, clave: String) =
        guardarSesion(c, rpc("entrar", JSONObject().put("p_usuario", usuario).put("p_clave", clave).put("p_dispositivo", dispositivo())))

    fun borrarCuenta(c: Context) { rpc("borrar_mi_cuenta", JSONObject().put("p_token", token(c))); salir(c) }

    fun adminResumen(c: Context) = JSONArray(rpc("admin_resumen", JSONObject().put("p_token", token(c))))
    /** Lo ganado en cada hora de un día (0 = hoy, 1 = ayer), entre todas las cuentas. */
    fun adminPorHora(c: Context, diasAtras: Int) =
        JSONObject(rpc("admin_por_hora", JSONObject().put("p_token", token(c)).put("p_dias_atras", diasAtras)))
    /** Modo de todos los celulares. Con modo = null solo lo consulta. Devuelve {modo, cambiado}. */
    fun adminModo(c: Context, modo: String?) = JSONObject(rpc("admin_modo",
        JSONObject().put("p_token", token(c)).apply { if (modo != null) put("p_modo", modo) }))
    /** Celulares en equipo: prender, apagar o (con null) consultar. Devuelve {activo, cambiado, nivel, llamadas, ganadas}. */
    fun adminEquipo(c: Context, activo: Boolean?) = JSONObject(rpc("admin_equipo",
        JSONObject().put("p_token", token(c)).apply { if (activo != null) put("p_activo", activo) }))
    /** Efectividad del equipo en horas pico y fuera de pico: {horas_pico, dias, dia:{pico,resto}, semana:{pico,resto}}. */
    fun adminEfectividad(c: Context) = JSONObject(rpc("admin_efectividad", JSONObject().put("p_token", token(c))))
    /** Todo lo de un día (fecha "yyyy-MM-dd"): por hora, por cuenta y totales. */
    fun adminDia(c: Context, fecha: String) =
        JSONObject(rpc("admin_dia", JSONObject().put("p_token", token(c)).put("p_fecha", fecha)))
    /** Retiro: el conteo visible de hoy empieza de 0 desde este momento. No borra nada. */
    fun adminRetiro(c: Context) = JSONObject(rpc("admin_retiro", JSONObject().put("p_token", token(c))))
    /** Días con detalle (último mes) y resumen de cada mes del último año. */
    fun adminCalendario(c: Context) = JSONObject(rpc("admin_calendario", JSONObject().put("p_token", token(c))))
    fun adminEventos(c: Context, usuario: String) =
        JSONArray(rpc("admin_eventos", JSONObject().put("p_token", token(c)).put("p_usuario", usuario).put("p_limite", 300)))

    // ---------- Cola de envío (se guarda en archivo y se manda cada 2 minutos) ----------
    private fun cola(c: Context) = File(c.filesDir, "cola_envio.jsonl")
    private val lock = Any()

    fun encolar(c: Context, tipo: String, texto: String? = null, moneda: String? = null, cantidad: Double? = null) {
        if (!activa(c)) return
        try {
            val j = JSONObject().put("ts", System.currentTimeMillis()).put("tipo", tipo)
            if (texto != null) j.put("texto", texto.take(500))
            if (moneda != null) j.put("moneda", moneda)
            if (cantidad != null) j.put("cantidad", cantidad)
            synchronized(lock) {
                val f = cola(c)
                // Si no hay internet mucho tiempo, se queda con lo último (las capturas se guardan aparte en Stats).
                if (f.length() > 400_000) { val t = f.readLines(); f.writeText(t.takeLast(t.size / 2).joinToString("\n", postfix = "\n")) }
                f.appendText(j.toString() + "\n")
            }
        } catch (_: Throwable) {}
    }

    @Volatile private var enviando = false

    /** Envía la cola. Devuelve un texto corto con el resultado (para el registro). */
    fun enviar(c: Context, version: String) {
        if (enviando || !activa(c)) return
        enviando = true
        Thread {
            try {
                repeat(10) {
                    val lineas = synchronized(lock) { cola(c).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() } ?: emptyList() }
                    val lote = lineas.take(250)
                    val arr = JSONArray()
                    lote.forEach { l -> try { arr.put(JSONObject(l)) } catch (_: Throwable) {} }
                    val r = JSONObject(rpc("reportar", JSONObject().put("p_token", token(c)).put("p_version", version).put("p_eventos", arr)))
                    sp(c).edit().putBoolean("admin", r.optBoolean("admin")).putLong("ultimo_envio", System.currentTimeMillis()).apply()
                    r.optString("modo").takeIf { it.isNotEmpty() }?.let { Prefs.setModo(c, it) }
                    synchronized(lock) {
                        val ahora = cola(c).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
                        cola(c).writeText(ahora.drop(lote.size).joinToString("") { it + "\n" })
                    }
                    if (lineas.size <= lote.size) return@Thread
                }
            } catch (e: Error) {
                if (e.message?.contains("Sesión inválida") == true) sp(c).edit().remove("token").apply()
            } catch (_: Throwable) {
            } finally { enviando = false }
        }.start()
    }

    fun ultimoEnvio(c: Context) = sp(c).getLong("ultimo_envio", 0)
}
