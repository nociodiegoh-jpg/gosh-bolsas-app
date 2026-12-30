package com.tado.goshbolsas

import android.content.Context

object Prefs {
    private const val NAME = "gosh_bolsas"
    fun auto(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("auto", false)
    fun setAuto(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("auto", v).apply()
    fun saltar(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("saltar", false)
    fun setSaltar(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("saltar", v).apply()
    fun autoUpdate(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("auto_update", true)
    fun setAutoUpdate(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("auto_update", v).apply()
    // Apagado por defecto: guardar la pantalla cada 1,5 s cargaba mucho los celulares sencillos.
    fun avisoLleno(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("aviso_lleno", false)
    fun setAvisoLleno(c: Context, v: Boolean) { c.getSharedPreferences(NAME, 0).edit().putBoolean("aviso_lleno", v).apply() }
    fun alarmaBateria(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("alarma_bateria", true)
    fun setAlarmaBateria(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("alarma_bateria", v).apply()
    // Aviso de voz cuando GOSH está por llenar el celular. Se guarda cuándo y con qué gravedad se avisó, para no repetirlo al reiniciar.
    fun alarmaEspacio(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("alarma_espacio", true)
    fun setAlarmaEspacio(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("alarma_espacio", v).apply()
    fun espacioAvisado(c: Context) = c.getSharedPreferences(NAME, 0).let { it.getInt("espacio_grado", 0) to it.getLong("espacio_at", 0L) }
    fun setEspacioAvisado(c: Context, grado: Int, at: Long) = c.getSharedPreferences(NAME, 0).edit().putInt("espacio_grado", grado).putLong("espacio_at", at).apply()
    // Salir a buscar otras bolsas mientras un contador largo corre, y volver a tiempo.
    fun agenda(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("agenda", true)
    fun setAgenda(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("agenda", v).apply()
    // Foto de la pantalla de GOSH cada 5 min para diagnóstico (máx. 250). Apagado por defecto.
    fun capturas(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("capturas_diag", false)
    fun setCapturas(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("capturas_diag", v).apply()
    fun diag(c: Context) = c.getSharedPreferences(NAME, 0).getBoolean("diag_v2", false)
    fun setDiag(c: Context, v: Boolean) = c.getSharedPreferences(NAME, 0).edit().putBoolean("diag_v2", v).apply()
    // Modo de trabajo que manda el administrador: "medio" (40 lives) o "completo" (toda la lista).
    fun modo(c: Context) = c.getSharedPreferences(NAME, 0).getString("modo", "medio") ?: "medio"
    fun setModo(c: Context, v: String) { if (v == "medio" || v == "completo") c.getSharedPreferences(NAME, 0).edit().putString("modo", v).apply() }
}
