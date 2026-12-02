# Notas internas de Switch One (no enlazar desde el README principal)

Este archivo es interno del equipo de Switch One. No se enlaza desde el
README principal para que no se vea en la página del repositorio. Contiene
detalles de desarrollo y publicación que solo importan a quien compila y
publica la app.

## Actualizaciones: solo desde Switch One

Switch One es un fork independiente también en las actualizaciones. La
revisión de actualizaciones **no** mira el repositorio original:

- El código está en `android/app/src/main/java/com/nx/android/domain/UpdateVersion.kt`: `UPDATE_REPO_URL = https://github.com/HUEVOMAN77/Switch-One` alimenta `RELEASES_LATEST_URL` y `RELEASES_FEED_URL`. `REPO_URL` sigue en `zFitness/nx2androidX` solo para el enlace al código fuente (créditos), no para actualizar.
- **Forma obligatoria del tag del release:** `v0.4.1-alpha06-es-latino` (base + etapa + sufijo `-es-latino`). El lector de versiones acepta ese sufijo y lo ignora: ese tag es la misma versión que `0.4.1-alpha06`. Si el tag no sigue esa forma, la app no lo detecta como actualización y se queda callada.
- El release instalado nunca se ofrece como su propia actualización.
- Verificación: `android/app/src/test/java/com/nx/android/domain/UpdateVersionTest.kt` tiene los tests de esto (sufijo, comparación y URLs).

## Aviso público (esto sí va en el README principal)

El README principal (`README.md`) lleva arriba la sección "⚠️ Switch One es
independiente: no instalen la versión oficial sobre esta app", que avisa a los
visitantes que las actualizaciones se bajan solo desde los Releases de
Switch One. Ese aviso es público; los detalles técnicos de acá arriba, no.
