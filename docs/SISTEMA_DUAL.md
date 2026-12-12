# KYVREN 1.1 «Sistema Dual»: qué hay de verdad y qué se construye

Misión: que KYVREN corra mejor los juegos sin perfil y montados, aprendiendo
de cada corrida real en el teléfono de Edward (Huawei Nova 10, Snapdragon
778G, Adreno 642L, Vulkan 1.1, driver del sistema), sin inventar
compatibilidad: ningún fps, ninguna fila de compatibilidad y ningún «probado
en teléfono» sin una corrida real que lo respalde.

Este documento es el Paso 0: qué existe de verdad en la rama `kyvren`
(verificado contra el head vivo `e60729b3` el 2026-12-12, archivo por
archivo por raw), qué se reutiliza, qué es nuevo y qué suponía mal el prompt
de la misión. Se actualiza al cerrar cada fase; la estructura de las fases
1-6 ya está lista abajo.

Reglas que no cambian en ninguna fase:

- Solo rama `kyvren`. `arm` no se toca.
- Todo `DM_*` nuevo entra en `nxnative/dm/settings.tsv` (lo exige
  `tests/test_settings.py`: cada switch que el núcleo lee tiene fila, cada
  fila se lee en algún fuente, filas ordenadas por nombre).
- Arquitectura: `domain/` Kotlin puro sin Android/Compose/`data/`/`feature/`
  (regla de revisión, no del build; lo único que el build impone es que solo
  `appstate/PlayerState.kt` y `data/Player.kt` preguntan si `:play` vive,
  `checkArchitectureBoundaries` en `android/kyvren/build.gradle.kts`).
- Cadenas de KYVREN en español en el código; `strings.xml` compartido intacto.
- Guardados por title ID intactos; regresión cero en la capa universal.
- Aquí no se compila APK ni Kotlin (sin JDK): compila Manus, prueba Edward.

## Qué existe de verdad (verificado en kyvren@e60729b3)

### La app y el motor

- KYVREN es el único módulo compilable de la rama (`android/settings.gradle.kts`
  incluye solo `:kyvren`); el código compartido vive en `android/app/src`
  (mismo namespace `com.nx.android`, `applicationId com.huevoman77.kyvren`,
  versionName 1.0-beta). La interfaz es `feature/kyvren/KyvrenRoot.kt`
  (105 KB, un solo archivo) + `KyvrenStore.kt`.
- El juego corre en el proceso `:play` (`data/Player.kt` lanza
  `game/GameActivity.kt`, que carga `libdmhost.so` por ruta absoluta y llama
  `Native.start`). Un proceso, un juego: salir del menú mata el proceso
  (`endProcess()` → `Process.killProcess` a los 300 ms), sin darle al host
  oportunidad de despedirse. Esto manda en el diseño de la Fase 0.
- El host escribe su stderr entero en `<pack>/log.txt` y rota el anterior a
  `log.prev.txt` en cada arranque (`dm_front_boot` en
  `nxnative/dm/android/front_android.c`). La primera línea del log ya nombra
  versión del host, title ID, fabricante/modelo, SoC, plataforma, Android,
  kernel y RAM total. El pack es `DM_ROOT`; el title ID viaja en
  `DM_GAME_ID`; el modo montaje se reconoce por `DM_ROMFS_MOUNT`.
- Libro de arranques ya existente: `domain/BootLedger.kt` +
  `domain/BootLogParser.kt` guardan por title ID etapa alcanzada, desenlace,
  línea fatal saneada y recuperaciones, escritos solo por el proceso
  principal. La telemetría de la Fase 0 es otra cosa (rendimiento y
  faltantes de la corrida), no un reemplazo.

### Capa universal, montaje, excepciones, compatibilidad

- Capa universal sin perfil: `porter/universal.py` (survey → `game.cfg`,
  un único host universal, shaders descubiertos y capturas fusionadas con
  `merge_captures()`, caché compartida `universal-shader-cache/`),
  `porter/phone_port.py`, `porter/host.py`, `porter/datapack.py`
  (`env.txt` validado contra `settings.tsv`).
- Modo Montaje completo en código (fases 1-7, `docs/MOUNT_MODE.md`):
  lector de dumps de acceso aleatorio en `nxnative/dm/mount/`
  (`dm_mount.c`, `dm_rom_provider.c`), overlay BKTR update/DLC en
  `hle_fs.c`, sello `mount-cache.json` con huella tamaño+mtime
  (`porter/mount_cache.py`), metadatos sin extraer (`porter/mount_meta.py`),
  biblioteca montada en `domain/MountLibrary.kt` y caché en
  `domain/MountCache.kt`. Sin probar un juego montado en teléfono todavía
  (la prueba de Celeste sigue pendiente).
- Excepciones de una línea: `porter/universal_exceptions.tsv`, máximo
  3 por juego (`MAX_EXCEPTION_LINES`), hoy 5 líneas para 5 juegos, cada una
  con su evidencia escrita. Tipos `env`, `cfg`, `sdk`.
- Compatibilidad por modo: `porter/universal_compat.tsv` existe con el
  formato completo (juego, versión, teléfono, driver, modo
  `package`/`mount`, estado, fps, sonido, película, excepción, fecha) y
  **cero filas**: ningún juego sin perfil se ha reportado corrido en un
  teléfono en ninguno de los dos modos. Toda fila futura sale de una
  corrida real, idealmente del run-summary de la Fase 0.

### FPS, drivers, shaders, mods, stubs

- FPSLocker: `porter/fpslocker.py` convierte configs de
  FPSLocker-Warehouse por title ID + build ID (primeros 16 hex) a
  `fpslock.tsv` + parches `MASTER_WRITE` para `patch_nso.py`
  (`nxnative/dm/tools/patch_nso.py`, no `porter/patch_nso.py`);
  `nxnative/dm/host/hle_fpslock.c` aplica las filas en cada present
  (`DM_FPS_LOCKS`, `DM_FPS_TARGET`). **Pero la ruta universal lo rechaza
  hoy**: `PhonePort.fps_unlock()` en `porter/phone_port.py` devuelve vacío
  si `universal` y avisa «a universal pack has no profile to take a
  frame-rate cap from». La Fase 1 no es «activar lo que hay»: es quitar ese
  rechazo con criterio (build ID real del main, sin perfil) y decidir el
  objetivo sin conocer el tope del juego.
