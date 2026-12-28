package com.tado.goshbolsas

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Piezas de pantalla con un estilo común, sacado del logo: noche violeta, oro para la plata,
 * rosa para la acción y el aro del contador como figura principal.
 */
object Ui {
    const val FONDO = 0xFF140B36.toInt()
    const val TARJETA = 0xFF20144F.toInt()
    const val REALCE = 0xFF2C1E66.toInt()      // piezas dentro de una tarjeta
    const val LINEA = 0xFF43348A.toInt()
    const val TEXTO = 0xFFF8F4FF.toInt()
    const val SUAVE = 0xFFB9ADE2.toInt()
    const val VERDE = 0xFF3EE0A1.toInt()
    const val AMARILLO = 0xFFFFC73D.toInt()
    const val NARANJA = 0xFFFF9A3D.toInt()
    const val ROJO = 0xFFFF6B8F.toInt()
    const val ROSA = 0xFFFF4D7E.toInt()
    const val AZUL = 0xFF6FCBFF.toInt()
    const val TINTA = 0xFF26105F.toInt()        // texto sobre oro o verde

    private val co = DecimalFormatSymbols(Locale("es", "CO")).apply { groupingSeparator = '.'; decimalSeparator = ',' }
    /** Pesos: $12.345 */
    fun cop(v: Double) = "$" + DecimalFormat("#,##0", co).format(Math.round(v))
    /** Números al estilo colombiano: 12.345 · 0,26 */
    fun num(v: Double, dec: Int = 0) = DecimalFormat(if (dec > 0) "#,##0." + "#".repeat(dec) else "#,##0", co).format(v)

    /** Con la letra del celular muy grande los números no cabrían en pantallas pequeñas: se respeta hasta 1,15. */
    fun ajustar(b: Context): Context {
        val k = b.resources.configuration
        return if (k.fontScale <= 1.15f) b else b.createConfigurationContext(android.content.res.Configuration(k).apply { fontScale = 1.15f })
    }
    /** Pantalla angosta: lo que va en un renglón pasa a varios. */
    fun angosta(c: Context) = c.resources.configuration.screenWidthDp < 350

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    // Letra Lexend (licencia libre OFL, en assets). Si algo falla se usa la del celular.
    private var normal: Typeface? = null
    private var negra: Typeface? = null
    fun letra(c: Context, negrita: Boolean = false): Typeface {
        if (normal == null) {
            normal = try { Typeface.createFromAsset(c.applicationContext.assets, "lexend.ttf") } catch (_: Throwable) { Typeface.DEFAULT }
            negra = try { Typeface.createFromAsset(c.applicationContext.assets, "lexend_negrita.ttf") } catch (_: Throwable) { Typeface.DEFAULT_BOLD }
        }
        return (if (negrita) negra else normal)!!
    }

    fun fondoRedondo(color: Int, radio: Float, borde: Int? = null, c: Context? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = radio
        if (borde != null && c != null) setStroke(dp(c, 2), borde)
    }

