package com.tado.goshbolsas

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Crear cuenta o entrar. Sin cuenta la app no trabaja. */
class CuentaActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        l.addView(TextView(this).apply { text = "GOSH Bolsas"; textSize = 26f })
        l.addView(TextView(this).apply { text = "Crea una cuenta para usar la app, o entra si ya tienes una."; textSize = 15f; setPadding(0, 16, 0, 24) })
        val usuario = EditText(this).apply { hint = "Usuario (letras y números)"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; isSingleLine = true }
        val clave = EditText(this).apply { hint = "Clave nueva para esta app (mín. 6)"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; isSingleLine = true }
        l.addView(usuario); l.addView(clave)
        l.addView(TextView(this).apply {
            text = Cuenta.AVISO; textSize = 14f; setPadding(32, 24, 32, 24)
            setBackgroundColor(0xFFFFF4E5.toInt()); setTextColor(0xFF5A3A00.toInt())
        })
        val acepto = CheckBox(this).apply { text = "Leí y acepto que se envíen estos datos"; textSize = 15f; setPadding(0, 16, 0, 16) }
        l.addView(acepto)
        val estado = TextView(this).apply { textSize = 15f; setTextColor(0xFFB00020.toInt()); setPadding(0, 16, 0, 16) }
        val crear = Button(this).apply { text = "Crear cuenta" }
        val entrar = Button(this).apply { text = "Entrar (ya tengo cuenta)" }
        l.addView(crear); l.addView(entrar); l.addView(estado)

        fun hacer(registro: Boolean) {
            val u = usuario.text.toString().trim(); val c = clave.text.toString()
            if (!acepto.isChecked) { estado.text = "Para usar la app tienes que aceptar el aviso."; return }
            if (u.length < 3 || c.length < 6) { estado.text = "Escribe un usuario (mín. 3) y una clave (mín. 6)."; return }
            crear.isEnabled = false; entrar.isEnabled = false; estado.setTextColor(0xFF555555.toInt()); estado.text = "Conectando…"
            Thread {
                val err = try { if (registro) Cuenta.registrar(this, u, c) else Cuenta.entrar(this, u, c); null }
                          catch (e: Cuenta.Error) { e.message } catch (t: Throwable) { "Sin conexión, intenta de nuevo" }
                runOnUiThread {
                    if (err == null) { startActivity(Intent(this, MainActivity::class.java)); finish() }
                    else { estado.setTextColor(0xFFB00020.toInt()); estado.text = err; crear.isEnabled = true; entrar.isEnabled = true }
                }
            }.start()
        }
        crear.setOnClickListener { hacer(true) }
        entrar.setOnClickListener { hacer(false) }
        setContentView(ScrollView(this).apply { addView(l) })
    }
}