- Drivers Turnip: gestión completa en la app (`data/drivers/Drivers.kt`:
  instalar, listar, quitar, driver incluido en el APK; `domain/drivers/`)
  y en el porter (`porter/driver.py` reescribe el APK y la fila
  `DM_VK_DRIVER` de `env.txt`). El host carga el driver por adrenotools
  (`gfx_vk_core.c`) y ya sabe nombrar lo que cargó: `g_vk_driver`
  («TURNIP x.y.z», «QCOM …») y `V.props.deviceName` (la GPU real). No
  existe `porter/driver_rules.tsv` ni selección automática: hoy elige el
  jugador o el default incluido (`GameActivity.applyDefaultDriver`).
- Shaders: caché compartida de capturas y bundles, captura en primer uso
  (`captured_shaders/` en el pack) y fusión en el siguiente paquete.
  `domain/ShaderCache.kt` + `data/ShaderCacheManager.kt` gestionan la
  caché en la app.
- Overlay de mods: `DM_ROMFS_OVERLAY` en `hle_fs.c` gana archivo a archivo
  sobre el montaje y sobre la carpeta extraída; la app lo arma en
  `data/Mods.kt` / `data/ModImport.kt` y `GameActivity` lo aplica al
  lanzar. Ya funciona; la misión no lo toca.
- Registro de stubs: `nxnative/dm/host/hle.c` cuenta llamadas por stub
  (`g_stub_calls`), loguea `UNIMPL <nombre>` en la primera llamada, lista
  todos los imports sin implementación al cargar (`stubs_report`, agrupados
  por servicio `nn::`) y los efectivamente llamados al salir, al crashear y
  en la salida elegante (`stubs_called_report`). Es texto en el log; la
  Fase 0 lo estructura en JSON sin cambiar ese comportamiento.

### Rendimiento y vídeo que ya existen (fases 3 y 4 parten de aquí)

- **VkPipelineCache persistente ya existe**: `gfx_vk_pipeline_cache.inc`
  guarda la caché del driver en disco con sobre validado (UUIDs de
  dispositivo/driver, SHA-256, tope 256 MB), guardado por ráfaga de
  pipelines nuevos y por temporizador cada 1800 presents. La Fase 3 no lo
  crea: lo que falta es prewarm (crear pipelines antes de que el juego los
  pida) y medir si en el Nova 10 ayuda o estorba.
- **ADPF ya existe**: `perf_android.c` usa `APerformanceHint` (Android 13)
  con la hebra que presenta, y `DM_GPU_TURBO` (1/auto/need) sube el reloj
  de la GPU Adreno por KGSL. También hay gobernador adaptativo de fps
  (`DM_ADAPTIVE_FPS`, `DM_FPS_PIN`). Lo que no hay: afinidad de CPU
  (`sched_setaffinity` no aparece en `perf_android.c`) ni un «Modo Turbo»
  único en la interfaz de KYVREN que junte todo eso con nombre propio.
- **Vídeo MediaCodec ya existe**: `nxnative/dm/android/movie_avc.c`
  decodifica H.264 con `AMediaCodec` para la librería de películas del SDK
  (contraparte de VideoToolbox en Apple); si no hay decodificador AVC,
  loguea y entrega cuadros negros. Lo que falta es el fallback CPU
  explícito y medido, no el camino MediaCodec.
- Firmware: la app importa firmware propio a `files/firmware/`
  (`data/firmware/FirmwareRepository.kt`, opcional) y el porter lo usa con
  `--firmware` / `sysdata`. No existe `extract_sysdata` como asistente: la
  Fase 4 es guiar la extracción desde el dump propio del jugador, no crear
  el consumo, que ya está.

### Diagnóstico e IA local (conflicto de la Fase 5)

- Ya hay piezas de diagnóstico deterministas: `domain/DiagnosticReport.kt`,
  `domain/CompatReport.kt`, `data/BootFailureAnalyzer.kt`,
  `domain/SafeBootRecovery.kt` y la recuperación automática del libro de
  arranques. La tarjeta de diagnóstico de la Fase 5 se apoya en eso y en el
  run-summary, no parte de cero.
- **Conflicto documentado y revertido**: el prompt pedía diagnóstico «SIN
  asistente IA» porque Edward decidió el 2026-12-12 quitar la IA local
  integrada, pero ese mismo día a las 13:48 CST **revirtió su decisión**
  («Con IA: conectá el asistente») y la Fase 5 se hizo con asistente, como
  la misión original. En la rama viva la IA **sigue dentro**: paquete
  `agent/` completo (conversación, motor, herramientas, UI con cajón en el
  juego) y `GameActivity` monta su insignia y su cajón sobre el juego
  también en KYVREN; lo que KYVREN no hacía era refrescar el estado del
  asistente ni montar su configuración, así que la clave no se podía
  escribir desde KYVREN. La Fase 5 conecta eso (ver abajo) sin retirar
  nada: la retirada de la IA queda sin efecto por la reversión.

### Tests: dónde corren de verdad

- Python: `tests/` con la suite del repo (venv del proyecto,
  `QT_QPA_PLATFORM=offscreen`). `tests/test_settings.py`,
  `tests/test_universal.py`, `tests/test_mount.py` cubren registro,
  universal y montaje.
