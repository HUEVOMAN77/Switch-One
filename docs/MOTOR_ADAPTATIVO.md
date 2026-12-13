# KYVREN 1.2 «MOTOR ADAPTATIVO» — Paso 0: qué existe de verdad

Verificado en el código vivo de la rama `kyvren` en
`e9f77368ba3f333b8116925d60d92f8ab3e6e2a0` (`arm` intacta en `68566907`).
Este documento es el mapa antes de tocar código: qué existe, qué se
reutiliza, qué es nuevo, qué supuestos del encargo no se cumplen y cómo
se garantiza cero regresión. Nada aquí afirma fps, filas de
compatibilidad ni «probado en teléfono»: eso solo sale de corridas
reales de Edward en su Nova 10.

Contexto real que manda: Wonder llegó a la pantalla de título en
español (383 frames, fps medio 37.15) y el crash posterior se corrigió
en `e9f77368` (buffer sin storage → scratch; marcador de montaje con el
host), aún sin probar en teléfono. Ori no se prepara (rewrite) y queda
fuera de esta misión. Regla de Edward: «hacé eso sin tocar lo que ya
está».

## 1. Inventario verificado (existe / no existe)

### Telemetría y stubs — existen
- `nxnative/dm/host/dm_run_summary.c` + `DM_RUN_SUMMARY` (bool, default
  1, scope app): escribe `run-summary.json` en el paquete con fps medio,
  fps mínimo, frametime p95 (histograma de 1 ms), picos térmicos/RAM,
  stubs llamados y imports faltantes. Proveedores débiles
  (`dm_stub_count/name/calls`): sin proveedor, sin dato, nunca inventado.
- `nxnative/dm/host/hle.c`: `g_stub_calls[]` atómico por stub, log
  `UNIMPL` una vez por stub al primer llamado, `stubs_report()` agrupa
  por servicio `nn::`. Importado ≠ llamado: solo los llamados son trabajo.
- `android/.../domain/StubFix.kt` + `feature/kyvren/KyvrenDiagnosis.kt`:
  tarjeta de diagnóstico en español, propuesta de excepción de una línea
  (env/cfg/sdk, máximo 3 por juego), validación determinista y guardado
  por el jugador (`StubFixStore`, `universal-user.tsv` + aplicación
  directa a `env.txt`). Nada se aplica sin el toque del jugador.

### Gráficos Vulkan — existe, y más de lo supuesto
- `nxnative/dm/android/gfx_vk_core.c`: creación de dispositivo (Vulkan
  1.3 pedido, rutas 1.1/1.2 con extensiones), quirks por driver,
  timeline o fences (`DM_VK_X_FENCES`).
- `gfx_vk_pipeline_cache.inc`: caché de pipelines del host con sobre
  propio validado (magic, UUIDs, digest), guardado por ráfaga y por
  temporizador. `domain/ShaderPrecache.kt` NO compila pipelines desde
  Kotlin (lo dice él mismo): arma el precalentamiento que el host ya
  trae (`vk_pipelines.bin`, `vk_compute_pipes.bin`,
  `DM_VK_COMPUTE_WARM_MAX`) poniendo el juego en `PRELOAD` al portar.
- `gfx_vk_exec_pipelines.inc`: compilación de pipelines gráficos en
  fondo ya existente (`DM_VK_ASYNC_PIPE`, default 1) con exclusiones de
  seguridad, prewarm del conjunto grabado y `compute_warm` (ver Fase 2
  en §7; el Paso 0 no lo había inventariado).
- `gfx_vk_present.c`: present completo — swapchain, blit bilineal con
  letterbox, overlay, rotación, LSFG opcional y **super resolución
  SGSR 1.0 ya integrada** (`shaders/sr.frag`, BSD-3, un pase, 12 taps
  por `textureGather`, `DM_VK_SR`/`DM_VK_SR_SHARP`, menú de pausa
  `sr=`/`sharpness=`). Solo actúa si la imagen crece ≥ 1/16, con
  dynamic rendering y textura 2D de una muestra; si algo falta, cae al
  blit bilineal con una línea `[RED]`. Nunca negro.
- Los shaders propios viven en `nxnative/dm/android/shaders/*.vert|frag|comp`
  y `build.py` los compila con el `glslc` del NDK a
  `gen/<nombre>_<etapa>.spv.h` automáticamente (glob): un shader nuevo
  no necesita tocar `build.py`. Aquí no hay `glslc`: la fuente GLSL se
  entrega y la compila Manus al compilar el APK.
- `nxnative/dm/android/perf_android.c`: gobernador de frame rate
  adaptativo (`DM_ADAPTIVE_FPS`, pasos 60/40/30, p95 de trabajo),
  `DM_GPU_TURBO` (`auto`/`need`/1, relojes GPU por KGSL), ADPF, pin de
  replay. La política vive en `host/dm_pacing.c`.

### Resolución dinámica — YA EXISTE, con dos actuadores (corrección mayor)
El encargo suponía construir DRS desde cero. No: `DM_DYN_SCALE`
(profile, live, `hle_nvn.c`) ya es la resolución dinámica del host,
con niveles `low`/`medium`/`high` o número (escala mínima 0.5–0.95),
ventana de 30 presents, GPU p90 contra presupuesto del frame, pasos de
0.05. Tiene dos actuadores, según el juego:
1. **Stub de render-scale** (página de estado +0x10, parches por juego:
   Tears of the Kingdom, Breath of the Wild): el host escribe la escala
   y el propio juego renderiza sus vistas 3D a esa fracción.
   `DM_RENDER_SCALE` (debug) fija la escala a mano en esos juegos.
2. **Reloj GPU del motor** (`engine_dyn_tick`): sin stub, el host hace
   correr el reloj que el motor lee (`nvnDeviceGetTimestampInNanoseconds`)
   k veces más rápido (k ≤ 1/escala²) y la resolución dinámica propia
   del motor baja sola (Pokémon Scarlet/Violet medido en el código).
   k nunca baja de 1: solo suma presión, nunca fuerza más resolución.

Lo que NO existe: escalar genéricamente los render targets del replay
NVN→Vulkan en el host. Ver §3: el acoplamiento lo impide sin romper
juegos, y forzarlo violaría cero regresión.

Tampoco existe FSR1 (EASU+RCAS): el upscale de present hoy es SGSR 1.0.
`DM_VK_SCALED_FETCH` no es resolución: es fetch de formatos
USCALED/SSCALED en vértices.

### Archivos, montaje y porter — existen
- `nxnative/dm/host/hle_fs.c`: `DM_ROMFS` (carpeta clásica),
  `DM_ROMFS_ZSTD` (RomFS empaquetado NXZR por bloques),
  `DM_ROMFS_OVERLAY` (mods ganan por archivo), `DM_ROMFS_MOUNT`
  (Modo Montaje: dumps originales NSP/XCI/NSZ/XCZ en capas, fallback a
  la carpeta clásica si no monta).
