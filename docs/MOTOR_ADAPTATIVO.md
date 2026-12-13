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
   actuadores. Con `DM_DRS=off` (default) el camino es el de hoy.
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
  `profile` (por juego), default seguro = comportamiento actual,
  reversible en caliente cuando el actuador lo permite (`live`).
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
Deben seguir igual con todo apagado (default): Silksong, Wonder y los
que ya corren, en ruta clásica, universal y montaje. Regresión aquí =
tests Python sin fallos nuevos + opt-in por juego + checklist de Edward
en el Nova 10 (arranque, título, jugar unos minutos, pausa/menú,
guardado). Ninguna fase se da por buena en teléfono sin su corrida.

## 6. Fases
1. **DRS + FSR1** (esta entrega): gobernador `DM_DRS` sobre los
   actuadores existentes, upscale FSR1 en present, reversión
   automática y botón «Se ve mal».
2–5. Quedan las interfaces listas en `dm_drs` (config, gobernador,
   elegibilidad, reversión) y en el dominio Kotlin; cada fase futura
   se verifica contra este inventario antes de tocar código.
