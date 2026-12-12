<div align="center">

<img src="docs/images/switch-one-logo.svg" height="140" alt="Switch One">

<h1>Switch One</h1>

**NATIVE**

**Tus juegos de Switch, corriendo nativos en Android.**

No es un emulador. Portear, compilar y jugar pasa todo en el teléfono, sin computadora.

[![Stars](https://img.shields.io/github/stars/HUEVOMAN77/nx2androidX?style=social)](https://github.com/HUEVOMAN77/nx2androidX/stargazers)
[![Forks](https://img.shields.io/github/forks/HUEVOMAN77/nx2androidX?style=social)](https://github.com/HUEVOMAN77/nx2androidX/network/members)
[![Issues](https://img.shields.io/github/issues/HUEVOMAN77/nx2androidX?style=flat)](https://github.com/HUEVOMAN77/nx2androidX/issues)
[![License](https://img.shields.io/github/license/HUEVOMAN77/nx2androidX?style=flat&label=license)](LICENSE)

| 🎮 **Juegos** | 📱 **Android + ARM Linux** | 🤖 **Asistente integrado** | 📚 **Guías y documentos** |
|:---:|:---:|:---:|:---:|
| **[<!-- count:ported -->205 / 205<!-- /count --> perfiles](docs/PORT_CHECKLIST.md)**<br>cada juego se puede probar | La APK del teléfono y el lanzador ARM64 Linux (AppImage)<br>una sola cadena de porteo, hecha en el mismo dispositivo | Corre en el entorno Linux del propio dispositivo<br>una base de casos sin conexión que lee los registros sola | [Guía de porteo](docs/PORTING_GUIDE.md) · [Lista completa](docs/PORT_CHECKLIST.md)<br>[Primeros pasos](docs/GETTING_STARTED.md) |

</div>

## ⚠️ Switch One es independiente: no instalen la versión oficial sobre esta app

**Switch One es un fork independiente de nx2Arm, no es la misma app.** Tiene sus propias modificaciones y se actualiza por separado, con mejoras propias que el proyecto original no trae.

Si instalan la versión oficial en lugar de Switch One, **van a perder todo lo que Switch One les da**: la traducción completa a español latino, la interfaz propia en azul noche, menta y dorado, los controles táctiles rediseñados, el contador de FPS en tiempo real, la guía de primer uso, el chequeo de compatibilidad antes de portear, los perfiles técnicos por juego, el arranque seguro con recuperación automática, y todo lo demás que se fue agregando acá.

Switch One se actualiza seguido, con mejoras propias: más optimización, más perfiles de juegos para que más juegos sean compatibles, y nuevas funciones. El catálogo de juegos compatibles crece poco a poco con cada actualización. **Descarguen siempre las actualizaciones desde los [Releases de Switch One](https://github.com/HUEVOMAN77/Switch-One/releases/latest), no desde el repositorio oficial.**

El proyecto original sigue siendo de sus autores, y el trabajo es de ellos (ver [Créditos](#créditos-de-quién-es-este-proyecto)). Pero si quieren lo que ofrece Switch One, quédense con Switch One.

## Créditos: de quién es este proyecto

**Switch One no es un proyecto creado desde cero.** Es un fork, o sea una copia para modificar, de un trabajo que ya existe y que hicieron otras personas:

- **El proyecto original es [nx2android](https://github.com/shirai91/nx2android), de shirai91 (Tung Pham).** Él creó la herramienta que portea un juego de Switch en la PC y arma la APK. Sin su trabajo, nada de esto existiría.
- **La línea para el teléfono es [nx2Arm](https://github.com/zFitness/nx2androidX), de zFitness.** Él llevó esa herramienta al teléfono: la app que portea y juega en el mismo dispositivo, con el motor nxnative de [seedds/nxnative](https://github.com/seedds/nxnative) por debajo.
- **Switch One es el fork de [HUEVOMAN77](https://github.com/HUEVOMAN77).** Nosotros solo tomamos ese trabajo y lo modificamos: lo pasamos todo a español latino, le cambiamos el nombre y el icono, le dimos una interfaz propia en azul noche, menta y dorado, y escribimos este README. **La creación del porteo es de ellos, no nuestra.**

Si querés ver el proyecto original en inglés, está en [zFitness/nx2androidX](https://github.com/zFitness/nx2androidX). Este README está en español latino, que es el idioma de Switch One.

## Qué es Switch One y cómo funciona

Switch One portea tus propios juegos de Switch a Android, de forma nativa: el código arm64 del juego corre en el teléfono, tal cual, con un host que reemplaza los servicios de la consola y los gráficos NVN reproducidos sobre Vulkan. Elegís el archivo del juego, tocás **Portear**, y te queda el paquete de datos del juego, que la app del teléfono corre.

La app es toda la herramienta en el teléfono: portea el juego en el dispositivo y juega el paquete que ella misma hace. Los archivos de juegos que muestra son los tuyos.

**Descargá Switch One directo desde [Releases](https://github.com/HUEVOMAN77/Switch-One/releases/latest):** la APK ya está publicada ahí (versión v0.4.1-alpha05-es-latino), se baja y se instala en el teléfono, sin compilar nada. Si preferís compilarla vos mismo, el código está en la rama principal de este repositorio y se compila en Android Studio. La herramienta para PC se publica en el proyecto original, en nx2android; las dos rutas están en [Cómo se usa](#cómo-se-usa-paso-a-paso).

Traé tus propios archivos de juego y tus `prod.keys`; este repositorio no trae juegos ni claves.

## Qué cambió en esta rama de Android

Esta rama cerró el círculo de "jugarlo en el teléfono": la app pasó de ser solo un reproductor a ser toda la herramienta de porteo.

**La app ahora es toda la herramienta.** Antes el porteo se hacía en la computadora: instalar las herramientas, elegir el archivo, portear, copiar el paquete de datos al teléfono. Ahora el teléfono empieza el porteo solo: elegís un archivo en la pestaña **Compilaciones**, tocás **Iniciar porteo**, el porteo corre en segundo plano (la barra de notificaciones muestra el progreso), el paquete de datos cae en la carpeta de la app y el juego se puede jugar desde la Biblioteca.

La Biblioteca también se simplificó: antes pedía una carpeta para ser la biblioteca y el escaneo era recursivo, una sola carpeta raíz dejaba todo congelado un buen rato. Ahora **la Biblioteca solo tiene los juegos registrados en Compilaciones**, se acabó el escaneo de carpetas, y si está vacía muestra una línea de ayuda en vez de botones.

Lo que trajo la versión actual, en resumen: porteo en el teléfono; un rootfs glibc propio, con las herramientas Linux corriendo en el dispositivo mismo, sin proot, sin root y sin capa de compatibilidad en el medio; la configuración inicial se puede terminar y no se pierde el progreso, y las claves elegidas en el paso tres son las que usa el porteo; el juego es una página de la app; el idioma de la app es chino e inglés en el original, y **español latino en Switch One** (el idioma de cada juego se elige en su página de detalle, uno por uno); guardados que se pueden compartir; el menú propio del juego; manejo de drivers Vulkan (se pueden descargar las compilaciones de Turnip, importar desde un archivo o quitar, en Ajustes); revisión de actualizaciones al iniciar; registros que se pueden compartir; y la APK bajó de 460 MB a unos 272 MB.

### Configuración inicial

El primer arranque camina cuatro pasos: acceso al almacenamiento → entorno → claves → listo. El entorno (rootfs, herramientas de compilación y el runtime de .NET, unos 700 MB) se descomprime una sola vez; las actualizaciones de la app solo traen las herramientas nuevas pequeñas, y ese paso no se repite. Los pasos salteados no son fatales: se pueden completar en Ajustes en cualquier momento, y la Biblioteca dice qué falta.

### Guardados que se pueden compartir

Exportar un guardado lo escribe como paquete en la carpeta de descargas y lo entrega a la hoja de compartir del sistema; importar uno lo toma de cualquier parte, de otro teléfono, de una nube o de las herramientas de guardado de una consola. Al importar se reemplaza el guardado que tiene el juego, así que la app primero exporta ese (una carpeta que termina en `-before-import`), y el panel lista cada paquete y respaldo para restaurar, compartir o borrar.

Un paquete que trae el title ID de otro juego se rechaza, una ruta que apunta fuera de la carpeta se rechaza y el tamaño descomprimido tiene un tope.

### Drivers Vulkan en el teléfono

Los drivers son del jugador, no del paquete: la sección **Driver Vulkan** de Ajustes puede descargarlos (las compilaciones Turnip de Mesa, desde sus propias direcciones), importar uno desde un archivo y quitar uno. Una compilación de Turnip, la de Adreno 8xx, viene dentro de la app: se descomprime sola en la carpeta de la app al arrancar (sin red, sin tocar nada) y queda marcada como la integrada, así que no es para quitarla.

El driver con el que corre un juego se elige en las opciones de ejecución de su página de detalle (**Driver Vulkan**), primero el propio del dispositivo. La elección queda guardada en el `env.txt` del paquete, así que dura, y se aplica la próxima vez que el juego arranca.

---

## Mejoras nuevas de Switch One

> 🧪 **Switch One todavía está en beta, pero en una beta más madura.** Todavía no es un port 100% estable ni la versión oficial, pero sí es jugable. Poco a poco van a ir saliendo nuevas actualizaciones para mejorarlo, hasta lanzar el port oficial con actualizaciones maduras. Esto es lo que ya trae esta beta.

### Para teléfonos con MediaTek Helio, Dimensity y otras GPU Mali

La mayoría de los teléfonos con MediaTek (Helio, Dimensity) usan GPU Mali, y las Mali **no leen texturas comprimidas BC** como las Adreno. Antes eso dejaba los juegos lentos o sin funcionar. Ahora Switch One lo resuelve solo:

- **Transcodificación automática de texturas BC.** Al portear, el auto-perfil mide si tu GPU lee BC: si no la lee, prende la transcodificación sola y el host convierte las texturas BC a ASTC o ETC2 al jugar (BC7 y BC6H a ASTC 4x4, BC1 a ETC2 RGB, BC2 y BC3 a ETC2 RGBA, BC4 a EAC R11 y BC5 a EAC RG11), con caché en disco para no convertir dos veces. Si vos apagaste la opción a mano, se respeta: nunca se prende por encima de tu decisión. En un teléfono Adreno, que ya lee BC, no cambia nada.
- **Lo que todavía se decodifica por CPU:** BC1 con alfa y BC4/BC5 con signo se siguen decodificando por CPU.

### Portear más rápido y sin trabas

- **El host ya viene precompilado.** El teléfono ya no compila todo el host desde cero por cada juego: trae 215 objetos precompilados y solo enlaza lo propio de cada juego. Portear un juego nuevo tarda unos 14 segundos de compilación en vez de unos 54.
- **Auto-perfil:** si el juego no tiene perfil probado, la app lo analiza sola y arma un perfil experimental, con un resumen de lo que encontró.
- **Jugar sin portear (beta):** cualquier juego, sin perfil y sin etapa de porteo. Es la capa universal y todavía es beta: ningún juego está probado así en un teléfono. Cómo se usa, qué esperar y qué hacer si falla está en [Jugar sin portear (beta)](#jugar-sin-portear-beta-de-instalación-limpia-a-jugar), más abajo.
- **Reporte "¿Funcionó?":** al arrancar un juego por primera vez, la app te pregunta si funcionó, para ir registrando qué corre y qué no.
- **Si el porteo falla, te dice por qué:** el reintento muestra el motivo del fallo, y la app reconoce los fallos más comunes para sugerir qué hacer.
- **El análisis ya no se traba en juegos grandes:** el análisis del código del juego se hacía instrucción por instrucción y se quedaba más de 10 minutos sin avanzar en juegos Unity grandes como Hollow Knight: Silksong. Ahora analiza por bloques y termina en 1-2 minutos.
- **Las versiones se ordenan bien:** la base [v0] va primero y [v1.9] queda antes que [v1.10].

### Jugar sin portear (beta): de instalación limpia a jugar

La capa universal recrea el sistema de la consola como una capa fina nativa dentro de Android: el juego cree que está en la consola, su código arm64 corre tal cual en el teléfono y cada llamada al sistema la resuelve la capa. Por eso un juego no necesita perfil ni porteo previo: se elige el archivo y se prueba directo. **Es una beta honesta, no una promesa:** todavía ningún juego fue probado así en un teléfono, así que un juego puede arrancar y jugarse, verse negro o cerrarse. Lo que sí hace la capa es decir en el registro qué pidió el juego y qué faltó, en vez de cerrar en silencio.

**De cero a jugar:**

1. Instalá Switch One y terminá la configuración inicial: acceso al almacenamiento, entorno y tus propias `prod.keys`. Sin claves no arranca ningún juego, tampoco por esta ruta.
2. En **Compilaciones**, elegí el archivo del juego base; la actualización que esté junto a él se empaqueta sola.
3. Marcá **«Jugar sin portear (beta, sin perfil)»** y tocá **Portar**: en esta ruta ese botón solo arma el paquete, sin etapa de porteo. No hay perfil que buscar ni etapa de porteo: las constantes se deducen de los archivos del propio juego, sus shaders se descubren en esos archivos y se traducen en el teléfono, y un único host universal carga el juego desde la **Biblioteca**.
4. Jugá. El sonido y las películas van por las rutas generales de la capa, sin filas de perfil.
5. **Si falla, se ve negro o se cierra:** rehacé el paquete una vez, sin tocar ningún ajuste. Un shader que el juego compila al correr se captura en su primer uso y entra traducido en el siguiente paquete, y si la corrida anterior falló por una causa conocida, el arreglo se lee de su registro y se aplica solo. La caché de shaders es compartida, así que rehacer no pierde lo ya traducido.
6. Si sigue fallando, compartí el registro desde el detalle del juego: ahí dice qué servicio o qué shader faltó. Ese registro es el que convierte un fallo en la siguiente corrección de la capa.

**Lo que todavía no hace, dicho claro:**

- Los juegos que dibujan con **Vulkan** no entran todavía: la capa reproduce NVN y OpenGL ES, y el paquete se rechaza diciéndolo.
- Un shader que ningún archivo trae recién entra en el **siguiente** paquete, no en el mismo draw: la primera corrida puede verse incompleta.
- El sonido o una película pueden quedar en silencio o sin verse en algún juego; la app no se cierra por eso y el registro dice el motivo.
- Si un juego demuestra que necesita un ajuste concreto, es **una sola línea** en la lista de excepciones (`porter/universal_exceptions.tsv`, máximo tres por juego, con su motivo), nunca un perfil entero. Es el único ajuste por juego que existe en esta ruta.
- La ruta de porteo de siempre sigue intacta: un juego con perfil probado se sigue porteando como hasta ahora, y esta beta no la reemplaza hasta que la lista de abajo tenga filas reales.

**Compatibilidad sin perfil** (se genera de `porter/universal_compat.tsv`; una fila es una corrida real en un teléfono real, con su controlador y sus fps):

<!-- universal compat table: made by docs/gen_tables.py from porter/universal_compat.tsv; edit that, not this table -->
_Todavía ningún juego probado sin perfil en un teléfono: la lista está vacía a propósito y se llena solo con corridas reales, con su teléfono, su controlador y sus fps._
<!-- end of the universal compat table -->

### Importar juegos con menos vueltas

- **La pantalla de Compilaciones recuerda tu última carpeta**, así no empezás desde cero cada vez.
- **Escanear carpeta:** lista los archivos de juego de una carpeta agrupados por juego, con el juego base primero.
- **Últimos 5 archivos:** la pantalla muestra los últimos 5 archivos que elegiste, para volver a portearlos sin buscarlos de nuevo.

### Más cosas que trae

- **Búsqueda de mods en Nexus Mods:** buscá mods de un juego desde la app (por ahora solo busca y muestra; instalarlos todavía no).
- **Reintento con archivos dañados:** una opción para reintentar el porteo aunque el archivo tenga partes dañadas.
- **Volumen por juego:** el volumen se guarda por juego (el host todavía no lo lee; se aplica en el próximo arranque).
- **Auditoría completa:** se revisó toda la app y se corrigieron 41 fallos, entre ellos que tocar un juego cerraba la app y el error que hacía fallar el porteo de Real Boxing 2.
- **Asistente integrado:** la app trae un asistente que revisa tus juegos, el entorno y los fallos, y se conecta a cualquier servicio compatible con OpenAI. La clave se escribe en el teléfono y no sale de ahí.
- **Lee NSP, XCI, NSZ y XCZ, de cualquier región.** La consola no tiene región, y el porteo tampoco: solo necesitás tus `prod.keys` y el archivo completo.

## Requisitos

### Android

- **Android 8.0 (API 26) o más nuevo.**
- **1,5 GB libres para empezar:** la APK pesa unos 272 MB, el entorno descomprimido en el primer arranque unos 700 MB, más tus archivos de juego y los paquetes de datos.
- **Una GPU que lea texturas comprimidas BC:** la app se desarrolla y se prueba en Qualcomm **Adreno** (Snapdragon); el dispositivo de prueba es un Lenovo Legion Y700 (Snapdragon 8 Elite, Adreno 830). Xclipse (Exynos 2200 en adelante) también debería leer texturas BC, pero no se probó ningún dispositivo Xclipse.
- **Otras GPU (Mali/Immortalis en Dimensity, PowerVR):** sin probar en un teléfono real con Mali/Dimensity todavía. No leen texturas BC, así que sin transcodificación el runtime las decodifica en el CPU: más lento y con más memoria. **Switch One ya lo resuelve solo:** al portear, el auto-perfil mide si tu GPU lee BC y, si no la lee, prende la transcodificación sola (el host convierte las texturas BC a ASTC o ETC2 al jugar: BC7 y BC6H a ASTC, BC1–BC5 a ETC2 o EAC, con caché en disco); si vos apagaste la opción a mano, se respeta. BC1 con alfa y BC4/BC5 con signo se siguen decodificando por CPU. La herramienta de escritorio todavía las rechaza por nombre al instalar; la ruta del teléfono no. Probalo vos: si un juego corre, contanos en qué dispositivo.

### ARM Linux

**Ubuntu/Debian:** corré esto primero:

```sh
sudo apt-get install -y -qq \
  libsdl3-dev libavcodec-dev libswscale-dev libavutil-dev pkg-config
```

**Arch:** corré esto primero:

```sh
sudo pacman -S --needed --noconfirm \
  sdl3 ffmpeg pkgconf
```

- **Una máquina ARM64 Linux completa** (por ejemplo un contenedor Droidspaces en una tableta DroidDeck), no el rootfs que trae la APK.
- El sistema aporta **glibc, python3, una sesión de escritorio (X11/Wayland)** y un **driver Vulkan** (el juego lo necesita; el lanzador no). Las dependencias de la interfaz están en [launcher/README.md](launcher/README.md) y [packaging/arm-linux/README.md](packaging/arm-linux/README.md): un paquete delgado trae solo el código, uno grueso (`--with-toolchain`) trae las ruedas de Qt, la cadena de clang y el runtime de .NET.
- En una máquina sin FUSE, corréelo extraído: `APPIMAGE_EXTRACT_AND_RUN=1 ./nx2Arm-arm64.AppImage`.
- El flujo del jugador no necesita ADB ni root; ADB es solo un canal de desarrollo y pruebas. Los perfiles vienen del paquete de perfiles del release, o de un paquete grueso que los trae.

### En común

- **Tus propios archivos de juego y tus `prod.keys`**, volcados de tu propia Switch: la herramienta nunca descarga ninguno de los dos, y este proyecto no da ningún método ni enlace para conseguir claves.

## La línea ARM Linux (temprana, entrega de prueba)

Al lado de la app del teléfono hay un segundo frente de este mismo repositorio: un lanzador de escritorio para máquinas ARM64 Linux (una app Qt que se entrega como AppImage), cuya pestaña **Biblioteca** corre los juegos porteados de forma nativa, el mismo host compilado como ELF de Linux, y cuya pestaña **Compilación** corre la misma cadena de porteo en la máquina misma. Esta línea es real pero joven: el runtime se probó en un contenedor Droidspaces con dos juegos (Mario vs. Donkey Kong y 13 Sentinels: Aegis Rim, los dos a 60 fps); el resto del catálogo, el acabado del menú dentro del juego y la migración del empaquetado siguen en progreso. Sus puntos de entrada son [launcher/README.md](launcher/README.md), [launcher/SPEC.md](launcher/SPEC.md) y [packaging/arm-linux/README.md](packaging/arm-linux/README.md). Desde v0.4.1-alpha03 la AppImage va en el mismo tag de release que la APK (la APK sigue siendo el artefacto formal; si la compilación de la AppImage falla, no bloquea la APK).

### Compilar un juego en el lanzador ARM64

La pestaña **Compilación** corre la cadena de porteo en la máquina misma. La AppImage trae lo que el jugador no debería tener que instalar: clang, glslc, el runtime de .NET, las herramientas C# y los módulos Python de la cadena, y la primera tarjeta de la pestaña lista solo lo que la máquina todavía tiene que aportar, con el comando que lo instala (**Copiar el comando de instalación**).

| Pieza | Para qué es | Debian / Ubuntu | Fedora | Arch |
|---|---|---|---|---|
| Encabezados de desarrollo SDL3 | el host de Linux compila contra `SDL3/SDL.h` | `libsdl3-dev` | `SDL3-devel` | `sdl3` |
| Runtime SDL3 | la ventana del juego y la entrada (`libSDL3.so.0`) | `libsdl3-0` (lo trae `libsdl3-dev`) | `SDL3` | `sdl3` |
| Cargador y driver Vulkan | la imagen del juego | `libvulkan1` + el driver de tu GPU (`mesa-vulkan-drivers`, o el del fabricante) | `vulkan-loader` + `mesa-vulkan-drivers` | `vulkan-icd-loader` + `vulkan-radeon` / `vulkan-intel` / el del fabricante |
| Bibliotecas de desarrollo FFmpeg (opcional) | las películas de las escenas; sin ellas el juego corre y sus películas no | `libavcodec-dev libavutil-dev libswscale-dev pkg-config` | `ffmpeg-devel` | `ffmpeg` |

```sh
# Debian / Ubuntu: todo lo que la pestaña Compilación puede pedir en una corrida de paquetes
sudo apt-get install -y libsdl3-dev libvulkan1 mesa-vulkan-drivers \
    libavcodec-dev libavutil-dev libswscale-dev pkg-config
```

Un paquete delgado (una forma AppImage sin la cadena de herramientas) es la excepción: su tarjeta también pide un compilador (`clang` o `gcc`) y `glslc`, porque ahí la máquina es la cadena de herramientas. Una pieza obligatoria que falte detiene la compilación en su etapa de host; una opcional que falte solo quita una función (FFmpeg: sin películas de escenas). La tarjeta vuelve a revisar cuando se lo pedís y nunca bloquea **Iniciar compilación**: la cadena sigue siendo la autoridad y dice por qué en el registro.

---

## Cómo se usa, paso a paso

### Ruta uno: portear en el teléfono (la recomendada)

1. **Instalá la app:** compilá la APK en Android Studio desde la rama `arm` de este repositorio, o descargá la APK de las [Releases](https://github.com/HUEVOMAN77/nx2androidX/releases) si hay una publicada, e instalala con el instalador del sistema.
2. **Primer arranque:** caminá la configuración inicial (acceso al almacenamiento → entorno → claves → listo); el paso del entorno descarga y descomprime unos 700 MB.
3. **Pestaña Compilaciones:** tocá **Elegir un archivo de juego**, elegí el juego base (las actualizaciones y el DLC que están junto a él se empaquetan solos), y tocá **Iniciar porteo**. El porteo corre en segundo plano; la barra de notificaciones muestra el progreso.
4. **Pestaña Biblioteca:** cuando el porteo termina, el paquete de datos está en la Biblioteca; tocá **Ejecutar** y jugá.

Las opciones del porteo están en Compilaciones también: **Juego táctil** (el mando en pantalla empieza oculto), **60 fps** y **Port experimental** (un juego que todavía no está adaptado).

### Ruta dos: portear en una máquina ARM64 Linux (la AppImage)

El paquete de escritorio de este repositorio, para la línea de tabletas DroidDeck y otras máquinas ARM64 Linux: descargá `nx2arm-<versión>-linux-arm64-with-profiles.AppImage` de las [Releases](https://github.com/HUEVOMAN77/Switch-One/releases/latest), dale permiso de ejecución y corrélo; la pestaña **Compilación** portea el juego en la máquina misma, y la **Biblioteca** lo corre. La máquina aporta SDL3, Vulkan y (opcional) FFmpeg; la primera tarjeta de la pestaña Compilación lista lo que falta, con el comando que lo instala (ver [la línea ARM Linux](#la-línea-arm-linux-temprana-entrega-de-prueba)).

### Ruta tres: portear en una PC o una Mac

La herramienta para PC se publica en el proyecto original, en nx2android; las releases de este repositorio traen la APK, el paquete de perfiles y la AppImage ARM64.

1. Descargá `nx2android-<versión>-windows-x64.zip` (Windows), `nx2android-<versión>-macos-arm64.zip` (Mac con Apple silicon), `nx2android-<versión>-linux-x64.zip` (Linux en PC) o `nx2android-<versión>-linux-arm64.zip` (Linux en ARM) de los [Releases de nx2android](https://github.com/shirai91/nx2android/releases/latest), descomprimilo y arrancá **nx2android** (en Mac, mirá primero [packaging/INSTALL.md](packaging/INSTALL.md#1-start-the-app)).
2. Pestaña **Setup**: tocá **Download missing tools** (el NDK de Android, el SDK de .NET y las platform-tools, cerca de 1 GB, de Google y Microsoft), y poné tus **prod.keys**. Cada línea se pone en verde.
3. Pestaña **Port**: elegí la carpeta con los archivos NSP, XCI, NSZ o XCZ del juego (juego base, update, DLC) y tocá **Port**.
4. El porteo deja el paquete de datos del juego (`<Juego>-data/`) en la carpeta del juego. La app del teléfono guarda sus propios paquetes en su carpeta privada y no lee ese: para jugar en el teléfono, porteá el juego en el teléfono (ruta uno).

   No hace falta computadora para nada: la app portea el juego sola, mirá la ruta uno.

### Opciones útiles

- **Un juego que se juega con el tacto:** marcá **Juego táctil** en Compilaciones (teléfono) o en la pestaña Port (PC, `--touch`). El mando en pantalla empieza oculto y cada toque, menos uno en el botón del menú, va al juego; el menú de pausa vuelve a mostrar el mando.
- **Un juego que se pone lento por sus llamadas de dibujo en escenas pesadas:** marcá **Multithread replay** en la pestaña Port (`--mt-replay`). Los comandos Vulkan del juego se graban entonces en un hilo propio. Queda activado hasta que porteés el juego otra vez sin esa opción.
- **Generación de cuadros 2×, experimental:** traé tu propio `Lossless.dll` (un DLL de Lossless Scaling 3.2.2 o más nuevo, con los shaders LSFG 3.1 Performance). En el menú de pausa del juego, abrí la pestaña **Imagen** y elegí **Importar Lossless.dll**; el selector de documentos del sistema lo copia a la carpeta de archivos del juego. También lo podés poner ahí directamente. **Generación de cuadros** queda apagada hasta que la prendas, y no está disponible si el DLL falta o es incompatible. **FPS objetivo** ofrece **60 FPS** (lo normal) y **Sin límite**; el contador de cuadros muestra por separado los cuadros renderizados, mostrados y enviados. Si el DLL desaparece mientras jugás, vuelve la presentación normal y tu ajuste se guarda. La app no trae ningún DLL; el código de la integración tiene licencia MIT y su aviso viaja con la APK.
- **Para acomodar los controles en pantalla:** abrí la pestaña **Mando** del menú de pausa y elegí **Editar diseño**: arrastrá un control para moverlo, pellizcá o usá **− / +** para cambiarle el tamaño. **Guardar** lo deja para la próxima vez y **Cancelar** descarta los cambios. **Ajustar a la cuadrícula** (apagado al principio, y se acuerda) muestra una cuadrícula y pega el centro de cada control a ella mientras arrastrás.
- **El juego se abre desde la página de Biblioteca de la app:** muestra el juego, dónde están sus archivos, y el idioma y el driver Vulkan con los que corre. La acción principal arranca el juego, y las elecciones quedan en el `env.txt` del paquete, así que duran.
- **Para correr un juego con un driver Vulkan que no es el del dispositivo** (Turnip de Mesa en GPU Adreno): poné **Carpeta del driver Vulkan** en la pestaña Port (`--vulkan-driver-dir`); el paquete los lleva todos y la app deja elegir uno, el del dispositivo primero. En el teléfono los drivers se manejan en la sección **Driver Vulkan** de la app, mirá [Drivers Vulkan en el teléfono](#drivers-vulkan-en-el-teléfono).
- **Un juego que se cierra con "AllocateAddressRegion … refused (0x1803)" en su registro** necesita más espacio de direcciones: subí **Espacio de direcciones extra** en la pestaña Port (`--alias-headroom` en la línea de comandos), por ejemplo 16 GB, y después 24 GB. [packaging/INSTALL.md](packaging/INSTALL.md#when-something-goes-wrong) dice más.
- **La app también busca una versión más nueva:** al arrancar revisa la página de releases en silencio, y si hay una versión más nueva abre una ventana que dice qué versión salió y qué cambió. **Más tarde** la guarda hasta el próximo arranque; la pestaña **Ajustes** tiene **Buscar actualizaciones** para revisar cuando quieras. La app no descarga nada sola: la ventana lleva a la página de releases, donde está la APK.
- **Pokémon Legends: Arceus y Pokémon Legends: Z-A guardan sus shaders en archivos comprimidos con Oodle**, que solo el propio decodificador del juego puede abrir. En el teléfono el porteo los decodifica acá, el teléfono es la máquina ARM64 que corre el código del juego, así que no hace falta nada más. En la herramienta de escritorio esa misma decodificación corre en un dispositivo que conectes: tené las platform-tools (adb) de la pestaña Setup, y conectá el dispositivo con la depuración USB prendida antes de tocar **Port**.
- **Texto en chino o coreano que sale como `???`** (la herramienta de PC): elegí una fuente TrueType con esos caracteres como **Fuente del sistema** en la pestaña Port (`--shared-font`, un solo `.ttf`, no un `.ttc`). Va en el paquete de datos; la herramienta no trae ninguna. La fuente también necesita las letras latinas, y una estática es lo más seguro: Super Mario Odyssey se cerraba al arrancar con una fuente variable solo de hangul de un teléfono. `devtools/make_shared_font.py` combina las fuentes que tengas en una sola, por ejemplo la Roboto y la fuente coreana de tu propio teléfono Android con `--adb` (`python devtools/make_shared_font.py --adb -o korean.ttf`).
- **Un juego que lee datos del sistema desde el firmware de la consola** (`sysdata` en su perfil; Mario Kart 8 Deluxe arma las cabezas Mii desde MiiModel; un perfil que lista los títulos de fuente compartida 0100000000000811 y 0100000000000810 necesita la misma carpeta para su texto y sus iconos de botones): la herramienta de PC no puede traer el contenido propio del sistema de la consola. Copiá esos archivos (`.nca`) a una carpeta en la PC y pasala con `--firmware <carpeta>` (o `porter config firmware <carpeta>` una vez). Sin eso se usa el reemplazo vacío del host (las fuentes: la fuente propia de Android e iconos generados).
- **El juego ya está en el dispositivo para un emulador** (la herramienta de PC): la app puede leer los archivos del juego (su RomFS, casi todo su tamaño) desde la carpeta de ese volcado, en vez de una segunda copia: escribí la carpeta RomFS del volcado en el campo **RomFS en el dispositivo** de la app (o pasala con `--romfs-at`) antes de instalar, y tiene que ser la misma versión del juego que el porteo.

## Guardados

**En el teléfono:** la página de Biblioteca → el juego → la página de detalle → **Guardados**. **Exportar los guardados** le pide al administrador de archivos del sistema dónde va el paquete y escribe el guardado ahí como un zip; **Importar los guardados…** toma un zip de cualquier parte que el administrador de archivos pueda ver.

Una importación reemplaza el guardado que tiene el juego, así que la app pregunta antes de hacerlo: el nombre del paquete, y que el progreso que reemplaza no se puede recuperar. Un paquete que trae el title ID de otro juego se rechaza, y el tamaño descomprimido tiene un tope. Si desinstalás la app, se borran sus guardados: sacalos antes.

**En una computadora** (la pestaña **Guardados** de la herramienta de escritorio): los guardados viajan entre el dispositivo y la PC por adb. Una exportación es una carpeta en `Android/data/<paquete>/files/saves/` del dispositivo, los archivos del guardado tal como los copian las herramientas de guardado de una consola, así que un guardado de una consola se importa igual.

## Qué significa cada estado: playable, experimental, wip, boots

En palabras simples, esto es lo que quiere decir cada palabra que vas a ver en la lista de juegos:

- **`playable` — 100% funcional.** El juego se portó y se jugó de principio a fin en el teléfono donde se probó, y funcionó. Es la lista que está más abajo en este README.
- **`experimental` — se intenta portear un juego que todavía no está adaptado.** La app copia el perfil al paquete, escribe un `android.tsv` experimental y trata de compilar. Puede fallar, y el registro dice por qué. Es lo que hace la casilla **Port experimental** en Compilaciones.
- **`wip` — en progreso.** Se puede jugar, pero tiene fallos que todavía se están arreglando. Por ejemplo, Paper Mario: The Thousand-Year Door se puede jugar, pero la luz parpadea y las paredes se ponen negras por un cuadro después de una caída.
- **`boots` — solo arranca.** El juego abre y llega a la pantalla principal, pero todavía no se probó jugarlo de verdad: ni guardar ni una batalla completa.

> ⚠️ **Ojo con esto:** `playable` es en el teléfono potente donde se probó cada juego, casi siempre un teléfono con Adreno 740, 750 u 830 y driver Turnip Vulkan 1.3. No es garantía en todos los teléfonos. En un Huawei Nova 10 (Adreno 642L, Vulkan 1.1, 8 GB de RAM) muchos de estos juegos no arrancan o van lentos, aunque estén en la lista de abajo.

## Cambios de Switch One

Esto es lo que cambió este fork respecto al proyecto original. Todo lo demás, el motor, el porteo y los perfiles, es el trabajo original de shirai91 y zFitness:

- **Nombre nuevo: Switch One, con el eslogan NATIVE** en letras pequeñas abajo, en menta. El nombre de la app era `nx2arm`.
- **Paquete nuevo: `com.huevoman77.switchone`.** La app se instala como una app aparte y no pisa la nx2Arm original. Ojo: arranca vacía, hay que hacer la configuración inicial y descomprimir el entorno de nuevo; los datos de la app vieja no se heredan.
- **Traducción completa a español latino: 1608 cadenas** de la app, más el lanzador. Nada de vosotros ni de vos: ustedes, neutro. El idioma de la app se cambia en Ajustes; el idioma de cada juego se elige en su página de detalle.
- **Interfaz propia:** fondo índigo casi negro `#0A0A1E` con aurora animada en cian `#22D3EE` y violeta `#8B5CF6`, paneles en índigo `#181830`, acento principal en menta `#72F1AF` y dorado `#EECB6C` del icono.
- **Logo visible en la interfaz:** el "1" de Switch One mide 40dp en la cabecera principal y 56dp en la configuración inicial, junto a Switch One + NATIVE.
- **Link de GitHub en la app:** [https://github.com/HUEVOMAN77](https://github.com/HUEVOMAN77) está en Ajustes > Acerca de, última fila, en la esquina inferior derecha. Al tocarlo se abre el perfil en el navegador.
- **Este README:** todo en español latino, con la lista de juegos que funcionan, que está acá abajo.

## Probar más juegos: cómo crece esta lista y qué teléfono hace falta

Esta lista se arma probando los juegos uno por uno, en teléfonos reales. No es un trabajo rápido: cada juego hay que portearlo, jugarlo, comprobar que guarda y que no se cierra, y recién entonces se marca como `playable` y se suma a la tabla de abajo. Por eso la lista crece despacio, y por eso hay juegos que funcionan y todavía no están en ella: que un juego no esté en la lista no quiere decir que no funcione.

Si querés probar más juegos, podés hacerlo vos mismo: porteá un juego que ya tengas y jugalo. Si funciona, reportalo para sumarlo a la lista: abrí un issue de **Game report**, como se explica en [Cómo contribuir](#cómo-contribuir), con el nombre del juego, su versión, tu teléfono, los cuadros por segundo y si usaste el driver Turnip o el del sistema. Eso pone el juego en la lista, con tu nombre.

Qué teléfono hace falta depende del juego:

- **Juegos pesados (3D, mundo abierto, muchos efectos):** hace falta un teléfono de **gama media, gama media alta o gama alta**, con Snapdragon y Adreno, y de ser posible con el driver Turnip Vulkan 1.3. En un teléfono así corre la mayoría de los juegos de la lista.
- **Juegos livianos (2D, puzles, juegos sencillos, pocos efectos):** se pueden probar también en un teléfono de **gama baja**, porque piden pocos recursos. Ahí sí vale la pena probar aunque el teléfono no sea potente.
- **En gama baja, solo juegos que pidan pocos recursos.** Un juego pesado en un teléfono débil no va a funcionar por más que se pruebe: no es un problema del porteo, es el hardware.

Y un aviso honesto: `playable` es en el teléfono donde se probó cada juego, que indica cada fila. En otro teléfono el mismo juego puede ir distinto, mejor o peor. Si probás un juego de la lista y en tu teléfono no funciona, no es que la lista mienta: el resultado depende del teléfono.

Y al revés también pasa: hay juegos que **no están en la lista y corren a 60 fps estables en un Snapdragon 778G**, un procesador ya antiguo. Si tenés un juego que no está en la lista, probalo: si te corre, mandá tu reporte con el juego, la versión, tu teléfono y los cuadros por segundo, y se agrega a la lista para ir mejorando esos puntos.

## Juegos 100% funcionales (playable) — Switch One

Lista verificada el 2026-12-09 en este repositorio, archivo `docs/PORT_CHECKLIST.md` (rama `arm`, commit `0e894746`).

**<!-- count:playable -->69<!-- /count --> de <!-- count:total -->205<!-- /count --> juegos** están marcados como `playable`: se portaron y se jugaron de principio a fin en el dispositivo de prueba que indica cada fila. Los otros <!-- count:other_ported -->136<!-- /count --> portados están en `wip`, `experimental` o `boots` (arrancan pero no están completos), y <!-- count:unported -->0<!-- /count --> perfiles todavía no tienen port para Android. La tabla trae esos 69 más **Paper Mario: The Thousand-Year Door**, que en el original está en `wip` pero sí se puede jugar (la iluminación parpadea); por eso la tabla tiene <!-- count:playable_rows -->70<!-- /count --> filas.

> ⚠️ **Importante:** `playable` es en el dispositivo de prueba de cada fila, casi siempre un teléfono potente con Adreno 740/750/830 y driver Turnip Vulkan 1.3. No es garantía en todos los teléfonos. En un Huawei Nova 10 (Adreno 642L, Vulkan 1.1, 8 GB de RAM) muchos de estos juegos no arrancan o van lentos, aunque estén en esta lista.

> 🍄 **Super Mario Bros. Wonder sí está en la lista:** `010015100B514000`, `playable`, update **1.2.1**, 60 fps con bajadas a 40. Fue probado el 2026-10-29 en un Lenovo Legion Y700 (Snapdragon 8 Elite, Adreno 830, Android 16), con unos 1,1–1,35 GB de uso. Solo vale la **update 1.2.1**; con el juego base solo (v0) solo se probó el mapa del mundo en un Galaxy Z Fold7. En el Nova 10 falla por el hardware, no porque falte el perfil.

<!-- playable table: made by docs/gen_tables.py from the profiles and docs/readme_playable_es.tsv; edit those, not this table -->
| Juego | Title ID | Versión | FPS | Notas |
|---|---|---|---|---|
| 13 Sentinels: Aegis Rim | `01003FC01670C000` | actualización 1.10 | 60 fps | por @shirai91 |
| 13 Sentinels: Aegis Rim (Asia) | `01008D7016438000` | juego base 1.00 | 60 fps | La versión asiática (japonés, coreano, chino) · probado en el Xiaomi 23117RK66C (Android 16) · por @zfitness |
| Advance Wars 1+2: Re-Boot Camp | `0100300012F2A000` | juego base 1.0.0 | 60 fps | 30 fps en batalla, como en Switch · por @shirai91 |
| Animal Crossing: New Horizons | `01006F8002326000` | actualización 3.0.3 | 30 fps | Juego local por Wi-Fi con Switches que usan ldn_mitm (Atmosphère 1.11.2 necesita ldn_mitm 1.21.2) · por @shirai91 |
| Blasphemous 2 | `010040801A4C8000` | actualización 1.0.8 | 60 fps | por @shirai91 |
| Captain Toad: Treasure Tracker | `01009BF0072D4000` | actualización 1.4.2 | 60 fps | por @shirai91 |
| Cardfight!! Vanguard Dear Days 2 | `0100B6F01DAF6000` | actualización 1.7.2 | 30 fps | 30 fps, 60 con la casilla de 60 fps · probado en el AYN Odin 2 con un driver Turnip · por @rospec14 |
| Castlevania: Belmont's Curse | `0100BA4026E94000` | actualización 1.1.0 | 60 fps | por @shirai91 |
| Celeste | `01002B30028F6000` | actualización 1.4.1.1 | 60 fps | por @shirai91 |
| Dark Souls: Remastered | `01004AB00A260000` | actualización 1.0.3 | 30 fps | por @shirai91 |
| Disco Elysium - The Final Cut | `01006C5015E84000` | juego base 1.0.7 | 30 fps | Probado en el Sony XQ-DQ72 y el OnePlus 15 · por @C1oudust |
| Divinity: Original Sin 2 - Definitive Edition | `010027400CDC6000` | actualización 1.0.12 | — | Legion Y700 Gen 4 (Snapdragon 8 Elite, Adreno 830, Android 16) · por @shirai91 |
| Donkey Kong Country Returns HD | `01009D901BC56000` | actualización 1.1.0 | 60 fps | por @shirai91 |
| Final Fantasy Resonance | `0100606026F12000` | actualización 1.0.1 | 60 fps | Versión asiática: probado en el Legion Y700 TB321FU (Adreno 750) con un driver Turnip Vulkan · por @shirai91 |
| FINAL FANTASY RESONANCE (Asian release) | `0100B8A026F14000` | actualización 1.0.1 | — | Lenovo Legion Y700 TB321FU (Snapdragon 8 Gen 3, Adreno 750, Android 16) · por @zFitness |
| Fire Emblem Engage | `0100A6301214E000` | actualización 2.0.0 | 60 fps | Probado en el AYN Thor (Adreno 740) con un driver Turnip Vulkan; el driver propio de Qualcomm dibuja mal los Engage Attacks (#122) · por @intermission88 |
| Fire Emblem: Three Houses | `010055D009F78000` | actualización 1.2.0 | — | Lenovo Legion Y700 TB322FC (Snapdragon 8 Elite, Adreno 830, Android 16) · por @shirai91 |
| FM24 Touch | `01008B101B87A000` | actualización 1.0.1 | 60 fps | OpenGL ES · táctil o con mando · por @shirai91 |
| Football Manager 26 Touch | `0100D4A023450000` | actualización 1.0.2 | 30 fps | Se juega táctil · portear con un driver Turnip Vulkan (la multitud se ve con fallos en el driver de Qualcomm) · por @shirai91 |
| Graveyard Keeper 2 | `0100005027A18000` | actualización 1.0.4 | 60 fps | por @shirai91 |
| Hades II | `0100A00019DE0000` | actualización 1.0 | 60 fps | por @shirai91 |
| Hollow Knight: Silksong | `010013C00E930000` | actualización 1.0.30000 | 60 fps | También 40 fps estables en un Huawei Nova 10 (Snapdragon 778G, Adreno 642L, Vulkan 1.1), versión 1.0.27776, puerto experimental · por @shirai91 |
| Kirby and the Forgotten Land | `01004D300C5AE000` | actualización 1.1.0 | 30 fps | Probado en el AYN Thor (Adreno 740) con un driver Turnip Vulkan · por @DPR |
| Kirby's Return to Dream Land Deluxe | `01006B601380E000` | — | 60 fps | Probado en el AYN Thor (Adreno 740) con un driver Turnip Vulkan · necesita el firmware de tu consola para las fuentes (`--firmware`) · por @DPR |
| Layton's Mystery Journey: Katrielle and the Millionaires' Conspiracy DX+ | `0100FDB00AA80000` | actualización 1.1.0 | — | iQOO 9 V2171A (Snapdragon 8 Gen 1, Adreno 730, Android 15) · por @Bokyer |
| Lonely Mountains: Downhill | `0100A0C00E0DE000` | juego base 1.0.5 | 60 fps | En Retroid Pocket 6 con PurpleVK · en progreso: breve fallo de transición y destellos ocasionales en blanco y negro · por @alexsg91 |
| Mario vs. Donkey Kong | `0100B99019412000` | actualización 1.0.1 | 60 fps | por @shirai91 |
| Mega Man Battle Network Legacy Collection Vol. 1 | `010038E016264000` | actualización 1.0.2 | 60 fps | 60 fps fijos · probado en el AYN Odin 2 (Adreno 740) con un driver Turnip Vulkan (el driver de Qualcomm se cierra o corre a 30) · Battle Network 1, 2 y 3 jugados: guardados, batallas, mapas, galería · los menús del lanzador se dibujan completos desde el segundo porteo con el dispositivo conectado después de una primera ejecución (compila algunos shaders en tiempo de ejecución) · por @rospec14 |
| Mega Man Battle Network Legacy Collection Vol. 2 | `0100734016266000` | actualización 1.0.3 | 60 fps | 60 fps fijos · probado en el AYN Odin 2 (Adreno 740) con un driver Turnip Vulkan · Battle Network 4, 5 y 6 jugados: guardado, carga, batallas, galería · los menús del lanzador se dibujan completos desde el segundo porteo con el dispositivo conectado después de una primera ejecución (compila algunos shaders en tiempo de ejecución) · por @rospec14 |
| Metroid Dread | `010093801237C000` | actualización 2.1.0 | 60 fps | por @shirai91 |
| NEO: The World Ends with You | `010043B013C5C000` | actualización 1.03 | — | por @shirai91 |
| NOBUNAGA'S AMBITION: Shinsei | `01007AB012872000` | actualización 1.0.1 | — | Lenovo Legion Y700 TB321FU (Snapdragon 8 Gen 3, Adreno 750, Android 16) · por @mijuu |
| OCTOPATH TRAVELER 0 | `01005270232F2000` | actualización 1.0.5 | 60 fps | Probado en el AYN Thor (Adreno 740) con un driver Turnip Vulkan · por @intermission88 |
| OCTOPATH TRAVELER 0 (Chinese release) | `01001300232F4000` | actualización 1.0.5 | 60 fps | La versión china y coreana · probado en el Xiaomi 23117RK66C (Android 16) · portear con idioma del juego: chino (simplificado) (`--language zh-Hans`) · por @zFitness |
| OCTOPATH TRAVELER II | `0100A3501946E000` | actualización 1.1.1 | 30 fps | (límite propio del juego) · probado en el Xiaomi 23117RK66C (Android 16, Adreno 750) con un driver Turnip Vulkan · por @zfitness |
| Paper Mario: The Origami King | `0100A3900C3E2000` | actualización 1.0.1 | 60 fps | por @shirai91 |
| Paper Mario: The Thousand-Year Door | `0100ECD018EBE000` | actualización 1.0.1 | 60 fps | En progreso: jugable, pero la iluminación parpadea (las paredes se ponen negras por un cuadro después de una caída) · por @shirai91 |
| Picross S+ | `0100D7B01AE58000` | actualización 1.0.1 | — | Retroid Pocket 6 / PurpleVK · menú y puzle verificados; problemas de renderizado en Mali · por @alexsg91 |
| Pokémon Brilliant Diamond | `0100000011D90000` | actualización 1.3.0 | 60 fps | Probado en el AYN Thor (Adreno 740) con un driver Turnip Vulkan · por @intermission88 |
| Pokémon Legends: Arceus | `01001F5010DFA000` | actualización 1.1.1 | 30 fps | Probado en el AYN Thor (Adreno 740) con un driver Turnip Vulkan · por @shirai91 |
| Pokémon Legends: Z-A | `0100F43008C44000` | actualización 2.0.2 | 30 fps | Probado hasta la estación Lumiose: la ciudad y las batallas aún no se revisaron · por @shirai91 |
| Pokémon Mystery Dungeon Rescue Team DX | `01003D200BAA2000` | actualización 1.0.2 | 30 fps | 30 fps, 60 con la opción de 60 fps · probado en el AYN Odin 2 (Adreno 740) con un driver Turnip Vulkan · por @rospec14 |
| Pokémon Shield | `01008DB008C2C000` | actualización 1.3.2 | 30 fps | (como en Switch; 60 hace que el juego corra al doble de velocidad) · probado en el AYN Odin 2 (Adreno 740) con un driver Turnip Vulkan · probado hasta Postwick y en batallas salvajes · por @rospec14 |
| Pokémon Sword | `0100ABF008968000` | actualización 1.3.2 | 30 fps | (como en Switch; 60 hace que el juego corra al doble de velocidad) · probado en el AYN Odin 2 (Adreno 740) con un driver Turnip Vulkan · probado hasta la Zona Salvaje, batallas salvajes incluidas; el modo portátil se ve borroso (el modo dock es el predeterminado) · por @rospec14 |
| Pokémon Violet | `01008F6008C5E000` | — | — | 4.0.0 AYN Odin 2 (Adreno 740, Android 13, Turnip) · por @rospec14 |
| Rhythm Heaven Groove | `0100D9F01D474000` | juego base 1.0.0 | 60 fps | Probado en el Xiaomi 15 (Adreno 830) · por @Flying-dragon-boxing |
| ROMANCE OF THE THREE KINGDOMS XIV | `0100CD4012DCA000` | actualización 1.1.1 | — | Xiaomi 2410DPN6CC haotian (Snapdragon 8 Elite, Adreno 830, Android 16) · por @shirai91 |
| Silver Pines | `0100D5B026844000` | actualización 1.0.2 | — | POCO X3 Pro (Snapdragon 860, Adreno 640, Android 13), prueba de la comunidad · por @zfitness |
| South Park: The Stick of Truth | `010043600B6A6000` | juego base 1.0.0 | 30 fps | Se necesita un driver Vulkan 1.3 (Turnip incluido en el Adreno 640) · por @Absenti |
| Super Mario 3D World + Bowser's Fury | `010028600EBDA000` | actualización 1.2.2 | 60 fps | Probado en el AYN Thor (Adreno 740) con un driver Turnip Vulkan · por @DPR |
| Super Mario Bros. Wonder | `010015100B514000` | actualización 1.2.1 | 60 fps | Baja a 40 · por @shirai91 |
| Super Mario Odyssey | `0100000000010000` | actualización 1.4.1 | 60 fps | Agita el dispositivo para lanzar a Cappy · por @shirai91 |
| Super Robot Wars 30 | `0100ECB0129BE000` | actualización 1.2.3 | — | Lenovo Legion Y700 TB321FU (Snapdragon 8 Gen 3, Adreno 750, Android 16) · por @mijuu |
| Tales of Berseria Remastered | `01003FD01F22E000` | actualización 1.0.5 | — | (1.0.5) Sony XQ-DQ72 (Adreno 740) y OnePlus 15 (Snapdragon 8 Elite Gen 5) · por @C1oudust |
| Tales of Eternia Remastered | `010006E0230AC000` | actualización 2.0.0 | 60 fps | por @shirai91 |
| Teenage Mutant Ninja Turtles: Shredder's Revenge | `0100BB8017F24000` | actualización 1.0.9 | — | Xiaomi 23117RK66C (Android 16) · por @zFitness |
| The Binding of Isaac: Afterbirth+ | `010021C000B6A000` | actualización 1.7.9b | — | OnePlus 11 CPH2449 (Snapdragon 8 Gen 2, Adreno 740, Android 15) · por @randall-liao |
| The Legend of Zelda: Echoes of Wisdom | `01008CF01BAAC000` | versión 1.1.0 | — | Jugable en Retroid Pocket 6 con PurpleVK · en progreso: pequeños artefactos de transparencia alrededor de las grietas · por @alexsg91 |
| The Legend of Zelda: Link's Awakening | `01006BB00C6F0000` | actualización 1.1.0 | 60 fps | (baja a 30 en cuadros lentos por defecto; descomenta los dos NOP en `patches.py` para mantener 60 en chips rápidos — puede causar tirones y cámara lenta en dispositivos viejos) · probado en el Lenovo TB323FU (Snapdragon 8 Elite Gen 5, Adreno 840) · necesita el firmware de tu consola para las fuentes (`--firmware`): sin ellas el juego se cierra al inicio porque la fuente de respaldo no tiene `U+25A1` · un área nueva puede trabarse mientras carga · por @flowkscai |
| The World Ends with You -Final Remix- | `0100C1500B82E000` | juego base 1.0.0 | 60 fps | Se juega táctil · por @shirai91 |
| Tomodachi Life: Living the Dream | `010051F0207B2000` | actualización 1.0.4 | 60 fps | por @shirai91 |
| Toy Story 3 Complete Edition | `01001DC025BC4000` | actualización 1.0.3 | — | Samsung Galaxy S23 Ultra SM-S918B (Snapdragon 8 Gen 2, Adreno 740, Android 17) · por @christianoguedes |
| Trails in the Sky the 2nd (Korean release) | `0100E8B028B54000` | actualización 1.0.3a | 60 fps | 60 fps en la escena inicial · probado en el Xiaomi 23117RK66C (Android 16, Adreno 750) con un driver Turnip Vulkan · por @zFitness |
| Ultra Kaiju Monster Rancher | `01008E0019388000` | actualización 1.0.1 | 30 fps | (60 hace que el juego corra al doble de velocidad) · probado en el AYN Odin 2 (Adreno 740) con un driver Turnip Vulkan · resolución 3D de modo portátil por defecto, modo dock en el menú de la app · probado en los tutoriales y las batallas · por @rospec14 |
| UNDER NIGHT IN-BIRTH Exe:Late[cl-r] | `010038C00EC34000` | actualización 1.0.3 | 60 fps | por @shirai91 |
| UNDER NIGHT IN-BIRTH II Sys:Celes | `0100BD401D18A000` | actualización 1.42 | 60 fps | por @shirai91 |
| Unpacking | `0100701015846000` | actualización 2.01 | 60 fps | Se juega táctil · por @shirai91 |
| Untitled Goose Game | `010082400BCC6000` | actualización 1.1.2 | 60 fps | por @christianoguedes |
| Viractal: Will You Trust Your Party? | `0100FD501F95A000` | actualización 1.4.5 | — | por @shirai91 |
| Xenoblade Chronicles: Definitive Edition | `0100FF500E34A000` | actualización 2.0.0 | 30 fps | Probado en el AYN Odin 2 con un driver Turnip · probado hasta Colonia 9, el menú de pausa y el guardado: los mapas siguientes aún no se revisaron · la escena baja a 896x504 en peleas pesadas · rara vez se cierra al arrancar (reiniciar) · por @rospec14 |
<!-- end of the playable table -->

Fuente: [docs/PORT_CHECKLIST.md](docs/PORT_CHECKLIST.md) — ahí están también los juegos en `wip`, `experimental` y `boots`, y ningún perfil sin portar: los 205 tienen su `android.tsv`. Esta tabla la genera `docs/gen_tables.py` a partir de los perfiles y de `docs/readme_playable_es.tsv`; si un juego cambia de estado, corre el script.

## Para desarrolladores

Empezá acá: [docs/GETTING_STARTED.md](docs/GETTING_STARTED.md): las herramientas para instalar, los dos ciclos de trabajo (la herramienta de escritorio y la app del teléfono), las pruebas y los pasos para publicar.

Correr desde el repositorio, la línea de comandos, el mapa del repositorio, compilar el paquete, las pruebas y los mensajes de commit: [docs/DEVELOPMENT_GUIDE.md](docs/DEVELOPMENT_GUIDE.md). Cómo está armado por dentro: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Cómo contribuir

Las contribuciones son bienvenidas, y la primera no tiene que ser código.

- **¿Un juego corre en tu dispositivo?** Abrí un issue de **Game report**: el juego, tu dispositivo, la versión y los cuadros por segundo. Eso pone el juego en la lista, con tu nombre.
- **¿Un juego todavía no corre?** Abrí un issue de **Port request**. Algunos juegos no se pueden portear para nada; el issue dice cuáles, para que la próxima persona no pierda una noche con eso.
- **¿Un juego para portear?** [docs/PORTING_GUIDE.md](docs/PORTING_GUIDE.md): todo el flujo, en el teléfono o en una computadora, y no hace falta computadora para nada.
- **¿Código, documentos o traducciones?** [CONTRIBUTING.md](CONTRIBUTING.md): las reglas, el mapa del repositorio, las pruebas y los mensajes de commit.

Todavía en la lista de pendientes, contribuciones de la comunidad bienvenidas:

- [ ] **Decodificación por hardware en Linux**
- [ ] **Trucos y mods**
- [ ] **Más juegos**
- [ ] **Tasa de éxito de las compilaciones**

Una pregunta que no encaje en ninguna plantilla también es bienvenida: el formulario **Question** es el camino. Un juego que corre pasa por el formulario **Game report**, uno que no corre por el formulario **Port request**.

Cada issue empieza desde un formulario: un issue vacío lo cierra un bot, y el comentario en él apunta de vuelta a los formularios.

## Claves y archivos del juego

Leer tus archivos de juego mientras los portea necesita tus `prod.keys`, las claves que usa tu propia consola. Este repositorio y sus releases no tienen claves, ni archivos de juego, ni firmware, ni nada extraído de ellos; la herramienta nunca descarga ninguno de ellos, y este proyecto no da ningún método ni enlace para conseguir claves. Volcá los dos desde tu propia Switch, y no compartas ni las claves ni los paquetes de datos que se armen con ellas.

La herramienta es para correr respaldos personales de los juegos que tenés. Cómo conseguís los archivos del juego y las claves, y si eso es legal donde vivís, es cosa tuya y vos respondés por eso.

Los perfiles de juegos en `nxnative/dm/games/` solo tienen metadatos de interoperación: los hashes que identifican los shaders de un juego, los offsets dentro de un módulo y pedacitos de parche de unos pocos bytes de código máquina que hacen correr una compilación de un juego en particular. Son la información que el host necesita para trabajar con un juego, no el juego mismo.

## Contribuidores

Todos los que están en la historia de este repositorio, y todos los que vienen con un pull request: un juego que se levantó, un error de dispositivo arreglado, un documento corregido. Un reporte de que un juego corre también cuenta.

<!-- ALL-CONTRIBUTORS-LIST:START - Do not remove or modify this section -->
<!-- prettier-ignore-start -->
<!-- markdownlint-disable -->
<table>
  <tbody>
    <tr>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/shirai91"><img src="https://avatars.githubusercontent.com/u/8848513?v=4&size=100" width="100px" height="100px" alt="Tung Pham"/><br /><sub><b>Tung Pham</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=shirai91" title="Code">💻</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=shirai91" title="Documentation">📖</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=shirai91" title="Tests">⚠️</a> <a href="https://github.com/zFitness/nx2androidX/pulls?q=is%3Apr+reviewed-by%3Ashirai91" title="Reviewed Pull Requests">👀</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/zFitness"><img src="https://avatars.githubusercontent.com/u/41500499?v=4&size=100" width="100px" height="100px" alt="zfitness"/><br /><sub><b>zfitness</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=zFitness" title="Code">💻</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=zFitness" title="Documentation">📖</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=zFitness" title="Tests">⚠️</a> <a href="https://github.com/zFitness/nx2androidX/pulls?q=is%3Apr+reviewed-by%3AzFitness" title="Reviewed Pull Requests">👀</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/15622162922"><img src="https://avatars.githubusercontent.com/u/49612681?v=4&size=100" width="100px" height="100px" alt="15622162922"/><br /><sub><b>15622162922</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=15622162922" title="Code">💻</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/mijuu"><img src="https://avatars.githubusercontent.com/u/3092175?v=4&size=100" width="100px" height="100px" alt="Raymond"/><br /><sub><b>Raymond</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=mijuu" title="Code">💻</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=mijuu" title="Tests">⚠️</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/MWadstein"><img src="https://avatars.githubusercontent.com/u/5479920?v=4&size=100" width="100px" height="100px" alt="Mathew Wadstein"/><br /><sub><b>Mathew Wadstein</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=MWadstein" title="Code">💻</a></td>
    </tr>
  </tbody>
</table>

<!-- markdownlint-restore -->
<!-- prettier-ignore-end -->

<!-- ALL-CONTRIBUTORS-LIST:END -->

## Licencia

El código que este repositorio posee y mantiene, el porteador, la app de escritorio, la app del teléfono, el empaquetado, los documentos y el árbol del motor nxnative que este fork mantiene, es GPL-3.0 o posterior: [LICENSE](LICENSE). [NOTICE.md](NOTICE.md) dice qué cubren esos términos, quién tiene el copyright de cada cosa y qué código original continúa este repositorio. El código de terceros en el árbol mantiene su propia licencia; cada componente está listado en [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

La app del teléfono no trae ningún otro componente copyleft: la generación de cuadros no está en esta compilación. Los componentes de terceros que sí usa son permisivos, y cada uno está listado con el texto de su licencia en [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Lo que eso significa para la app está en [android/NOTICE.md](android/NOTICE.md).

## Agradecimientos

Este proyecto es una rama de una familia, y se sostiene en el trabajo de otras personas:

- **[nx2android](https://github.com/shirai91/nx2android)**: el proyecto sobre el que está construido este repositorio: portea un juego en la PC y arma la APK; este repositorio es su lado del teléfono. Sus mantenedores y contribuidores son de donde viene la base de conocimiento del asistente: varios cientos de sus pull requests, destilados en un diagnóstico que viaja con la app.
- **[seedds/nxnative](https://github.com/seedds/nxnative)**: el motor por debajo: el host que reemplaza los servicios de la consola, la reproducción NVN sobre Vulkan, el traductor de shaders y los perfiles de juegos contra los que se levantaron muchos de estos ports. Con licencia MIT en el proyecto original; nuestro fork de él, que vive en `nxnative/`, es GPL-3.0 o posterior como el resto de este repositorio.
- **Los contribuidores de nxnative**: por el motor, las herramientas y los perfiles.
- **Los mantenedores de ambos proyectos originales**: por revisar pull requests de desconocidos y mantener la puerta abierta para una rama como esta.
- **[NX2Apple](https://github.com/LNPANDY/NX2Apple)**: la ruta de Apple del mismo motor: el constructor de macOS y la biblioteca compartida de iPhone y iPad. Gracias por mantener la línea viva en los dispositivos Apple.
- **[BananaNative](https://github.com/Raphix91/BananaNative)**: la rama que lleva el motor a Android y corre algunos juegos de Switch 2 de forma nativa en un teléfono. Gracias por llevarlo más lejos que nosotros.
- **[Mesa](https://www.mesa3d.org/)**: por Turnip, el driver Vulkan que la app puede descargar para GPU Adreno.
- **Lossless Scaling**: por Lossless.dll, el generador de cuadros que la app puede usar; sus recursos no vienen acá ni los descargamos nosotros.
- **Todos los que abrieron un issue, mandaron un parche, escribieron un perfil de juego o tradujeron los documentos**: esta rama también se sostiene en su trabajo.

Todo lo que viene en el árbol mantiene su propia licencia; el índice es [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Marcas

Switch, NVN y los nombres de los juegos en este README son marcas de Nintendo y de sus respectivos editores y desarrolladores; se usan acá solo para identificar los juegos con los que esta herramienta es compatible y para explicar detalles técnicos. La captura es de la propia app, corriendo los archivos de juego del jugador. Este proyecto no está afiliado, respaldado ni patrocinado por ellos.
