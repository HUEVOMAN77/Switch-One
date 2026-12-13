# Modo Montaje (KYVREN): diseño y verificación

Misión: jugar leyendo desde el archivo original (NSP/XCI/NSZ/XCZ) sin extraer
todo el RomFS a disco. Hoy la ruta universal arma un paquete extrayendo y
descomprimiendo el juego entero: el ejemplo que ya documenta
`porter/romfs_pack.py` es 21 GB de dumps → 30,6 GB de RomFS fusionado. La
meta es que en disco quede solo caché (shaders traducidos, capturas, guardados)
y el juego se lea del original. Este documento es el Paso A: qué hay de verdad
en el código de la rama `kyvren`, qué se reutiliza, qué es nuevo y cómo quedan
las fases 2-7. La Fase 1 (alivio inmediato) va en el commit siguiente.

## Verificación contra el código vivo (rama kyvren, fe7c04dd)

### Lo que ya existe y se reutiliza

- **Parseo de contenedores en Python** (`porter/dumps.py`): PFS0 (NSP/NSZ) y
  HFS0 (XCI/XCZ, partición segura vía la cabecera de tarjeta), tabla de
  secciones de cada NCZ con su clave y contador AES-CTR, re-cifrado AES-128-CTR
  (tipos 3 y 4/BKTR), y verificación SHA-256 de cada NCA contra su nombre.
  Ojo al alcance: esto sirve para convertir NSZ/XCZ → NSP temporal que lee
  `nx_extract` (LibHac). **No** es un lector de NCA completo: no descifra la
  cabecera NCA con `prod.keys`, no lee la tabla de secciones de un NCA normal
  (solo la del NCZ, que trae las claves en claro), ni interpreta el RomFS
  (cabecera, árbol de directorios, tabla de archivos) ni el ExeFS/NSO.
- **RomFS comprimido por bloques** (`porter/romfs_pack.py` +
  `nxnative/dm/host/hle_fs.c`, `zf_*`): cada archivo que comprime se guarda con
  cabecera `NXZR`, tabla de offsets y bloques de 256 KiB (zstd o crudos). El
  host lo lee con `DM_ROMFS_ZSTD=1` en `env.txt`: `zon()` lo activa,
  `zf_open/zf_read/zf_block` hacen lecturas aleatorias por bloque y los
  decodificadores salen de un pool (`zdec_get`), no de cada hilo. Es el camino
  de lectura por bloques que el Modo Montaje debe reutilizar: un archivo del
  RomFS montado es, para `hle_fs.c`, otro proveedor de bloques detrás de la
  misma interfaz de lectura aleatoria.
- **Ruta universal** (`porter/universal.py`, `porter/phone_port.py`,
  `porter/host.py`): el survey deduce constantes y viajan en `game.cfg`
  (lo aplica `nxnative/dm/host/dm_game_cfg.c` antes de cargar módulos); hay un
  único host universal (`libdmhost.so`, `build.py --universal`). El paquete se
  arma en `PhonePort.data()` con `porter/datapack.py`: `env.txt` (switches
  `DM_*` validados contra `nxnative/dm/settings.tsv`), `game.cfg`, shaders,
  icono y tema. **En modo app el paquete NO contiene el RomFS**: apunta con
  `DM_ROMFS=<carpeta>` a la carpeta de construcción (`romfs_at` en el
  manifiesto), donde quedó la extracción (o su versión zstd en
  `<build>/android/romfs_zstd/<versión>/`). Por eso borrar el NSP original tras
  preparar es seguro hoy, aunque la frase «el paquete contiene todo» es una
  simplificación: lo contiene el conjunto paquete + carpeta de construcción.
- **Shaders sin tabla de perfil**: se descubren en los archivos del juego y se
  traducen al preparar (`porter/universal.py`, Fase 3 de la capa universal);
  el que falta se captura en su primer uso (`captured_shaders/` en el paquete)
  y `merge_captures()` lo mete en el siguiente paquete. Hay caché compartida
  de capturas y de bundles junto a las carpetas de construcción
  (`universal-shader-cache/`). Esto ya es «solo caché en disco» para gráficos.
- **Escaneo de carpeta** (`domain/GameFolderScanner.kt`): agrupa por title ID
  con la base primero (versión `[vN]` del nombre; sin etiqueta, versión 0).
  Solo lee nombres: no abre dumps ni necesita `prod.keys`. Para la Fase 2
  (biblioteca sin preparar) alcanza como lista, pero la identidad real
  (nombre, icono, versión) exige leer NACP/control sin extraer: eso es nuevo.
- **Registro de switches**: todo `DM_*` nuevo debe entrar en
  `nxnative/dm/settings.tsv` (lo fuerzan `tests/test_settings.py` y la
  validación de `env.txt` en `datapack.build`). Cualquier switch del montaje
  (p. ej. `DM_MOUNT`, caché de bloques) nace registrado o no compila el paquete.
- **Arquitectura**: `domain/` es Kotlin puro sin Android/Compose (las pruebas
  corren en JVM); `checkArchitectureBoundaries` en `android/kyvren/build.gradle.kts`
  solo vigila que `appstate/PlayerState.kt` y `data/Player.kt` sean quienes
  preguntan si el proceso `:play` vive. El juego corre en el proceso `:play`
  (manifiesto) con `targetSdk = 28` deliberado (W^X). Las cadenas de KYVREN
  van en español en el código (`feature/kyvren/KyvrenRoot.kt` lo documenta:
  así no se mueven los conteos guardados de `strings.xml` compartidos; el
  `res/` de `:kyvren` solo lleva `app_name`).

### Lo que el prompt suponía y no es así

1. «El host lee zstd por bloques» — cierto, pero solo archivos `NXZR` sueltos
   dentro de un árbol de carpetas real. No hay lector de contenedores en C:
   `hle_fs.c` monta carpetas (`DM_ROMFS` apunta a una carpeta) y lee archivos
   con `open/pread`. El montaje necesita un proveedor nuevo detrás de esa
   interfaz, no un ajuste.
2. «`romfs zstd` se decide en un sitio» — se decide por perfil
   (`android.tsv romfs zstd` → `AndroidProfile.romfs_zstd`, default `raw`) y
   la ruta universal fabricaba un perfil sintético sin esa fila: por eso KYVREN
   nunca comprimía. La Fase 1 lo cambia a default en la ruta universal.
3. «El paquete contiene todo el juego» — en modo app, no: ver arriba. El aviso
   de la Fase 1 lo dice en lenguaje de jugador (borrar el original es seguro),
   pero el tamaño honesto es paquete + carpeta RomFS referenciada.
4. «Cargar el NSO en runtime» — hoy no hay binder en runtime: el enlace es de
   preparación (rewrite/split sobre los módulos extraídos; el host universal
   carga módulos ya preparados desde el paquete/carpeta). Montar de verdad
   exige leer ExeFS del NCA, descomprimir NSO (LZ4 por segmentos), aplicar las
   reescrituras que hoy hace el porter y enlazar imports contra el host en el
   arranque. Es la fase más grande y la de más riesgo; no es un detalle.
