package com.tado.goshbolsas

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** Recibe el resultado de la instalación. Si Android pide confirmar, abre su ventana (el servicio toca "Instalar"). */
class InstalarReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmar = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                Updater.instalandoDesde = System.currentTimeMillis()
                anotar(c, "Instalación: Android pide confirmar")
                try { c.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (t: Throwable) { anotar(c, "Instalación: no pude abrir la ventana ($t)") }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.ultimoEstado = "Actualizada"
            else -> {
                val codigo = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999); val motivo = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Updater.instalandoDesde = 0; Updater.ultimoEstado = "La instalación falló: $motivo"
                anotar(c, "Instalación falló ($codigo): $motivo")
                if (codigo == PackageInstaller.STATUS_FAILURE_INVALID) Updater.descartar(c)
                // Android (Play Protect) no la deja instalar: insistir cada 10 minutos no sirve (tadoxwalo, 45 veces en una tarde). Se prueba cada 6 horas.
                else if (motivo?.contains("VERIFICATION") == true) Updater.descartar(c, 6 * 3_600_000L)
            }
        }
    }

    /** Queda en el registro que ve el administrador: antes no se sabía por qué fallaba una actualización. */
    private fun anotar(c: Context, m: String) { val app = c.applicationContext; Thread { Cuenta.encolar(app, "log", m) }.start() }
}
