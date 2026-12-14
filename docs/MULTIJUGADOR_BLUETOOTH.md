# Multijugador Bluetooth entre dos teléfonos con KYVREN — diseño por fases

Idea de Edward (2026-12-13): dos teléfonos con KYVREN cerca, conectados por
Bluetooth, para jugar de a dos (uno controla un personaje y el amigo otro).
No se implementa a medias en la compilación de la corrección de Ori; esto es
el diseño viable para decidir después, con lo que falta en cada fase.

## Por qué es viable

El motor ya recibe entradas de controles virtuales y de mandos físicos; un
segundo teléfono no necesita emular nada nuevo: solo tiene que enviar el
estado de un mando (botones, sticks, gatillos) al teléfono que corre el
juego, y ese estado se inyecta como el jugador 2. El juego ya sabe jugar de
a dos; KYVREN solo le entrega el segundo mando.

Bluetooth clásico (RFCOMM/SPP) o BLE sirven para ese tráfico: un paquete de
estado de mando son decenas de bytes, y a 60 envíos por segundo sigue siendo
muy poco ancho de banda. La latencia típica de Bluetooth entre teléfonos
cercanos es de milisegundos a decenas de milisegundos: jugable para
plataformas cooperativas, no ideal para juegos de reflejos extremos.

## Fase 1 — Segundo teléfono como control (la base)

- Pantalla «Control remoto» en KYVREN: el teléfono invitado muestra solo los
  controles táctiles a pantalla completa, sin correr el juego.
- Emparejamiento: código corto o QR en el teléfono anfitrión; el invitado lo
  ingresa y se conecta por Bluetooth (permiso de Bluetooth cercano en
  Android 12+, pedido solo al usar la función).
- Protocolo propio y versionado: saludo con versión, estado de mando a
  60 Hz (o solo al cambiar, con heartbeat), ping para medir latencia y
  mostrarla, desconexión limpia que suelta todos los botones.
- El anfitrión inyecta ese estado como jugador 2 en el mismo punto donde hoy
  entran los controles virtuales. Sin tocar el motor ni el juego.

Criterio: Wonder de a dos en el Nova 10, anfitrión corriendo el juego e
invitado solo como control, latencia medida y mostrada.

## Fase 2 — Dos jugadores con identidad

- El invitado manda también su foto de perfil y nombre; el anfitrión los
  muestra en la barra superior («Jugador 2 conectado»).
- Reconexión automática si se corta, y aviso en español si el otro teléfono
  se aleja o cierra la app.
- Soporte de jugador 3 y 4 con más teléfonos, mismo protocolo.

## Fase 3 — Lo que no se promete

- Cada teléfono corriendo su propia copia del juego sincronizada (netplay):
  eso exige sincronizar estado del juego entre dos motores, es otro proyecto
  mucho más frágil y no hace falta para jugar de a dos en el mismo sofá.
- Jugar por internet: posible con el mismo protocolo sobre red, pero suma
  latencia, servidores y cuentas; se decide aparte si algún día se quiere.

## Qué falta decidir antes de construir

1. Permiso de Bluetooth: se pide solo al abrir «Control remoto», nunca al
   arrancar la app.
2. Qué teléfonos invitados se aceptan: cualquier Android con KYVREN, no
   solo Huawei.
3. Si el invitado también puede pausar/abrir el menú, o solo jugar.

Con el sí de Edward se construye la Fase 1 completa y se prueba con dos
teléfonos reales antes de decir que funciona.