5. La desencriptación NCA con `prod.keys` hoy la hace `nx_extract` (LibHac,
   .NET) al preparar. En el host C no hay AES ni lectura de `prod.keys`:
   el montaje necesita AES-CTR/XTS propio (o reutilizar una implementación
   vendorizada) y el parseo de cabecera NCA, key area y secciones
   (RomFS/ExeFS, con BKTR para updates). Nada de eso existe en `nxnative/dm`.

## El corazón técnico: leer desde el NSP

Cadena de lectura propuesta, reutilizando el camino por bloques existente:

```
NSP (PFS0) → NCA (cabecera + key area con prod.keys) → secciones
  → RomFS (árbol + tabla de archivos) → archivo del juego
  → bloques: descifrar AES-CTR/XTS (+ BKTR si es update) → hle_fs.c
```

- `nxnative/dm/mount/` (nuevo, C): lector de acceso aleatorio con la misma
  forma que `zf_*`: abrir = parsear PFS0/HFS0 y localizar los NCA por title ID;
  cada archivo del RomFS se expone como (offset, tamaño) dentro de su sección;
  leer = pread del bloque, descifrar, entregar. La caché de bloques LRU
  (switch registrado, p. ej. `DM_MOUNT_BLOCK_CACHE_MB`) evita re-descifrar.
  Para NSZ/XCZ el bloque además se descomprime zstd: ahí el pool de
  decodificadores de `hle_fs.c` se reutiliza tal cual.
- `hle_fs.c` gana un proveedor: si el montaje está activo, el mount de solo
  lectura del RomFS resuelve nombres contra el índice del RomFS montado en vez
  de contra una carpeta; el resto (guardados, DLC, mods) sigue en carpetas.
  La interfaz que el juego ve no cambia.
- Updates/DLC como overlay: base + update se resuelven por la tabla BKTR y el
  árbol fusionado en memoria (índice), sin fusionar a disco. El índice es
  pequeño frente al juego; se puede cachear en disco con huella del archivo.
- Qué NO se reutiliza: `porter/dumps.py` es Python de preparación; su lógica
  (PFS0/HFS0, secciones NCZ, SHA-256) es la referencia para el lector C y para
  los tests con datos sintéticos, pero no corre en el teléfono al jugar.

## El NSO en runtime (la parte dura)

Hoy: el porter extrae ExeFS, reescribe/enlaza los módulos contra el host y el
paquete lleva el resultado; el host universal solo aplica `game.cfg` y carga.
En montaje haría falta, en el arranque y en C: leer `main`/`sdk` del ExeFS
montado, descomprimir segmentos NSO, aplicar las mismas reescrituras que el
rewrite hace hoy (o demostrar que el host tolera el módulo sin reescribir,
como sugiere la ruta universal), resolver imports `nn::*` contra el host y
mapear con los permisos que espera (targetSdk 28 lo permite). Si alguna
reescritura resulta imprescindible y no portable a runtime, el fallback
honesto es: RomFS montado + ExeFS preparado en caché (los módulos son una
fracción pequeña del juego). Eso ya elimina casi todo el espacio extra.

## Plan adaptado, fases 2-7

2. **Biblioteca sin preparar**: escanear carpeta (ya existe) + metadatos sin
   extracción (NACP/icono desde el NCA en Python al escanear, con caché).
   Riesgo bajo. Sin esto, «jugar sin preparar» no tiene portada ni nombre.
3. **Lector de contenedores en C** (`dm/mount/`): PFS0/HFS0, cabecera NCA,
   AES-CTR/XTS, secciones, índice RomFS; tests con contenedores sintéticos
   (sin claves ni juegos reales en el repo: claves de prueba generadas).
   Riesgo medio: es código nuevo pero acotado y testeable fuera del teléfono.
4. **RomFS montado en `hle_fs.c`**: proveedor detrás de la interfaz actual,
   caché de bloques registrada en `settings.tsv`, fallback al paquete clásico
   si el montaje falla. Riesgo medio.
5. **ExeFS/NSO en runtime** o fallback «módulos en caché»: la fase grande.
   Primero medir qué reescrituras son imprescindibles con un juego real.
6. **Update/DLC overlay** (BKTR + índice fusionado) y shaders solo-caché
   (la captura y la caché compartida ya existen; falta que la traducción
   inicial lea del montaje en vez de la extracción).
7. **Producto**: UI en KYVREN (jugar directo, aviso de espacio, fallback
   visible), compatibilidad honesta por modo en `universal_compat.tsv`, y
   solo entonces release, tras un juego real montado en el teléfono.

Ninguna fase es imposible con lo verificado; la 5 es la única que puede
obligar al fallback parcial. El orden importa: sin la 3 no hay 4, y la 2 es
independiente y barata.

## Fase 1 (este paso)

- `romfs zstd` es el default de la ruta universal (antes: nunca, porque el
  perfil sintético no traía la fila). Un OFF explícito (`--no-romfs-zstd`)
  se respeta; los perfiles reales conservan su fila `romfs` como hasta ahora.
- Al terminar una preparación, KYVREN avisa: «El paquete ya contiene todo el
  juego; podés borrar o mover el archivo original», con el tamaño del
  original y el del paquete (paquete + RomFS referenciado). Cadena en español
  en el código, como el resto de KYVREN, sin tocar `strings.xml`.

## Fase 2 (biblioteca desde carpeta, sin preparar nada)

- En KYVREN: «Elegir carpeta de juegos» (Inicio, Juegos y Configuración;
  selector propio en modo DIR sobre el permiso de almacenamiento que la app
  ya usa, sin SAF) escanea con `GameFolderScanner` (nombres, hasta dos
  niveles) y pide la identidad real al porter del entorno:
  `python -m porter.mount_meta` directo al módulo, sin cargar `phone_cli`
  entero, para que escanear tarde segundos. También existe como subcomando
  `porter.phone_cli mount-meta`.
- El camino de metadatos elegido es un lector nuevo en el porter Python
  (`porter/mount_meta.py`), no `nx_extract`: verificado en su `Program.cs`,
  LibHac no tiene modo «solo metadatos» (extrae ExeFS/RomFS enteros o el
  manifiesto del RomFS). El lector parsea PFS0/HFS0 (`porter/dumps.py`),
  descifra la cabecera NCA (AES-XTS con `header_key`, la misma cuenta que
  `meta_title` ya hacía), y del NCA de control lee solo su sección RomFS
  por rangos (AES-CTR: clave del key area slot 2 o title key del ticket
  común vía `titlekek_*`, contador Generation/SecureValue del FsHeader,
  IVFC para ubicar el RomFS) para sacar `control.nacp` (nombre con
  preferencia de español, versión) y el icono JPEG. Nunca escribe dentro
  del dump y no toca el NCA de programa. Un NCZ de control se expande solo
  él (unos MB, con tope) reusando `dumps._ncz`; su clave/contador van en
  claro en la tabla NCZ.
