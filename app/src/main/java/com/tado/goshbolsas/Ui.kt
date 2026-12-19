package com.tado.goshbolsas

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Piezas de pantalla con un estilo común: fondo oscuro, tarjetas redondeadas, números grandes. */
object Ui {
    const val FONDO = 0xFF101418.toInt()
    const val TARJETA = 0xFF1B2128.toInt()
    const val TEXTO = 0xFFF2F4F7.toInt()
    const val SUAVE = 0xFF98A2B3.toInt()
    const val VERDE = 0xFF22C55E.toInt()
    const val AMARILLO = 0xFFFACC15.toInt()
    const val NARANJA = 0xFFF97316.toInt()
    const val ROJO = 0xFFEF4444.toInt()
    const val AZUL = 0xFF38BDF8.toInt()

    private val co = DecimalFormatSymbols(Locale("es", "CO")).apply { groupingSeparator = '.'; decimalSeparator = ',' }
    /** Pesos: $12.345 */
    fun cop(v: Double) = "$" + DecimalFormat("#,##0", co).format(Math.round(v))
    /** Números al estilo colombiano: 12.345 · 0,26 */
    fun num(v: Double, dec: Int = 0) = DecimalFormat(if (dec > 0) "#,##0." + "#".repeat(dec) else "#,##0", co).format(v)

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun fondoRedondo(color: Int, radio: Float, borde: Int? = null, c: Context? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = radio
        if (borde != null && c != null) setStroke(dp(c, 2), borde)
    }

    fun pantalla(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(FONDO)
        setPadding(dp(c, 16), dp(c, 40), dp(c, 16), dp(c, 32))
    }

    fun tarjeta(c: Context, color: Int = TARJETA, borde: Int? = null) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = fondoRedondo(color, dp(c, 18).toFloat(), borde, c)
        setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 12) }
    }

    fun texto(c: Context, s: CharSequence, size: Float = 15f, color: Int = TEXTO, negrita: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color)
        if (negrita) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(0f, 1.15f)
    }

    fun titulo(c: Context, s: String) = texto(c, s, 13f, SUAVE, true).apply { letterSpacing = 0.08f }

    /** Cuadro pequeño con un ícono, un número grande y una explicación. */
    fun cuadro(c: Context, icono: String, valor: String, detalle: String, color: Int = TEXTO, tam: Float = 19f) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = fondoRedondo(0xFF252C35.toInt(), dp(c, 14).toFloat())
        setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(c, 4); marginEnd = dp(c, 4) }
        addView(texto(c, icono, 20f))
        addView(texto(c, valor, tam, color, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        addView(texto(c, detalle, 12f, SUAVE))
    }

    /** Renglón ancho: ícono y etiqueta a la izquierda, valor grande a la derecha. */
    fun renglon(c: Context, icono: String, etiqueta: String, valor: String, color: Int = TEXTO) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = fondoRedondo(0xFF252C35.toInt(), dp(c, 14).toFloat())
        setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 8) }
        addView(texto(c, "$icono  $etiqueta", 15f, SUAVE).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        addView(texto(c, valor, 20f, color, true))
    }

    fun fila(c: Context, vararg vistas: View) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 10) }
        vistas.forEach { addView(it) }
    }

    fun boton(c: Context, s: String, color: Int = 0xFF2B3440.toInt(), colorTexto: Int = TEXTO, f: () -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 15f; setTextColor(colorTexto)
        background = fondoRedondo(color, dp(c, 14).toFloat())
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(-1, dp(c, 50)).apply { topMargin = dp(c, 8) }
        setOnClickListener { f() }
    }

    fun punto(c: Context, color: Int) = View(c).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(c, 12), dp(c, 12)).apply { marginEnd = dp(c, 8); gravity = Gravity.CENTER_VERTICAL }
    }

    fun espacio(c: Context, h: Int) = View(c).apply { layoutParams = LinearLayout.LayoutParams(-1, dp(c, h)) }
}
