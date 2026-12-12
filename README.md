# KYVREN

La app de la capa universal: tus juegos corren **sin port y sin perfil**, a velocidad
nativa, con una interfaz de consola moderna en horizontal, negra y roja.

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

## Compilar

```bash
bash packaging/android-apk/build_apk.sh release --kyvren
```

La firma sale de las variables `KYVREN_KEYSTORE`, `KYVREN_KEYSTORE_PASSWORD`,
`KYVREN_KEYSTORE_ALIAS` y `KYVREN_KEY_PASSWORD` (defecto:
`~/.android/kyvren.keystore`, alias y contraseñas `kyvren`; en CI, el secreto
`KYVREN_KEYSTORE_B64`). El certificado debe decir **CN=KYVREN**.

La guía completa está en [docs/KYVREN.md](docs/KYVREN.md).