- Agrupación pura en `domain/MountLibrary.kt`: base primero, update/DLC
  adjuntos (también los de un archivo fusionado), versión mostrada la del
  update. Las entradas aparecen en la biblioteca como «Listo para montar»,
  sin paquete en disco; un juego ya preparado no se duplica. Tocar Jugar
  dice honestamente que jugar directo desde el original viene en camino y
  ofrece preparar el paquete universal como fallback. Si el archivo se
  mueve o se borra, la entrada lo marca y ofrece «Reubicar archivo»
  (re-identifica ese archivo solo).
- Estado persistente en el store propio de KYVREN (`KyvrenStore`, prefs
  `kyvren`): carpeta elegida + archivos identificados del último escaneo,
  para no re-escanear todo al abrir. Las miniaturas quedan en el sandbox
  (`kyvren-montaje-iconos/<title ID>.jpg`, unos KB por juego): ese es todo
  el costo en disco de la fase.
- Sin identificar no es un error del escaneo: sin `prod.keys`, sin
  `header_key`, falta una clave derivada (se nombra la entrada, nunca el
  valor), ticket personalizado, sin ticket, sección BKTR/dispersa/
  comprimida, cifrado no CTR, archivo vacío/corrupto o entorno no listo /
  viejo sin `mount_meta` — la entrada aparece igual con nombre de archivo
  y motivo en español. Update/DLC sin base también se dicen como tales.
- Límites honestos: el escaneo con identidad real necesita el entorno
  preparado y actualizado (el `porter/` del entorno tiene que traer
  `mount_meta.py`; con uno viejo se cae a nombres de archivo con motivo).
  La generación de claves se resuelve probando el sufijo de master key
  (generación−1) y validando contra el RomFS antes de aceptar. Kotlin no
  se compiló en el entorno de trabajo (sin JDK): queda para Manus/CI y la
  prueba en el teléfono. La fase siguiente es el lector C de montaje
  (`nxnative/dm/mount/`): esta fase le deja la biblioteca, la identidad y
  el formato de motivos; el lector C reusa la misma cadena
  PFS0/HFS0 → cabecera NCA → secciones → RomFS que `mount_meta.py` ya
  recorre en Python para el control.

## Fase 3 (lector de contenedores en C, `nxnative/dm/mount/`)

- `dm_mount.c`/`dm_mount.h`: lector de acceso aleatorio de solo lectura sobre
  el dump original (NSP/XCI/NSZ/XCZ). Cadena completa: PFS0/HFS0 (partición
  segura del cartucho) → cabecera NCA (AES-XTS con el `header_key` de las
  `prod.keys` del jugador, tweak de Nintendo como en `mount_meta.py`) →
  secciones del NCA de programa base (AES-CTR; clave del key area slot 2 o
  title key de ticket común, con los dos sufijos de generación candidatos y
  validación por hash/magia) → RomFS (IVFC, tablas de directorios/archivos en
  RAM, recorrido por cadenas como el filesystem real) y ExeFS (PFS0, lista de
  módulos) como directorios virtuales. API: abrir desde ruta(s) de dump +
  `prod.keys`, stat/listar, leer rangos arbitrarios de un archivo RomFS o de
  un módulo ExeFS; cada read descifra solo los bloques que cubre.
- AES-128 y SHA-256 propios y compactos en el mismo archivo (el árbol no
  tenía ninguno en C; sin dependencias nuevas): AES encrypt con T-tables
  (camino caliente CTR), decrypt byte a byte (cabecera/key area/tickets).
  Vectores FIPS en `dm_mount_selftest`. Las claves viven solo en memoria del
  proceso, se borran al cerrar y jamás se loguean: un error nombra la entrada
  de `prod.keys` que falta, nunca un valor.
- Caché LRU de bloques en RAM (bloques de 256 KiB descifrados; bloques NCZ
  descomprimidos), tamaño `DM_MOUNT_BLOCK_CACHE_MB` (default 32), registrada
  en `settings.tsv` junto a `DM_MOUNT_KEYS` (ruta de `prod.keys`) y
  `DM_ROMFS_MOUNT` (ruta del dump; scope porter, se leen al arrancar).
  Thread-safe con un mutex: los fills se serializan, los hits son lookup +
  copia; paralelizar fills queda para si un perfil lo pide.
- Integridad al abrir, sin leer el archivo entero: SHA-256 de cada FsHeader
  contra la tabla de la cabecera NCA, y hash maestro IVFC / jerárquico
  SHA-256 contra su primer nivel (eso además prueba la clave candidata). El
  árbol RomFS entero se recorre una vez validando cadenas, nombres y rangos.
- Layout IVFC real (corrección tras Wonder en el Nova 10, «IVFC with 7
  levels»): `num_levels` cuenta el hash maestro como nivel 0, así que un
  RomFS real reporta 7 y trae 6 cabeceras de nivel en `hash_data+0x10`
  (0x18 cada una), 0x20 bytes de sal/reservado en `+0xA0` y el hash maestro
  en `+0xC0`, sobre el primer bloque del primer nivel de hashes (con ceros
  si el nivel es más corto), como lo disponen hactool/LibHac. El lector y
  el builder sintético compartían una forma inventada (niveles = cantidad
  de cabeceras, hash maestro en `+0xA0` sobre el nivel entero) y todo
  RomFS real quedaba rechazado antes de verificar su hash. Ahora 6 y 7 niveles abren
  en base y en la capa BKTR (el IVFC se valida en espacio
  virtual), 8 o más se rechaza por nombre, y un primer nivel dañado sigue
  cayendo por el hash maestro. Fixtures de 6/7 niveles, base y BKTR, con
  hash dañado rechazado, en `tests/test_mount.py`.
- NSZ/XCZ: el NCZ en modo bloques (NCZBLOCK, lo que nsz escribe hoy) se lee
  por bloques con el zstd vendorizado que el host ya linkea; el plaintext
  descomprimido es lo que se sirve, y la cabeza cifrada de 0x4000 se descifra
  con la clave/contador en claro de la tabla NCZ. Un NCZ en modo stream (sin
  tabla de bloques) no tiene acceso aleatorio: se rechaza con motivo claro.
- Límites honestos: una sección BKTR (AesCtrEx) de un NCA plano —el RomFS de
  programa de un update— no se lee todavía (es el overlay base+update de la
  Fase 6); el mismo contenido dentro de un NCZ sí, porque nsz lo guarda como
  partes CTR. Secciones dispersas/comprimidas y XTS (AesCtrOld) se rechazan
  con motivo. Solo se sirve el NCA de programa base; update/DLC/control que
  vengan en los dumps dados se catalogan y cuentan en el registro, no se
  fusionan. El offset del ExeFS tras sus capas de hash (última capa + su
  tamaño) sigue la convención de LibHac/hactool pero aún no se verificó
  contra un dump real: eso lo prueba la Fase 4 en el teléfono.
