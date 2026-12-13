# KYVREN 1.3 «CONTENEDOR VERIFICADO»

Misión de Edward, al pie de la letra. Rama `kyvren` únicamente; `arm` no se
toca. Punto protegido `be4d7edd` / release `kyvren-v1.0-beta-be4d7edd`
intacto: lo que funciona en Wonder por la ruta clásica no se rompe.

Tesis: reutilizar el formato y el lector ya probados — `porter/romfs_pack.py`
(NXZR, bloques de 256 KiB zstd/crudos) y el lector del host `hle_fs.c`
(`zf_open`/`zf_read`/`zf_block`, pool `zdec_get`, `DM_ROMFS_ZSTD=1`). Ningún
formato nuevo ni lector nuevo en runtime. Fuera del camino caliente el parseo
NCA/BKTR y el crypto en runtime. Lo nuevo vive en preparación: packer en
streaming que extrae, comprime, verifica y borra el crudo por archivo.

## Paso 0: verificado contra el código vivo

Base: head `db28bce72ea6cd17ca599fd17996c48589713880`, leído por
raw.githubusercontent.com.

### Formato NXZR y lector `zf_*`

- Header de 32 bytes little-endian: `'NXZR'`, u32 versión 1, u64 tamaño
  crudo, u32 tamaño de bloque, u32 cantidad de bloques `n`, u64 0
  (`HDR = '<4sIQIIQ'`), seguido de `u64 offsets[n+1]`.
- Bloque de 256 KB (`BLOCK = 1<<18`), nivel zstd 3. Bloque crudo si mide lo
  mismo que su crudo; si no, frame zstd. Solo se empaqueta un archivo si mide
  ≥ 64 KB y el resultado queda ≤ 92 %; el resto queda como archivo común.
- El lector del host valida magic, versión, bloque entre 4 KB y 16 MB y
  `n == ceil(raw/bs)`; lee por bloques con caché del último bloque parcial y
  solo actúa con `DM_ROMFS_ZSTD=1` en mounts de solo lectura. Sin esa
  variable, un NXZR se lee como bytes comunes: la variable es parte del
  formato en la práctica.
- `pack_tree` empaqueta en paralelo después de la extracción completa, sin
  hashes de contenido (tamaño+mtime). Ese es el hueco que cierra esta misión.

### Correcciones a los supuestos del prompt

1. **El contenedor único ya existía: KVPK** (`porter/kvpk_pack.py`,
   `romfs.kvpk`, sha256 por bloque e índice, atómico, host con
   `DM_ROMFS_KVPK`). Falló en el teléfono de Edward por un atributo que
   faltaba en preparación (`PhonePort` sin `app_name` en survey) y Edward lo
   descartó. KVPK además no era reanudable ni borraba el crudo por archivo:
   pico = extracción + contenedor. Esta misión lo reemplaza reutilizando
   NXZR probado; KVPK queda fuera del camino y de los textos.
2. **`DM_ROMFS_ZSTD` no lo escribe datapack**: lo agrega `phone_port.py` como
   fila `zenv`. datapack escribe `DM_ROMFS` si hay `romfs_at`. Sin `DM_*`
   nuevo: `DM_ROMFS` y `DM_ROMFS_ZSTD` ya están en `settings.tsv`.
3. **LibHac sí camina archivo por archivo** (`nx_extract` `Copy()`,
   `--manifest`), pero no hay salida empaquetada ni modo por-archivo
   invocable desde Python sin reabrir el NCA miles de veces. Se usa el
   fallback pedido: extracción una vez + empaquetado en streaming borrando
   el crudo por archivo. Streaming verdadero desde el dump exige tocar el
   C# de `nx_extract`; queda anotado, no disfrazado.
4. `mount_cache.py` es sello tamaño+mtime + poda, sin hashes de contenido.
   El montaje sigue fuera del camino de la biblioteca, como quedó.

## Fase 1 — Packer en streaming (`porter/stream_pack.py`)

Árbol NXZR idéntico en layout al de `romfs_pack.pack_tree`, secuencial
archivo por archivo: importa `romfs_pack.pack_stream` y sus constantes (no
duplica el formato), sha256 por archivo y por bloque en la misma pasada,
verifica el `.partial` releyéndolo bloque por bloque antes de comprometer,
commit atómico rename+fsync de directorio, journal append-only con fsync por
archivo **antes** de borrar el crudo, manifiesto con índice + sha256 del
índice (`<dst>.stream.json`) compactado atómicamente al completar.

API:

```python
from porter import stream_pack
stats = stream_pack.pack_stream_tree(
    src, dst, delete_raw=True,
    progress=lambda done_files, total_files, done_raw_bytes, total_raw_bytes, rel: ...)
# stats: {'files', 'packed', 'dirs', 'raw', 'stored', 'resumed', 'manifest'}
stream_pack.verify_tree(dst)   # True o StreamPackError(archivo/bloque/motivo)
```

Tests `tests/test_stream_pack.py` con RomFS sintético (compresible,
aleatorio, bloque exacto, chico, vacío, unicode, directorio vacío):
round-trip verificado con el lector existente `romfs_pack.unpack_bytes`,
pico de disco medido en cada frontera de archivo y estrictamente menor que
extracción+guardado, resume tras corte, corrupción detectada con motivo,
journal cortado a mitad de línea descartado y rehecho. Salida real en el
reporte de la misión; ninguna cifra de teléfono inventada.

Límites honestos: la extracción inicial sigue necesitando su pico completo
una vez; lo que se evita es que conviva con la copia. Secuencial: más lento
que `jobs` hilos en juegos de decenas de miles de archivos. Sin zstd en el
Python, levanta `RuntimeError` antes de tocar nada y la preparación cae al
clásico diciendo el motivo.

