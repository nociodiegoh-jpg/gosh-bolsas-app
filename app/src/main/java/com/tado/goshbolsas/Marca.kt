package com.tado.goshbolsas

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.PathParser

/** Íconos propios (cuadrícula de 24×24). Se ven igual en todos los celulares: algunos emojis no existen en Android viejos. */
enum class Icono(val datos: String) {
    HOY("M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z"),
    CALENDARIO("M19 4h-1V2h-2v2H8V2H6v2H5C3.89 4 3 4.9 3 6v14c0 1.1 .89 2 2 2h14c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2z M19 20H5V9h14z M7 11h4v4H7z"),
    CELULAR("M17 1H7C5.9 1 5 1.9 5 3v18c0 1.1 .9 2 2 2h10c1.1 0 2-.9 2-2V3c0-1.1-.9-2-2-2z M17 19H7V5h10z"),
    BILLETE("M3 5H21C22.1 5 23 5.9 23 7V17C23 18.1 22.1 19 21 19H3C1.9 19 1 18.1 1 17V7C1 5.9 1.9 5 3 5z M12 8.4A3.6 3.6 0 1 0 12 15.6A3.6 3.6 0 1 0 12 8.4z M4 10.9V13.1H6V10.9z M18 10.9V13.1H20V10.9z"),
    MODO("M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z"),
    MONEDA("M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2z M12 4.6A7.4 7.4 0 1 0 12 19.4A7.4 7.4 0 1 0 12 4.6z M12 6.6A5.4 5.4 0 1 0 12 17.4A5.4 5.4 0 1 0 12 6.6z"),
    GEMA("M6.5 3h11L22 9H2z M2.6 10.4h5L10.8 19.4z M9.2 10.4h5.6L12 19.8z M16.4 10.4h5L13.2 19.4z"),
    BOLSA("M9 3.2C10 2.2 11 3.2 12 2.6C13 3.2 14 2.2 15 3.2L13.8 6H10.2z M9.6 6.9H14.4A.9 .9 0 0 1 14.4 8.7H9.6A.9 .9 0 0 1 9.6 6.9z M9.3 9.6C6.4 11.4 4.2 14.6 4.2 17.4C4.2 20.3 6 21.6 8.8 21.6H15.2C18 21.6 19.8 20.3 19.8 17.4C19.8 14.6 17.6 11.4 14.7 9.6z"),
    RELOJ("M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2z M11 6.5h1.8v5.2l4 2.4-.9 1.5L11 12.7z"),
    PUNTERIA("M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2z M12 4.4A7.6 7.6 0 1 0 12 19.6A7.6 7.6 0 1 0 12 4.4z M12 7.2A4.8 4.8 0 1 0 12 16.8A4.8 4.8 0 1 0 12 7.2z M12 9.8A2.2 2.2 0 1 0 12 14.2A2.2 2.2 0 1 0 12 9.8z"),
    RAYO("M13.8 1.8L4.5 13.5h6L8.6 22.2L19.5 9.8h-6.6z"),
    COPA("M19 5h-2V3H7v2H5c-1.1 0-2 .9-2 2v1c0 2.55 1.92 4.63 4.39 4.94 .63 1.5 1.98 2.63 3.61 2.96V19H7v2h10v-2h-4v-3.1c1.63-.33 2.98-1.46 3.61-2.96C19.08 12.63 21 10.55 21 8V7c0-1.1-.9-2-2-2z M5 8V7h2v3.82C5.84 10.4 5 9.3 5 8z M19 8c0 1.3-.84 2.4-2 2.82V7h2z"),
    ALERTA("M1 21h22L12 2 1 21z M13 18h-2v-2h2z M13 14h-2v-4h2z"),
    PAUSA("M6 19h4V5H6z M14 5v14h4V5z"),
    LISTO("M9 16.17L4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z"),
    BATERIA("M15.67 4H14V2h-4v2H8.33C7.6 4 7 4.6 7 5.33v15.33C7 21.4 7.6 22 8.33 22h7.33c.74 0 1.34-.6 1.34-1.33V5.33C17 4.6 16.4 4 15.67 4z"),
    ENVIAR("M2 21L23 12 2 3v7l15 2-15 2z"),
    IMAGEN("M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1 .9 2 2 2h14c1.1 0 2-.9 2-2z M8.5 13.5l2.5 3.01L14.5 12l4.5 6H5z"),
    ACTUALIZAR("M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-8 3.58-8 8s3.58 8 8 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14 .69 4.22 1.78L13 11h7V4z"),
    SUBE("M16 6l2.29 2.29-4.88 4.88-4-4L2 16.59 3.41 18l6-6 4 4 6.3-6.29L22 12V6z"),
    BAJA("M16 18l2.29-2.29-4.88-4.88-4 4L2 7.41 3.41 6l6 6 4-4 6.3 6.29L22 12v6z"),
    INFO("M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2z M11 10.5h2v7h-2z M11 6.5h2v2h-2z"),
    BARRAS("M4 11h4v9H4z M10 4h4v16h-4z M16 8h4v12h-4z"),
    LISTA("M3 5h18v2.4H3z M3 10.8h18v2.4H3z M3 16.6h18V19H3z"),
    PERSONA("M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4z M12 14c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z"),
    ATRAS("M15.41 7.41L14 6l-6 6 6 6 1.41-1.41L10.83 12z"),
    ADELANTE("M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z");