- `nxnative/dm/mount/dm_mount.c`: lector de dumps con BKTR (overlay de
  actualización), AES/SHA propios, zstd enlazado.
- `porter/universal.py` (capa universal, `MAX_EXCEPTION_LINES = 3`),
  `phone_port.py` (porteo en el teléfono, chequeo env fail-fast),
  `datapack.py` (paquete de datos), `driver_rules.tsv` (auto-driver
  con evidencia), `universal_exceptions.tsv` (5 líneas con evidencia,
  máximo 3 por juego), `universal_compat.tsv` (**cero filas**, como se
  suponía: ninguna fila sin corrida real), `universal_learn.py`
  (aprende de perfiles, no afirma compatibilidad).
- `nxnative/dm/settings.tsv`: 433 interruptores `DM_*` registrados con
  tipo/default/scope/cuándo/dónde/doc, en orden alfabético;
  `tests/test_settings.py` exige fila para todo `getenv("DM_…")` del
  core y que toda fila se lea en algún sitio. En Android, `getenv` es
  una macro con caché por sitio de llamada (`dm_settings.h`): el nombre
  debe ser literal.
- Un `.c` nuevo en `nxnative/dm/host/` entra solo en Android
  (`build.py`: glob `host/*.c`) y hay que añadirlo a `SRC` del
  `host/Makefile` (Mac); los llamadores usan referencias débiles.

## 2. Correcciones a los supuestos del encargo
1. DRS no parte de cero: `DM_DYN_SCALE` ya gobierna escala con dos
   actuadores probados en código. La Fase 1 no lo duplica ni lo toca:
   añade `DM_DRS` como puerta opt-in por juego (objetivo en fps,
   reversión automática, botón «Se ve mal») sobre esos mismos
   actuadores. Default `auto` conectado con red de seguridad (§7); con `DM_DRS=off` el camino es el de hoy.
2. El upscale de present no parte de cero: SGSR 1.0 ya está. FSR1 se
   añade como alternativa cuando DRS está activo y la escala bajó; si
   FSR1 no puede, SGSR; si SGSR no puede, blit bilineal. Nunca negro.
3. La telemetría en vivo para gobernar no es `run-summary.json` (es el
   resumen al cerrar/600 frames): el gobernador usa las fuentes vivas
   que ya usan `DM_DYN_SCALE` y `perf_android.c` (GPU ms por frame,
   intervalos de present). El resumen sigue siendo la evidencia.
4. No hay `glslc` en este entorno: el shader FSR1 se entrega en GLSL y
   lo compila `build.py` en la compilación de Manus. No se afirma
   compilado aquí.

## 3. Sondeo: render targets NVN→Vulkan y acoplamiento de tamaño
Cómo se crea un target hoy (código vivo):
- Cada textura NVN es un `vkimg_t` (`gfx_vk.h`) creado en
  `gfx_vk_tex.c:img_new` con el extent exacto del descriptor del juego
  (`d->width/height/depth`, niveles, capas, muestras), respaldado por
  la memoria del pool del guest: deswizzle/subida al crear o al primer
  uso, re-subida si las páginas cambian, copia de vuelta a la pool en
  targets lineales que la CPU lee (`lin_copy`, p. ej. los gradientes
  del cielo de Wonder), aliasing/familias que comparten una imagen
  entre formatos (RGBA8/BGRA8 y gemelos sRGB), stand-ins BC, etc.
- El pase (`gfx_vk_exec_passes.inc:begin_pass`) toma su tamaño del
  mínimo de los adjuntos color/profundidad (con niveles y vistas de
  bloque BC), y viewport/scissor salen del estado NVN que el juego
  fijó (`gfx_vk_exec_state.inc`, draws). Clears, copias y blits
  (`gfx_vk_exec_copies.inc`) trabajan en texels del guest.
- El juego espera su tamaño: UI y post-proceso con offsets en píxeles
  fijos (`gl_FragCoord`, `texelFetch`, kernels de bloom/blur en texels),
  copias RT→RT y RT→pool, resolves MSAA, lectura CPU de targets
  lineales y la textura de ventana que se presenta.

Conclusión del sondeo: escalar el extent de la `VkImage` por debajo
del tamaño del guest rompería copias, readback, aliasing y efectos de
píxel fijo de forma silenciosa y por juego. La alternativa «scratch
escalado por pase + blit de vuelta» no cubre pases con profundidad (la
profundidad no se puede escalar con copia; haría falta un pase de
reproyección) y los pases solo-color son los baratos: riesgo alto,
ganancia baja. **No se fuerza**: en un juego sin actuador seguro
(stub de render-scale o motor que lee el reloj GPU), la escala
efectiva queda 1.0 y se registra el motivo una vez. La abstracción de
elegibilidad/extent escalado queda en `dm_drs` (pura y testeada) para
cuando una fase futura demuestre un actuador genérico seguro en un
juego concreto, opt-in y con evidencia.

## 4. Arquitectura cero-regresión (todas las fases)
- Todo interruptor nuevo: fila en `settings.tsv` con doc, scope
  `profile` (por juego), reversible en caliente cuando el actuador lo
  permite (`live`), y default según §7: conectado donde es seguro,
  apagado con evidencia donde puede romper.
- Aditivo sobre las tres rutas (clásica, universal, montaje): ninguna
  fase cambia el camino con el interruptor apagado; el chequeo de
  apagado es una lectura de entorno por ventana, no por frame.
- `domain/` Kotlin puro sin Android/Compose/data/feature; solo
  `PlayerState.kt`/`Player.kt` preguntan si `:play` vive; cadenas
  KYVREN en español en código; `strings.xml` compartido intacto.
- Guardados por title ID intactos; sin claves ni juegos en el repo;
  fixtures sintéticos; Conventional Commits en inglés; revisión doble
  antes de subir; `versionName/versionCode` no se tocan en esta misión.
- Aquí no se compila APK/Kotlin ni C con NDK (sin JDK): compila Manus,
  prueba Edward. El C puro sí se compila y prueba en x86_64 con
  gcc+ASan/UBSan; los tests JVM se escriben y se dice que no corren aquí.