- Integración: `build.py` compila `mount/*.c` como fuente genérica (sin
  macros de perfil; la partición pasa a 88 fuentes / 71 genéricas) y
  `hle_fs.c` gana el gancho mínimo: con `DM_ROMFS_MOUNT` puesto, al primer
  mount de `rom` abre el dump, lo indexa y lo loguea (o loguea el motivo);
  `rom` se sigue sirviendo desde la carpeta extraída, sin cambio visible
  para el juego. La Fase 4 convierte ese montaje en el proveedor de `rom`
  detrás de la misma interfaz (open/stat/list/read contra el índice montado,
  carpeta como fallback) y verifica en el Nova 10 con un juego real.
- Tests: `tests/test_mount.py` construye dumps sintéticos en Python (claves
  de prueba; implementación independiente de los mismos formatos) —NSP key
  area, NSP title key + ticket, XCI, NSZ bloques, fallback de sufijo de
  generación con primer candidato errado, caché de 1 MB, update solo, NCZ
  stream, clave faltante, corrupción IVFC/FsHeader— y compara bytes leídos
  por el lector C contra el plaintext de referencia (archivos enteros por
  hash, rangos muestreados sin alinear cruzando bloques, listados, módulos
  ExeFS). Apertura medida en el test (sintético de ~3 MB de RomFS: ~3 ms).
  El C se compiló y corrió en x86_64 (gcc, también con ASan/UBSan); el APK
  Android no se compiló aquí (sin NDK): queda para Manus/CI y el teléfono.

## Fase 4 (rom montado en el host, porter y KYVREN)

- Host: `dm_rom_provider` (`nxnative/dm/mount/`) sirve el mount de solo
  lectura `rom` desde el dump montado (open/stat/list/read/getsize contra el
  índice del lector de la Fase 3), con overlay de mods encima como siempre.
  Si el dump no se puede montar por una causa conocida, `rom` cae a la
  carpeta extraída (`DM_ROMFS`) y el motivo queda en el registro del juego:
  fallback honesto, nunca un rom vacío fingido. Guardados por title ID,
  igual que hoy; el montaje es solo lectura.
- Porter: `--mount-romfs <dump base>` (commit de esta fase). El paquete
  lleva `DM_ROMFS_MOUNT=<dump original>` y `DM_MOUNT_KEYS=<prod.keys del
  jugador>` en `env.txt` y `romfs_mount` en el manifiesto; no se hace la
  copia zstd del RomFS y el paquete no lleva RomFS. La carpeta extraída
  queda nombrada como fallback. Si el juego trae actualización (también un
  archivo fusionado base+update), el porter no monta —el montaje lee solo
  la base y montar serviría el RomFS base bajo los módulos del update—:
  el paquete queda clásico y el motivo se dice en el registro de la
  preparación. DLC junto al montaje sí: va por su carpeta `aoc/` de siempre.
  Un dump que no es el archivo base de la preparación, o que ya no está,
  también se rechaza con motivo.
- KYVREN: desde «Listo para montar», tocar Jugar enciende el montaje
  (preparación ligera la primera vez: `game.cfg` + shaders, sin copia zstd
  del RomFS; después el paquete montado entra directo). El detalle y la
  lista dicen «Montado desde NSP» con la ruta de origen y el aviso de no
  borrar ni mover el original; el aviso de espacio de la Fase 1 («podés
  borrar el original») nunca sale para un paquete montado — se decide
  leyendo el `env.txt` del paquete ya hecho, así un montaje rechazado por
  el porter avisa como clásico. Con actualización adjunta, KYVREN avisa en
  pantalla y prepara el paquete clásico. Archivo movido o sin base: el
  aviso de siempre, con reubicación.
- Límites honestos: la preparación todavía extrae (módulos, shaders y
  `game.cfg` salen de la extracción, y esa carpeta es el fallback), así
  que el ahorro de disco de esta fase es no duplicar el RomFS comprimido
  ni servir rom desde la extracción; quitar la extracción es la Fase 5
  (ExeFS/NSO en runtime o módulos en caché). El overlay base+actualización
  y DLC montado es la Fase 6. Nada de esto corrió todavía en un teléfono:
  el C se probó con dumps sintéticos (tests del lector y del proveedor,
  ASan/UBSan) y el porter con tests de paquete; Kotlin y el APK Android no
  se compilaron en el entorno de trabajo (sin JDK/NDK): quedan para
  Manus/CI y la prueba real en el Nova 10 con un juego base sin update.
  `porter/universal_compat.tsv` no gana filas de montaje hasta esa corrida.
- Sigue: Fase 5 (ExeFS/NSO en runtime o fallback «módulos en caché»,
  midiendo primero qué reescrituras son imprescindibles con un juego
  real), Fase 6 (overlay update/DLC BKTR + índice fusionado y shaders
  solo-caché leyendo del montaje) y Fase 7 (producto: compatibilidad
  honesta por modo y release solo tras un juego real montado en teléfono).

## Fase 5 (módulos en caché + shaders/texturas solo-caché): medición y decisión

Nota de orden: esta fase adelanta dos piezas que el plan de arriba dejaba
para las Fases 6-7 (shaders solo-caché y la tarjeta de caché en
Configuración), porque sin ellas «quitar la extracción» dejaría capturas
sin traducir y un disco que el jugador no puede ver ni limpiar. El overlay
base+actualización/DLC sigue siendo la Fase 6 y el release la 7.

### Qué consume la extracción hoy (medido en el código, kyvren 41486144)

- **Survey** (`nsp.survey`, ruta universal): ya es liviano — `nx_extract
  --manifest` escribe solo ExeFS + `romfs_manifest.tsv`, sin archivos del
  RomFS. De ahí salen las deducciones de `game.cfg`. Se repite en cada
  preparación (la carpeta scratch se rehace), pero no toca el RomFS.
- **Extracción completa** (`PhonePort.extract` → `nsp.extract`): ExeFS +
  RomFS entero + control, más DLC (`extract_aoc`) y sysdata. Es el gasto
  grande que queda tras la Fase 4.
- **Gráficos** (`check_graphics` → `profile_guess.build_sources`): lee
  `main` y camina el RomFS (magias, `.nro`, `.pak`, `.trpfs`, `.pkz`,
  `.gfpak`). En ruta universal solo decide `gl` y avisa qué shaders no se
  descubren; el resultado es cacheable.
- **Rewrite** (`nsp.rewrite` → `patch_nso.py` por módulo): consume los
  NSO del ExeFS y, vía `collect_nros`, los `.nrr`/NRO del RomFS. Produce
  los módulos reescritos que el host carga desde `mods/` del paquete.
  `refine_after_rewrite` solo necesita ExeFS + módulos reescritos.
- **Shaders** (`split_shaders` → `shader_split.py`): camina el RomFS
  entero + `ExeFS/main` (+ DLC) y escribe el paquete de shaders; la
  traducción (`shader_vk.py` + `dmsh_xlate`) consume ese paquete y las
  capturas. Ojo: con perfil provisional el split **nunca** se reusa
  (`key = None`), así que cada preparación re-camina el RomFS aunque el
  bundle traducido sí salga de la caché compartida por hash de entradas.
- **Paquete** (`data`/`datapack.build`): módulos reescritos, bundle,
  `game.cfg`, icono (del control extraído) y, en montaje, `DM_ROMFS`
  apuntando a la extracción como fallback.
