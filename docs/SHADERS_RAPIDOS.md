# Traducción de shaders: rápida y completa, nunca lista a medias

Método vigente desde la corrección del registro de Ori del 2026-12-13
(`Music_0_hh0f.zip`: Ori update v131072, Turnip 710, `DM_ROMFS_ZSTD=1`).

## Lo que probó ese registro

- 52.682 shaders en lotes de 256, 4 procesos a la vez: la traducción tardó
  **2.347 s (39,1 min)**, es decir **22,4 shaders/s** con 4 workers
  (5,6 shaders/s por worker). La compresión del bundle tardó 68 s más.
- Terminó con **48.751 de 52.682** shaders: 3.931 fallaron con
  «shader translator did not complete its batch: » y stderr vacío. Ese es el
  resto de lotes cuyo proceso murió a mitad (un proceso que el sistema mata
  no deja stderr; el mensaje viejo ni siquiera guardaba el código de salida).
- Aun así el paquete se marcó listo: se hizo swap-in del bundle parcial, se
  selló con `complete=False`, se borró el checkpoint y se publicó en la caché
  compartida. Al jugar: frames y audio corriendo, `presents shown 0, no
  image 599`, `draws skipped (no program 27048)`, pantalla negra con música
  y sin controles. Y sin checkpoint, repreparar empezaba de cero.
- En corrida se capturaron 149 shaders que no estaban en el bundle; solo 9
  eran de los 3.931 fallidos. El resto no estaba en el paquete: entran al
  repreparar por el camino `captured_shaders` → `--capture`, que ya existía
  y se verificó (merge al preparar, clave de entrada incluye las capturas).

## La corrección (completo o incompleto reanudable, nunca a medias)

1. **Reintento en lotes más chicos.** Si un lote no completa, solo sus
   shaders sin salida válida se reintentan en mitades, hasta de a uno. Un
   proceso muerto por memoria o un shader que cuelga al traductor cuesta
   solo a sí mismo. Los fallos de un lote que sí completó (shaders no
   soportados, en su resumen) son deterministas y no se reintentan. Cada
   lote tiene timeout generoso: un traductor colgado no congela la
   preparación, reintenta más chico. El error ahora nombra el código de
   salida (`exit -9` = lo mató el sistema).
2. **Nunca listo incompleto.** Si faltan shaders, la preparación queda
   **incompleta reanudable**: no hay swap-in, ni sello, ni borrado del
   checkpoint, ni publicación en caché compartida; el motivo sale en
   español («preparación incompleta: faltan X de Y shaders… Volvé a
   preparar: retoma del checkpoint»). Vale también para el camino universal
   best-effort y para la caché: un bundle incompleto cacheado se descarta y
   un recibo `complete=False` nunca se reutiliza como listo.
3. **Aviso en pantalla.** Si el juego presenta sin imagen y hay draws
   saltados por falta de programa, el host dibuja sobre negro, con los
   controles visibles: «Sin imagen: faltan shaders / El juego corre, pero
   no se puede dibujar. / Volver a preparar el juego en KYVREN.» Un juego
   que muestra imagen nunca entra en ese camino.

## El método de velocidad (meta: 15–30 min para un Ori)

Con los números del registro, sin inventar cifras de teléfono: a 22,4
shaders/s, 52.682 shaders son 39 min. Para 30 min hacen falta 29,3/s
(1,31×) y para 15 min, 58,5/s (2,6×). El cuello no era el lote: era que
solo corrían **4 workers en un teléfono de 8 núcleos**, porque el
presupuesto de 600 MB/worker es una estimación, no una medición.

- **Paralelismo real con memoria medida.** Se arranca en el conteo probado
  (`porter/memory.py jobs()`: lo que la memoria libre paga) y la
  concurrencia **crece hacia un worker por núcleo** mientras el pico medido
  de un proceso traductor terminado (`RUSAGE_CHILDREN`) y la memoria libre
  releída en cada lote digan que otro worker cabe junto a la reserva. Si un
  lote muere, la concurrencia baja. Así no se vuelve al corte por memoria
  de los lotes gigantes ni se dejan núcleos ociosos por una estimación.
  A la tasa medida de Ori, 6 workers serían ~26 min de traducción y 8
  serían ~20 min **si** la memoria y los núcleos chicos dejan escalar así;
  el tiempo que muestra la UI es el medido en vivo, no esta cuenta.
- **Lotes dimensionados por memoria** (`memory.plan` /
  `shader_products.batch_size`, acotados 64–512): con memoria de sobra,
  512 por lote y la mitad de arranques de .NET; con memoria justa, 128
  para que quepan más workers; en el medio, los 256 probados.
- **Nada de trabajo repetido.** Trabajos idénticos bajo claves distintas
  (misma huella de job+código) se traducen una vez y se copian. El
  checkpoint local reanuda tras un corte, y hay una **caché compartida
  entre juegos** (una carpeta por build del traductor, junto a las carpetas
  de build): un shader que otro juego ya tradujo bajo el mismo job se
  reutiliza, y lo de esta corrida queda para el próximo juego.
- **Checkpoint sin copiar gigabytes.** Guardar el checkpoint enlaza
  (hardlink) en vez de copiar cuando el filesystem lo permite: el bundle de
  Ori son 1.245 MB de SPIR-V que ya no se escriben dos veces. El hash de
  integridad se sigue verificando al restaurar.
- **Progreso con tiempo estimado.** Cada línea de progreso lleva la cuenta,
  el tiempo transcurrido y «quedan ~N min» a la tasa medida de la pasada;
  la UI de preparación lo muestra en la nota de la etapa.

## Qué hace Edward con el Ori ya preparado a medias

**Repreparar, no solo jugar.** El bundle actual le faltan 3.931 shaders y
su checkpoint se borró en la corrida vieja, así que la primera repreparación
con esta versión traduce el juego entero (con el método rápido y sumando
los 149 capturados en corrida). Si algo se corta a mitad, la siguiente
repreparación retoma del checkpoint y solo traduce lo que falta. El juego
queda listo solo al 100 %; si no llega, lo dice en español y no se marca
listo.
