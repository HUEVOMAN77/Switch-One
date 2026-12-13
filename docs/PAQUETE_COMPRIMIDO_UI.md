# Paquete comprimido propio (KVPK) — frente UI/biblioteca

Base: rama `kyvren`, head `e177e4e52e4b4af715e6dd14e90a699f0db503e1`.
Sin subir a GitHub desde este frente. Kotlin no compilado aquí (sin JDK):
revisión estática y tests JVM escritos, sin correr.

## Qué ve Edward (flujo exacto)

1. Wonder clásico preparado: su tarjeta dice «Listo» (o «Listo · montado
   disponible» si el original está en la carpeta). Tocar Jugar sigue
   ofreciendo montado/clásico como hasta ahora, con **Comprimir para
   ahorrar espacio** como camino recomendado en esa oferta.
2. Detalle del juego → sección «Ahorrar espacio: paquete comprimido» →
   **Comprimir para ahorrar espacio**.
3. Confirmación en español: clásico medido en GB, recuperación estimada
   (la diferencia con lo que pese el `.kvpk`; la cifra exacta al
   terminar), guardados/módulos/shaders se conservan, la extracción se
   poda solo tras verificar el comprimido y si la verificación falla no
   se borra nada. Botones: **Comprimir y jugar**, **Solo comprimir**,
   Cancelar, Compartir registro.
4. Progreso: «Comprimiendo Wonder» con etapa y % reales del porter y la
   estimación. Al terminar: «Listo · comprimido: romfs.kvpk de X ·
   recuperaste Y» con Y exacto (clásico medido antes − `.kvpk` real).
   Si no quedó comprimido, se dice que quedó el clásico y no se borró
   nada, y no se auto-lanza como si hubiera comprimido.
5. Biblioteca: tarjeta «Listo · comprimido · X», badge en Inicio
   «COMPRIMIDO · X», detalle «Paquete comprimido (recomendado)».
   **Jugar entra directo**, sin diálogos intermedios ni oferta de montaje.
6. Detalle de un comprimido: **Volver a paquete clásico** re-prepara
   clásico sin `--romfs-kvpk` (el modo se pone explícito en cada trabajo:
   la configuración guardada no re-comprime en silencio).
7. Si el KVPK no se puede leer (fallo conocido de la comprobación previa
   o archivo ausente/vacío): con clásico de respaldo se cae a él con
   aviso de una línea; con carpeta extraída, el host cae a ella con
   aviso; sin respaldo, pantalla con el motivo exacto en español,
   **Volver a paquete clásico y jugar**, **Probar comprimido de nuevo**,
   **Compartir registro** y Cerrar. Nunca pantalla negra.
8. El flujo de montaje pulido queda intacto: Jugar montado/clásico,
   borrar el clásico tras montaje verificado, reubicar, etc. Solo cambian
   los textos para recomendar el comprimido como ahorro.

## Detección y estados

`KvpkLibrary.detect(pack, romfsKvpkDelManifiesto)`, en orden:

1. Fila `DM_ROMFS_KVPK=` de `env.txt` (ruta absoluta o relativa al paquete).
2. Campo `romfs_kvpk` del manifiesto `nx2a-data.json`, si el porter lo escribe.
3. Archivo `romfs.kvpk` dentro del paquete.

Presente y con tamaño → `READY` («Listo · comprimido · tamaño real»).
Declarado pero ausente o vacío → `BROKEN` con motivo exacto; no se
muestra «Listo» ni se lanza. Sin nada → clásico/montado como siempre.
La validez profunda la comprueba el host antes de arrancar; la UI no
inventa un formato ni lee el contenido.

`Ported.romfsMissing` ya no condena un comprimido sano porque la
extracción podada no esté; un comprimido roto sin carpeta de respaldo
sí figura faltante, pero `play()` igual entra por el guardián para decir
el motivo y ofrecer el clásico.

Un comprimido **no** cuenta como respaldo clásico en
`MountLaunchGuard.pickClassicBackup`, aunque su carpeta extraída siga
presente: caer a él sería caer al mismo KVPK que falló.

## Guardián de lanzamiento