## 5. Lista de regresión
Deben seguir igual que antes de la misión, con los defaults de §7
(`DM_DRS=auto`, `DM_ASYNC_PIPELINES=1`, `DM_VK_PASSTHROUGH=0`):
Silksong, Wonder y los que ya corren, en ruta clásica, universal y
montaje. En Wonder, DRS auto no tiene actuador seguro y la escala
queda 1.0 con su motivo en el log: eso es seguir igual, no un fallo.
Con cada interruptor apagado a mano, el camino es el anterior a su
fase, palabra por palabra donde la tabla lo dice. Regresión aquí =
tests Python sin fallos nuevos + opt-in por juego + checklist de Edward
en el Nova 10 (arranque, título, jugar unos minutos, pausa/menú,
guardado). Ninguna fase se da por buena en teléfono sin su corrida.

## 6. Fases
1. **DRS + FSR1**: gobernador `DM_DRS` sobre los actuadores
   existentes, upscale FSR1 en present, reversión automática y botón
   «Se ve mal».
2. **Shaders asíncronos** (esta entrega): capa `DM_ASYNC_PIPELINES`
   sobre la compilación en fondo que ya existía (`DM_VK_ASYNC_PIPE`),
   cola que crece en ráfaga, tercer worker en teléfonos de 8+ núcleos
   y contadores en `run-summary.json`. Ver §7.
3. **Cazador de servicios** (esta entrega): `porter/service_wishlist.py`
   agrega la evidencia de las corridas reales (stubs llamados con
   conteo, imports sin implementación, desenlace) y rankea qué servicio
   implementar primero en `docs/SERVICE_WISHLIST.md`. Ver §7.
4. **Vulkan nativo experimental** (esta entrega): sonda aislada
   `DM_VK_PASSTHROUGH`, apagada por defecto, que con el interruptor
   prendido por juego entrega las llamadas Vulkan del juego al driver
   del teléfono adaptando la superficie vi a la ventana de la app.
   Ver §7.
5. **Cierre honesto** (esta entrega): consolidación de las fases 1–4
   en una sola subida, estado final por fase, límites que quedan,
   lista de regresión y guion de teléfono. Ver §7, «Fase 5».

## 7. Decisiones de default (Edward, 2026-12-12) y cierre de Fase 1

Regla que manda sobre «default off»: lo nuevo se conecta donde ya existe
el camino y puede funcionar sin romper; si conectar algo puede romper lo
que ya corre, ese punto queda apagado con evidencia; si hay una
posibilidad razonable de que funcione, se adapta. Activo = conectado con
red de seguridad y reversión automática/manual, no a ciegas.

| Pieza | Default | Porqué | Reversión |
|---|---|---|---|
| `DM_DRS` | `auto` | El actuador stub de render-scale está diseñado para esto; arranque conservador en 1.0, piso 0.85, pasos de 0.05 | Reversión automática a 1.0 con latch si el p95 empeora >15% tras bajar (2 ventanas); botón «Se ve mal» escribe `DM_DRS=off` en ese juego |
| Actuador reloj GPU del motor | Solo con `DM_DRS` explícito por juego | No hay forma segura de distinguir un motor cuya resolución dinámica lee el reloj NVN de un juego que pacea frames con él (la propia doc de `DM_DYN_SCALE` lo advierte): ese punto queda apagado por defecto, con evidencia | `DM_DRS=off`; k vuelve a 1 |
| Perfil con `DM_DYN_SCALE` y sin `DM_DRS` | Manda `DM_DYN_SCALE` | El camino existente y probado no se pelea con el nuevo | Declarar `DM_DRS` en el juego pasa el mando a DRS |
| Sin actuador seguro | Escala 1.0, motivo en el log una vez | Escalar targets genéricos rompería copias/readback/aliasing/post píxel-fijo (§3) | — (nada que revertir) |
| FSR1 en present | Solo mientras DRS bajó la escala y la imagen crece | A escala 1.0 manda la elección del jugador (SGSR del menú); FSR1 es el upscale de la imagen reducida por DRS | Si FSR1 no puede: SGSR; si SGSR no puede: blit bilineal. Nunca negro |
| `DM_DRS=fixed[:escala]` | Nunca default | Fijo agresivo sin gobernador no tiene red | `DM_DRS=off` o «Se ve mal» |
| Crash | La escala no se persiste en ningún sitio | El proceso muere con el juego; el próximo arranque parte de 1.0 conservador | Automática al relanzar; «Se ve mal» lo apaga permanente en ese juego |
| `DM_ASYNC_PIPELINES` | `1` | La compilación en fondo ya existía y es el camino probado (`DM_VK_ASYNC_PIPE=1`); la capa solo evita que una ráfaga de pipelines nuevos caiga a compilación síncrona por cola llena, suma un worker donde hay núcleos y cuenta. No cambia qué se dibuja | `DM_ASYNC_PIPELINES=0` (live, por juego): cola fija de 256, dos workers, sin contadores — exactamente el camino anterior a la Fase 2. `DM_VK_ASYNC_PIPE=0` sigue apagando la compilación en fondo entera |
| Pipeline pendiente | El draw se deja fuera hasta que compila (pop-in breve) | No hay pipeline sustituto seguro: la caché del driver no expone un «último válido» por clave y el pipeline de otra clave no es válido para este draw (layout, formatos, depth/stencil/blend, escrituras storage); uno no-op es el draw omitido con costo y riesgo extra. El fallback seguro es el frame anterior del target redibujado y el draw aparece al aterrizar la compilación | — (es el comportamiento anterior, ahora contado en `draws_left_out`) |
| Discard / transform feedback / target lineal / target joven (<3 presents) | Síncrono, como hoy | Escriben memoria que otros draws leen, la CPU lee el target, o el target puede dibujarse una sola vez y quedaría sin su contenido toda la corrida (evidencia en los comentarios de `gfx_vk_exec_pipelines.inc`: niebla de SMO, env maps). Ese punto queda síncrono con evidencia | Un perfil puede declarar `DM_VK_SYNC_PIPE_MS` (ya existía): gastado el presupuesto, el target joven va a fondo aceptando el riesgo documentado |
| Compute | Síncrono al despachar, como hoy | Un dispatch escribe storage que trabajo posterior lee: omitirlo o sustituirlo cambia resultados. El camino seguro ya existe: `compute_warm` los compila por adelantado | `DM_VK_COMPUTE_WARM_MAX` / `DM_VK_NOPREWARM` (ya existían) |
| Present (rotación/overlay/SGSR/FSR1) y masked-clear | Síncrono una vez por formato, como hoy | Ya tienen fallback seguro (blit bilineal, compositor, clear completo) y se compilan una vez, no por escena | — |
| Cazador de servicios (Fase 3) | Sin interruptor nuevo: herramienta de escritorio sobre evidencia ya recogida | No toca el host ni la app: lee el zip de «Compartir registro» que ya trae `run-summary.json` + `.prev` + registros. Cero regresión por construcción; no hizo falta un `DM_*` | No usarla; el wishlist es un documento generado, no estado del juego |
| `DM_VK_PASSTHROUGH` | `0` (apagado) | El punto experimental de la misión: conectar un camino nuevo entero (instancia/dispositivo/swapchain del juego sobre el driver del teléfono) sí puede romper — dispositivo real en vez del Tegra X1 que presenta la capa de Apple, sin overlay ni menú de pausa, driver del sistema sin selección Turnip. Queda apagado con evidencia; prendido solo por juego, a mano | `DM_VK_PASSTHROUGH=0` (o sacar la línea de excepción): el porter vuelve a rechazar con su motivo y los imports `vk*` vuelven a ser stubs, exactamente como antes de la Fase 4. Se lee al cargar (`start`), no en caliente: el enlace de imports ya ocurrió |
| Rechazo Vulkan nativo sin interruptor | Se mantiene, palabra por palabra | Es el comportamiento actual y el motivo ya es claro en el porter universal y en el clásico | Prender el interruptor en ese juego (línea de excepción o fila `env` del perfil) |
| Fallo con el interruptor prendido | `VkResult` real + motivo en español en el registro, nunca éxito falso | El stub actual devuelve 0 («éxito» sin handle) y eso es pantalla negra sin explicación; la sonda devuelve el error del driver y lo nombra | Apagar el interruptor en ese juego |
| Formato de swapchain no ofrecido | Se rechaza, no se sustituye | Sustituir RGBA8↔BGRA8 intercambia canales en silencio; un rechazo con motivo es evidencia, una imagen con colores cambiados es un misterio | — |
| Implementar el top-1 del wishlist | Solo con evidencia real de que bloquea un juego de Edward | Hoy la evidencia real es 0 stubs llamados en 6 corridas: implementar a ciegas sería inventar. Ese punto queda sin implementar, con evidencia | Cuando haya candidato: HLE aditivo y reversible, y solo se marca resuelto tras una corrida real que ya no lo llame |

