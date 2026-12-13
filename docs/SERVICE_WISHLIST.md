# SERVICE_WISHLIST — qué servicios faltan, según las corridas reales

Generado por `porter/service_wishlist.py` (KYVREN 1.2, Fase 3) desde la
evidencia de corridas reales: `run-summary.json` + registro del host, tal
como salen de «Compartir registro». No editar a mano: se regenera con
`python3 -m porter.service_wishlist <zips o carpetas> --out docs/SERVICE_WISHLIST.md`.
Nada aquí está marcado resuelto: un servicio sale de esta lista cuando una
corrida real posterior ya no lo llama, no antes.

## Evidencia leída

- Fuentes: `Hollow_Knight__Silksong-log_1_9czt.zip`, `Super_Mario_Bros._Wonder-log_0_ctd2.zip`, `Super_Mario_Bros._Wonder-log_0_yhtw.zip`.
- Corridas: 6 en 2 título(s); 6 terminaron mal (fallo o salida sin dibujar), 0 salieron bien, 0 interrumpidas, 0 de desenlace desconocido.

| Juego | Modo | Desenlace | Frames | fps medio | Stubs llamados | Imports sin implementación |
|---|---|---|---|---|---|---|
| Hollow Knight: Silksong (010013C00E930000) | mount | exited (salida temprana) | 0 | — | 0 | 0 |
| Hollow Knight: Silksong (010013C00E930000) | mount | exited (salida temprana) | 0 | — | 0 | 0 |
| Super Mario Bros. Wonder (010015100B514000) | package | crashed (fallo) | 383 | 37.15 | 0 | 0 |
| Super Mario Bros. Wonder (010015100B514000) | package | crashed (fallo) | 3065 | 25.87 | 0 | 0 |
| Super Mario Bros. Wonder (010015100B514000) | mount | crashed (fallo) | 0 | — | 0 | 0 |
| Super Mario Bros. Wonder (010015100B514000) | mount | crashed (fallo) | 0 | — | 0 | 0 |

## Ranking: stubs que los juegos llamaron y la capa no implementa

**Ningún stub llamado en la evidencia leída.** Con cero stubs llamados no
hay candidato top-1 que implementar sin inventar: los fallos de estas
corridas no vinieron de un servicio faltante que el juego haya pedido,
o la corrida murió antes de pedirlo. El mecanismo queda listo y el
ranking se llena solo con la primera corrida que llame un stub.

## Importados y nunca llamados (no bloquean: no se rankean)

Ninguno en la evidencia leída.

## Qué evidencia falta y cómo se junta

- Cada corrida nueva aporta si Edward toca «Compartir registro» en ese juego
  después de jugar o de que falle: el zip ya trae `run-summary.json`, el
  anterior (`.prev`) y ambos registros, sin pasos extra. Con esos zips se
  regenera este documento y el ranking se actualiza solo.
- Hacen falta sobre todo corridas de juegos que hoy no arrancan o caen:
  un stub llamado justo antes de un crash es el candidato; un juego que
  corre bien llamando stubs dice qué se puede implementar sin riesgo.
- Una sola corrida no alcanza para declarar un servicio «el que bloquea»:
  el peso en fallos y los títulos distintos son la señal, y la confirmación
  es siempre la corrida posterior a implementarlo.
