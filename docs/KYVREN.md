# KYVREN

La app nueva de la capa universal: tus juegos corren **sin port y sin perfil**, a velocidad
nativa, con una interfaz de consola moderna en horizontal, negra y roja.

- **Nombre:** KYVREN (KYV blanco, REN rojo)
- **Paquete:** `com.huevoman77.kyvren`, firma propia, separada de Switch One
- **Módulo:** `android/kyvren` (`:kyvren`), la única app de la rama `kyvren` (Switch One vive en `arm`)
- **Icono oficial:** el de los mandos (cuadrado rojo, dos mitades de mando blancas), como vector
  en `android/kyvren/src/main/res/drawable/ic_launcher.xml` + icono adaptativo

## Cómo está armada

KYVREN comparte el código fuente de Switch One (mismo namespace `com.nx.android`): el motor
(`nxnative`), el porter con la ruta universal (`--universal`, `game.cfg`, un único host para
todos los juegos), el entorno descargable y el lanzamiento en el proceso `:play` son los mismos.
Lo que la hace otra app:

- `applicationId`, firma (variables `KYVREN_KEYSTORE*`, secreto `KYVREN_KEYSTORE_B64` en CI),
  nombre e icono propios (el `res/` del módulo va primero y gana en los conflictos).
- `BuildConfig.APP_IDENTITY = "kyvren"`: `MainActivity` monta `feature/kyvren/KyvrenRoot`
  (tablero de consola) en vez de la interfaz de Switch One, y no chequea actualizaciones de
  Switch One ni refresca el asistente.
- Todo juego que se agrega o se rehace va por la **capa universal sin perfil**
  (`GameConfig.universal = true` forzado en la interfaz).
- Su `filesDir` es otro sandbox: descarga su propia copia del entorno (las mismas tres partes
  de los releases) y tiene sus propios paquetes, guardados y ajustes.

## La interfaz

Fiel a la referencia aprobada: barra superior (logo, KYVREN, hora real, wifi, batería, avatar),
fondo negro con franjas diagonales rojas y zona derecha personalizable (franjas, nubes, negro o
tu propia imagen), menú lateral de seis opciones — Inicio, Juegos, Favoritos, Historial, Logros,
Configuración, sin Emuladores — con la pastilla roja brillante, juego destacado grande con borde
rojo y botón Jugar, fila de portadas, Juegos Recientes y barra inferior con A Aceptar / B Atrás.

Secciones funcionales: Inicio (destacado + recientes), Juegos (biblioteca y agregar juego),
Favoritos, Historial (con fecha), Logros (hechos reales de la consola, sin inventar logros de
adentro de los juegos) y Configuración (fondo, carpeta de juegos, prod.keys, entorno, permisos,
acerca de). El detalle de cada juego comparte el registro igual que Switch One. Las portadas
salen de los propios juegos (`icon.png` del paquete); la app no trae arte de Nintendo ni de
terceros.

Modo Montaje, Fase 2: «Elegir carpeta de juegos» conoce los juegos de la carpeta sin preparar
nada — nombre, versión e icono reales leídos del NCA de control por el porter del entorno
(`porter/mount_meta.py`, ver `docs/MOUNT_MODE.md`), base primero con update/DLC adjuntos,
entradas «Listo para montar» sin paquete en disco y solo miniaturas en el sandbox.

Modo Montaje, Fase 4: tocar Jugar en «Listo para montar» enciende el montaje — la primera
vez hay preparación ligera (configuración y shaders, sin copiar el RomFS) y el host lee el
juego del archivo original; el detalle dice «Montado desde NSP» con la ruta de origen y el
aviso de no borrar ni mover ese archivo. Ver `docs/MOUNT_MODE.md` para los límites
honestos: nada de esto corrió aún en un teléfono.

Modo Montaje, Fase 6: un juego con actualización y DLC también monta — la actualización
pisa los archivos de la base (overlay BKTR, con sus módulos) y cada DLC se lee de su
archivo original por su índice; la versión mostrada es la de la actualización. El aviso
tras preparar nombra todos los archivos originales (base, actualización, DLC) y pide no
borrar ni mover ninguno. La primera preparación todavía extrae una vez; desde la segunda
se reusan los módulos en caché.

Modo Montaje, Fase 5: tras preparar un juego montado, el RomFS extraído se borra y quedan
solo los módulos en caché, la configuración y las cachés de shaders/texturas. En
Configuración, «Caché de montaje» muestra cuánto ocupa todo eso y permite limpiarlo (en
GPU sin BC, como Mali, las texturas transcodificadas viven en disco y la caché puede
crecer; en Adreno con BC no se transcodifica nada). Si jugando se capturaron shaders
nuevos, tocar Jugar los traduce una vez con la preparación ligera y después entra; sin
capturas, el segundo arranque es directo, sin re-preparar.

## Compilar

```bash
bash packaging/android-apk/build_apk.sh release --kyvren
```

Sin la llave de KYVREN (`KYVREN_KEYSTORE` o `~/.android/kyvren.keystore`) la APK sale firmada
con la clave debug de la máquina y no instala sobre una firmada con la llave propia. La llave de
KYVREN es suya, distinta de la de Switch One: no mezclarlas.

Ojo con los releases: KYVREN descarga el entorno de `releases/latest` de este repo, igual que
Switch One. Un release nuevo marcado como latest tiene que llevar también las tres partes
`environment-*.pkg`, o ambas apps se quedan sin entorno que descargar.

## Estado

Beta. La capa universal y esta interfaz todavía no corrieron juntas en un teléfono real: la
primera prueba es instalar KYVREN, completar el primer arranque (archivos, entorno, prod.keys),
agregar Celeste y jugar sin perfil. Si algo falla, el registro del juego (detalle → Compartir
registro) dice qué pidió el juego y qué faltó.