- Biblioteca (`KyvrenRoot.play`): decisión pura
  `KvpkLibrary.decide` — directo / respaldo clásico / carpeta / bloqueado.
  La evidencia es el marcador `kyvren-comprimido-fallo.txt` con huella
  del `.kvpk` (ruta, tamaño, fecha) y del host: si el archivo se rehízo
  o el lector se actualizó, se prueba de nuevo.
- `:play` (`GameActivity.kvpkGuardVerdict`), antes de `Native.start`:
  KVPK roto en disco ni llega al JNI. Si no, comprobación previa con el
  mismo gancho del montaje. Marcador OK
  `kyvren-comprimido-ok.txt` con la misma huella para no repetirla.
- Pantalla de bloqueo de `:play`: motivo exacto, Jugar desde el clásico
  si hay respaldo, o Preparar paquete clásico y jugar, Compartir
  registro, Probar comprimido de nuevo, Salir. El pedido de clásico
  viaja marcado `comprimido` y puede venir sin ruta base (`:play` no
  conoce el dump): la biblioteca lo resuelve por title ID desde su
  carpeta guardada o su ruta recordada.

## Contratos con los otros frentes (confirmar al fusionar)

**Porter** (`--romfs-kvpk`, ya cableado UI → `GameConfig.romfsKvpk` →
`PortService` extra `romfsKvpk` → `PortRunner.portArgs`):

- Deja `romfs.kvpk` y la fila `DM_ROMFS_KVPK=` en `env.txt` (absoluta o
  relativa al paquete; ambas se leen). Si escribe `romfs_kvpk` en el
  manifiesto, también se lee; no es obligatorio.
- Poda la extracción solo tras verificar el comprimido; si la
  verificación falla, el clásico queda intacto (la UI lo promete en la
  confirmación) y el paquete resultante no debe declarar KVPK.
- Re-preparar clásico (sin el flag) debe quitar la fila
  `DM_ROMFS_KVPK=`, el campo del manifiesto **y el archivo
  `romfs.kvpk`**: la detección por presencia del archivo lo resucitaría
  como comprimido si quedara.
- Nunca junto a `--mount-romfs` (la UI no los combina y `portArgs`
  descarta el KVPK si vinieran los dos).
- Conserva guardados, módulos y shaders al convertir en ambos sentidos.

**Host** (provider JNI extendido a `DM_ROMFS_KVPK`):

- La UI llama `Native.mountCheck(rutaAbsolutaDelKvpk, "", carpetaFallback)`
  y espera el protocolo del montaje: `""` leyó bien,
  `"fallback\n<motivo>"` no leyó pero la carpeta extraída sirve,
  `"failed\n<motivo>"` no leyó y no hay respaldo. Sin claves: el
  comprimido no se descifra con prod.keys.
- Si ese contrato difiere (p. ej. el host lee `DM_ROMFS_KVPK` del env por
  su cuenta), hay que ajustar esa única llamada en
  `GameActivity.kvpkGuardVerdict`; el resto del guardián no cambia.
- Un runtime sin el gancho o que no sabe leer KVPK bloquea con motivo y
  salidas en vez de lanzar: ese host tampoco serviría el comprimido.
- Al jugar, si el KVPK falla y la carpeta extraída sigue, el host cae a
  ella (el veredicto `fallback`); la biblioteca avisa en una línea vía
  esa comprobación.

## Límites honestos

- Kotlin sin compilar ni tests corridos aquí (sin JDK): revisión
  estática exhaustiva, balance y diff contra el head; Manus compila y
  Edward prueba en el Nova 10.
- La estimación previa no promete una cifra: dice el clásico real y que
  la recuperación es la diferencia; la exacta se dice al terminar.
- Comprimir/volver necesitan el dump base en disco (carpeta elegida o
  ruta guardada); sin él, la UI lo dice y no encola nada.
- La detección lee `env.txt` y el tamaño del archivo al componer
  tarjetas/detalle (mismo patrón que las comprobaciones de archivos del
  montaje); no descomprime nada en la biblioteca.
- Capturas de shaders pendientes en un comprimido no disparan la
  preparación ligera de montaje: entra directo y el host las captura
  como en un clásico.
