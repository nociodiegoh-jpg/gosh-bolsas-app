package com.tado.goshbolsas

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/** Crear cuenta o entrar. Sin cuenta la app no trabaja. */
class CuentaActivity : Activity() {
    override fun attachBaseContext(b: android.content.Context) = super.attachBaseContext(Ui.ajustar(b))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Ui.FONDO; window.navigationBarColor = Ui.FONDO
        val x = this
        val l = Ui.pantalla(x).apply { setPadding(Ui.dp(x, 24), Ui.dp(x, 32), Ui.dp(x, 24), Ui.dp(x, 32)) }
        l.addView(Logo(x, 132), LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        l.addView(Ui.texto(x, "GOSH Bolsas", 30f, Ui.TEXTO, true).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(x, 12), 0, 0) })
        l.addView(Ui.texto(x, "Crea una cuenta para usar la app, o entra si ya tienes una.", 15f, Ui.SUAVE).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(x, 6), 0, Ui.dp(x, 14)) })
        fun campo(que: String, tipo: Int) = EditText(x).apply {
            hint = que; inputType = InputType.TYPE_CLASS_TEXT or tipo; isSingleLine = true; textSize = 16f
            typeface = Ui.letra(x); setTextColor(Ui.TEXTO); setHintTextColor(Ui.SUAVE)
            background = Ui.fondoRedondo(Ui.REALCE, Ui.dp(x, 16).toFloat())
            setPadding(Ui.dp(x, 16), Ui.dp(x, 15), Ui.dp(x, 16), Ui.dp(x, 15))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(x, 10) }
        }
        val usuario = campo("Usuario (letras y números)", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        val clave = campo("Clave nueva para esta app (mín. 6)", InputType.TYPE_TEXT_VARIATION_PASSWORD)
        l.addView(usuario); l.addView(clave)
        l.addView(Ui.tarjeta(x).apply { addView(Ui.texto(x, Cuenta.AVISO, 13f, Ui.TEXTO)) })
        val acepto = CheckBox(x).apply {
            text = "Leí y acepto que se envíen estos datos"; textSize = 14.5f; typeface = Ui.letra(x); setTextColor(Ui.TEXTO)
            buttonTintList = ColorStateList.valueOf(Ui.AMARILLO); setPadding(Ui.dp(x, 6), Ui.dp(x, 16), 0, Ui.dp(x, 12))
        }
        l.addView(acepto)
        val estado = Ui.texto(x, "", 14f, Ui.ROJO).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(x, 14), 0, 0) }
        val crear = Ui.boton(x, "Crear cuenta", Ui.AMARILLO, Ui.TINTA) {}
        val entrar = Ui.boton(x, "Entrar (ya tengo cuenta)") {}
        l.addView(crear); l.addView(entrar); l.addView(estado)

        fun hacer(registro: Boolean) {
            val u = usuario.text.toString().trim(); val c = clave.text.toString()
            if (!acepto.isChecked) { estado.text = "Para usar la app tienes que aceptar el aviso."; return }
            if (u.length < 3 || c.length < 6) { estado.text = "Escribe un usuario (mín. 3) y una clave (mín. 6)."; return }
            crear.isEnabled = false; entrar.isEnabled = false; estado.setTextColor(Ui.SUAVE); estado.text = "Conectando…"
            Thread {
                val err = try { if (registro) Cuenta.registrar(this, u, c) else Cuenta.entrar(this, u, c); null }
                          catch (e: Cuenta.Error) { e.message } catch (t: Throwable) { "Sin conexión, intenta de nuevo" }
                runOnUiThread {
                    if (err == null) { startActivity(Intent(this, MainActivity::class.java)); finish() }
                    else { estado.setTextColor(Ui.ROJO); estado.text = err; crear.isEnabled = true; entrar.isEnabled = true }
                }
            }.start()
        }
        crear.setOnClickListener { hacer(true) }
        entrar.setOnClickListener { hacer(false) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.FONDO); isFillViewport = true; addView(l) })
    }
}