- JVM: los tests Kotlin viven en `android/app/src/test/...`, pero el módulo
  `:kyvren` **no** declara esa carpeta en su `sourceSets` de test (solo
  configura `main`): tal como está, `:kyvren:testDebugUnitTest` no compila
  esos tests. Corrección al prompt, que suponía «tests JVM» corriendo: hoy
  no corren por esa vía. La Fase 0 pone su test en
  `android/kyvren/src/test/...`, donde la tarea de test del módulo sí lo
  recoge, y deja anotado el hueco de los demás sin tocarlo (meterlos todos
  de golpe puede romper la compilación de Manus por causas ajenas).
- Host C: `nxnative/dm/host/tests/` con su Makefile; el build Android
  (`nxnative/dm/android/build.py`) compila `host/*.c` por glob, y el
  Makefile de Mac lista fuentes a mano. Un archivo nuevo en `host/` entra
  solo en Android/Linux; para Mac hay que añadirlo a su `SRC`, y los
  llamadores usan referencias débiles para que ningún build que no lo
  incluya deje de enlazar.

## Correcciones a lo que el prompt suponía

1. «FPS automáticos vía FPSLocker en universal»: hoy universal **rechaza**
   `--fps60` explícitamente (`phone_port.py`, `fps_unlock`). La Fase 1
   quita el rechazo con build ID real; no es un interruptor existente.
2. «VkPipelineCache persistente + PerformanceHintManager» (Fase 3): ambos
   ya existen y guardan/reportan. Lo nuevo es prewarm, afinidad y el Modo
   Turbo como producto. Prometer la caché como nueva sería falso.
3. «Vídeo MediaCodec con fallback CPU» (Fase 4): MediaCodec ya es el
   camino; sin decodificador hoy hay cuadros negros logueados. Lo nuevo es
   el fallback.
4. «Compat por modo» con datos: el archivo existe, las filas no. Cero
   filas hasta la primera corrida reportada.
5. «Tests JVM verdes»: los tests de `android/app/src/test` no están
   conectados al módulo `:kyvren`. Ver arriba.
6. «El host ya loguea stubs y faltantes: estructurar eso»: cierto para
   stubs e imports. Shaders faltantes no se loguean como lista: se
   capturan en `captured_shaders/`; el summary cuenta capturas pendientes,
   no inventa una lista de shaders que el host no tiene.
7. «Cada corrida produce summary al salir o crashear»: salir desde el menú
   mata el proceso sin aviso (`killProcess`). Por eso el summary se
   escribe al arrancar, se refresca periódicamente mientras se juega y se
   cierra al salir/crashear/salida elegante: la última copia periódica es
   la que sobrevive a la muerte súbita, con su desenlace `running`.
8. La copia local de trabajo (`mision-impecable/fase1/repo`) no es la rama
   `kyvren`: no tiene módulo KYVREN, ni montaje, ni excepciones. Todo se
   reconcilió contra `kyvren` viva por raw antes de tocar cada archivo.
9. `patch_nso.py` vive en `nxnative/dm/tools/`, no en `porter/`.
10. La IA local sigue en la rama (ver conflicto Fase 5).

## Fase 0 — Telemetría por juego (esta entrega)

Qué se construye:

- `nxnative/dm/host/dm_run_summary.c`: el host escribe
  `<pack>/run-summary.json` (y rota el anterior a `run-summary.prev.json`,
  como el log). Contenido: esquema y desenlace
  (`running`/`exited`/`crashed`/`shutdown`), title ID, modo
  (`package`/`mount`), build ID del main y versión mostrada, dispositivo
  (modelo, SoC, plataforma, Android, RAM total), GPU y driver realmente
  cargados, frames presentados, fps medio, fps mínimo (del peor intervalo
  sin contar pausas > 2 s), frametime p95 (histograma de 1 ms), pausas,
  pico de RAM del proceso, pico térmico SoC/batería cuando el teléfono lo
  deja leer, stubs llamados con conteo, imports sin implementación, y
  capturas de shaders pendientes. Sin rutas, sin nombres de archivo del
  jugador, sin claves, sin datos personales: el driver va por nombre corto
  («system» o el nombre de la librería), nunca por ruta.
- Escritura atómica (temporal + rename) al arrancar, cada 600 frames
  presentados y al cerrar; interruptor `DM_RUN_SUMMARY` (default 1,
  registrado en `settings.tsv`) por si hay que apagarla.
- `domain/RunSummary.kt`: modelo puro + parseo tolerante (un JSON roto o
  de otro esquema devuelve null, nunca tumba la app), listo para que las
  fases 1, 3 y 5 lean de ahí.
- El paquete de registro que se comparte (`data/GameLog.kt`) incluye
  `run-summary.json` junto a los logs.
- Tests: Python compila el escritor C con un arnés y parsea el JSON que
  produce (esquema, estadísticas, topes, escape); JVM parsea el mismo
  esquema en `domain`.

Límites honestos de la Fase 0:

- Nada de esto ha corrido en el Nova 10 todavía: fps, térmicas y RAM del
  summary son definiciones medidas en el host, sin validar en teléfono
  hasta que Manus compile y Edward juegue.
- La GPU/driver solo se nombran si el backend Vulkan arrancó; un juego GL
  o un fallo antes de Vulkan deja esos campos vacíos, no inventados.
- La temperatura depende de que el teléfono deje leer las zonas térmicas
  (en algunos, SELinux las cierra): sin lectura, el campo va nulo.
- Matar la app desde fuera (ajustes de Android, falta de RAM) deja el
  último summary periódico con desenlace `running`: es la verdad de lo que
  se sabe, no un «salió bien».

## Fases siguientes (estructura; no implementadas aún)

### Fase 1 — FPS automáticos y auto-driver (esta entrega)

Qué se construyó:

