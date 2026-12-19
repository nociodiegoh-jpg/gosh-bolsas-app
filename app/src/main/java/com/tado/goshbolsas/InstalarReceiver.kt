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
                try { c.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.ultimoEstado = "Actualizada"
            else -> { Updater.instalandoDesde = 0; Updater.ultimoEstado = "La instalación falló: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}" }
        }
    }
}