### Qué se construyó en Fase 1
- `nxnative/dm/host/dm_drs.h/.c`: lógica pura (parseo, gobernador
  fps/p95 con heurística GPU-bound documentada como heurística,
  reversión, elegibilidad de targets y geometría escalada para una fase
  futura). Entra en Android por el glob `host/*.c` y en Mac por `SRC`
  del `host/Makefile`; llamadores con referencias débiles.
- `hle_nvn.c`: `drs_tick` por ventana de 30 presents (GPU p90 +
  intervalo p95 vivos, objetivo `DM_DRS_TARGET_FPS` o la tasa del
  juego), actuadores existentes, log de cada cambio y de la reversión.
  Con DRS gobernando, los ticks de `DM_DYN_SCALE`/`DM_RENDER_SCALE` se
  apartan; sin DRS, el camino es el de hoy.
- `settings.tsv`: `DM_DRS` (str, default `auto`, profile, live),
  `DM_DRS_MIN` (0.85), `DM_DRS_MAX` (1.0), `DM_DRS_TARGET_FPS`.
- `shaders/fsr1.frag`: reconstrucción adaptativa a bordes (idea EASU de
  FSR1) + RCAS limitado al rango del vecindario, en un pase de fragmento
  reutilizando `sr.vert` y el layout de SGSR; `build.py` lo compila con
  el `glslc` del NDK (aquí no hay glslc: no se afirma compilado aquí).
  Es una implementación propia en un pase, no los dos pases compute de
  AMD: el present no tiene imagen intermedia donde guardar el EASU.
- App: `domain/DrsPolicy.kt` (puro), botón «Se ve mal» en
  `KyvrenDiagnosis.kt`, `StubFixStore.saveDrsOff` (reemplaza la línea
  DRS anterior sin gastar otra del tope de 3, aplica a `env.txt` ya) y
  los cuatro interruptores en la lista de excepciones de `StubFix`.
- Tests: `tests/test_dm_drs.py` (C x86_64 gcc+ASan/UBSan: parseo,
  gobernador, CPU-bound no baja, piso, subida con cooldown, reversión,
  elegibilidad, geometría, publicación) y `DrsPolicyTest.kt` en la JVM
  (escrito, no corrido aquí: sin JDK).

### Límites honestos
- Nada compilado ni probado en teléfono aquí: compila Manus, prueba
  Edward (checklist §5; en un juego con stub, mirar el log `[nvn] DRS`).
- En juegos sin actuador seguro (la mayoría hoy, incluido Wonder) DRS
  auto no cambia la escala: queda 1.0 documentado, no forzado. El
  beneficio llega donde el actuador existe o se declara explícito.
- FSR1 solo actúa si la imagen crece al presentarse; si el juego ya
  llena la ventana a escala reducida sin crecer, el blit/SGSR de hoy
  sigue mandando.

### Qué se construyó en Fase 2 (shaders asíncronos)
Corrección al supuesto del encargo, verificada en el código vivo: la
compilación asíncrona de pipelines gráficos **ya existía**
(`DM_VK_ASYNC_PIPE`, bool, default 1, live, en
`gfx_vk_exec_pipelines.inc`): dos hilos de fondo, el draw cuyo pipeline
aún no existe se deja fuera unos frames (pop-in breve) en vez de pagar
la compilación del driver en el hilo de replay, con las exclusiones de
seguridad de la tabla. El prewarm del conjunto grabado, `compute_warm`
y la caché persistente validada también existían y quedan intactos: al
completar una compilación en fondo, el pipeline entra a la caché
persistente por el camino existente (`vk_pipeline_cache_changed` dentro
de `build_pipeline`) y se graba para el prewarm (`pipe_record`), igual
que una síncrona.

Lo nuevo es la capa que cierra los huecos de ese camino, sin tocar lo
que ya está:
- `nxnative/dm/host/dm_async_pipe.h/.c`: tabla de decisión pura (las
  exclusiones y su orden, testeados en vez de folklore), regla de
  crecimiento de la cola, regla de workers y contadores atómicos.
  Entra en Android por el glob `host/*.c` y en Mac por `SRC` del
  `host/Makefile`; llamadores con referencias débiles (sin el módulo,
  la decisión corre inline y el comportamiento es el anterior).
- Cola que crece: la cola fija de 256, al llenarse en una ráfaga de
  escena nueva, hacía caer cada pipeline extra a compilación síncrona
  en el hilo de replay — el tirón volvía justo en la carga. Con la
  capa activa la cola duplica hasta 8192 claves (~8 MB de claves en el
  peor caso, solo si una ráfaga lo necesita; copiar al crecer es bajo
  el mismo mutex y conserva el orden FIFO). Al llegar al tope o sin
  memoria: síncrono, como hoy, y contado (`sync_queue_full`).
- Tercer worker en teléfonos de 8+ núcleos (la misma regla del
  prewarm; el Nova 10 tiene 8), decidido al encolar el primer pipeline.