- FPS automáticos en universal: la preparación (paquete clásico universal y
  Modo Montaje, los dos pasan por `PhonePort.fps_unlock`) ya no rechaza el
  lift. Reutiliza entero el camino que existía (`pipeline.Port.fps_unlock`:
  build ID real del main extraído, config de FPSLocker-Warehouse de ese
  build exacto, caché por build en `<build>/android/fpslock/<build>.yaml`
  — existía de verdad, se verificó —, conversión `porter/fpslocker.py`
  ALL_FPS → `fpslock.tsv` por `DM_FPS_LOCKS`, MASTER_WRITE → cuts del
  rewriter, config no aplicable rechazada entera). Sin config o no
  convertible: se juega a la velocidad propia y el log de preparación lo
  dice, como antes en la ruta clásica.
- El OFF explícito gana siempre (`porter/fps_auto.py`): `--no-fps-auto`, o
  `fps_target=0` (el límite propio del juego) / `fps_target=30` en el
  `settings.txt` del pack anterior; ese valor se escribe de vuelta en el
  pack nuevo (antes repreparar lo borraba). Un `--fps60` explícito de hoy
  gana sobre la fila vieja. La ruta clásica no cambia: sin `--fps60` no hay
  lift.
- Corrección de ruta: el pipeline escribía `DM_FPS_LOCKS` apuntando a
  `/sdcard/Android/data/<package>/files/fpslock.tsv` (la instalación
  clásica); el pack de la app vive en su carpeta de ports y el host abre la
  fila tal cual (`hle_fpslock.c`), así que en modo app la fila ahora nombra
  el pack real. Esto también arregla el `--fps60` clásico dentro de la app.
- Montaje ligero: el sello `mount-cache.json` ahora registra `fps_build` /
  `fps_cuts`. Un sello anterior a esta fase no dice si los módulos en caché
  llevan los cuts MASTER_WRITE, así que la primera preparación montada con
  lift automático es completa una vez (nunca medio config: escrituras sin
  cuts) y las ligeras vuelven después.
- Auto-driver: `porter/driver_rules.tsv` (title ID, build `*` o prefijo,
  driver, gpu, evidencia obligatoria) sembrada solo con los 29 perfiles de
  esta rama cuyo `android.tsv` pide `vulkan_driver turnip`, verificados uno
  por uno contra la rama viva el 2026-12-12. El porter deja el pedido en el
  pack (`NX2A_DRIVER_AUTO=turnip`, namespace de la app como
  `NX2A_EXTERNAL_DISPLAY`; ningún `DM_*` nuevo) y la app decide al arrancar
  (`domain/drivers/AutoDriver.kt`, puro y testeado en JVM): la elección
  manual (`DM_VK_DRIVER`, vacía = sistema a propósito) gana siempre; solo
  en Adreno; el Turnip es el de la generación (en la 642L Gen6, el
  Turnip 710 v4.6 del catálogo, descargado con `DriverCatalog.download` si
  falta), con aviso de una línea en español en la página de carga. La fila
  que la app misma escribió por defecto con el Turnip incluido Gen8 en un
  teléfono no-Gen8 no cuenta como elección manual y la regla la corrige; y
  con regla en no-Gen8 el default Gen8 ya no se escribe.
- Tests: `tests/test_fps_auto.py` (decisión, OFF gana, conversión y rechazo
  entero), `tests/test_driver_rules.py` (tabla, matching por build) y
  `AutoDriverTest.kt` en `android/kyvren/src/test` (manual gana, Gen6 ≠
  Gen8). Verdes en Python; el JVM lo corre Manus al compilar (aquí no hay
  JDK, no se compila APK ni Kotlin).

Límites honestos y guion de teléfono (Edward, Nova 10):

- Nada de esto ha corrido en el teléfono: ni el 30→60 real ni el
  auto-Turnip real están probados. Guion: (1) preparar un juego universal
  de 30 fps con config en el warehouse y mirar el log de preparación
  («60 fps: automatic…» y la línea de escrituras) y luego el contador en
  juego y el `run-summary.json` (fps medio); (2) poner `fps_target=0`,
  repreparar y confirmar que el log dice que no se aplica por elección del
  jugador; (3) preparar Super Mario Bros. Wonder (regla Turnip) y confirmar
  el aviso «Driver automático: descargo Turnip 710 v4.6…» la primera vez y
  «uso …» después, y en el summary el driver realmente cargado; (4) elegir
  el driver del sistema a mano para ese juego y confirmar que la regla no
  lo toca. Recién con esas corridas se escribe cualquier fila de
  `universal_compat.tsv`.
- La siembra de reglas es la de los perfiles verificados ese día: si la
  rama gana un perfil `vulkan_driver turnip` nuevo, la tabla no lo sabe
  hasta que alguien agregue su línea con evidencia (el test fija el conteo
  en 29 a propósito, para que el cambio sea consciente).
- El objetivo automático es 60 fijo (las filas llevan 30 también y el
  jugador puede bajarlo en el juego): la idea anterior de elegir 30/60
  según la corrida previa no se implementó; sin medición en el teléfono,
  bajar solo sería adivinar. Queda para cuando el summary traiga corridas
  reales que lo respalden.

### Fase 2 — Universal aprende de perfiles (esta entrega)

Correcciones a lo que el prompt suponía, verificadas contra el código vivo:

- Los parches de código no necesitaban un camino nuevo de inyección:
  `patch_nso.py` ya carga todos los `dm/games/*/patches.py` y aplica
  CUTS/STUBS/FRAME_STEP por build ID y MATCH_CUTS/MATCH_STUBS/
  MATCH_FRAME_STEP del perfil que `DM_GAME` nombra. En un checkout de
  escritorio la ruta universal ya los recibía solos, sin interruptor ni
  registro; en el teléfono no, porque la app no lleva perfiles y
  `sync_profile` (copiar el perfil importado a `dm/games`) solo corría en
  la ruta clásica. Lo nuevo es decidir, copiar, registrar y poder apagar.
- Los parches de SDK y de motor (`sdk_patches.py`, `engine_patches.py`) ya
  eran universales y lo siguen siendo también con el aprendizaje apagado:
  son arreglos de la capa, no del perfil.
