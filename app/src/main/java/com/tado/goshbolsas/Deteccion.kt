package com.tado.goshbolsas

/** Reglas de texto para reconocer la bolsa. Sin nada de Android, para poder probarlas solas. */
object Deteccion {
    // Título real de la bolsa en GOSH: "La Monedas de la suerte de Fulano" / "La BC de la suerte de Fulano".
    // Un mensaje del chat como "q es eso de la suerte" o el aviso "No puedes reclamar una Lucky Drop" NO es una bolsa.
    private val titulo = Regex("^(La|El|Las|Los) \\S.{0,30}de la suerte de .*")
    private val botonBolsa = Regex("^(Capturar|Dibuja en|Recogiendo).*")

    /** ¿Está abierta la ventana de la bolsa? Título completo y, además, su botón "Cerrar" o el de capturar. */
    fun esBolsa(textos: List<String>): Boolean {
        val lineas = textos.flatMap { it.lines() }.map { it.trim() }
        return hayTitulo(textos) && lineas.any { it == "Cerrar" || botonBolsa.matches(it) }
    }

    fun hayTitulo(textos: List<String>) = textos.any { t -> t.lines().any { titulo.matches(it.trim()) } }

    /** Varias bolsas en un live: ¿conviene pasar a la de al lado? true = derecha, false = izquierda, null = quedarse.
     *  @param visible segundos de la bolsa a la vista; otras: (segundos, está a la derecha) de las que asoman
     *  @param faltaAgendada segundos para la bolsa por la que volvimos a este live, si volvimos por una */
    fun otraPagina(visible: Int, otras: List<Pair<Int, Boolean>>, faltaAgendada: Int?, hayMasALaDerecha: Boolean): Boolean? {
        if (visible <= 5) return null                                  // ya casi abre: no moverse
        val antes = otras.filter { it.first < visible - 1 }.minByOrNull { it.first }
        if (antes != null) return antes.second
        if (faltaAgendada != null && faltaAgendada >= -2 && visible > faltaAgendada + 8 && hayMasALaDerecha) return true
        return null
    }

    /** Aviso de carga completa: una sola vez por carga. Devuelve (hay que avisar ahora, ya avisado).
     *  Se rearma al desconectarlo y bajar de 93 %, para que un cable flojo no lo repita. */
    fun avisoLleno(nivel: Int, conectado: Boolean, yaAvisado: Boolean): Pair<Boolean, Boolean> = when {
        !conectado -> false to (yaAvisado && nivel >= 93)
        nivel >= 95 && !yaAvisado -> true to true
        else -> false to yaAvisado
    }

    /** Altura del botón naranja cuando GOSH entrega la tarjeta entera como un solo botón (pasa en los lives que ya se siguen).
     *  La tarjeta es la imagen casi cuadrada que va adentro; el botón queda siempre en la misma proporción.
     *  @param imagenes (centro vertical, ancho, alto) de las imágenes de la tarjeta */
    fun alturaBoton(centroY: Float, ancho: Int, imagenes: List<Triple<Float, Int, Int>>): Float {
        val t = imagenes.filter { it.second > ancho * 0.8 && it.third > it.second * 1.05 && it.third < it.second * 1.25 }.minByOrNull { it.second }
        return if (t != null) t.first + t.third * 0.327f else centroY + ancho * 0.398f
    }

    /** Del resultado solo se anota lo que escribe GOSH (premio o aviso), nunca nombres ni mensajes del chat. */
    fun resumenResultado(texto: String): String {
        val r = texto.lines().map { it.trim() }.dropWhile { !it.startsWith("Obtuviste") && !it.startsWith("¡Buena suerte") }
            .filter { l -> propios.any { l.startsWith(it) } || numero.matches(l) }.take(4)
        return if (r.isEmpty()) "(texto no reconocido)" else r.joinToString(" | ")
    }
    private val propios = listOf("Obtuviste", "¡Buena suerte", "¡Todo el", "Depositado en")
    private val numero = Regex("[+x×]?\\s?\\d[\\d,.]*")
}