    /** Fondo que responde al toque. */
    fun tocable(color: Int, radio: Float, borde: Int? = null, c: Context? = null): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), fondoRedondo(color, radio, borde, c), fondoRedondo(-1, radio))

    fun pantalla(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(FONDO)
        setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 32))
    }

    fun tarjeta(c: Context, color: Int = TARJETA, borde: Int? = null) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = fondoRedondo(color, dp(c, 22).toFloat(), borde, c)
        setPadding(dp(c, 18), dp(c, 18), dp(c, 18), dp(c, 18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 14) }
    }

    fun texto(c: Context, s: CharSequence, size: Float = 15f, color: Int = TEXTO, negrita: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = letra(c, negrita)
        setLineSpacing(0f, 1.12f)
    }

    /** Título de una tarjeta. */
    fun titulo(c: Context, s: String) = texto(c, s, 17f, TEXTO, true)

    fun titulo(c: Context, i: Icono, s: String, color: Int = AMARILLO) = conIcono(titulo(c, s), i, color, 20)

    class Dibujo(private val i: Icono, color: Int, private val lado: Int) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        override fun draw(cv: Canvas) {
            cv.save(); cv.translate(bounds.left.toFloat(), bounds.top.toFloat()); val e = bounds.width() / 24f; cv.scale(e, e); cv.drawPath(i.trazo, p); cv.restore()
        }
        override fun getIntrinsicWidth() = lado
        override fun getIntrinsicHeight() = lado
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    fun icono(c: Context, i: Icono, tam: Int, color: Int = TEXTO) = ImageView(c).apply {
        setImageDrawable(Dibujo(i, color, dp(c, tam)))
        layoutParams = LinearLayout.LayoutParams(dp(c, tam), dp(c, tam))
    }

    /** Pone un ícono al comienzo de un texto. */
    fun <T : TextView> conIcono(t: T, i: Icono, color: Int, tam: Int = 18, espacio: Int = 8): T {
        t.setCompoundDrawablesRelativeWithIntrinsicBounds(Dibujo(i, color, dp(t.context, tam)), null, null, null)
        t.compoundDrawablePadding = dp(t.context, espacio)
        t.gravity = Gravity.CENTER_VERTICAL
        return t
    }

    /** Ícono dentro de un cuadrito de color suave. */
    fun ficha(c: Context, i: Icono, color: Int, tam: Int = 38) = LinearLayout(c).apply {
        gravity = Gravity.CENTER
        background = fondoRedondo((color and 0xFFFFFF) or 0x2E000000, dp(c, tam / 3).toFloat())
        layoutParams = LinearLayout.LayoutParams(dp(c, tam), dp(c, tam)).apply { marginEnd = dp(c, 12) }
        addView(icono(c, i, tam * 11 / 20, color))
    }

    /** Cuadro pequeño con un ícono, un número grande y una explicación. */
    fun cuadro(c: Context, i: Icono, valor: String, detalle: String, color: Int = TEXTO, tam: Float = 18f) = caja(c, icono(c, i, 20, color), valor, detalle, tam)
    fun cuadro(c: Context, icono: String, valor: String, detalle: String, color: Int = TEXTO, tam: Float = 18f) = caja(c, texto(c, icono, 18f, color), valor, detalle, tam)

    private fun caja(c: Context, arriba: View, valor: String, detalle: String, tam: Float) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = fondoRedondo(REALCE, dp(c, 16).toFloat())
        setPadding(dp(c, 12), dp(c, 12), dp(c, 8), dp(c, 12))
        layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        addView(arriba)
        addView(texto(c, valor, tam, TEXTO, true).apply {
            maxLines = 1; setPadding(0, dp(c, 6), 0, 0)
            // Un número largo se achica para que siempre se lea completo.
            if (android.os.Build.VERSION.SDK_INT >= 26) { layoutParams = LinearLayout.LayoutParams(-1, dp(c, 32)); setAutoSizeTextTypeUniformWithConfiguration(10, tam.toInt(), 1, android.util.TypedValue.COMPLEX_UNIT_SP); gravity = Gravity.CENTER_VERTICAL }
        })
        addView(texto(c, detalle, if (angosta(c)) 11f else 12f, SUAVE))
    }

    /** Renglón ancho: ícono y etiqueta a la izquierda, valor grande a la derecha. */
    fun renglon(c: Context, i: Icono, etiqueta: String, valor: String, color: Int = TEXTO, colorIcono: Int = AMARILLO) =
        renglonCon(c, conIcono(texto(c, etiqueta, 14f, SUAVE), i, colorIcono), valor, color)
    fun renglon(c: Context, icono: String, etiqueta: String, valor: String, color: Int = TEXTO) =
        renglonCon(c, texto(c, "$icono  $etiqueta", 14f, SUAVE), valor, color)

    private fun renglonCon(c: Context, izq: View, valor: String, color: Int) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = fondoRedondo(REALCE, dp(c, 16).toFloat())
        setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 8) }
        addView(izq.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(c, 8) } })
        addView(texto(c, valor, 17f, color, true))
    }

    /** Vistas en fila, con el mismo espacio entre ellas. */
    fun fila(c: Context, vararg vistas: View) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 10) }
        vistas.forEachIndexed { i, v -> (v.layoutParams as? LinearLayout.LayoutParams)?.marginStart = if (i == 0) 0 else dp(c, 8); addView(v) }
    }

    fun boton(c: Context, s: String, color: Int = REALCE, colorTexto: Int = TEXTO, f: () -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 15f; setTextColor(colorTexto); typeface = letra(c, true)
        background = tocable(color, dp(c, 16).toFloat())
        stateListAnimator = null; minHeight = dp(c, 52); setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 10) }
        setOnClickListener { f() }
    }

    fun boton(c: Context, i: Icono, s: String, color: Int = REALCE, colorTexto: Int = TEXTO, f: () -> Unit) =
        conIcono(boton(c, s, color, colorTexto, f), i, colorTexto, 20, 12)

    fun punto(c: Context, color: Int) = View(c).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(c, 10), dp(c, 10)).apply { marginEnd = dp(c, 8); gravity = Gravity.CENTER_VERTICAL }
    }

    fun espacio(c: Context, h: Int) = View(c).apply { layoutParams = LinearLayout.LayoutParams(-1, dp(c, h)) }

    /** Aviso corto: una explicación con su ícono, sin caja. */
    fun nota(c: Context, s: String, i: Icono = Icono.INFO, color: Int = SUAVE) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 12) }
        addView(icono(c, i, 16, color).apply { (layoutParams as LinearLayout.LayoutParams).let { it.topMargin = dp(c, 1); it.marginEnd = dp(c, 8) } })
        addView(texto(c, s, 12.5f, SUAVE).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
    }

    /** Selector de opciones en una sola barra. */
    fun segmentos(c: Context, nombres: List<String>, elegido: Int, f: (Int) -> Unit) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        background = fondoRedondo(REALCE, dp(c, 14).toFloat())
        setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 12) }
        nombres.forEachIndexed { i, n ->
            addView(texto(c, n, if (angosta(c)) 11.5f else 13f, if (i == elegido) TINTA else SUAVE, true).apply {
                gravity = Gravity.CENTER; maxLines = 1; setPadding(0, dp(c, 11), 0, dp(c, 11)); isSelected = i == elegido
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                background = tocable(if (i == elegido) AMARILLO else 0, dp(c, 11).toFloat())
                setOnClickListener { f(i) }
            })
        }
    }

    private val periodos = listOf("Día" to 1, "Semana" to 7, "Mes" to 30, "Año" to 365)
    private var periodo = 2      // se recuerda mientras la app está abierta

    /** Cuánto se puede ganar: se elige día, semana, mes o año y se compara el ritmo real con no parar nunca. */
    fun proyeccion(c: Context, alDia: Double, sinParar: Double, textoSinParar: String, animar: Boolean): View = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        fun pintar(mover: Boolean) {
            removeAllViews()
            addView(segmentos(c, periodos.map { it.first }, periodo) { periodo = it; pintar(true) })
            val n = periodos[periodo].second; val max = maxOf(alDia, sinParar, 1.0)
            fun linea(etiqueta: String, v: Double, color: Int, tam: Float) {
                addView(texto(c, etiqueta, 13f, SUAVE).apply { setPadding(0, dp(c, 14), 0, 0) })
                addView(texto(c, cop(v * n), tam, TEXTO, true))
                addView(Barra(c, (v / max).toFloat(), color, mover).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(c, 4) })
            }
            if (alDia > 0) linea("A este ritmo", alDia, AMARILLO, 28f)
            if (sinParar > 0) linea(textoSinParar, sinParar, MORADO, 20f)
        }
        pintar(animar)
    }
    const val MORADO = 0xFF9B7BFF.toInt()
}