    val trazo: Path by lazy { PathParser.createPathFromPathData(datos).apply { fillType = Path.FillType.EVEN_ODD } }
}

/**
 * Logo de la app: la bolsa atrapada justo antes de que el contador llegue a cero.
 * Mismo dibujo que res/drawable/logo_frente.xml. Al abrir, el contador se llena una sola vez.
 */
@SuppressLint("ViewConstructor")
class Logo(c: Context, private val tam: Int, private val animado: Boolean = true) : View(c) {
    private var avance = if (animado) 0f else 1f
    private var anim: ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val aro = RectF(54 - RADIO, 54 - RADIO, 54 + RADIO, 54 + RADIO)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(Ui.dp(context, tam), Ui.dp(context, tam))
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animado && avance == 0f) anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { avance = it.animatedValue as Float; invalidate() }; start()
        }
    }
    override fun onDetachedFromWindow() { anim?.cancel(); avance = 1f; super.onDetachedFromWindow() }

    private fun relleno(cv: Canvas, t: Path, color: Int, sombra: Shader? = null) {
        p.reset(); p.isAntiAlias = true; p.color = color; p.shader = sombra; cv.drawPath(t, p)
    }
    private fun contorno(cv: Canvas, t: Path, color: Int, grosor: Float) {
        p.reset(); p.isAntiAlias = true; p.color = color; p.style = Paint.Style.STROKE; p.strokeWidth = grosor; p.strokeJoin = Paint.Join.ROUND; cv.drawPath(t, p)
    }

    override fun onDraw(cv: Canvas) {
        // El dibujo ocupa el centro (66 de 108) de la cuadrícula del ícono.
        val e = width / 72f
        cv.save(); cv.scale(e, e); cv.translate(-18f, -18f)
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = 4.4f; p.color = 0x21FFFFFF
        cv.drawOval(aro, p)
        p.color = -1; p.shader = ARO; p.strokeCap = Paint.Cap.ROUND
        cv.drawArc(aro, -90f, FIN * avance, false, p)
        val a = Math.toRadians((FIN * avance - 90).toDouble())
        p.reset(); p.isAntiAlias = true; p.color = 0xFFFFF6D6.toInt()
        cv.drawCircle(54 + RADIO * Math.cos(a).toFloat(), 54 + RADIO * Math.sin(a).toFloat(), 4.3f, p)
        cv.translate(0.6f, 5.3f); cv.rotate(-7f, 54f, 54f); cv.scale(1.06f, 1.06f, 54f, 54f)
        contorno(cv, CUERPO, Ui.FONDO, 5.6f); relleno(cv, CUERPO, Ui.FONDO)
        contorno(cv, BOCA, Ui.FONDO, 4.6f)
        relleno(cv, CUERPO, -1, ORO); relleno(cv, SOMBRA, 0x61E8590C); relleno(cv, BRILLO, 0x80FFFFFF.toInt()); relleno(cv, BOCA, -1, ORO)
        relleno(cv, LAZO, 0xFFFF4D7E.toInt()); relleno(cv, RAYO, 0xFF26105F.toInt())
        cv.restore()
    }

    private companion object {
        const val RADIO = 30.6f; const val FIN = 305f
        fun t(s: String): Path = PathParser.createPathFromPathData(s)
        val CUERPO = t("M47.2 45.5 C40 50.5 34 58.5 34 66.5 C34 74 39 77.5 46.5 77.5 H61.5 C69 77.5 74 74 74 66.5 C74 58.5 68 50.5 60.8 45.5 Z")
        val SOMBRA = t("M60.8 45.5 C68 50.5 74 58.5 74 66.5 C74 74 69 77.5 61.5 77.5 H52 C62 75 66 69 65.5 62 C65 55.5 61 50 56 45.5 Z")
        val BRILLO = t("M43.6 51.6 C39.8 55.4 37.4 60 37.1 64.4 C37 66.4 39.5 66.4 39.8 64.4 C40.4 60.4 42.4 56.6 45.4 53.4 C46.6 52 45 50.4 43.6 51.6 Z")
        val BOCA = t("M47.6 40 L42.2 31 C44.6 28.6 47.4 32 50 30.2 C52.2 28.7 55.8 28.7 58 30.2 C60.6 32 63.4 28.6 65.8 31 L60.4 40 Z")
        val LAZO = t("M47 40.6 H61 A2.3 2.3 0 0 1 61 45.2 H47 A2.3 2.3 0 0 1 47 40.6 Z")
        val RAYO = t("M57.6 48.6 L45.2 64 H52.4 L49.6 75.2 L62.8 58.8 H55.4 Z")
        val ORO = LinearGradient(40f, 30f, 68f, 78f, intArrayOf(0xFFFFE88A.toInt(), 0xFFFFC22E.toInt(), 0xFFFF8A1F.toInt()), null, Shader.TileMode.CLAMP)
        val ARO = LinearGradient(80f, 24f, 28f, 84f, 0xFFFF4D7E.toInt(), 0xFFFFB52E.toInt(), Shader.TileMode.CLAMP)
    }
}
