# KYVREN

La app de la capa universal: tus juegos se preparan **sin port por juego y sin
perfil** (un único host universal) y corren como código nativo reescrito, con una
interfaz de consola moderna en horizontal, negra y roja. La compatibilidad no es
total: el motor sigue siendo el techo, igual que en el paquete clásico.

Esta es la rama **`kyvren`**: solo KYVREN. La única app que se compila aquí es KYVREN
(módulo `:kyvren` en `android/kyvren`, paquete `com.huevoman77.kyvren`, firma propia).
Switch One vive en la rama `arm` y no forma parte de esta rama.

- **Nombre:** KYVREN (KYV blanco, REN rojo)
- **Icono oficial:** el de los mandos (cuadrado rojo, dos mitades de mando blancas)
- **Interfaz:** tablero de consola — Inicio, Juegos, Favoritos, Historial, Logros,
  Configuración — con juego destacado, portadas de tus propios juegos y fondo
  personalizable.

## Cómo está armada

KYVREN compila el código compartido del motor (mismo namespace `com.nx.android`):
el host universal (`nxnative`), el porter con la ruta universal sin perfil
(`porter/`, `--universal`, `game.cfg`, un único host para todos los juegos), el
entorno descargable y el lanzamiento en el proceso `:play`. Ese código compartido
vive en `android/app/src` y es parte necesaria del motor de KYVREN; su interfaz es
`feature/kyvren/KyvrenRoot.kt`, que `MainActivity` monta según
`BuildConfig.APP_IDENTITY = "kyvren"`.

Todo juego que se agrega o se rehace va por la **capa universal sin perfil**.
Su `filesDir` es su propio sandbox: descarga su propia copia del entorno (las tres
partes de los releases) y tiene sus propios paquetes, guardados y ajustes.
Cada quien trae sus juegos y sus `prod.keys`: el repo no lleva código ni claves
de Nintendo.

## Modo Montaje

KYVREN puede jugar leyendo directo de tu archivo original (NSP/XCI/NSZ/XCZ), sin extraer el
juego entero a disco: elegí tu carpeta de juegos, los juegos aparecen como «Listo para
montar» con su nombre, versión e icono reales, y tocá Jugar. La primera vez hay una
preparación ligera que todavía extrae una vez; después el arranque es directo y en disco solo
queda caché, medible y borrable en Configuración («Caché de montaje»). A diferencia del
paquete clásico, **el archivo original se conserva**: es el juego, y si lo movés KYVREN
ofrece reubicarlo o preparar el paquete clásico. Si un juego no se puede montar, cae al
paquete clásico y lo dice. Montar no cambia la compatibilidad: el motor sigue siendo el
techo. Detalle y límites honestos en [docs/MOUNT_MODE.md](docs/MOUNT_MODE.md) y
[docs/KYVREN.md](docs/KYVREN.md). Estado real: KYVREN ya corrió en un teléfono real
(Huawei Nova 10) y hay releases beta publicados; Wonder llegó a la pantalla de título
por paquete clásico. Montado todavía no pasó del título: el último intento montó el
RomFS y se cerró antes del primer frame, y la corrección de esa causa (selección de la
actualización por CNMT/BKTR) está en esta rama sin probar aún en el teléfono. No hay
fila de compatibilidad de montaje hasta una corrida real que pase del título y juegue.

## Compilar

```bash
bash packaging/android-apk/build_apk.sh release --kyvren
```

La firma sale de las variables `KYVREN_KEYSTORE`, `KYVREN_KEYSTORE_PASSWORD`,
`KYVREN_KEYSTORE_ALIAS` y `KYVREN_KEY_PASSWORD` (defecto:
`~/.android/kyvren.keystore`, alias y contraseñas `kyvren`; en CI, el secreto
`KYVREN_KEYSTORE_B64`). El certificado debe decir **CN=KYVREN**.

La guía completa está en [docs/KYVREN.md](docs/KYVREN.md).