- **Runtime**: el host carga módulos ya reescritos; no hay binder NSO en
  runtime. La captura de shaders escribe `captured_shaders/` en el
  paquete y solo se traduce en la próxima preparación manual; la caché
  de texturas transcodificadas (GPU sin BC) vive en
  `tex_transcode_cache/` dentro del paquete.

### Decisión: «módulos en caché», no enlace NSO en runtime

El enlace 100% en runtime es desproporcionado para esta fase: habría que
portar a C, en el arranque, lo que `patch_nso.py` hace en preparación
(reescrituras TLS/front, split de módulos, parches por build ID,
recolección de NRO registrados) más el enlace de imports contra el host,
sin un juego real montado todavía para medir contra qué. La salida
honesta es la prevista: tras una preparación montada exitosa se borra el
RomFS extraído y quedan en disco solo los módulos (ExeFS + reescritos,
decenas de MB), el `game.cfg`, el bundle de shaders y las cachés. No es
montaje total y no se disfraza de tal: la primera preparación todavía
extrae una vez (el split de shaders camina archivos reales; leerlos del
montaje en Python es trabajo de la Fase 6), y si el dump no se puede
montar ya no hay carpeta fallback — el host lo dice en el registro y
`rom` responde no encontrado, como ya hace sin fallback; la salida es
re-preparar. Una preparación posterior con el mismo dump no re-extrae ni
re-camina el RomFS: un sello en la carpeta de construcción
(`mount-cache.json`, huella del dump por tamaño+mtime) habilita reusar
módulos, gráficos, rewrite y paquete de shaders; las capturas nuevas sí
se traducen (con el paquete de shaders cacheado) y alimentan la caché
compartida por hash que ya existe. En KYVREN, tocar Jugar en un paquete
montado con capturas pendientes dispara esa preparación ligera una vez y
después entra; sin capturas, el segundo arranque no prepara nada.

### Lo que quedó hecho

- **Porter** (`porter/mount_cache.py` + `phone_port.py`): tras una
  preparación montada exitosa en modo app universal, el RomFS extraído se
  poda (con su copia zstd si una preparación clásica la había dejado) y
  queda el sello `mount-cache.json` (huella del dump por tamaño+mtime,
  versión, módulos, NRO, gráficos, nombre/versión/idiomas). El paquete ya
  no lleva fila `DM_ROMFS` de fallback. Una preparación posterior con el
  mismo dump reusa módulos, veredicto de gráficos, rewrite y paquete de
  shaders sin extraer ni caminar el RomFS, y el chequeo de espacio ya no
  exige el tamaño del juego (1 GB de margen). Si el dump cambió o falta
  una pieza de la caché, la preparación completa vuelve, extracción
  incluida: el sello solo ahorra trabajo, nunca decide corrección. El
  survey se sigue repitiendo (solo módulos + manifiesto, sin archivos del
  RomFS) para que `game.cfg` salga fresco. DLC sigue en su carpeta `aoc/`
  y sysdata en la suya hasta el overlay de la Fase 6.
- **Shaders solo-caché**: el bundle y la caché compartida por hash ya
  existían; lo nuevo es que las capturas en primer uso alimentan el
  próximo arranque sin preparación manual — KYVREN detecta capturas más
  nuevas que el bundle al tocar Jugar, hace la preparación ligera una vez
  (traduce con el paquete de shaders cacheado y publica en la caché
  compartida) y entra. Traducir en la misma sesión no es viable: el
  traductor es un programa .NET del porter y el host no tiene runtime
  .NET (ya documentado en `porter/universal.py`). Sin capturas, el
  segundo arranque no prepara ni retraduce nada.
- **KYVREN** (`domain/MountCache.kt` + Configuración): tarjeta «Caché de
  montaje» con tamaño total y desglose (módulos, shaders compartidos,
  capturas, texturas transcodificadas, miniaturas) y botón de limpiar
  con confirmación de dos toques. La tarjeta dice honestamente que en
  GPU sin BC (Mali) la caché de texturas transcodificadas vive en disco
  y puede crecer, y que en Adreno con BC (el Nova 10) no se
  transcodifica nada. Limpiar solo borra carpetas de caché por nombre
  conocido de juegos montados: nunca el paquete, los guardados, el dump
  ni la extracción de un juego clásico.
- **Límites honestos**: la primera preparación todavía extrae una vez y
  el split de shaders camina archivos reales (descubrir shaders leyendo
  del montaje en Python queda para la Fase 6, junto al overlay
  base+actualización/DLC). Sin carpeta fallback, un dump que no se puede
  montar deja `rom` en no encontrado con el motivo en el registro; la
  salida es re-preparar. La huella del dump es tamaño+mtime, no hash del
  archivo entero. Nada corrió en un teléfono: porter con tests de
  sello/poda/paquete, Kotlin y el APK sin compilar aquí (sin JDK/NDK),
  para Manus/CI y la prueba real en el Nova 10 con un juego base sin
  update. `porter/universal_compat.tsv` sigue sin filas de montaje.
- **Sigue**: Fase 6 (overlay update/DLC BKTR + índice fusionado, y
  descubrimiento de shaders leyendo del montaje para que ni la primera
  preparación extraiga el RomFS) y Fase 7 (producto: compatibilidad
  honesta por modo en `universal_compat.tsv` y release solo tras un
  juego real montado en el teléfono).

## Fase 6 (overlay update/DLC montado; shaders desde el montaje: límite)

### Diseño y evidencia

- **Capas en el lector C** (`nxnative/dm/mount/dm_mount.c`): el montaje
  acepta una lista de dumps (base, actualización más nueva, DLC; un
  fusionado es lista de uno) y arma las capas como `nx_extract`/LibHac:
  el programa (y el control) de un update llevan el title ID **base**
  (…000) en su header — solo el content meta (CNMT) del patch se titula
  …800 — así que la selección es por CNMT (meta Application = base,
  meta Patch más nuevo = update, entradas por content ID = nombre de
  entrada) con fallback por forma de sección (RomFS BKTR/`enc_type` 4 =
  patch sobre el programa no-patch del mismo título; distribución
  GameCard/Download y orden de dumps desempatan un update plano). La
  regla anterior (update = título …800) nunca matcheó un dump real:
  Wonder v1.2.1 fusionado montó el RomFS base (19012 archivos) bajo los
  módulos del update y cayó en `main+0x9386b0` sin frames, mientras la
  extracción por CNMT del porter fusiona 19034. Cada NCA catalogado se
  registra (título, content type, distribución, secciones, rol/motivo)
  y cada fallo de lectura rom se registra con archivo y motivo (primeros
  en detalle, luego resumen). Datos DLC: content 4, índice =
  title ID & 0xFFF. El
  RomFS y el ExeFS que se sirven son los del update cuando los trae, si
  no los de la base: la misma precedencia que la extracción fusionada del
  porter (`nx_extract` fusiona base+update y los módulos salen del
  update). Un update solo, sin base, se rechaza con el motivo: sus rangos
  BKTR originales no tienen de dónde leerse.
