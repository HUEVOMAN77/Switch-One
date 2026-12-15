# Preparación rápida: meta ~5 min medida, listo solo verificado

Meta de Edward (2026-12-14): la primera preparación en ~5 min en juegos que
no son enormes, 100 % funcional sin repetir los errores de ese día. Es una
**meta medida en el teléfono, no una promesa**: en un juego enorme (Ori:
52.682 shaders) manda el conteo y el ETA a la tasa medida
(`docs/SHADERS_RAPIDOS.md`), y el registro de cada preparación dice cuánto
tardó de verdad y qué se reutilizó.

## Qué no se repite (reutilización)

- Bundle de shaders completo de la caché compartida
  (`universal-shader-cache/bundles`, por clave de contenido) y pool
  compartido de capturas en corrida: ahora también para la ruta clásica, no
  solo la universal. La clave es el contenido de las entradas y el bundle
  pasa el mismo `check_bundle` que uno recién traducido; uno incompleto se
  descarta y se traduce, nunca se marca listo.
- Checkpoint de traducción estable y compartido entre juegos (ya existía):
  retomar no empieza de cero.
- El traductor de shaders preinstalado no se recopia si ya está byte a byte
  (inventario por contenido).

## Excepciones universales aprendidas (con evidencia, sin romper el tope)

La tabla con evidencia sigue con tope 3 por juego
(`porter/universal_exceptions.tsv`, FighterZ ya lo gasta con su trío
`tex_*`). Lo aprendido de una corrida va a `universal-recovery.tsv`, que no
gasta ese tope, y solo con la evidencia que el host ya registra:

- **Escena negra `tex_*`**: presents mostrados y draws reales con la sonda
  tardía (present ≥ 600) casi sin píxeles → `tex_flush_upload`,
  `tex_dirty_upload`, `tex_cpu_uncached`. Una pantalla de carga no aprende.
  Si el juego ya los trae (FighterZ), no se duplica nada.
- **Driver seguro**: crash antes de mostrar imagen → se apaga el driver
  automático (`NX2A_DRIVER_AUTO=system`); el manual del jugador siempre gana
  y la caída al driver del sistema en la app sigue como estaba.
- **Alfa de present y audio SDK 4**: ya son universales en el host (alfa
  forzado a 1 y composite OPAQUE; SDK 4 renderizado directo). Un registro
  viejo que aún los muestre deja la nota y la repreparación con el host
  actual es la corrección; no se inventa una excepción por juego.
- Ya existían: heap, SDK online, shaders capturados.

Wonder no se toca: sin escena negra ni crash en su registro, nada de esto se
le aplica, y su paquete clásico queda como estaba.

## Verificación final antes de marcar listo

`porter/prep_verify.py`, al final de `data()`: manifiesto presente, `env.txt`
sin driver automático contradictorio ni audio silenciado, excepciones
llegadas a `game.cfg`, bundle completo según su reporte. Un problema
estructural **no marca listo** y la preparación falla con el motivo en
español. El registro `verificacion-preparacion.txt` viaja en el paquete con
el tiempo medido, lo reutilizado y las notas.

Imagen y audio reales solo los prueba jugarlo en el teléfono: si una corrida
anterior lo probó (frame probe, audren), el registro lo dice con la
evidencia; si no, dice «sin verificar en el teléfono todavía». Nunca un
100 % que nadie vio.

## Progreso honesto con ETA

El porter ya calculaba el ETA a la tasa del último minuto y la app lo
tiraba: ahora `PortEvents` lo lee, `PortProgress.etaText` lo dice («quedan
~N min», redondeando para arriba) junto a la nota de etapa, y la nota de
shaders lo agrega desde los segundos medidos de la pasada. Sin tasa medida
(poco avance o pocos segundos) no hay ETA: queda el conteo solo.
