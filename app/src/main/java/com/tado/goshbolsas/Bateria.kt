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
 * Al llegar a 95 % con el cargador puesto dice una sola vez "¡Desconéctame! Ya me cargué" y muestra un aviso verde,
 * que se quita al desconectarlo (o a los 10 minutos).
 * También dice cuándo GOSH está por llenar el almacenamiento (aviso naranja), con la misma voz y el mismo recuadro.
 */
class Bateria(private val s: android.accessibilityservice.AccessibilityService, private val log: (String) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsListo = false
    private var aviso: TextView? = null
    private var avisoColor = 0
    private var sonando = false
    private var conectado = false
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
        conectado = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        leido = l >= 0
    }

    /** Se llama al cambiar la batería y al prender/apagar la app. */
    fun revisar() {
        val debe = Prefs.alarmaBateria(s) && Prefs.auto(s) && !cargando && nivel < 15
        if (debe && !sonando) { sonando = true; log("Batería $nivel %: pidiendo que lo carguen"); h.post(bucle) }
        else if (!debe && sonando) { if (cargando) log("Cargador conectado, alarma apagada"); parar() }
        else if (debe) pintar()
        revisarLleno()
    }

    private var leido = false
    private val quitarLleno = Runnable { if (avisoColor != ROJO) quitarAviso() }
    private fun revisarLleno() {
        if (!leido) return
        val activo = Prefs.alarmaBateria(s) && Prefs.auto(s)
        val antes = Prefs.avisoLleno(s)
        // Apagada, no avisa ni gasta el aviso de esta carga; desconectarlo sí lo rearma siempre.
        val (avisar, ya) = if (activo || !conectado) Deteccion.avisoLleno(nivel, conectado, antes) else false to antes
        if (ya != antes) Prefs.setAvisoLleno(s, ya)
        if (avisar) {
            log("Batería $nivel %: pidiendo que lo desconecten")
            pintar("🔋 ¡DESCONÉCTAME!  Batería $nivel %\nYa me cargué", VERDE)
            hablar("¡Desconéctame! Ya me cargué. ¡Desconéctame! Ya me cargué")
            h.removeCallbacks(quitarLleno); h.postDelayed(quitarLleno, 600_000)
        } else if ((!conectado || !activo) && aviso != null && avisoColor == VERDE) {
            try { tts?.stop() } catch (_: Throwable) {}
            quitarAviso()
        }
    }

    /** Lo llama Espacio cada 30 min. Si suena la alarma de batería o está el aviso de carga completa, espera a la próxima vuelta. */
    fun revisarEspacio(libre: Long, total: Long) {
        val grado = Deteccion.gradoEspacio(libre, total)
        val (antes, at) = Prefs.espacioAvisado(s)
        if (grado == 0) {
            if (antes != 0) { Prefs.setEspacioAvisado(s, 0, 0L); log("ESPACIO: ya hay espacio otra vez, aviso apagado") }
            if (avisoColor == NARANJA) quitarAviso()
            return
        }
        if (!Prefs.alarmaEspacio(s) || !Prefs.auto(s) || sonando || (aviso != null && avisoColor == VERDE)) return
        val ahora = System.currentTimeMillis()
        val hora = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (!Deteccion.tocaAvisoEspacio(grado, antes, (ahora - at) / 3_600_000.0, hora)) return
        Prefs.setEspacioAvisado(s, grado, ahora)
        val gb = libre / 1_073_741_824.0
        val queda = if (gb < 1) "Queda menos de 1 giga" else if (gb < 2) "Queda 1 giga" else "Quedan ${gb.toInt()} gigas"
        log("ESPACIO: quedan ${"%.1f".format(Locale.US, gb)} GB, avisando en voz alta (grado $grado)")
        pintar("⚠ GOSH ESTÁ LLENANDO EL CELULAR\n$queda. Libera espacio para que siga trabajando", NARANJA)
        val f = if (grado == 1) "¡Atención! GOSH está llenando el celular. $queda de espacio."
            else "¡Ayuda! El celular está casi lleno por GOSH. $queda. Libera espacio ya."
        hablar("$f $f")
        h.removeCallbacks(quitarLleno); h.postDelayed(quitarLleno, 600_000)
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
        quitarAviso()
    }

    private fun quitarAviso() {
        h.removeCallbacks(quitarLleno)
        aviso?.let { v -> try { (s.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Throwable) {} }
        aviso = null
    }

    private var frase = ""
    private fun hablar(texto: String = "¡Cárgame! ¡Cárgame! Me queda $nivel por ciento de batería") {
        frase = texto
        if (tts == null) {
            tts = TextToSpeech(s) { st ->
                ttsListo = st == TextToSpeech.SUCCESS
                if (!ttsListo) pitido()                       // sin voz instalada: al menos suena
                else if (sonando || aviso != null) try {
                    tts?.language = Locale("es", "CO")
                    tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    hablar(frase)
                } catch (_: Throwable) {}
            }
            return
        }
        if (ttsListo) try { tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "carga") }
            catch (_: Throwable) { pitido() }
        else pitido()
    }

    private var tono: ToneGenerator? = null
    private fun pitido() {
        try { if (tono == null) tono = ToneGenerator(AudioManager.STREAM_ALARM, 100); tono?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500) } catch (_: Throwable) {}
    }

    private fun pintar(texto: String = "🔋 ¡CÁRGAME!  Batería $nivel %\nConecta el cargador para que siga trabajando", color: Int = ROJO) {
        if (aviso != null && color != avisoColor) quitarAviso()
        avisoColor = color
        aviso?.let { it.text = texto; return }
        try {
            val wm = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val d = s.resources.displayMetrics.density
            val tv = TextView(s).apply {
                text = texto; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
                setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
                background = GradientDrawable().apply { setColor(color); cornerRadius = 16 * d }
            }
            val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP; y = (36 * d).toInt() }
            wm.addView(tv, lp); aviso = tv
        } catch (_: Throwable) {}
    }

    private companion object {
        val ROJO = 0xEED32F2F.toInt(); val VERDE = 0xEE2E7D32.toInt(); val NARANJA = 0xEEE65100.toInt()
    }
}