- `fps_target` del perfil no viajaba: el scratch universal no lo declara y
  la Fase 1 iba directo al warehouse. Ahora el cap del perfil manda sobre
  el warehouse como en la ruta clásica, y sin lift viaja en `game.cfg`.

Qué se construyó:

- `porter/universal_learn.py` (puro, testeado): carga el perfil del árbol
  o de la capa importada solo si un build registrado coincide con un módulo
  presente o trae reglas MATCH_* (el matcher verifica huellas); cuenta los
  parches por build presente + reglas MATCH sin ejecutar el `patches.py`;
  destila filas `env` de `android.tsv`, constantes de comportamiento de
  `game.tsv` (las mismas claves que una excepción cfg; identidad, módulos
  y memoria no se aprenden, se deducen) y `online_sdk` como ajustes
  `source='profile'`.
- Precedencia usuario > excepción > perfil > default sin código paralelo:
  lo aprendido entra primero en `universal_adjustments` y la excepción de
  una línea y la recuperación van después y ganan en `apply_adjustments`;
  el usuario gana por `fps_target` del pack, el lift de la Fase 1 y
  `--no-universal-learn` / `universal_learn=0` en `settings.txt` del pack
  (se escribe de vuelta al repreparar, como `fps_target`). Tests de
  precedencia en `tests/test_universal_learn.py`.
- `DM_UNIVERSAL_LEARN` (bool, default 1, scope porter, registrado en
  `settings.tsv`): viaja en `env.txt` solo cuando hay perfil que enseñar
  (sin perfil el pack no cambia), la preparación lo pasa al rewriter y el
  host lo nombra en el registro (`dm_game_cfg.c`). Con `=0`, `patch_nso.py`
  salta los parches del perfil seleccionado aunque el árbol los tenga, y
  la clave de reuso del rewrite lo incluye: apagarlo reescribe de verdad.
  Apagarlo en `env.txt` a mano vale desde la próxima preparación, no
  desparcha los módulos ya escritos.
- El registro de preparación dice en español claro: «universal: aprendí
  del perfil X (título): N parches (A por build, B por función), M
  ajustes», o por qué no aprendió. Cada ajuste aprendido también queda
  como nota en `game.cfg`, como las excepciones.
- Modo Montaje: el sello `mount-cache.json` guarda `learn_fingerprint`
  (huella de `game.tsv` + `android.tsv` + `patches.py`, convive con
  `fps_build`/`fps_cuts`); si difiere de la de hoy —perfil cambiado, recién
  aprendido o apagado— la preparación montada es completa una vez. Un
  sello anterior sin la clave vale como «sin aprendizaje». Test de
  invalidación en `tests/test_universal_learn.py`. De paso, la clave de
  reuso del rewrite ahora incluye `engine_patches.py` y el `patches.py`
  del perfil seleccionado (antes un cambio solo-MATCH reusaba módulos
  viejos).
- Juego sin perfil, ruta clásica y montaje sin perfil: intactos. Tope de
  excepciones intacto: aprender no es inflar la lista, y las 5 líneas
  actuales siguen ganando sobre el perfil cuando coinciden.

Límites honestos y guion de teléfono (Edward, Nova 10):

- Nada de esto ha corrido en el teléfono. No hay interruptor en la
  interfaz de KYVREN todavía: el OFF por juego es `universal_learn=0` en
  `settings.txt` del pack o `--no-universal-learn` en la preparación.
- El conteo «N parches» es lo registrado para los builds presentes más las
  reglas MATCH que el matcher intentará; cuántas calzaron lo dice el
  registro del rewrite (`<módulo>.match.tsv` / `cuts.tsv`), no este número.
- Guion: (1) preparar en universal un juego con perfil importado que en
  universal puro fallaba o iba peor, y confirmar en el registro de
  preparación la línea «aprendí del perfil …: N parches»; (2) jugar y
  mirar el `run-summary.json` y el log (`game.cfg: universal learn on`);
  (3) poner `universal_learn=0`, repreparar y confirmar «no aprendo del
  perfil …» y que el juego vuelve al comportamiento universal puro;
  (4) en Modo Montaje, cambiar el perfil importado y confirmar que la
  siguiente preparación es completa una vez y después vuelve a ligera.
  Recién con una corrida así (fallaba en universal puro, arranca con learn
  ON) se escribe cualquier fila de `universal_compat.tsv`.

### Fase 3 — Shaders sin tirones, Modo Turbo, caché adaptativa (esta entrega)

Correcciones a lo que el prompt suponía, verificadas contra el código vivo
(head `6d9086fc`):

- El prewarm de pipelines **ya existía entero**: cada pipeline construido se
  anota en `vk_pipelines.bin` y al siguiente arranque se reconstruye en hilos
  de fondo antes de que el juego lo pida (`gfx_vk_exec_pipelines.inc`,
  `DM_VK_NOPREWARM` lo apaga), sobre la caché persistente con sobre validado
  que el Paso 0 ya documentó. Lo que faltaba: deduplicar los registros entre
  corridas (un pipeline reencontrado se anotaba otra vez), conciencia
  térmica, cancelación y guardar la caché al terminar de calentar.
- La afinidad de CPU **ya existía** (`DM_PIN_REPLAY`: prime/big/need sobre el
  hilo de replay, detectando núcleos por sysfs), igual que ADPF por dlsym
  (no `PerformanceHintManager` de Java: en API 26-32 simplemente no hay
  sesión, sin crash) y `DM_GPU_TURBO` (1/auto/need, apagado si nadie lo
  pide). Lo nuevo es el producto: un solo interruptor con nombre propio.
- La caché de bloques de montaje era fija en 32 MB solo porque nadie escribía
  `DM_MOUNT_BLOCK_CACHE_MB` (el porter nunca lo escribe): el defecto del host
  mandaba. Y los fills corrían bajo el lock de la caché, así que un prefetch
  ingenuo habría frenado las lecturas del juego.

Qué se construyó:

- `nxnative/dm/host/dm_perf_policy.h`: las decisiones puras de la fase en un
  solo sitio (Modo Turbo, gobernador térmico, tamaño adaptativo de caché,
  ventana de prefetch, máscaras de núcleos grandes/prime, deduplicación de
  registros de prewarm), testeadas en `tests/test_perf_policy.py`
  compilando el header en el host.
- Modo Turbo (`DM_TURBO`, bool, default 1, scope app, registrado): tarjeta
  en Configuración de KYVREN en español con el coste térmico dicho antes de
  activarlo (`domain/TurboMode.kt`, prendido por defecto); al arrancar, la
  app escribe la fila en el `env.txt` del paquete (`data/TurboSettings.kt`,
  solo esa fila). En el host (`perf_android.c`): activado, ADPF + GPU en
  `need` + replay a los núcleos grandes solo mientras va lento, cada pieza
  solo donde el paquete/perfil no eligió otra cosa (un `DM_PIN_REPLAY=0` o
  `DM_GPU_TURBO=0` explícito se respeta también con Turbo); desactivado, las
  tres piezas se apagan diga lo que diga el paquete — el OFF se respeta.
  Tests JVM en `TurboModeTest.kt`.
- Gobernador térmico: `AThermal` por dlsym (API 30+; en 26-29 no hay lectura
  y el trabajo de fondo se comporta como antes, sin crashes). Con SEVERE+
  se pausa solo el trabajo de fondo —prewarm, prefetch, fills especulativos—
  y nunca los fps del juego ni sus pipelines bajo demanda.
- Prewarm: registros deduplicados al arrancar (la fusión entre corridas: lo
  que cualquier corrida anterior anotó queda anotado una vez, y el archivo se
  reescribe con el conjunto único), pausa térmica entre pipelines,
  cancelable al destruir/terminar (`dm_prewarm_cancel`), conteo de progreso
  correcto (antes los ya presentes no contaban) y guardado de la caché de
  pipelines al completar el calentamiento. La persistencia y reuso del sobre
  se prueba en `tests/test_pipeline_cache.py` con un driver stub: lo que una
  corrida guarda, la siguiente lo carga; corrupto o de otra GPU/driver se
  ignora y se crea caché vacía.
- Caché de montaje adaptativa: `DM_MOUNT_BLOCK_CACHE_MB` explícito manda
  (1-512); sin fila, escala con la RAM libre (`MemAvailable`): 32 MB con
  poca o ilegible, 64 MB, 96 MB con mucha. Semántica nueva registrada en
  `settings.tsv` (el defecto ya no es 32 fijo). Prefetch secuencial
  (`DM_MOUNT_PREFETCH`, bool, default 1): tras lecturas que prueban ser
  secuenciales, un hilo de fondo llena los siguientes bloques (ventana
  acotada de 4) en la misma caché LRU; lo pausa el gobernador térmico y lo
  apaga el switch. Los fills ya no corren bajo el lock de la caché (la
  inserción, el LRU y la copia sí), así el prefetch no frena al juego. La
  línea de info del montaje nombra hits, misses y prefetched.

Límites honestos y guion de teléfono (Edward, Nova 10):

- Nada de esto ha corrido en el teléfono y aquí no se compila APK ni Kotlin
  (sin JDK): compila Manus. La mejora de p95 no se afirma: se mide.
- Guion: (1) jugar un juego ya jugado (segundo arranque) con Turbo activado
  y mirar el log (`Modo Turbo on`, `prewarm: N recorded pipelines`,
  `prewarm: done… pipeline cache saved`) y el `frametime_p95_ms` del
  `run-summary.json` contra el de la corrida anterior del mismo juego;
  (2) desactivar Turbo en Configuración, rearrancar y confirmar en el log
  `Modo Turbo off`, `ADPF off` y que no hay pin ni reloj GPU forzado;
  (3) montar un juego y confirmar `mount: block cache 64/96 MB (adaptive…)`
  y, tras jugar, `prefetched` mayor que cero en la línea de info;
  (4) si el teléfono se calienta a SEVERE, el log nombra la pausa del
  trabajo de fondo y el juego no baja de fps por el gobernador.
- El prewarm sigue sin compilar pipelines «del bundle» a ciegas: calienta los
  que una corrida real ya necesitó, que es lo único que existe sin jugar
  (la clave de un pipeline sale del estado del juego; ver
  `domain/ShaderPrecache.kt`). Un primer arranque sigue pagando sus
  compilaciones, ahora en segundo plano cuando el draw lo permite.

### Fase 4 — Firmware propio y vídeo con fallback (esta entrega)

Correcciones a lo que el prompt suponía, verificadas contra el código vivo
(head `e6e5002c`):

- `extract_sysdata` **ya existía** (`porter/pipeline.py`): extrae los
  títulos `sysdata` del perfil desde `--firmware` al paquete y el host los
  monta (`DM_SYSDATA`). Y el consumo en la app también: `MainActivity` ya
  pasaba la carpeta importada (`files/firmware/`, `FirmwareRepository`) al
  porter en cada preparación. Lo que no existía era ninguna puerta en
  KYVREN para importarlo: `AppActions` traía `firmware/onImportFirmware/
  onClearFirmware` y la interfaz de KYVREN nunca los usaba.
- Peor: en la ruta universal —la única de KYVREN— el firmware importado
  **no servía de nada**: el scratch no declara `sysdata`, así que
  `extract_sysdata` devolvía None siempre, y el aprendizaje de la Fase 2 no
  llevaba la fila `sysdata` del perfil. Link's Awakening en KYVREN no
  tenía forma de recibir sus fuentes.
- Casos con evidencia: de los 205 perfiles de la rama, solo dos declaran
  `sysdata`: Link's Awakening (`01006BB00C6F0000`, las cinco fuentes
  compartidas; sin ellas crashea al arrancar porque la Roboto de Android
  no tiene U+25A1) y Kirby's Return to Dream Land Deluxe
  (`01006B601380E000`, FontStandard + FontNintendoExtension, mismo glifo).
  Ningún otro caso se inventa. (MiiModel aparece en comentarios de ayuda
  del porter, pero ningún perfil lo declara hoy.)