- Contadores en `run-summary.json`, aditivos (`async_pipelines`, o
  `null` sin backend Vulkan): `queued`, `pending` (esperando + en
  curso), `in_flight`, `completed`, `failed`, `draws_left_out` (el
  pop-in, contado), `sync_built` por motivo (`sync_young`,
  `sync_unsafe`, `sync_queue_full`, `sync_off`), `queue_peak`,
  `compute_sync_built`, `compute_warm_built` y progreso del prewarm
  (`prewarm_done`/`prewarm_total`). Proveedor débil, como el resto del
  resumen: sin proveedor, `null`, nunca inventado.
- `DM_ASYNC_PIPELINES` registrado en `settings.tsv` (bool, default 1,
  profile, live) y en la lista de excepciones de `StubFix`, para
  poder apagarlo por juego desde el diagnóstico.

### Límites honestos de la Fase 2
- Nada compilado ni probado en teléfono aquí: compila Manus, prueba
  Edward (checklist §5; en `run-summary.json`, mirar `async_pipelines`:
  `pending` debe bajar a 0 tras la carga y `sync_queue_full` quedar en
  0 en una ráfaga).
- Primera partida sin prewarm: los targets jóvenes siguen compilando
  síncrono los primeros presents (es la exclusión con evidencia de la
  tabla); el tirón de la primera escena se reduce donde el target ya
  se redibuja, no se promete cero. Un perfil puede declarar
  `DM_VK_SYNC_PIPE_MS` aceptando su riesgo documentado.
- El pop-in breve sigue existiendo por diseño seguro: el draw aparece
  cuando la compilación aterriza. No se dibuja un pipeline sustituto
  (tabla de arriba).
- Compute sigue síncrono al despachar (tabla); su alivio es
  `compute_warm`, intacto.
- Apagar la capa en caliente no mata workers ya lanzados ni achica una
  cola ya crecida: deja de crecer y de contar; el próximo arranque
  parte del camino anterior exacto.

### Qué se construyó en Fase 3 (cazador de servicios)
- `porter/service_wishlist.py`: lee la evidencia que ya existe, sin
  pasos extra para Edward — el zip de «Compartir registro» (trae
  `game.txt`, `log.txt`, `log.prev.txt`, `run-summary.json` y
  `run-summary.prev.json`), carpetas de paquetes/registros o archivos
  sueltos. Cada par summary/registro con el mismo sufijo es una
  corrida; el summary manda en los conteos (`stubs_called` con
  llamadas, `imports_missing`, desenlace, frames) y el registro aporta
  los nombres que el summary truncó a 256 (`UNIMPL <nombre> (x0=…` y
  `stub called k/n: … (M calls)` de `hle.c`). Agrega por import y por
  servicio `nn::` (mismo parseo que `stub_service`), cuenta títulos
  distintos y peso en fallos (fracción de corridas donde llamó que
  terminaron en fallo o salida sin dibujar; `exited` con 0 frames no
  cuenta como éxito) y escribe `docs/SERVICE_WISHLIST.md` rankeado:
  primero lo que aparece en fallos, después alcance, después volumen
  de llamadas. Importado y nunca llamado va aparte, sin rankear.
  JSON parcial/corrupto no lo tumba ni se lee como cero stubs: se
  reporta, se rescata título/desenlace y la corrida queda «sin datos».
  La misma corrida compartida dos veces se cuenta una. `--json` deja
  la misma evidencia en máquina para las fases siguientes.
- Wishlist inicial honesto, corrido sobre la evidencia real de Edward
  (3 zips de «Compartir registro», 2026-12-12): **6 corridas, 2
  títulos, 0 stubs llamados y 0 imports sin implementación** —
  Silksong montado salió sin dibujar 2 veces y Wonder cayó 4 (383
  frames/37.15 fps y 3065 frames/25.87 fps en paquete; 0 frames
  montado, 2 veces). Ninguno de esos fallos vino de un servicio que
  el juego haya pedido, o la corrida murió antes de pedirlo.
- **Top-1: no implementado, a propósito.** Sin un solo stub llamado
  en evidencia real no hay candidato que implementar sin inventar.
  El único stub llamado que el repo documenta es
  `nnProfilerRecordHeartbeat` (comentario en `hle.c`: Ace Attorney
  Investigations Collection lo llama cada frame; el stub devuelve 0 y
  no hay evidencia de que bloquee a nadie, y no es un juego de
  Edward): queda como vigilado, no como trabajo. Plan cuando aparezca
  el primer candidato real: confirmar en el registro que el fallo
  viene tras el `UNIMPL`, implementar el HLE aditivo y reversible
  referenciando documentación pública del servicio, y marcarlo
  resuelto solo cuando una corrida real posterior del mismo juego ya
  no lo llame y pase de donde antes caía. La corrida que lo
  confirmaría es cualquier juego que hoy caiga o no arranque,
  compartiendo el registro tras la corrida.
- Conexión con lo que ya existe: ninguna pieza nueva en el teléfono.
  «Compartir registro» ya empaqueta exactamente lo que el cazador
  consume, y la tarjeta de diagnóstico ya muestra los stubs llamados
  de la última corrida; el cazador es la vista agregada de escritorio.
- Tests: `tests/test_service_wishlist.py` (9, fixtures sintéticos:
  ranking/peso en fallos/conteo por título, salida temprana, JSON
  corrupto, registro solo —incluida la regresión de la prosa
  «logs UNIMPL when…» que inventaba un stub «when»—, nombres tras
  truncado, zip + duplicados, cero stubs sin candidato, CLI).

### Límites honestos de la Fase 3
- El ranking de hoy está vacío porque la evidencia está vacía, no
  porque no falten servicios: hacen falta corridas de juegos que no
  arrancan o caen, compartidas con «Compartir registro» tras cada
  corrida. Con la primera que llame un stub, el documento se regenera
  y el candidato aparece solo.
- Aparecer en un fallo no prueba causa: el stub devuelve 0 y el juego
  puede caer por otra cosa (Wonder cayó con 0 stubs). El peso en
  fallos ordena qué mirar primero; la prueba es la corrida posterior
  a implementar.
- Listas truncadas a 256 en el summary: los conteos son cotas
  inferiores y el documento lo dice; el registro rescata nombres,
  no siempre conteos exactos.

### Qué se construyó en Fase 4 (Vulkan nativo experimental, aislado)