- **BKTR completo** (`enc_type` 4, AesCtrEx): se parsean y validan las dos
  tablas bucket-tree del `patch_info` (indirect/relocation de 20 bytes y
  aes-ctr-ex/subsection de 16 bytes, nodos y sets de 0x4000, límites
  estrictos de conteos, orden y rangos; formato verificado contra
  hactool y Atmosphere). La lectura virtual camina las relocalizaciones:
  rangos patch desde los datos del update descifrados por subsección
  (generación propia por subsección, subsecciones sin cifrar respetadas,
  contador desde el offset absoluto en el NCA), rangos originales desde
  la sección de la base. El IVFC se valida en espacio virtual, como lo
  guarda el header. Dentro de un NCZ la sección expandida es plaintext,
  igual que nsz la guarda. Una tabla dañada se rechaza con el motivo en
  el registro y el host cae a la carpeta extraída si la hay.
- **Hallazgo de verificación**: el nonce CTR de sección de las Fases 3-5
  tenía las mitades cambiadas (BE(generation)||BE(secure)); el correcto
  es BE(secure)||BE(generation) (Atmosphere `AesCtrStorage::MakeIv`,
  hactool). Era autoconsistente en los sintéticos pero incorrecto contra
  un dump real; corregido en `dm_mount.c`, `porter/mount_meta.py` y el
  builder de tests. Implicancia honesta: el montaje y la identidad de
  biblioteca de las fases anteriores probablemente fallaban contra dumps
  reales; nunca se probó en teléfono.
- **DLC montado**: cada índice DLC se sirve como proveedor `aoc` sobre el
  mismo montaje (`dm_rom_provider_aoc_open`); `MountAddOnContent` y el
  tamaño de caché en `hle_fs.c` prefieren el proveedor montado sobre la
  carpeta extraída. Sin carpeta extraída, el paquete nombra los índices
  poseídos en `DM_AOC_OWNED=1,3,…` (registrado en `settings.tsv`) y
  `hle_misc.c` los une con los de la carpeta `DM_AOC_DIR`.
- **Porter**: `mount_request()` ya no rechaza actualizaciones: devuelve la
  lista base + update más nuevo + DLC de la familia (fusionado nombrado
  una vez); dump que no es la base o capa ausente sigue clásico con el
  motivo en el registro. `DM_ROMFS_MOUNT` y el manifiesto llevan la lista
  separada por «:». El sello de la Fase 5 guarda la huella (tamaño+mtime)
  de cada dump de la lista y la poda también borra la carpeta `aoc/`
  extraída cuando el DLC queda montado; la preparación ligera ya no la
  exige en ese caso.
- **KYVREN**: `mountBlockReason` solo bloquea sin base; la versión
  mostrada ya era la del update (NACP). El aviso tras preparar nombra
  todos los archivos originales y dice que no se borre ni mueva ninguno;
  el detalle lista los orígenes. Strings en español en código.

### Shaders desde el montaje: por qué no entró

Descubrir shaders leyendo del montaje en Python no es viable sin riesgo
en esta fase: `split_shaders()` ejecuta `shader_split.py` sobre carpetas
RomFS reales y sus lectores por motor deciden por magia/extensión sobre
todo el árbol, escanean dentro de archivos grandes y consumen carpetas
hermanas decodificadas junto a la extracción (glslc, ue_shaders, gfpak,
trpfs); otros pasos de la primera preparación también caminan la
extracción (rewrite/collect_nros, check_graphics, survey). No hay FUSE
en el proceso de la app en el teléfono y materializar candidatos no es
seguro. **Límite explícito: la primera preparación extrae una vez**;
desde la segunda, el sello de la Fase 5 ya evita re-extraer y
re-caminar. El descubrimiento desde el montaje queda fuera hasta que
`shader_split.py` acepte un FS virtual, si alguna vez conviene.

### Tests

Sintéticos por capas en `tests/test_mount.py` (23 tests): overlay BKTR
con dumps separados y en un fusionado con DLC, DLC separado sin tocar
rom, update plano, update BKTR como NSZ, proveedor con lista de dumps,
tabla BKTR dañada rechazada con motivo. El fusionado sintético cambia un
archivo, agrega otro y borra otro; los rangos originales ejercitados son
reales (3.653.632 de 3.680.135 bytes virtuales) y se comparan hashes
SHA-256 de cada archivo, rangos no alineados cruzando fronteras
patch/original y los módulos ExeFS del update. Porter en
`tests/test_mount_porter.py` (16 tests): lista ordenada base/update/DLC,
fusionado sin duplicar, capa ausente clásica con motivo, env/manifiesto
con lista, `DM_AOC_OWNED` sin carpeta `aoc`, sello con varias huellas e
invalidación, poda de `aoc/`.

### Límites honestos

- Nada probado en teléfono; aquí no se compila APK ni Kotlin ni C con
  NDK (sin JDK/NDK): el C se probó con sintéticos en el host de
  desarrollo, Kotlin queda para Manus/CI. `universal_compat.tsv` sigue
  sin filas de montaje: ninguna inventada.
- Secciones sparse/compressed y AesCtrSkipLayerHash se siguen
  rechazando con motivo; un DLC con varios data NCA por índice monta
  solo el primero (se loguea); una ruta con «:» en el nombre no se puede
  nombrar en la lista (el almacenamiento compartido de Android lo
  prohíbe en nombres de archivo).
- La primera preparación sigue extrayendo una vez (arriba). Sin carpeta
  fallback, dumps que no montan dejan `rom` en no encontrado con el
  motivo en el registro; la salida es re-preparar.
- **Sigue**: Fase 7 (producto: compatibilidad honesta por modo en
  `universal_compat.tsv`, UI de fallback visible y release solo tras un
  juego real montado en el teléfono, con actualización y DLC).

## Fase 7 (producto: huecos cerrados, compatibilidad por modo, guion de teléfono)

Revisión de la experiencia completa en código, sin rediseñar la interfaz
aprobada (tablero negro/rojo, menú Inicio/Juegos/Favoritos/Historial/
Logros/Configuración). Lo que ya estaba bien y no se tocó: la carpeta
elegida y el último escaneo persisten en el store de KYVREN; el detalle
dice «Montado desde NSP» con los orígenes y la versión mostrada es la de
la actualización; Configuración muestra la «Caché de montaje» con tamaño,
desglose, limpiar con confirmación y el texto honesto Mali/Adreno; los
guardados siguen por title ID, intactos en todos los caminos; la ruta de
paquete universal clásica (agregar juego, preparar sin montar) no cambió.

Huecos reales encontrados y corregidos, con cambios mínimos:

1. **Montado ya preparado con el original movido**: Jugar lanzaba igual y
   el host respondía rom no encontrado. Ahora la grilla y el detalle dicen
   «Archivo no encontrado», Jugar no lanza y un aviso nombra el archivo
   que falta y ofrece reubicar la base (re-preparar montado desde la ruta
   nueva, reusando los módulos en caché del sello de la Fase 5) o, si la
   base sigue ahí y falta la actualización/DLC, re-preparar el montaje o
   preparar el paquete clásico. Guardados intactos.
