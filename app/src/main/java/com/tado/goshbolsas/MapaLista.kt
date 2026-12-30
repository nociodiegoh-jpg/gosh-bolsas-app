package com.tado.goshbolsas

/**
 * Recuerda por dónde va cada live en la lista "EN VIVO", para volver derecho a un live agendado (arriba o abajo).
 * Al deslizar siempre quedan a la vista tarjetas de la pantalla anterior: con ellas se calcula cuánto se movió la lista.
 * Si se pierde el hilo, o el live ya no está donde estaba, se olvida y se busca como siempre. Sin nada de Android.
 */
class MapaLista {
    private val pos = HashMap<String, Int>()              // live -> altura en la lista completa
    private var corrido = 0                                // cuánto está deslizada la lista ahora
    private var buscado = ""; private var sentido = false   // live que se está buscando y hacia dónde

    /** @param tarjetas (nombre, borde de arriba en la pantalla) de las que se ven */
    fun ver(tarjetas: List<Pair<String, Int>>) {
        if (tarjetas.isEmpty()) return
        val saltos = tarjetas.mapNotNull { (n, top) -> pos[n]?.let { it - top } }.sorted()
        if (saltos.isEmpty()) { pos.clear(); corrido = 0 }              // nada conocido a la vista: empezar de nuevo
        else corrido = saltos[saltos.size / 2]
        if (pos.size > 1000) pos.clear()
        tarjetas.forEach { (n, top) -> pos[n] = corrido + top; if (n == buscado) buscado = "" }
    }

    /** true = está más abajo, false = más arriba, null = no se sabe. Si debería verse y no se ve, o ya se pasó de largo, se olvida. */
    fun hacia(nombre: String, arriba: Int, abajo: Int): Boolean? {
        val k = buscar(nombre) ?: return null
        val y = pos.getValue(k) - corrido
        val abajoDeLaVista = y >= abajo - 50
        if ((abajoDeLaVista || y < arriba) && !(k == buscado && sentido != abajoDeLaVista)) {
            buscado = k; sentido = abajoDeLaVista; return abajoDeLaVista
        }
        buscado = ""; pos.remove(k); return null
    }

    fun olvidar(nombre: String) { buscar(nombre)?.let { pos.remove(it) } }
    fun olvidarTodo() { pos.clear(); corrido = 0 }

    private fun buscar(nombre: String): String? {
        if (pos.containsKey(nombre)) return nombre
        val n = normal(nombre); return pos.keys.firstOrNull { normal(it) == n }
    }
    private fun normal(s: String) = s.lowercase().filterNot { it.isWhitespace() }
}