**Sondeo, con evidencia del código vivo.** Cómo se identifica hoy un
juego Vulkan-nativo: el survey cuenta los imports `vk[A-Z]*` de `main`
(menos `vkGetInstanceProcAddr` solo, que es el loader de SDL en un
juego que nunca lo usa) y exige que no importe `nvnBootstrapLoader`
(`dm/games/profile_guess.py:195`, `shader_sources`); GLES es
`eglCreateWindowSurface` + nombrar `glShaderSource`, y si no se prueba
ninguna API queda desconocida, no «nvn». Cómo se rechaza hoy, en dos
sitios del porter y con motivo: la capa universal en
`porter/phone_port.py` `universal_profile` («renders with Vulkan: the
universal host replays NVN and OpenGL ES only so far», con la ruta del
survey) y el camino clásico en `check_graphics` («renders with
vulkan …: the Android host replays NVN or OpenGL ES only so far»). Si
un paquete así llegara al host Android, los imports `vk*` caerían en
stubs sin implementar que devuelven 0 (`host/hle.c` `resolve_import`):
«éxito» sin handle, el peor desenlace. Títulos que lo piden, solo los
que el repo documenta (sin inventar): **Hades** (su renderer Forge) y
**ambos Galaxy** importan 99 o 100 funciones Vulkan
(`profile_guess.py:194`); Super Mario Galaxy además genera sus shaders
en tiempo de ejecución (sin SPIR-V en el RomFS, `vk_capture`) y crea
su swapchain con `preTransform` INHERIT asertando si la superficie no
lo lista. No hay fila de ninguno en `universal_compat.tsv` (cero
filas) ni excepción en `universal_exceptions.tsv`: ninguna corrida
real de Edward los ha pedido todavía. La capa que sí existe es de
Apple: `dm/gfx/vk/hle_vk.m` (1.552 líneas) traduce Vulkan→Metal con
dispositivo con forma de Tegra X1 (Vulkan 1.1, una familia de colas, 3
tipos de memoria), superficie `VK_NN_vi_surface`, SPIR-V traducido
fuera de línea y swapchain presentado por la ruta NVN. En Android ese
archivo no se compila (`build.py`: `gfx/*.c`, `gfx/nvn/*.c`,
`gfx/tex/*.c`, `host/*.c`, `android/*.c`): por eso el rechazo. El
modelo a espejar en Android es el de GLES (`dm/android/gl_android.c`):
las llamadas del juego van al driver del dispositivo, cada una en la
pila grande del hilo (`dm_bigstack_enter`), con envolturas solo donde
la superficie difiere.

**Lo construido.** `DM_VK_PASSTHROUGH` (bool, default 0, profile,
start) y tres piezas aisladas:
- `nxnative/dm/host/dm_vk_passthrough.h/.c`: la tabla pura —
  clasificación con la misma precedencia del survey, decisión
  (rechazar / probar / camino normal / solo sonda), traducción de
  extensiones de instancia (`VK_NN_vi_surface` →
  `VK_KHR_android_surface`, `VK_KHR_surface` asegurada, duplicados
  fuera, el resto tal como se pidió), adaptación del swapchain contra
  las capacidades de la superficie Android (extent fijo de la ventana
  manda, clamp al resto, INHERIT o transform no soportado →
  `currentTransform`, present mode no listado → FIFO, conteo de
  imágenes clamp, alpha no soportado → opaco, formato no ofrecido →
  rechazo con motivo), contadores atómicos y el motivo en español de
  cada desenlace. Sin driver, sin ventana, sin asignar memoria.
- `nxnative/dm/android/gfx_vk_passthrough.c` (solo `__ANDROID__`;
  entra por el glob `android/*.c` y queda fuera de la forma null por
  el prefijo `gfx_vk`): el enlace. `dm_vk_import()` es la única
  entrada, desde `resolve_import` junto al gancho GL: con el
  interruptor apagado devuelve NULL sin tocar nada (stubs y rechazo,
  como hoy); prendido, entrega envolturas para las nueve funciones
  donde la superficie difiere (`vkCreateInstance` con extensiones
  traducidas, capas descartadas con línea en el registro y
  `apiVersion` limitada a 1.1; enumeración de extensiones que dice
  `VK_NN_vi_surface` de vuelta; `vkCreateViSurfaceNN` →
  `vkCreateAndroidSurfaceKHR` sobre `dm_front_window()`;
  `vkCreateSwapchainKHR` adaptado por la tabla pura;
  `vkQueuePresentKHR` contado y con el tick del reloj guest;
  `vkCreatePipelineCache` sin los datos iniciales, que son la caché
  binaria de NVIDIA; `vkCreateDevice` y los dos `vkGet*ProcAddr`
  para que lo que el juego pida por nombre pase por las mismas
  envolturas) y el resto va directo a la función del loader tras un
  trampolín de pila grande, como en GLES. Un nombre que el loader no
  ofrece queda stub y se nombra en el registro, no se inventa. Nada
  llama a `vk_init`, al replay NVN ni a su present: la instancia, el
  dispositivo y el swapchain son del juego sobre el driver.
- El porter deja de rechazar solo cuando el jugador prendió el
  interruptor en ese juego: línea de excepción
  `env DM_VK_PASSTHROUGH=1` en la capa universal (gasta una de las 3
  líneas; las excepciones ahora cargan antes del rechazo, sin cambiar
  ningún otro orden) o fila `env` del perfil en el camino clásico.
  Sin la línea, el rechazo es el de antes, palabra por palabra. La
  etapa de shaders se salta como en GLES: el SPIR-V del juego va al
  driver tal cual, sin bundle que traducir. El interruptor también
  entra en la lista de excepciones de `StubFix`, para prenderlo desde
  el diagnóstico.
- Tests: `tests/test_dm_vk_passthrough.py` (tabla pura en C x86_64
  gcc+ASan/UBSan — clasificación incluidos los casos Balatro/Absolum,
  decisión, extensiones, swapchain y sus rechazos, contadores bajo
  contención —, fila del registro con default apagado y lector del
  interruptor del porter con «la última línea gana»).

### Límites honestos de la Fase 4
- Nada compilado ni probado en teléfono aquí: compila Manus, prueba
  Edward. La capa Android se revisó por sintaxis contra cabeceras
  sintéticas, no contra el NDK: eso no prueba que enlace ni que un
  juego arranque. La primera corrida que lo probaría es un juego
  Vulkan-nativo suyo con la línea de excepción puesta, compartiendo
  el registro: las líneas `[vkpt]` dicen hasta dónde llegó
  (instancia, dispositivo, superficie, swapchain, presents).
- Driver del sistema solamente. La selección Turnip/`DM_VK_DRIVER`
  vive dentro de `vk_init` (`gfx_vk_core.c`), que además crea la
  instancia y el dispositivo del backend NVN: reutilizarla rompería
  el aislamiento. Extraer la selección del loader a un módulo
  compartido es el paso que falta para Turnip, y es de la fase que
  tenga una corrida real que lo pida.
