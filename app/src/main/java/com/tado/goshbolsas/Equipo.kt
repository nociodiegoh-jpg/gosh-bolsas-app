package com.tado.goshbolsas

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Celulares en equipo: cada celular avisa qué bolsa vio y a qué hora abre, y el servidor le dice a cuál ir.
 * Lo prende y lo apaga el administrador (Modo). Todo vive en memoria: no guarda nada en el celular.
 * Apagado (o sin internet, o si el servidor falla) la app busca igual que siempre: solo pregunta cada 2 minutos si ya lo prendieron.
 * Los métodos públicos se llaman desde el hilo principal; la red va en un hilo aparte.
 */
class Equipo(
    private val c: Context,
    private val h: Handler,
    private val log: (String) -> Unit,
    private val trabajando: () -> Boolean,
    private val libre: () -> Boolean,
    private val ocupado: () -> List<Int>,
    private val alLlamar: (live: String, tarjeta: String, abre: Long) -> Unit,
    private val alSoltar: (live: String, abre: Long) -> Unit,
    private val alApagar: () -> Unit
) {
    private class Hecho(val j: JSONObject, val at: Long)

    var activo = false; private set
    private val red = Executors.newSingleThreadExecutor()
    private val hechos = ArrayList<Hecho>()
    private var enviando = false
    private var ultimaRespuesta = 0L
    private val avisadas = ArrayList<Triple<String, Long, Int>>()   // (live, hora en que abre, cuántas hay) ya avisadas
    private val anunciadas = ArrayList<Pair<String, Long>>()        // las que se supieron por un anuncio: no tapan la hora exacta
    private val miVacio = HashMap<String, Long>()         // lives que ESTE celular encontró sin bolsa
    private val vacios = HashMap<String, Long>()          // lives que otros encontraron sin bolsa -> hasta cuándo saltarlos

    private val turno = object : Runnable {
        override fun run() {
            try { hablar() } catch (_: Throwable) {}
            h.removeCallbacks(this); h.postDelayed(this, if (activo) 25_000L else 120_000L)
        }
    }
    fun iniciar() { h.postDelayed(turno, 15_000) }
    fun detener() { h.removeCallbacks(turno); red.shutdown() }

    private fun clave(s: String) = s.lowercase(Locale.ROOT).replace(Regex("\\s+"), "").take(80)

    private fun anotar(j: JSONObject) {
        if (hechos.size >= 29) hechos.removeAt(0)
        hechos.add(Hecho(j, SystemClock.uptimeMillis()))
        h.removeCallbacks(turno); h.postDelayed(turno, 300)      // que los demás lo sepan ya
    }

    /** Se ve una bolsa con contador. Se avisa una sola vez por bolsa. @param cuantas el número del ícono: bolsas que hay en ese live */
    fun bolsa(live: String, tarjeta: String, segundos: Int, cuantas: Int) {
        if (!activo || live.isEmpty()) return
        val k = clave(live); val abre = SystemClock.uptimeMillis() + segundos * 1000L
        miVacio.remove(k); vacios.remove(k)
        if (avisadas.any { it.first == k && Math.abs(it.second - abre) < 5_000 && it.third >= cuantas }) return
        avisadas.removeAll { it.second < SystemClock.uptimeMillis() - 10_000 }
        avisadas.add(Triple(k, abre, cuantas))
        anotar(JSONObject().put("t", "bolsa").put("live", live).put("tarjeta", tarjeta).put("en", segundos).put("n", cuantas))
    }

    /** Dentro de un live salió "¡NOMBRE envió Monedas de la Suerte!": hay bolsa en el live de NOMBRE. La hora es aproximada;
     *  el servidor la corrige apenas alguien entra y lee el contador. Se avisa una sola vez aunque el anuncio dure varios segundos.
     *  @return true si es nueva (para anotarla también en la agenda) */
    fun anuncio(live: String, segundos: Int): Boolean {
        if (!activo || live.isEmpty()) return false
        val k = clave(live); val now = SystemClock.uptimeMillis(); val abre = now + segundos * 1000L
        anunciadas.removeAll { it.second < now - 10_000 }
        if (avisadas.any { it.first == k && Math.abs(it.second - abre) < 20_000 } || anunciadas.any { it.first == k && Math.abs(it.second - abre) < 20_000 }) return false
        anunciadas.add(k to abre)
        anotar(JSONObject().put("t", "bolsa").put("live", live).put("tarjeta", "").put("en", segundos).put("n", 1).put("anuncio", true))
        return true
    }

    /** Se entró por la etiqueta "Recompensas" y no había ninguna bolsa. */
    fun vacio(live: String) {
        if (!activo || live.isEmpty()) return
        if (miVacio.size > 200) miVacio.clear()
        miVacio[clave(live)] = SystemClock.uptimeMillis()
        anotar(JSONObject().put("t", "vacio").put("live", live))
    }

    /** Le tocaba ir y no pudo entrar al live: que el equipo mande a otro en su lugar. */
    fun noPude(live: String) { if (activo && live.isNotEmpty()) anotar(JSONObject().put("t", "nopude").put("live", live)) }

    fun resultado(live: String, gano: Boolean, moneda: String?, cantidad: Double?, llamado: Boolean) {
        if (!activo || live.isEmpty()) return
        miVacio.remove(clave(live)); vacios.remove(clave(live))
        val j = JSONObject().put("t", "resultado").put("live", live).put("gano", gano).put("llamado", llamado)
        if (moneda != null) j.put("moneda", moneda)
        if (cantidad != null) j.put("cantidad", String.format(Locale.US, "%.3f", cantidad))
        anotar(j)
    }

    /**
     * ¿Saltar este live por ahora? Solo si este celular Y otros lo encontraron sin bolsa hace poco.
     * Que otros lo vean vacío no basta: a quien ya reclamó le desaparece la bolsa, pero a este todavía le puede salir.
     */
    fun saltar(nombre: String): Boolean {
        if (!activo) return false
        val k = clave(nombre); val now = SystemClock.uptimeMillis()
        return (vacios[k] ?: 0L) > now && now - (miVacio[k] ?: return false) < 600_000
    }

    private fun hablar() {
        if (enviando || !Cuenta.activa(c)) return
        if (activo && !trabajando()) return
        val now = SystemClock.uptimeMillis()
        hechos.removeAll { now - it.at > 60_000 }
        val lote = ArrayList(hechos)
        val arr = JSONArray()
        arr.put(JSONObject().put("t", "puede").put("soltar", true))      // esta versión entiende "soltar"
        lote.forEach { arr.put(it.j.put("hace", ((now - it.at) / 1000).toInt())) }
        val cuerpo = JSONObject().put("p_token", Cuenta.token(c)).put("p_libre", activo && libre())
            .put("p_ocupado", JSONArray(if (activo) ocupado() else emptyList<Int>())).put("p_hechos", arr)
        enviando = true
        red.execute {
            val r = try { JSONObject(Cuenta.rpc("equipo", cuerpo)) } catch (_: Throwable) { null }
            h.post { enviando = false; try { recibir(r, lote) } catch (t: Throwable) { log("ERROR equipo: $t") } }
        }
    }

    private fun recibir(r: JSONObject?, lote: List<Hecho>) {
        val now = SystemClock.uptimeMillis()
        if (r == null) {      // sin internet o servidor sin esta función: a los 3 minutos sigue solo, como siempre
            if (activo && now - ultimaRespuesta > 180_000) poner(false, "sin respuesta del servidor")
            return
        }
        ultimaRespuesta = now
        hechos.removeAll(lote.toSet())
        val on = r.optBoolean("activo")
        if (on != activo) poner(on, "lo cambió el administrador")
        if (!on) return
        vacios.clear()
        r.optJSONArray("vacios")?.let { l -> for (i in 0 until l.length()) l.getJSONObject(i).let { vacios[it.getString("live")] = now + it.optInt("s") * 1000L } }
        // Dos bolsas casi a la vez: el servidor reparte quién va a cada una y a este le toca la otra.
        r.optJSONArray("soltar")?.let { l -> for (i in 0 until l.length()) l.getJSONObject(i).let { alSoltar(it.getString("live"), now + it.getInt("en") * 1000L) } }
        r.optJSONObject("ir")?.let { alLlamar(it.getString("live"), it.optString("tarjeta"), now + it.getInt("en") * 1000L) }
        if (hechos.isNotEmpty()) { h.removeCallbacks(turno); h.postDelayed(turno, 300) }
    }

    private fun poner(v: Boolean, por: String) {
        activo = v
        log("EQUIPO: ${if (v) "encendido" else "apagado"} ($por)")
        hechos.clear(); avisadas.clear(); anunciadas.clear(); miVacio.clear(); vacios.clear()
        if (!v) alApagar()
        h.removeCallbacks(turno); h.postDelayed(turno, if (v) 1_000L else 120_000L)
    }
}