2. **Actualización o DLC movido en la carpeta**: solo se marcaba si
   faltaba el archivo principal; montar sin esa capa habría servido otra
   versión o caído a clásico en silencio. Ahora cualquier archivo que
   falta marca la entrada, reubicar apunta a ese archivo, y el aviso
   ofrece también el paquete clásico desde la base, con el motivo a la
   vista.
3. **Fallback clásico invisible**: si el porter rechazaba el montaje, el
   paquete quedaba clásico pero el aviso solo decía que el original se
   podía borrar. Ahora, si se pidió montar y el paquete no montó, el
   aviso dice «No se pudo montar desde el archivo original: quedó el
   paquete clásico» y que el motivo está en el registro de la
   preparación. El juego igual juega, desde la extracción.
4. **Carpeta elegida borrada o movida**: re-escanearla vaciaba la
   biblioteca guardada con un «no encontré juegos». Ahora se dice que la
   carpeta ya no está, la biblioteca guardada queda como estaba y
   Configuración lo muestra hasta elegirla de nuevo.

Compatibilidad por modo: `porter/universal_compat.tsv` gana la columna
`mode` (`package` = paquete clásico, `mount` = leído del dump original),
validada en `porter/universal.py`; el mismo juego en el mismo teléfono
puede llevar una fila de cada modo y un duplicado del mismo modo se
rechaza. **Sin filas nuevas**: ninguna corrida real todavía, nada
inventado. La compatibilidad no cambia por montar: el motor sigue siendo
el techo; una fila `mount` prueba además el lector de dumps.

### Estado final de la misión

> Nota de auditoría (2026-12-12, head `29f27656`): esta sección y el mensaje para Manus de
> abajo son el cierre histórico de la misión. Después corrió en el Nova 10 (Wonder y
> Silksong montados fallaron y se corrigieron: ver «Blindaje de lanzamiento» y «Flujo
> carpeta → tocar → jugar» al final de este documento, que mandan sobre el estado), y ya
> hubo releases beta de KYVREN. Lo que sigue valiendo: sin fila de compatibilidad hasta
> una corrida completa, y la primera preparación todavía extrae una vez.

Hecho en código (Fases 1-7, rama `kyvren`): biblioteca desde carpeta sin
preparar con identidad real; lector NSP/XCI/NSZ/XCZ en el host C con
overlay BKTR base+actualización y DLC por índice; preparación montada sin
copia del RomFS, módulos en caché con sello y poda, repreparación sin
re-extraer; caché medible y borrable en Configuración; fallback clásico
visible con motivo; reubicación de archivos movidos; esquema de
compatibilidad por modo. Límites que quedan, honestos: la primera
preparación todavía extrae una vez (descubrir shaders leyendo del montaje
quedó fuera en la Fase 6); el nonce CTR corregido en la Fase 6 nunca se
probó contra un dump real; aquí no se compila APK ni Kotlin (sin
JDK/NDK) y nada corrió en un teléfono.

Espera teléfono, y solo eso: compilar con Manus (mensaje abajo), correr
el guion de prueba con Celeste montado, y recién con un juego real
montado en el teléfono de Edward, release. Sin release público hasta
entonces.

### Guion de prueba en teléfono para Edward

1. Instalá el APK de KYVREN que compile Manus (misma llave de siempre,
   CN=KYVREN: instala encima sin borrar nada). Completá el primer
   arranque si lo pide: acceso a archivos, entorno y tu `prod.keys`.
2. En Juegos o Configuración tocá «Elegir carpeta de juegos» y elegí la
   carpeta donde tenés Celeste (con su actualización y DLC en la misma
   carpeta, si los tenés). Tiene que aparecer con su nombre, icono y
   versión reales, como «Listo para montar», sin preparar nada. Si tiene
   actualización, anotá la versión que muestra: es la de la
   actualización.
3. Tocá Jugar en Celeste. La primera vez hay una preparación ligera
   (extrae una vez; puede tardar unos minutos) y después entra solo.
   Verificá: llega al título, podés jugar el prólogo, se escucha el
   sonido y podés guardar la partida.
4. Salí y abrí el detalle de Celeste: tiene que decir «Montado desde
   NSP», con la ruta de origen y la misma versión del paso 2. No borres
   ni muevas ese archivo: el juego se lee de ahí.
5. En Configuración mirá «Caché de montaje» y anotá el total y el
   desglose. Eso es todo lo que el montaje deja en disco además del
   paquete; el NSP sigue siendo el juego.
6. Tocá Jugar otra vez: el segundo arranque tiene que ser directo, sin
   preparar nada (solo si se capturaron shaders nuevos jugando, los
   traduce una vez y entra). Tu guardado tiene que seguir ahí.
7. Si querés, probá también un juego con actualización y DLC desde la
   carpeta, y mover el NSP de Celeste a otra carpeta: KYVREN tiene que
   decir «Archivo no encontrado» y ofrecer reubicarlo, sin perder el
   guardado.
8. Si algo falla: no borres el NSP ni limpies la caché. Abrí el detalle
   del juego, tocá «Compartir registro» y mandá ese archivo, contando en
   qué paso falló, qué decía la pantalla, la versión de Celeste y si
   tenía actualización o DLC.
9. Contame cómo fue: si jugó, FPS aproximados, sonido sí o no y el
   tamaño de la caché del paso 5. Con eso se anota la primera fila real
   de compatibilidad en modo montaje y se decide el release.

### Mensaje para Manus

```text
Compilá KYVREN desde la rama kyvren de HUEVOMAN77/Switch-One, en su head
más reciente (el cierre de la Fase 7 del Modo Montaje).
Comando: bash packaging/android-apk/build_apk.sh release --kyvren
Llave: la de KYVREN (el secreto KYVREN_KEYSTORE_B64 ya está configurado);
verificá que el certificado diga CN=KYVREN antes de entregar. No uses la
llave de Switch One ni una clave debug.
Entregá solo el APK para probar en el teléfono. NO publiques release
todavía: el release espera a que un juego real corra montado en el
teléfono. Si igual subís un release de prueba, tiene que llevar también
las tres partes environment-*.pkg, porque releases/latest alimenta el
entorno de KYVREN y de Switch One.
Al entregar decí: el head exacto que compilaste, si el certificado dice
CN=KYVREN, y cualquier error de compilación completo (Kotlin incluido).
```

## Blindaje de lanzamiento (montaje que falla en el host)

Hecho en el Nova 10: Wonder montado y Silksong (antes corría por paquete)
se preparaban bien, pero al jugar el lector del host rechazaba el montaje
(master hash de ExeFS), no había carpeta extraída de respaldo (la Fase 5
la poda) y el juego abría pantalla negra y se cerraba sin decir nada. La
preparación ligera no predice ese fallo: el porter extrae bien con su
lector y el que fallaba era el del host. El hueco de producto era que la
biblioteca lanzaba el paquete montado por defecto sin saber si rom iba a
montar, y sin caer al paquete clásico preparado ni avisar.