- Sin overlay, menú de pausa ni pacing: viven en la ruta de present
  NVN, que esta sonda no toca a propósito. El juego presenta directo
  a la ventana; salir es salir de la app.
- El dispositivo físico es el real del teléfono, no el Tegra X1 que
  presenta `hle_vk.m`: límites, tipos de memoria y features de
  formato son los del Adreno/Mali, y un juego que asuma los de Switch
  puede fallar con el `VkResult` del driver, registrado en español.
  Presentar un dispositivo con forma de Switch sobre Vulkan real es
  trabajo de otra fase, con evidencia de qué asume cada título.
- Los imports `vk*` se enlazan contra el loader con
  `vkGetInstanceProcAddr(NULL, nombre)`: garantizado para las
  funciones globales; para las de instancia/dispositivo el loader de
  Android entrega trampolines genéricos en la práctica, pero no es
  garantía de la especificación. Si un título pide una extensión que
  el loader no exporta así, queda stub nombrado en el registro: esa
  línea es la evidencia para enlazarla por `vkGetDeviceProcAddr`.
- Modo Montaje no lleva veredicto Vulkan en su sello de módulos
  (`check_graphics` solo distingue GL/NVN ahí): la sonda es para
  paquete clásico y capa universal. Un juego Vulkan montado sigue
  rechazado por el camino de montaje hasta que el sello aprenda el
  tercer veredicto.
- Super Mario Galaxy genera sus shaders en tiempo de ejecución: su
  SPIR-V iría directo al driver, sin la captura/traducción de la capa
  de Apple. Si el driver lo rechaza, el registro lo dice; no se
  promete que compile.

### Fase 5: cierre honesto de la misión (consolidación)

Las fases 1–4 se consolidaron en una sola entrega lista para una sola
subida a la rama `kyvren` (31 archivos; `arm` intacta). Los archivos
repetidos entre fases quedaron en su versión más nueva, que ya era
acumulativa: `docs/MOTOR_ADAPTATIVO.md` (Fase 4), `nxnative/dm/settings.tsv`
y `nxnative/dm/host/Makefile` (con `dm_drs.c`, `dm_async_pipe.c` y
`dm_vk_passthrough.c` en `SRC`) y `StubFix.kt` (con `DM_DRS*`,
`DM_ASYNC_PIPELINES` y `DM_VK_PASSTHROUGH` en la lista de excepciones).
Único toque de la consolidación: en `StubFix.kt`, `DM_DRS_MIN` y
`DM_DRS_MAX` decían tipo `str` y en `settings.tsv` son `float`; ahora
dicen `float` y se validan como número decimal, igual que el porter.
Ningún archivo de ninguna fase se perdió y no se tocó
`universal_compat.tsv`: sigue con cero filas, porque ninguna corrida
real nueva lo respalda todavía.

**Estado final por fase** (código y tests de escritorio; nada de esto
está compilado ni probado en teléfono aquí):

| Fase | Estado | Default | Qué falta para darla por buena |
|---|---|---|---|
| 0 Inventario | Subida (`d912429b`) | — | — |
| 1 DRS + FSR1 | Construida: gobernador `dm_drs`, actuadores existentes, FSR1 en present con fallback SGSR→bilineal, botón «Se ve mal» | `DM_DRS=auto` (arranque 1.0, piso 0.85, reversión automática si el p95 empeora >15% en 2 ventanas) | Corrida en un juego pesado **con actuador seguro**: líneas `[nvn] DRS` en el registro y fps anotados. Sin actuador (p. ej. Wonder) la escala queda 1.0 documentada |
| 2 Shaders asíncronos | Construida: capa `dm_async_pipe` sobre `DM_VK_ASYNC_PIPE`, cola 256→8192 en ráfaga, tercer worker en 8+ núcleos, contadores `async_pipelines` en `run-summary.json` | `DM_ASYNC_PIPELINES=1` | Primera partida de una escena nueva compartiendo el registro: `pending` baja a 0 tras la carga, `sync_queue_full` en 0, p95 anotado |
| 3 Cazador de servicios | Construida: `porter/service_wishlist.py` + `docs/SERVICE_WISHLIST.md` desde la evidencia real (6 corridas, 0 stubs llamados, ranking vacío honesto) | Sin interruptor: herramienta de escritorio | Una corrida que caiga llamando un stub, compartida con «Compartir registro». El top-1 **no** se implementó a propósito: sin evidencia sería inventar |
| 4 Vulkan nativo experimental | Construida y aislada: `dm_vk_passthrough` + `gfx_vk_passthrough.c`, rechazo actual intacto sin el interruptor | `DM_VK_PASSTHROUGH=0` (apagado con evidencia: camino nuevo entero, driver del sistema sin Turnip, sin overlay ni pausa) | Solo si Edward quiere probarla: un juego Vulkan-nativo suyo (los documentados son Hades y Super Mario Galaxy) con la línea de excepción, y el registro con líneas `[vkpt]` |
| 5 Cierre | Esta sección: consolidación, defaults §7 coherentes, regresión y guion de teléfono | — | La subida única, la compilación de Manus y la prueba en el Nova 10 (hecho después: subido en `a10808cf`, compilado y probado en el Nova 10 el 2026-12-12; nota de auditoría en head `29f27656`) |

**Límites que quedan** (resumen; el detalle está en cada fase):
- Aquí no se compila APK, Kotlin ni C con NDK: compila Manus desde el
  head que quede tras la subida, sin toques locales, y prueba Edward.
  Los tests Python de las cuatro fases se re-corrieron sobre la
  entrega consolidada (C puro x86_64 con gcc+ASan/UBSan y fixtures
  sintéticos); el test JVM `DrsPolicyTest.kt` está escrito y no corre
  aquí (sin JDK). Eso no prueba que enlace en Android ni que un juego
  arranque: lo prueba la corrida en el Nova 10.
- DRS solo actúa donde hay actuador seguro o declaración explícita por
  juego; en el resto la escala es 1.0 y el log dice por qué. FSR1 solo
  actúa si la imagen reducida crece al presentarse.
- La primera partida sigue compilando síncrono los pipelines de
  targets jóvenes/discard/transform-feedback/lineales y todo compute:
  es la exclusión con evidencia de la tabla, no un olvido. El pop-in
  breve sigue existiendo por diseño seguro.
- El wishlist sigue vacío porque la evidencia está vacía (0 stubs en
  6 corridas), no porque no falten servicios.
- La sonda Vulkan es eso, una sonda: driver del sistema, sin overlay
  ni menú de pausa, dispositivo real en vez del Tegra X1 de la capa de
  Apple, y Modo Montaje todavía sin tercer veredicto. Apagada, el
  rechazo es el de antes.
