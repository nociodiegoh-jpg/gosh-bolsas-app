# GOSH Bolsas (prototipo v0.1)

App Android que lee la pantalla de GOSH con un Servicio de Accesibilidad (sin capturas ni OCR).

## Qué hace
- **Modo diagnóstico** (prendido por defecto): guarda el texto/estructura de cada pantalla que ve, para ajustar la detección.
- **Atrapar automáticamente**: si está abierto el popup "La Monedas de la suerte…", lee "Dibuja en 01:12", revisa cada vez más seguido cerca de cero y toca el botón apenas cambia. Si solo ve el ícono con el contador arriba a la izquierda, lo toca para abrir el popup.
- **Saltar al siguiente live**: si en 4 s no ve bolsa, desliza hacia arriba al siguiente live.

## Uso
1. Instalar el APK, abrir "GOSH Bolsas" y tocar "Activar servicio de accesibilidad".
2. Usar GOSH normal unos minutos (entrar a lives con y sin bolsa, abrir el popup).
3. Volver a la app y tocar "Compartir diagnóstico y registro". Mandar ese archivo.

Probar con una cuenta secundaria: GOSH puede banear cuentas que usan automatización.