## Fase 2 — Manifiesto, integridad y commit atómico

Manifiesto con índice de archivos, sha256 por archivo y por bloque, sha256
del índice, marcador de commit y versión. Resume re-verifica por hash de
contenido, no por tamaño/mtime; corrupto con crudo presente se re-empaqueta,
sin crudo es error con motivo exacto. Bloque corrupto se detecta al verificar
y al reanudar, nunca pantalla negra en silencio. Lo incompleto no se marca
committed: temporal + fsync + rename por archivo y manifiesto atómico al
completar.

## Fase 3 — Ruta universal y lectura probada

- Raíz del fallo `app_name`: solo nacía en `extract()`, pero
  `check_env_early()` corre antes y construía su fila desde `data_dir()`.
  `PhonePort.__init__` ahora inicializa identidad y estado completos;
  `inputs()` pone el nombre provisional (jugador → NACP del survey →
  perfil) y `extract()` lo reemplaza por el definitivo.
- `Options.romfs_container=None`: default universal = contenedor NXZR;
  perfil clásico intacto; `False`/`--romfs-classic`/`--no-romfs-zstd`
  siempre gana. CLI `--romfs-container`/`--romfs-classic`; `--romfs-kvpk`
  oculto y redirigido al contenedor.
- Único punto de conexión `PhonePort.pack_container(romfs_src)` con import
  perezoso, llamado con `delete_raw=True` (la tesis: pico sin doble). Si
  empaquetar falla, reintenta una vez reanudando desde el journal; si aun
  así falla, la preparación se detiene con el motivo y la próxima reanuda,
  sin seguir por un clásico al que ya le faltan crudos comprometidos.
- Árbol en `<build>/android/romfs_nxzr/<versión>`; paquete con
  `DM_ROMFS=<árbol>` + `DM_ROMFS_ZSTD=1`, sin `DM_ROMFS_MOUNT` ni
  `DM_ROMFS_KVPK`: cero NCA/BKTR/crypto en runtime. `datapack.build`
  registra `romfs_container` en `nx2a-data.json`; sin contenedor, el
  manifiesto clásico no cambia.
- Tests `tests/test_contenedor_nxzr.py`: identidad, matriz de caminos,
  conexión éxito/fallo/sin packer, env+manifiesto, clásico sin cambios, CLI
  sin KVPK visible, `data()` entero con packer falso.

## Fase 4 — Respaldo del original y espacio real

- Detalle del juego: «Espacio real que ocupa este juego», medido en el
  teléfono (contenedor + módulos + shaders + resto, sin doble conteo por
  enlaces duros; guardados y original fuera de la cuenta y dichos aparte).
  Mientras mide dice «Midiendo…», nunca una estimación.
- Configuración: «Espacio de tus juegos», total de contenedores medido y
  limpiar caché desechable en dos toques (lista cerrada: capturas, texturas
  transcodificadas, miniaturas, caché compartida de shaders, pipelines;
  nunca guardados ni contenedores jugables).
- Tras contenedor verificado: oferta de respaldar el original con su tamaño
  real y recomendación de jugar una vez antes de borrar si aún no jugó.
  Selector del sistema (SAF) para disco externo o carpeta, copia con
  progreso y verificación SHA-256 releyendo la copia; recién con la copia
  verificada aparece la confirmación separada de borrar del teléfono. Si la
  copia falla, se quita del destino y el original queda intacto. Texto
  honesto: conservarlo en el teléfono deja que KYVREN lo siga viendo y el
  juego puede volver al método anterior con sus fallos; el contenedor no lo
  necesita.
- Textos: preparación/contenedor; ningún botón ofrece montaje ni KVPK como
  método. Interfaz aprobada y `strings.xml` intactos; dominio Kotlin puro;
  nadie nuevo pregunta si `:play` vive.

Límites: mover a disco externo sin selector no es posible desde la app
(Android exige SAF); la verificación relee la copia completa y no hay botón
de cancelar la copia en curso; «verificado» para ofrecer el respaldo es
contenedor presente con tamaño real y sin fallo conocido de la comprobación
previa, con recomendación de jugar antes de borrar.

## Fase 5 — Cierre honesto

- Aquí no se compiló para teléfono (sin JDK/NDK): Kotlin con revisión
  estática doble y pruebas JVM escritas sin correr; Python con tests
  corridos en harness y `py_compile`. La prueba es Manus + Nova 10.
- `universal_compat.tsv`: sin filas nuevas; ninguna corrida real de esta
  misión todavía. Wonder clásico sigue siendo la evidencia existente.
- versionName `1.0-beta` / versionCode 1 intactos; «1.3» es nombre de
  misión.

### Guion de teléfono para Edward

1. Instalar el APK nuevo encima. Control: Wonder clásico sigue entrando.
2. Preparar Wonder con poco espacio libre: no debe cortarse al 50 %; anotar
   el tamaño real que muestra el detalle.
3. Jugar desde el contenedor: título, L+R, primer nivel; salir y re-entrar
   directo, guardado intacto.
4. Interrumpir un empaquetado y retomar: debe seguir donde quedó.
5. Respaldar el original al disco y liberarlo solo tras la copia
   verificada; confirmar que el juego sigue y los guardados quedan.
6. Ori desde la carpeta y regresión de lo que ya corría.
7. Si algo falla: motivo exacto + Compartir registro; volver al release
   protegido `kyvren-v1.0-beta-be4d7edd`, que nadie tocó.