- Vídeo MediaCodec ya era el camino (`movie_avc.c`, AMediaCodec del NDK,
  con el trabajo de color/SPS de `probes/avc_color.md` intacto). Sin
  decodificador o con la configuración rechazada había cuadros negros
  logueados. No hay decodificador H.264 por software en el repo (solo
  libvpx para VP8/VP9) y escribir uno no es esta fase: el fallback CPU es
  el decodificador software de AOSP que Android ya trae.

Qué se construyó:

- Asistente en KYVREN: tarjeta «Firmware de tu consola» en Configuración
  (`domain/FirmwareAssistant.kt`, puro y testeado en JVM) con estado
  visible (qué hay importado, qué juego de la biblioteca lo pide y si está
  cubierto o falta), botón importar/reimportar (zip del volcado propio) y
  quitar, y el texto legal claro en español antes de importar: solo el
  firmware volcado de la propia consola, KYVREN nunca lo descarga, no lo
  trae y no lo comparte. El detalle de un juego conocido dice qué fuentes
  pide y si falta importar y volver a preparar; para cualquier otro juego
  no se inventa necesidad. Un zip sin ningún `.nca` ahora se rechaza
  entero (antes quedaba «importado» por nombre y el porter no recibía
  nada, en silencio), como ya hacía el launcher de escritorio.
- La extracción en universal: el aprendizaje lleva la fila `sysdata` del
  perfil (`Learned.sysdata`) y, sin perfil importado, vale la tabla de
  casos conocidos con evidencia (`KNOWN_SYSDATA` en
  `porter/universal_learn.py`, espejo de la del dominio Kotlin). Con
  firmware dado, `extract_sysdata` extrae esos títulos al paquete por el
  camino de siempre; sin firmware, la preparación lo dice en español en el
  registro («necesita las fuentes del sistema de tu propia consola…») y el
  juego sigue con el sustituto del host. Nunca se descarga firmware. El
  sello de montaje guarda `sysdata_ids`: importar el firmware después de
  preparar (o quitarlo) hace la próxima preparación montada completa una
  vez, y después vuelve a ligera. Tests en `tests/test_universal_learn.py`
  (parseo y validación, casos conocidos solo con firmware, perfil manda
  sobre la tabla, invalidación del sello) y `FirmwareAssistantTest.kt`.
- Vídeo con fallback CPU (`nxnative/dm/host/dm_movie_fallback.h`, decisión
  pura testeada en `tests/test_movie_fallback.py` compilando el header):
  hardware por tipo primero, como siempre; si no hay decodificador o
  rechaza su configuración, se prueban por nombre
  `c2.android.avc.decoder` y `OMX.google.h264.decoder` (decodificación por
  CPU de AOSP) antes de cualquier cuadro negro. Interruptor
  `DM_MOVIE_CPU_FALLBACK` (bool, default 1, registrado en `settings.tsv`;
  0 = el comportamiento viejo). El registro nombra el decodificador que
  abrió y si fue hardware o fallback CPU; el camino de color/SPS y los
  rechazos honestos de audio (silencio logueado, nunca morir) quedan
  intactos.

Límites honestos y guion de teléfono (Edward, Nova 10):

- Nada de esto ha corrido en el teléfono y aquí no se compila APK ni
  Kotlin (sin JDK): compila Manus. El fallback CPU solo cubre la apertura
  (sin decodificador / configuración rechazada); un decodificador que abre
  y después no entrega cuadros sigue el camino de siempre. En el Nova 10
  lo normal es que el hardware abra y el fallback ni se toque: su valor es
  que una cinemática ya no depende de un solo decodificador.
- Si el volcado importado no trae un título pedido, la extracción falla
  como en la ruta clásica de siempre y la preparación se detiene con el
  registro de sysdata; no se finge que las fuentes están.
- Guion: (1) en Configuración, importar el zip del firmware volcado de tu
  consola y confirmar que la tarjeta dice «Importado: …» y qué juegos
  quedan cubiertos; (2) preparar Link's Awakening (o Kirby) y confirmar
  en el registro de preparación «firmware propio: extraigo N datos del
  sistema…» y que el juego arranca pasando el punto donde sin fuentes
  crasheaba; (3) quitar el firmware, repreparar y confirmar la línea en
  español de qué falta; (4) jugar una cinemática y confirmar en el log
  `[movie] AVC: MediaCodec decoder … (hardware)` y, comparando el
  `run-summary.json` de la misma escena, el coste de CPU; si alguna vez
  dice `(CPU fallback)`, la cinemática se vio por CPU en vez de en negro.
  Recién con esas corridas se escribe cualquier fila de
  `universal_compat.tsv`.

### Fase 5 — Bucle stub→arreglo con el asistente + diagnóstico visible (esta entrega)

Correcciones a lo que el prompt suponía, verificadas contra el código vivo
(head `552d569e`):

- El asistente no es un cliente OpenAI suelto: es el paquete `agent/`
  entero, con el motor Pi en el entorno, perfiles de modelo con la clave
  cifrada en el teléfono (`AgentModelStore`) y cajón montado en
  `GameActivity` también en KYVREN. Lo que KYVREN no hacía: refrescar su
  estado (`MainActivity` lo saltaba para KYVREN) ni montar su
  configuración, así que desde KYVREN no se podía escribir la clave. La
  propuesta de esta fase no pasa por el motor del cajón: es una pregunta
  directa OpenAI-compatible (`POST /chat/completions`, la misma forma que
  el probador de endpoints `AgentModelProbe` ya usa) con el perfil que
  Edward configura; los proveedores que solo el motor conoce por dentro
  (sin endpoint en el código: deepseek, kimi, minimax) no se pueden
  llamar así y la tarjeta lo dice, pidiendo un endpoint propio en vez de
  adivinar una dirección.
