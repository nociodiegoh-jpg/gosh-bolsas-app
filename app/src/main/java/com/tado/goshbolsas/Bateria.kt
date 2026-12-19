package com.tado.goshbolsas

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.util.Locale

/**
 * Alarma de batería: si baja de 15 % y no está cargando (con la app encendida), dice "¡Cárgame!" en voz alta
 * cada pocos segundos y muestra un aviso arriba de la pantalla (no tapa los toques de GOSH).
 * Apenas se conecta el cargador, se calla y se quita el aviso.
 */
class Bateria(private val s: android.accessibilityservice.AccessibilityService, private val log: (String) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsListo = false
    private var aviso: TextView? = null
    private var sonando = false
    var nivel = 100; private set
    var cargando = true; private set

    private val receptor = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { try { leer(i); revisar() } catch (_: Throwable) {} }
    }

    fun iniciar() {
        try { s.registerReceiver(receptor, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { leer(it) } } catch (_: Throwable) {}
        revisar()
    }

    fun detener() {
        try { s.unregisterReceiver(receptor) } catch (_: Throwable) {}
        parar(); try { tts?.shutdown() } catch (_: Throwable) {}; tts = null
        try { tono?.release() } catch (_: Throwable) {}; tono = null
    }

    private fun leer(i: Intent) {
        val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val esc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (l >= 0 && esc > 0) nivel = l * 100 / esc
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        cargando = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL ||
            i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    /** Se llama al cambiar la batería y al prender/apagar la app. */
    fun revisar() {
        val debe = Prefs.alarmaBateria(s) && Prefs.auto(s) && !cargando && nivel < 15
        if (debe && !sonando) { sonando = true; log("Batería $nivel %: pidiendo que lo carguen"); h.post(bucle) }
        else if (!debe && sonando) { if (cargando) log("Cargador conectado, alarma apagada"); parar() }
        else if (debe) pintar()
    }

    private val bucle = object : Runnable {
        override fun run() {
            if (!sonando) return
            pintar(); hablar()
            h.postDelayed(this, 6_000)
        }
    }

    private fun parar() {
        sonando = false; h.removeCallbacks(bucle)
        try { tts?.stop() } catch (_: Throwable) {}
        aviso?.let { v -> try { (s.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Throwable) {} }
        aviso = null
    }

    private fun hablar() {
        if (tts == null) {
            tts = TextToSpeech(s) { st ->
                ttsListo = st == TextToSpeech.SUCCESS
                if (ttsListo) try {
                    tts?.language = Locale("es", "CO")
                    tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    hablar()
                } catch (_: Throwable) {}
            }
            return
        }
        if (ttsListo) try { tts?.speak("¡Cárgame! ¡Cárgame! Me queda $nivel por ciento de batería", TextToSpeech.QUEUE_FLUSH, null, "carga") }
            catch (_: Throwable) { pitido() }
        else pitido()
    }

    private var tono: ToneGenerator? = null
    private fun pitido() {
        try { if (tono == null) tono = ToneGenerator(AudioManager.STREAM_ALARM, 100); tono?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500) } catch (_: Throwable) {}
    }

    private fun pintar() {
        val texto = "🔋 ¡CÁRGAME!  Batería $nivel %\nConecta el cargador para que siga trabajando"
        aviso?.let { it.text = texto; return }
        try {
            val wm = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val d = s.resources.displayMetrics.density
            val tv = TextView(s).apply {
                text = texto; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
                setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
                background = GradientDrawable().apply { setColor(0xEED32F2F.toInt()); cornerRadius = 16 * d }
            }
            val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP; y = (36 * d).toInt() }
            wm.addView(tv, lp); aviso = tv
        } catch (_: Throwable) {}
    }
}
