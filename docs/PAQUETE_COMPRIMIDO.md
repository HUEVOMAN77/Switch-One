# Paquete comprimido propio (KVPK)

El RomFS de un juego preparado queda en **un solo archivo `romfs.kvpk`** dentro de la
carpeta del paquete, y la extracción completa se poda. Es el camino de ahorro que
reemplaza al Modo Montaje: montar el RomFS desde el dump original falló 5 veces en
real en el teléfono (el lector de contenedores rechazó el montaje una y otra vez),
mientras que la preparación clásica —extraer, preparar módulos y shaders, armar el
paquete— es la que ya funciona (Wonder juega por paquete clásico). KVPK no toca esa
preparación: parte de su resultado, empaqueta el RomFS extraído, lo verifica byte a
byte contra el original y solo con ese OK borra la extracción. Nada de parsear
contenedores Nintendo al jugar: el host lee bloques de un archivo propio.

Se pide con `porter port --romfs-kvpk`. Sin el flag, el comportamiento es idéntico
al de hoy. Con el flag:

1. La preparación clásica corre entera (extracción, módulos, shaders, `game.cfg`).
2. El RomFS extraído se empaqueta en un archivo de paso junto al paquete y se
   verifica byte a byte contra el árbol original (`porter/kvpk_pack.py`).
3. El paquete se arma sin carpeta RomFS y con `DM_ROMFS_KVPK=<ruta a romfs.kvpk>`
   en `env.txt` — nunca `DM_ROMFS_MOUNT`: si también se pidió `--mount-romfs`,
   KVPK gana y el dump no se monta.
4. El archivo verificado entra como `romfs.kvpk` en la carpeta del paquete y
   recién entonces se poda la extracción y su copia `romfs_zstd`.

Si zstd no está disponible en el Python del porter (sin `compression.zstd` de
Python 3.14+ ni `backports.zstd`), si el juego no tiene RomFS extraído, o si
empaquetar/verificar falla, el motivo se dice en el registro y el paquete que se
arma es el clásico, con la extracción intacta. Guardados, módulos, shaders y DLC
no se tocan en ningún caso: la poda es solo el RomFS extraído y su copia zstd.

## Formato KVPK v1

Común a porter, host y app; no cambiar sin subir la versión. Todo little-endian.

- **Header, 128 bytes:** magic `KVPK`, u32 `version=1`, u32 `block_size=262144`,
  u32 `file_count`, u32 `block_count`, u64 `total_raw`, u64 `index_off`,
  u64 `index_len`, `sha256(index)[32]` en offset 44, resto ceros hasta 128.
  `file_count` cuenta las entradas del índice: archivos **y** directorios.
- **Stream virtual:** la concatenación del contenido de los archivos ordenados por
  ruta (posix, sin `/` inicial). Se corta en bloques de `block_size`; cada bloque
  se guarda crudo si zstd no lo achica, si no como un frame zstd. Los bloques van
  contiguos tras el header, en orden.
- **Índice en `index_off`:** primero `file_count` entradas
  `{u16 path_len, path utf8, u64 stream_off, u64 size, u8 kind}` con kind
  0 = archivo, 1 = directorio (directorios con size 0 y ruta sin `/` final; los
  directorios vacíos viajan así y no aportan bytes al stream). Después
  `block_count` entradas `{u64 comp_off, u32 comp_len, u32 raw_len, u8 codec,
  sha256(raw)[32]}` con codec 0 = crudo, 1 = zstd.

El lector valida el paquete entero antes de creerle: magic, versión, que el
índice termine el archivo, su sha256 contra el header, rutas sanas y únicas,
stream contiguo y bloques contiguos entre el header y el índice. Cada bloque se
comprueba contra su sha256 al leerlo. Una lectura al azar descomprime como mucho
los bloques que toca (256 KB cada uno), igual que el NXZR por archivo de
`romfs_pack.py`, pero sin miles de archivos sueltos ni la extracción al lado.

El empaquetado es en streaming (un bloque por hilo en vuelo, ventana acotada) y la
escritura atómica (`.tmp` + rename): si falla, no queda un `romfs.kvpk` válido a
medias. La verificación también es en streaming: índice, entradas contra el árbol
original, sha256 de cada bloque y el stream descomprimido byte a byte contra los
archivos originales.

## Espacio esperado

La ganancia principal no es comprimir mejor que el dump —los NCA ya guardan sus
secciones comprimidas, así que `romfs.kvpk` normalmente pesará más que los NSP de
origen— sino **que la extracción deje de quedarse**: hoy el RomFS extraído
(~15 GB en Wonder) sigue en el teléfono además de su copia `romfs_zstd`, porque el
paquete clásico apunta a una de las dos carpetas. Con KVPK queda solo el archivo
empaquetado.

Cuánto pesa ese archivo depende del juego: los bloques que no achican se guardan
crudos, así que nunca pasa del tamaño extraído más el índice (rutas y hashes, unos
MB en un RomFS grande). Como referencia, las texturas de UI y cartas de
Cardfight!! Vanguard Dear Days 2 comprimen a ~80 % con zstd; un RomFS de texturas
y audio ya comprimido achicará menos. El porter dice los dos tamaños al empaquetar
(`X GB -> Y GB in romfs.kvpk`) y los GB podados al final; esa cifra de poda suma
la extracción y su copia zstd, y los archivos enlazados entre ambas se cuentan dos
veces, así que el espacio realmente liberado puede ser menor.

Durante el empaquetado conviven la extracción y el `romfs.kvpk` de paso: hace
falta espacio libre para el archivo empaquetado antes de que la poda libere la
extracción. Y una preparación posterior del mismo juego vuelve a extraer una vez
(no hay sello de reutilización como el del Modo Montaje): KVPK ahorra el espacio
en reposo, no el trabajo de preparar.