- Interfaces que quedan listas para lo que siga: `dm_drs`,
  `dm_async_pipe` (con `async_pipelines` en el resumen), el cazador
  (`collect`/`aggregate`/`render_markdown`/`to_json`), `dm_vk_passthrough`
  (contadores listos para un campo `vk_passthrough` en el resumen
  cuando una corrida real lo pida) y `DrsPolicy` en el dominio. Cada
  fase futura se verifica contra el inventario de §1 antes de tocar
  código.

### Guion de teléfono (Nova 10, tras instalar la compilación nueva)

Regla para todos los pasos: **nunca** compartir la clave del asistente
ni pegarla en ningún registro o mensaje. Si un paso falla, lo que se
envía es el zip de «Compartir registro» de ese juego (trae registro,
resumen y la corrida anterior), diciendo qué paso era y qué se vio en
pantalla. No rearrancar el mismo juego antes de compartir: la corrida
que importa pasa a ser «la anterior» y se puede perder al siguiente
arranque.

1. **DRS auto en un juego pesado con actuador.**
   - Qué tocar: abrir un juego pesado que ya corra y cuyo registro
     **no** diga `no safe actuator` (si lo dice, ese juego no sirve
     para este paso: la escala queda 1.0 a propósito; probar con
     otro). Jugar unos minutos en una zona exigente, sin tocar
     ajustes.
   - Qué debe verse: el juego corre como antes o más fluido; si la
     escala baja, la imagen puede verse un poco más suave, nunca
     negra ni rota. En el registro, líneas `[nvn] DRS …: scale
     1.00 -> 0.95 …` (o el paso que toque) con GPU p90, frame p95 y
     objetivo; si empeora, la línea de reversión y vuelta a 1.0.
   - Qué anotar: juego, zona, fps que se ven en pantalla antes y
     después de que baje la escala, y si se notó en la imagen.
   - Si falla: salir, tocar «Compartir registro» en el diagnóstico de
     ese juego y enviar el zip con lo anotado. No borrar el juego.
2. **«Se ve mal» vuelve a 1.0.**
   - Qué tocar: en el diagnóstico del juego del paso 1, tocar «Se ve
     mal». Debe decir «Resolución adaptativa apagada en este juego:
     al volver a jugar va a escala 1.0, como antes». Volver a jugar
     la misma zona.
   - Qué debe verse: escala 1.0 (línea `[nvn] DRS off: scale back to
     1.0` en el registro) y la imagen como antes de la misión.
   - Qué anotar: si el mensaje apareció y si la imagen volvió a ser
     la de antes. (Para reactivar el auto en ese juego hay que sacar
     la línea `DM_DRS=off` de sus excepciones; no hace falta ahora.)
   - Si falla: «Compartir registro» y enviar el zip diciendo qué
     mensaje salió (o que no salió ninguno).
3. **Primera partida con shaders asíncronos.**
   - Qué tocar: un juego o zona que no se haya jugado con esta
     compilación (escena nueva, sin prewarm de esa zona). Jugar la
     carga y los primeros minutos.
   - Qué debe verse: la escena carga sin tirones largos de
     compilación en el hilo principal; puede haber pop-in breve de
     algún objeto que aparece cuando su pipeline aterriza (es el
     comportamiento seguro, ahora contado). Nunca pantalla negra.
   - Qué anotar **antes de rearrancar**: fps en pantalla y cómo se
     sintió la carga; al salir, tocar «Compartir registro» enseguida
     y enviar el zip: en `run-summary.json` van `frametime_p95_ms` y
     `async_pipelines` (`pending` debe terminar en 0,
     `sync_queue_full` en 0, `draws_left_out` es el pop-in contado).
   - Si falla (tirón fuerte, negro, cierre): no rearrancar; compartir
     el registro y decir en qué momento pasó.
4. **Juego que caiga → evidencia para el cazador.**
   - Qué tocar: cualquier juego que hoy no arranque o caiga. Abrirlo
     una vez, dejar que falle como siempre.
   - Qué debe verse: el fallo de siempre, con su mensaje claro; nunca
     pantalla negra sin explicación.
   - Qué anotar: juego, hasta dónde llegó (no abre / título / jugando)
     y el mensaje en pantalla si hubo.
   - Qué enviar: «Compartir registro» tras esa corrida, sin rearrancar
     antes. Con eso el cazador regenera `docs/SERVICE_WISHLIST.md` y,
     si la corrida llamó un stub, el candidato aparece solo. Sin esa
     corrida no se implementa ningún servicio a ciegas.
5. **Regresión: Silksong y Wonder igual que antes.**
   - Qué tocar: Silksong y Wonder, cada uno como se juega siempre
     (misma ruta: paquete/montaje según el caso), unos minutos:
     arranque, título, jugar, pausa/menú y guardado si aplica.
   - Qué debe verse: exactamente lo de antes de la misión. Wonder
     debe llegar al título como en la corrida conocida; su registro
     puede decir `[nvn] DRS auto: no safe actuator … scale stays
     1.0`, que es lo esperado. Silksong igual que su última corrida
     buena, sin pasos nuevos.
   - Qué anotar: hasta dónde llegó cada uno y cualquier diferencia
     con lo de antes, aunque parezca menor.
   - Si algo cambió: no seguir probando encima; «Compartir registro»
     de ese juego y enviar el zip diciendo qué cambió. Eso es una
     regresión y se corrige antes que cualquier otra cosa.
6. **Opcional: sonda Vulkan-nativa** (solo si Edward quiere; apagada
   por defecto y no hace falta para dar la misión por buena).
   - Qué tocar: en el diagnóstico de un juego Vulkan-nativo (p. ej.
     Hades o Super Mario Galaxy si los tiene), «Escribir mi
     excepción» → tipo `env` → valor `DM_VK_PASSTHROUGH=1` → motivo
     claro (p. ej. «probar la sonda Vulkan de la Fase 4») → «Usar esta
     línea» → «Probar arreglo». Gasta una de las 3 líneas de
     excepción de ese juego. Después abrir el juego: el porter ya no
     lo rechaza y dice que es una sonda, no soporte.
   - Qué debe verse: lo que el driver del teléfono dé: puede abrir,
     puede fallar con un motivo en español en el registro. Sin
     overlay ni menú de pausa: salir es salir de la app. En el
     registro, líneas `[vkpt]` que dicen hasta dónde llegó
     (instancia, dispositivo, superficie, swapchain, presents).
   - Qué anotar: juego, hasta dónde llegó y el último mensaje en
     pantalla.
   - Si falla: «Compartir registro» y enviar el zip con las líneas
     `[vkpt]`. Para volver atrás, sacar la línea de excepción: el
     rechazo vuelve a ser el de antes. No insistir rearrancando.