El blindaje, sin una segunda implementación del lector:

1. Comprobación previa con el mismo lector: en `:play`, en la corrutina
   de preparación y antes de `Native.start`, `Native.mountCheck` (gancho
   JNI mínimo en `jni_android.c`) abre el provider del host
   (`dm_rom_provider_open`, el mismo de `hle_fs.c`) sobre la lista de
   dumps, las claves y la carpeta de respaldo que nombra `env.txt`. Si el
   estado es FAILED, el host no arranca: la pantalla de carga dice el
   motivo en español y el fallo queda registrado en el paquete
   (`kyvren-montaje-fallo.txt`, con huella de dumps y claves). Si cayó a
   la carpeta extraída, el juego corre y se avisa en una línea. Si montó,
   queda `kyvren-montaje-ok.txt` con huella que incluye el host, para no
   abrir el montaje dos veces en cada arranque; un host nuevo se vuelve a
   comprobar una vez. Un runtime viejo sin el gancho no bloquea.
2. La biblioteca sabe antes de entrar a `:play`: `MountLaunchGuard`
   (domain) lee ese marcador o la línea que el host ya dejó en `log.txt`
   («could not be mounted … no extracted RomFS folder»), solo si describe
   los mismos dumps y claves. Con fallo conocido, Jugar cae al paquete
   clásico preparado del mismo juego si existe (otro volumen o copia
   importada; la biblioteca muestra un solo paquete por juego y el
   montado nuevo le ganaba al clásico viejo) con un aviso de una línea;
   con la carpeta extraída presente, avisa y lanza (el host cae a ella);
   sin respaldo, mensaje claro con el motivo y oferta de preparar el
   paquete clásico antes de jugar, o de probar el montado de nuevo como
   elección explícita. Nunca se lanza a pantalla negra sabiendo que rom
   no montó, y la elección explícita del jugador no se pisa.

## Flujo carpeta → tocar → jugar (2026-12-12)

La métrica de uso es la de un emulador maduro, sin emulación: clave y
firmware se ponen una vez (primer uso, firmware opcional y saltable,
nunca descargado), la carpeta de juegos se elige una vez y los juegos
aparecen solos con nombre, portada y versión; update y DLC de la misma
carpeta se asocian solos y no hay duplicados (`visible()` +
`distinctBy { it.key }`). Al abrir KYVREN la carpeta se re-escanea en
silencio sin vaciar jamás la biblioteca si el acceso falló. La primera
preparación de cada juego (módulos reescritos, shaders, learn, FPS,
auto-driver) sigue existiendo: se esconde en una cola secuencial en
segundo plano sobre `PortService`, cancelable, sin bloquear la interfaz,
con pausa entre juegos por batería baja sin cargar o térmico severo.
Estados por juego: «Listo», «Preparando…», «En cola», «Tocar para
preparar», «No se pudo preparar · tocar para ver». Tocar un juego listo
entra directo; tocar uno sin preparar lo pone al frente (el de fondo en
curso termina primero) y auto-lanza al terminar. Si la preparación de
un juego tocado falla, diálogo en español con el motivo real y salidas
(reintentar, paquete clásico, compartir registro); el fallo de fondo
marca la tarjeta y la cola sigue. Sin cola persistente: si el proceso
muere, al reabrir el reescaneo y el reencolado recuperan el flujo.

## Pulido del montaje (clásico que quedó, espacio y caché acotada)

El hueco: un juego con paquete clásico ya preparado (Wonder, ~15 GB entre
RomFS extraído y su copia zstd) nunca probaba el montaje, porque la
biblioteca oculta la entrada de carpeta de un juego preparado y Jugar
entraba por el clásico en silencio. Y convertirlo con la preparación
montada de siempre podaba la extracción al terminar, antes de saber si el
lector del host monta: el respaldo que funciona desaparecía primero.

Ahora, sin tocar el camino clásico ni el reescritor:

1. **Montado preferido, clásico visible.** La entrada de carpeta queda
   adjunta a la tarjeta preparada (una sola tarjeta). Si el paquete es
   clásico, el original está en la carpeta y la verificación previa pasa
   (base y capas presentes, sin bloqueo, entorno/claves/archivos listos),
   Jugar ofrece «Jugar montado» primero y «Jugar paquete clásico» como
   respaldo visible (`MountLibrary.preference`). Sin entorno o claves, el
   clásico que anda entra directo como siempre. La cola de fondo nunca
   convierte un clásico: solo el toque de Edward.
2. **Convertir sin destruir el respaldo.** Esa preparación va con
   `--mount-keep-extracted` (porter): el paquete montado nombra el RomFS
   extraído en `DM_ROMFS` como carpeta de respaldo y no se poda ni el
   RomFS ni su copia zstd; el DLC montado sí se poda solo
   (`prune_extracted_aoc`) porque se lee de sus dumps. Si el montaje
   falla en el host, el blindaje cae a esa carpeta o al clásico con un
   aviso de una línea, y el motivo exacto + compartir registro siguen en
   la pantalla de fallo, el detalle y los avisos. Sin la bandera, la
   preparación montada poda como siempre (juego sin clásico previo).
3. **Recuperar el espacio, solo verificado y con toque.** La pantalla del
   juego mide el paquete clásico que quedó con tamaño real sin doble
   conteo de hard links (`MountCache.classicLeftover`: RomFS extraído de
   cada versión, copia zstd, DLC extraído solo si ya monta de sus dumps,
   copia RomFS dentro del paquete o de un clásico de respaldo en otra
   carpeta `-data`). Nunca entran guardados (viven por title ID; las
   copias en `saves/` del paquete no se tocan), módulos, shaders,
   `sysdata`, capturas ni el dump original. El botón «Borrar paquete
   clásico (X)» aparece solo con el montaje verificado jugando (marcador
   OK de la comprobación previa, con estos dumps, estas claves y este
   host; se re-verifica al borrar) y pide confirmación en dos toques. Al
   borrar se quita la fila `DM_ROMFS=` si nombraba la carpeta borrada.
   Nada se borra automático.
4. **Caché acotada y visible.** Configuración muestra el desglose como
   antes y además el techo de lo desechable (capturas, texturas
   transcodificadas y miniaturas: 1,5 GB) con cuánto va hoy y «Ajustar
   caché desechable al límite» (borra lo más viejo primero, solo con
   toque). Módulos en caché y shaders compartidos quedan fuera del techo
   (borrarlos cuesta re-extracción/re-traducción) y se limpian enteros
   con «Limpiar caché de montaje», como antes. La preparación montada
   sigue sin extraer el RomFS completo cuando los módulos están en caché
   (sello de la Fase 5); la primera extracción sigue existiendo y se dice.

Regresión: Wonder por paquete clásico entra igual (botón visible o, sin
entorno/claves, directo); el camino clásico y el reescritor no se tocaron.
Lo que funciona no se cambia: si el montaje nuevo falla, se vuelve al
clásico que quedó en disco, y el release protegido sigue siendo la salida.
