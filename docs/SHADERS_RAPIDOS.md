# Recompilación universal KYVREN: un solo método, completo o reanudable

Método único desde el 2026-12-15 (`porter/recompiler.py`), para todos los
juegos, con perfil o universales. Los métodos anteriores (traducción
tradicional como ruta separada, shaders al vuelo con bundle vacío/parcial y
paquete sin shaders best-effort) están borrados: no hay interruptor para
volver a ellos.

1. **Inventario sellado.** Antes de traducir se sella qué entró: paquete del
   split (archivos y bytes) más capturas en corrida, con manifiesto atómico
   `recompiler-manifest.json` por fase. Si el sistema mata la preparación, el
   registro dice en qué fase del método murió.
2. **Supervisor acotado.** Workers y lote salen de la memoria libre y la
   temperatura del SoC (máximo 4 en el teléfono). Si el sistema mata un
   intento (señal, memoria, timeout), el supervisor baja a la mitad de
   workers y de lote y retoma del checkpoint, hasta 3 intentos; un error
   ordinario de traducción no se reintenta. El checkpoint y las capturas se
   conservan en disco hasta verificar el bundle entero: más espacio, a
   propósito, a cambio de no perder trabajo ni congelar el teléfono.
3. **Puerta de listo.** Solo un bundle completo verificado (todos los shaders
   del inventario) se marca listo, se sella y se publica en la caché
   compartida. Vacío o parcial es preparación incompleta reanudable, nunca
   un juego listo a medias. Un bundle completo ya verificado se reutiliza por
   su clave sellada: los paquetes que ya funcionan no se re-traducen.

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
   preparar: retoma del checkpoint»). Vale también para la caché: un bundle incompleto cacheado se descarta y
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

## Corrección 2026-12-13 noche: el crecimiento no escaló, y el checkpoint se destruía

Registro `Mhhusic_0_swbb.zip`: repreparación de más de 1 hora, congelada y cerrada por el
sistema, **sin `android_shaders.log`** — solo stage logs hasta `shader_split` (52.638 shaders).
Memoria del registro: 3.954 MB disponibles de 7.349 MB. Dos causas en el código, no en el
teléfono:

1. **El checkpoint se borraba antes de traducir.** La carpeta se llamaba
   `checkpoint-<clave de entradas>` y la clave incluye el código del exportador: cada
   actualización de la app cambiaba la clave y la preparación borraba sincrónicamente la
   carpeta vieja — hasta ~146.000 archivos chicos (52.682 entradas × 3) en la flash del
   teléfono, sin progreso ni log todavía — y empezaba de cero. Por eso no hay
   `android_shaders.log`: la etapa ni llegó al traductor. Ahora la carpeta es una sola y
   estable por juego (el stem de cada entrada ya hashea el job completo, así que una entrada
   inválida simplemente no se restaura), la carpeta vieja `checkpoint-<clave>` se **adopta**
   por renombre — lo que Edward ya pagó sigue contando — y todo borrado de checkpoint se
   renombra al instante y se elimina en un proceso desacoplado, nunca en el camino de la
   preparación.
2. **Crecer workers overshootó.** La comprobación de crecimiento leía la memoria libre con
   los workers entre lotes y la comparaba con el pico de un hijo ya terminado: seguía
   agregando procesos .NET hasta ocho, contendiendo por 4 núcleos grandes + 4 chicos, swap y
   calor. Resultado medido: más lento que los 4 fijos que terminaron en 39 min esa tarde, y
   cierre del sistema. El plan ahora es el conteo probado que la memoria libre paga al
   empezar (5 con los 3.954 MB del registro), **fijo**, que solo baja si un lote muere.

Además, el scheduler ya no se frena a sí mismo: guardar el checkpoint era serial en el hilo
que repone workers (hashear y enlazar 256 salidas, dos veces con la carpeta compartida)
mientras los workers esperaban; ahora lo hace un pool lateral, solo carpeta local (la
compartida es de solo lectura aquí; el bundle terminado ya viaja por la caché compartida de
bundles), la restauración es paralela, el stem y la huella salen de una sola lectura del
código, los escaneos finales (inputs enteros, inputs de fragmento: 26k + 26k módulos) van en
hijos fork acotados a 4, y el log de cada etapa se vacía línea a línea para que un cierre
deje el progreso alcanzado en el registro compartido.

Expectativa honesta con los números medidos: a 5,6 shaders/s por worker, 5 workers son
~28/s y 52.682 shaders ≈ 31 min de traducción desde cero, menos lo que el checkpoint
adoptado ya tenga. No es una promesa de 15 min: traducir 52 mil shaders por adelantado en
este teléfono cuesta eso; el tiempo que muestra la UI es el medido en vivo.