- Edward revirtió el 2026-12-12 13:48 CST su orden de la mañana de quitar
  la IA local («Con IA: conectá el asistente»): por eso esta fase conecta
  el asistente. La clave la escribe Edward en la app y queda en su
  teléfono; nunca se pide ni se acepta en chat.

Qué se construyó:

- Tarjeta de diagnóstico por juego en el detalle de KYVREN
  (`feature/kyvren/KyvrenDiagnosis.kt`, decisión pura en
  `domain/StubFix.kt`): «qué lo limita» solo con datos reales del
  run-summary de la Fase 0 (desenlace, fps medidos, driver que cargó,
  stubs e imports faltantes, shaders pendientes, memoria, calor), el tope
  de fps conocido, la regla de driver y el firmware faltante de los casos
  con evidencia. Sin corrida medida se dice eso, no se rellena. Botones
  que actúan: driver automático (quita la elección manual que bloqueaba
  la regla y juega; la selección la sigue haciendo el arranque de la
  Fase 1), traducir shaders y jugar, importar firmware, compartir
  registro, compartir receta y eliminar el juego.
- Bucle stub→arreglo: «Pedir propuesta al asistente» manda el summary,
  los stubs/imports, un recorte del registro saneado (sin rutas ni nada
  parecido a una clave) y los casos de la base que ya viaja en la app
  (`case-index.tsv`, filas de este título) al endpoint que Edward
  configuró en Configuración de KYVREN, y exige una sola respuesta JSON:
  una línea `env`/`cfg`/`sdk` o «ninguno» con su motivo. La propuesta se
  muestra con su fuente y motivo en español; nada se aplica sin su toque.
  «Probar arreglo» guarda la línea en `universal-user.tsv` del paquete,
  reprepara/remonta y vuelve a lanzar; sin archivo del juego a mano, la
  línea env/cfg se aplica directo sobre el paquete y se lanza, y la sdk
  dice plainly que necesita repreparación.
- Validación determinista antes de aplicar, en el dominio y otra vez en
  el porter: formato de excepción, interruptores `env` solo de alcance
  `profile` en settings.tsv con valor de su tipo (rutas, claves y
  diagnóstico fuera), claves `cfg` solo de comportamiento, motivo
  presente, sin duplicar y tope de 3 por juego contando la tabla con
  evidencia. La IA propone, el código dispone: lo que no pasa se rechaza
  con el motivo, nunca se corrige en silencio. El porter lee las líneas
  del paquete anterior, las valida (una mala se cae con su motivo sin
  frenar el paquete), las aplica últimas (usuario > excepción > perfil >
  default), las escribe de vuelta en el paquete nuevo y el sello de
  montaje guarda su huella: cambiarlas hace la próxima preparación
  montada completa una vez.
- Sin asistente o sin red, la tarjeta sigue útil: reglas deterministas
  desde firmas conocidas (la del SDK en línea, la misma de la
  recuperación del porter) y la tabla con evidencia si el paquete viejo
  no la trae, más la excepción escrita por el jugador, que pasa por la
  misma validación. Sin firma ni caso conocido no hay propuesta: no se
  inventan arreglos ni filas de compatibilidad.
- Receta compartible cuando una línea queda guardada: solo metadatos
  (juego, ID, build, versión, línea, motivo y la corrida medida si la
  hay); nunca contenido del juego ni claves.
- Mejoras anotadas por Edward, hechas porque encajan sin costo:
  compartir registro siempre visible en el detalle, también en juegos
  que no funcionan o sin paquete (sin logs se comparten los hechos como
  texto, nunca un botón muerto), y eliminar por completo un juego de la
  biblioteca con confirmación de dos toques (paquete, trabajo de
  preparación, entrada de carpeta, favorito e historial; el archivo del
  juego y los guardados no se tocan).
- Tests: `StubFixTest.kt` en `android/kyvren/src/test` (fallo conocido →
  propuesta aplicable, validación, tarjeta con datos reales, prompt y
  receta sin rutas ni claves, todo con fixtures sintéticos y sin llamar
  a ningún proveedor) y `tests/test_user_exceptions.py` (formato, tope
  compartido, líneas malas que se caen con motivo, precedencia del
  usuario, lectura del paquete anterior y huella del sello).

Límites honestos y guion de teléfono (Edward, Nova 10):

- Nada de esto ha corrido en el teléfono y aquí no se compila APK ni
  Kotlin (sin JDK): compila Manus. Eliminar un juego de la carpeta
  elegida lo saca de la biblioteca, pero re-escanear la carpeta lo vuelve
  a mostrar porque el archivo sigue ahí: borrar el archivo es del jugador.
  La llamada real al asistente no se ha
  probado desde aquí a propósito: se prueba en el teléfono con tu clave.
- Guion: (1) en Configuración, guardar endpoint, modelo y tu clave del
  asistente y confirmar «Asistente guardado y activo»; (2) abrir el
  detalle de un juego ya jugado y confirmar que la tarjeta dice su
  desenlace, fps y driver reales; (3) tocar «Pedir propuesta al
  asistente» y confirmar que la línea se muestra con motivo y no se
  aplica sola; (4) «Probar arreglo» y confirmar en el registro de
  preparación la línea `user: …` y que el juego vuelve a lanzar; (5) sin
  red o sin asistente, confirmar que la regla conocida y tu excepción
  manual siguen ofreciéndose; (6) compartir registro en un juego que no
  funciona y eliminar uno de prueba confirmando que el archivo y los
  guardados quedan. Recién con una corrida así se escribe cualquier fila
  de `universal_compat.tsv`.

### Fase 6 — Cierre honesto y guion de teléfono

- Filas de `universal_compat.tsv` solo desde corridas reales con su
  summary; guion de prueba en el Nova 10 juego a juego (Celeste montado
  primero, como ya manda `docs/MOUNT_MODE.md`); límites escritos donde el
  jugador los ve.
