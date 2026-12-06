# BC → ASTC/ETC2: nota de diseño (Fase 0)

Base: `arm @ d2431b18` (run #164 en verde). Solo lectura + este documento:
ningún código de producción en esta fase.

> Idioma: este documento va en español latino neutro (ustedes), como la
> misión y la práctica del fork. Los comentarios de código nuevos van en
> inglés (AGENTS.md §6) y los commits en español (decisión de Edward, como
> en la misión impecable). AGENTS.md §6 y CONTRIBUTING.md regla 3 piden
> inglés en todo, incluidos los commits; la misión ordena español y el fork
> ya trabaja así. Se deja constancia del conflicto, no se resuelve aquí.

## 0. Resumen

Los juegos de Switch usan texturas BC (BC1/BC3/BC4/BC5/BC6H/BC7). Adreno las
lee nativamente; Mali/Immortalis, Xclipse y PowerVR no. Hoy, en esas GPU, el
host decodifica BC → RGBA8 en la CPU: lento y 4 a 8 veces más memoria
(`gfx_vk_tex.c:130-131`).

El diseño elegido (único, sin alternativas en esta misión): transcodificación
en tiempo de ejecución, en el path de subida/creación de texturas del backend
Vulkan (`gfx_vk`), SOLO para juegos NVN. No es en tiempo de porteo, no se
reescribe el RomFS, no se toca el path OpenGL ES (`gl_android.c`).

Regla de oro de la integración: **`vk_fmt()` es la única fuente de verdad
del formato de una textura.** La decisión de transcodificar vive ahí, y todo
lo demás (vistas, copias, resolves, blits, subidas) la recibe ya resuelta.
Si la decisión se tomara en otro sitio, los consumidores verían dos formatos
distintos para la misma textura y se romperían entre ellos.

Hallazgo principal de esta fase (ver §5, riesgo R1): la regla "ASTC primero"
que hoy tienen el stub (`nvn_transcode.h`) y el predictor de la app
(`TextureTranscodePolicy`) **rompe el path de dibujar dentro de texturas BC
de 8 bytes por bloque** (BC1/BC4). El destino debe elegirse por formato
conservando los bytes por bloque, no por una regla global. ETC2/EAC cubre
todos los BC LDR conservando el tamaño de bloque; ASTC queda para BC7
(calidad) y para BC2/BC3 (16 bytes, donde también conserva el tamaño).

## 1. El path exacto hoy (leído, no supuesto)

Todas las líneas son de `arm @ d2431b18`, verificadas contra el head vivo
(`settings.tsv` L380 y `gfx_vk_tex.c` L81-96 leídas en vivo; el resto, contra
el árbol de verificación en ese mismo head).

### 1.1 Resolución de formato: `vk_fmt()` — el punto de integración

`nxnative/dm/android/gfx_vk_tex.c:97-143` (`const vkfmt_t *vk_fmt(int f)`).

- La tabla `FT[0x9D]` (L25-51) mapea el número de formato NVN al `VkFormat`:
  `0x41` → BC1_RGB, BC1_RGBA, BC2, BC3 (+ variantes SRGB); `0x49` → BC4,
  BC5, BC7, BC6H. Los ASTC nativos del juego (`0x79`-`0x94`) se calculan en
  L104 (`VK_FORMAT_ASTC_4x4_UNORM_BLOCK + 2*k ...`). **NVN no tiene
  formatos ETC2**: ETC2 existe en el host solo como destino de transcode,
  así que su `VkFormat` no puede salir de `FT` ni de `nvn_fmt_bpb()`; la
  tabla de mapeo de la transcodificación (§4) lo lleva ella misma.
- El resultado se cachea por formato NVN en `g_fmt[]`/`g_fmt_done[]`
  (L96-101): la resolución de un formato se calcula una vez por ejecución.
  **Consecuencia: la decisión de transcodificar queda congelada en la
  primera resolución de cada formato BC.** Cambiar `DM_VK_TEX_TRANSCODE`
  en caliente (una línea `env` del menú de pausa) no aplica hasta reiniciar.
- El branch sin BC, L129-132:
  ```c
  if (o->compressed && o->vk >= VK_FORMAT_BC1_RGB_UNORM_BLOCK &&
      o->vk <= VK_FORMAT_BC7_SRGB_BLOCK && !V.has_bc) {
      VkFormat bc = o->vk; bc_target(o); o->compressed = 0;
      VKLOG("texture format %#x ...: the device has no BC textures, decoded on the CPU into VkFormat %d", f, bc, o->vk);
  }
  ```
  Este es el sitio donde la transcodificación se engancha en la Fase 1:
  antes de llamar a `bc_target()`, si el setting está activo y el destino
  está soportado, resolver al formato destino en vez de al decodificado.
- `bc_target()` (L63-80) reescribe `o->vk` al formato decodificado
  (RGBA8/R8/R8G8/R16G16B16A16_SFLOAT según el BC), pone `o->dec` (1-11) y
  `o->dbpp`, y deja `o->compressed = 0`.
- `vkfmt_t` (`nxnative/dm/android/gfx_vk.h:116`):
  ```c
  typedef struct { VkFormat vk; VkComponentMapping swz; uint8_t kind;
      uint8_t depth, stencil, compressed, is_int, is_sint, bw, bh, bpb, dec, dbpp; } vkfmt_t;
  ```
  El comentario que lo acompaña lo dice todo: *"dec: a BC format the device
  lacks, decoded on the CPU (gfx_vk_tex.c bc_decode) into vk, dbpp bytes a
  texel; bw, bh and bpb stay the guest's blocks"*. Es decir: hoy, para un
  formato decodificado, `bpb` sigue siendo el del BC original (el del
  huesped), mientras `vk`/`dbpp` son los del formato decodificado.
  **La Fase 1 debe decidir y documentar qué significa `bpb` para un formato
  transcodificado: la propuesta de este diseño es que `bpb` sea el del
  formato DESTINO (el de la imagen), y que el `bpb` origen se saque siempre
  de `nvn_fmt_bpb(nvn_format)` (`nxnative/dm/gfx/nvn/nvn_tex.c:30`), nunca
  de `vkfmt_t`.** Los sitios que usan `f->bpb` como "bloques del huesped"
  hay que auditarlos uno por uno (§3.3); son pocos y están listados.

### 1.2 Decodificación en CPU hoy: `bc_decode()`

`gfx_vk_tex.c:81-94` (`static void bc_decode(...)`), exportada como
`vk_bc_decode()` (L95). Llama a `nvn_bc_decode()` (`nxnative/dm/gfx/tex/
nvn_bc.c`), que usa `bcdec` vendoreado en `nxnative/dm/third_party/bcdec/`
(MIT o Unlicense, 0.985 — ver `THIRD_PARTY_NOTICES.md`). Los formatos NVN
BC son `0x41`-`0x50` (`nvn_bc.h`); `nvn_bc_block_size()` da 8 bytes para
BC1/BC4 y 16 para BC2/BC3/BC5/BC6H/BC7.

Dos call sites de decode en el host (la Fase 1 toca los dos):

1. `pkg_upload_()` (`gfx_vk_tex.c:328`, wrapper con métricas en L323):
   por nivel, capa y rebanada: deswizzlea los bloques BC en scratch
   (`nvn_deswizzle`), y **si `f->dec` está puesto** reserva un buffer
   (`blocks`), decodifica con `bc_decode()` a texels y copia con
   `vkCmdCopyBufferToImage` (`if (blocks) { ... bc_decode(f, blocks, pitch,
   w, h, z, dst); ... }`). Sin `f->dec`, copia los bloques deswizzleados
   directos a la imagen. **Punto de inserción de la transcodificación:
   entre el deswizzle y el `vkCmdCopyBufferToImage`, con dos pitches —
   el de origen (para el deswizzle) y el de destino (para el scratch
   transcodificado y la copia).** Ver §3.2.
2. `copy_b2t()` (`nxnative/dm/android/gfx_vk_exec_copies.inc:25-118`,
   copias buffer ↔ textura): `int decode = f->dec && to_texture` (L55).
   Con `f->dec` y dirección buffer→textura, lee los bloques BC del buffer,
   los decodifica con `vk_bc_decode()` (L87) y copia. Con `f->dec` y
   dirección textura→buffer, **la copia se salta entera con `[RED]`**
   (L56): la imagen guarda RGBA8 y el juego pidió bytes BC, que ya no
   existen. **Punto de inserción y guard nuevo: §3.3 y riesgo R2.**

### 1.3 Creación de la imagen: `img_new()`

`gfx_vk_tex.c:239-310`. Crea la `VkImage` con `f->vk` (el formato ya
resuelto por `vk_fmt()`), `VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT |
VK_IMAGE_CREATE_EXTENDED_USAGE_BIT`, `BLOCK_TEXEL_VIEW_COMPATIBLE_BIT`
si es comprimido, y una lista de formatos con su gemelo sRGB
(`srgb_twin()`, solo RGBA8/BGRA8/A8B8G8R8 — los BC/ETC2/ASTC no tienen
gemelo en la lista, igual que los BC hoy). Para imágenes comprimidas con
`bpb` 8 o 16 añade `COLOR_ATTACHMENT_BIT` si el formato uint de ese tamaño
de bloque lo soporta (L258-260) — es lo que permite dibujar en una textura
BC a través de una vista RGBA32UI/RG32UI (§1.5). `im->fmt = f->vk`,
`im->nvn_format = d->format`: la imagen guarda AMBOS, el NVN y el Vulkan.

`vk_tex_prepare()` (L311): una imagen nueva empieza en ceros, salvo que sea
comprimida ("Block-compressed images can't be cleared; they are always
uploaded"). Una imagen transcodificada sigue siendo comprimida: mismo
comportamiento, sin cambio.

### 1.4 Almacenamiento compartido y aliasing: no cambia

- La clave de almacenamiento (`akey`: pool, offset, descripción) usa el
  formato **NVN** (`vk_tex_()`, L417; `texture_storage_lookup()`, L~190).
  La transcodificación no cambia la clave: dos texturas con el mismo formato
  NVN sobre la misma memoria siguen compartiendo imagen.
- Las familias (`texture_backing_format()`, `texture_family_bit()`) solo
  cubren RGBA8/BGRA8 lineal/sRGB y sus variantes X: `texture_family_bit()`
  devuelve 0 para cualquier BC. **Los BC no participan en familias hoy, y
  la transcodificación no los mete**: la familia se decide por formato NVN,
  no por `VkFormat`.
- El aliasing por solapamiento (`alias_link()`/`alias_check()`) trabaja con
  rangos de memoria (pool/off/size), no con formatos: un alias entre una
  textura BC transcodificada y una RGBA8 sobre la misma memoria se sigue
  detectando igual.
- `t2t_lin_back()` (copies.inc, ~L195) solo actúa con formatos
  descomprimidos de un texel (`f->bw > 1 || f->bh > 1` → return): una
  textura transcodificada (4×4) se salta, igual que una BC hoy.

### 1.5 Dibujar dentro de una textura BC: el path delicado

`vk_tex_view_as()` (`gfx_vk_tex.c:721`), con dos mecanismos que la
transcodificación debe respetar:

- **Stand-in** (`bc_standin_ok()`, L711; creación en L739-753): si el juego
  dibuja en una imagen BC a través de una vista descomprimida de su mismo
  tamaño de bloque (un texel por bloque), los pases dibujan en una imagen
  stand-in en el formato de la vista, con el tamaño de la imagen en bloques.
  `bc_fill()` y `bc_draw_back()` (`gfx_vk_exec_passes.inc:403` y `:413`;
  llamadas al final del pase en `:445` y antes del pase en `:610`) copian
  los bloques imagen → buffer → stand-in y de vuelta. **Estas copias
  mueven bytes opacos** (`bc_region()` calcula el tamaño con el `bpb` del
  formato del stand-in): son agnósticas al formato comprimido de la imagen,
  siempre que el stand-in tenga las dimensiones de la imagen en bloques
  (4×4 para BC, ETC2 y ASTC por igual) y cada nivel sea entero en bloques
  (lo que `bc_standin_ok()` ya exige). La transcodificación no las rompe.
- **Las dos guardas que SÍ dependen del tamaño de bloque**:
  `bc_standin_ok()` exige `cf->bpb == vf->bpb` (el `bpb` del formato de la
  imagen igual al del formato de la vista), y `block_view` (L796) exige
  `f->bpb == imf->bpb` para mantener la vista en el formato
  descomprimido (si no, la vista toma el formato de la imagen: una vista
  comprimida como attachment, en la que nada puede dibujar). **Este es el
  riesgo R1 (§5)**: un BC de 8 bytes transcodificado a ASTC 4×4 (16 bytes)
  rompe estas dos guardas para los juegos que dibujan en esa textura
  (caso documentado: el ruido BC4 de Breath of the Wild, y los cubos de
  reflejo BC3 de Mario Kart 8 Deluxe — BC3 tiene 16 bytes, a ese no le
  afecta; los afectados son BC1/BC4).
- `DM_VK_BC_DRAW` (settings.tsv L273, `profile`, `start`): 0 dibuja en la
  imagen misma, 1 stand-in para 3D, 2 para toda imagen BC. La
  transcodificación no cambia este switch.

### 1.6 Transferencias: el "formato lógico"

`docs/ARCHITECTURE.md` L30-44 (sección de texturas, bajo "Layers and their
rules"): las transferencias usan el formato lógico de la textura; las copias
de igual formato preservan bytes; los resolves/blits sRGB usan temporales en
el formato lógico; los clears de backing compartido usan el override de
formato de la vista.

En código (`gfx_vk_exec_copies.inc`):

- `copy_t2t()` (L202): resuelve `sf = vk_fmt(src)`, `df = vk_fmt(dst)`
  (L243). Copia de igual formato y tamaño → `vkCmdCopyImage` (exige
  `sf->vk == df->vk`, L~300). Blit → exige `BLIT_SRC`/`BLIT_DST` en
  `sf->vk`/`df->vk` (L~280): **los formatos comprimidos no se pueden
  blitear en Vulkan; un blit entre dos texturas transcodificadas se salta
  con `[RED]` 75, exactamente igual que un blit entre dos BC hoy** (riesgo
  R3: sin regresión, pero documentado).
- Resolve: `s->fmt == d->fmt` → `vkCmdResolveImage` directo; si no, temporal
  en el formato lógico (`transfer_image()`, L162) con copia de vuelta.
  Los comprimidos no son MSAA, así que un resolve no involucra BC.
- El path de temporales (`if (s->fmt != sf->vk)` / `if (d->fmt != df->vk)`,
  L~305): crea una imagen temporal en el formato lógico y copia de vuelta.
  **Bajo el diseño A (§3.1), `im->fmt == vk_fmt(nvn_format)->vk` siempre,
  así que este path no se dispara para una textura transcodificada** (igual
  que hoy no se dispara para una BC decodificada: `im->fmt` es el RGBA8
  resuelto). La Fase 1 debe verificarlo con un test de transferencias (R5).
- `clear_tex()` (L321): `vkCmdClearColorImage` sobre la imagen. Verificar
  en Fase 1 si es válido para ETC2/ASTC (R4): hoy el caso solo se ejerce
  con RGBA8 decodificado o BC nativo.

### 1.7 Dónde se leen las capacidades de la GPU

`nxnative/dm/android/gfx_vk_core.c:332`:
```c
V.has_bc = ff.features.textureCompressionBC;
V.has_astc = ff.features.textureCompressionASTC_LDR;
```
`V` es `vkdev_t` (`gfx_vk.h:60`): tiene `has_bc` y `has_astc`, pero **NO
tiene `has_etc2`** (la sonda de la app sí lo mide: `jni_vkprobe.c:377`,
`ff.features.textureCompressionETC2`; `VulkanProbeResult.kt:56`). La Fase 1
debe añadir `has_etc2` a `V` en ese mismo sitio.

`DM_VK_X_BC_CPU=1` (settings.tsv L396, `debug`, `start`) fuerza
`V.has_bc = 0` (`gfx_vk_core.c:334`): el Y700 se hace pasar por un teléfono
sin BC. **El gate de la transcodificación debe leer `V.has_bc` (que ya
incluye el override), no el feature crudo**: así el path transcodificado se
puede probar en un Adreno sin un Mali (R9, §8).

### 1.8 El lado de la app (ya existe, no se toca en la Fase 0)

- Predictor: `TextureTranscodePolicy.decide()` (`android/app/src/main/java/
  com/nx/android/domain/TextureTranscodePolicy.kt`): el destino se decide
  POR FAMILIA DE FORMATOS (Fase 5, R1): BC7/BC6H a ASTC, BC1–BC5 a ETC2 o
  EAC, MIXED cuando el controlador tiene ASTC y ETC2; sin medir no decide
  (`null` = "no comprobado"). BC6H exige ASTC HDR, que la sonda de la app
  no mide: el host lo comprueba al arrancar. El documento advierte: es la
  decisión del host la que vale (con el controlador ACTIVO, sistema o
  Turnip); la sonda solo mide el del sistema.
- Strings (`values-es/strings.xml:1592-1600`, `values/strings.xml:1556-1564`,
  `values-zh/strings.xml:1532-1540`): `tex_predict_astc`,
  `tex_predict_etc2`, `tex_predict_mixed` (nueva, Fase 5),
  `tex_predict_off_bc`, `tex_predict_off_gl`, `tex_predict_off_none`,
  `tex_predict_off_unknown`, `tex_transcode_allow` y
  `tex_transcode_allow_hint` (dice el mapeo por formato, la primera vez
  más lenta y la caché en disco desde la Fase 5).
- El portador escribe `DM_VK_TEX_TRANSCODE=1` en `env.txt` solo con el
  toggle activo y solo para juegos NVN (`porter/phone_port.py:488-499`
  `texture_env()`; `:516`). El chequeo fail-fast de porteo lo valida
  (`check_env_early()`, `tests/test_settings.py:82-100`, clase
  `PortEnvFailFast`).

### 1.9 Tests que ya cubren el path

- `tests/test_bc_decode.py`: compila el `bc_decode()` real de
  `gfx_vk_tex.c` + `nvn_bc.c` y lo compara con los decodificadores BC
  independientes de Pillow (`'bcn'`), tolerancia ≤ 1 por texel; incluye
  bloques borde (5×3×2), pitches no compactos y truncado. **Patrón a seguir
  en la Fase 1 para el roundtrip** — con una advertencia (R8, §8): Pillow
  solo decodifica BC; para ETC2/ASTC el harness necesita otro decodificador
  independiente.
- `tests/test_vk_cpu_texture.py`: ejercita `cpu_content_tex()` con una
  `vkfmt_t` simulada. Una textura con `dec=1` se sube en el primer uso
  aunque el pool sea `CPU_NO_ACCESS`. Una textura transcodificada
  (`compressed=1, dec=0`) cae en el caso `bc={1,0,0}` que el test ya
  cubre: no hace falta cambiar este test, pero la Fase 1 debe añadir el
  caso transcodificado explícito.
- `tests/test_settings.py:39-42` (`test_every_row_is_read_somewhere`): ver §2.

## 2. El setting `DM_VK_TEX_TRANSCODE`: estado honesto

Fila `nxnative/dm/settings.tsv:380` (leída en vivo en `arm @ d2431b18`):

```
DM_VK_TEX_TRANSCODE  bool  0  porter  ?  gfx_vk_tex.c
1 = the host transcodes BC textures to ASTC/ETC2 at upload instead of
decoding them on the CPU (porter --texture-transcode, NVN games only);
RESERVED: no reader yet — nvn_bc_transcode() returns -1 and the host
still decodes on the CPU until the transcoder lands
(nxnative/dm/gfx/tex/nvn_transcode.h)
```

- Scope `porter`: el portador puede escribirlo en `env.txt` (y lo hace);
  un perfil no puede (el test `test_profiles_set_only_profile_switches`
  lo rechazaría). Tipo `bool`, default `0`.
- Columna "when read" = **`?`** (230 de 431 filas la tienen así; 121 dicen
  `start`, 74 `live`). La Fase 1 debe ponerla a `start` cuando añada el
  lector: el setting se lee una vez al arrancar y la decisión queda
  congelada (§1.1, §3.1).
- **Corrección honesta a la misión**: la misión dice que
  `tests/test_settings.py` "exige que el host lo lea". Lo que el test exige
  exactamente es que el NOMBRE entrecomillado aparezca en alguna fuente del
  core (`test_every_row_is_read_somewhere`, L39-42: `dead = [n for n in
  self.reg if f'"{n}"' not in text]`). Hoy lo satisface el `#define
  NVN_TEX_TRANSCODE_ENV "DM_VK_TEX_TRANSCODE"` de
  `nxnative/dm/gfx/tex/nvn_transcode.h:73`. Es una mención, no una lectura:
  **hoy NO hay ningún `getenv("DM_VK_TEX_TRANSCODE")` en el host**
  (verificado: 0 menciones en `gfx_vk_tex.c`; el único `getenv` con ese
  nombre está en el comentario del stub, L32). El lector real es trabajo
  de la Fase 1, no algo que ya exista. El test seguirá pasando cuando el
  lector llegue (el nombre seguirá en las fuentes), y la columna "when
  read" pasará de `?` a `start`.
- El stub (`nxnative/dm/gfx/tex/nvn_transcode.h`, completo, 60+ líneas de
  comentario + 3 funciones inline): `nvn_tex_transcode_target(has_astc,
  has_etc2)` (ASTC primero), `nvn_tex_transcode_format_ok(format, target)`
  (BC6H siempre fuera: HDR, sin destino LDR), y `nvn_bc_transcode(...)`
  con la firma exacta de `nvn_bc_decode()` que **hoy devuelve -1** ("not
  available") y hace que el llamador decodifique por CPU. El stub ya
  documenta el call site (`gfx_vk_tex.c`, `bc_decode`, L82-96) y el mapeo
  por formato. La Fase 1 rellena el cuerpo del stub con la misma firma y
  el mismo contrato (0 = éxito, -1 = fallback a CPU).

## 3. Dónde se integra (el diseño)

### 3.1 Decisión única: en `vk_fmt()`

La transcodificación se decide en `vk_fmt()` (`gfx_vk_tex.c:97`), junto
al branch sin BC (L129-132), antes de `bc_target()`:

```
si (formato BC && !V.has_bc && transcode_activo() && destino_soportado(formato)):
    resolver al formato destino (vk = ETC2/ASTC, compressed = 1, dec = 0,
    bpb = bpb del destino, bw = bh = 4, marcar transcodificado)
si no:
    bc_target() como hoy (dec = 1, CPU decode)
```

- `transcode_activo()`: `getenv("DM_VK_TEX_TRANSCODE")` con el patrón de
  caché estática del repo (`DM_VK_BC_DRAW`, `DM_VK_UBWC`:
  `static int v = -1; if (v < 0) { ... }`). Ojo: `dm_settings.h:18`
  redefine `getenv` como caché por call-site (se re-busca solo tras un
  `setenv`); la decisión efectiva queda congelada por el cacheo de `g_fmt`
  de todos modos (§1.1). Documentarlo en el comentario del lector.
- `destino_soportado(formato)`: por formato destino, `vkGetPhysicalDevice-
  FormatProperties` con `SAMPLED_IMAGE_BIT | TRANSFER_DST_BIT` en
  `optimalTilingFeatures` (el patrón que `img_new()` ya usa para decidir
  usages, y `vk_fmt()` para 0x39/0x33/0x31). Cachear el resultado por
  formato destino (no preguntar al driver por cada textura). Si el destino
  no está soportado → fallback a CPU decode con `[RED]` (no crashear, no
  crear la imagen en un formato que no se puede muestrear).
- `V.has_etc2` nuevo en `vkdev_t` (`gfx_vk.h:60`), leído en
  `gfx_vk_core.c:332` junto a `has_bc`/`has_astc`. El gate usa `V.has_bc`
  (con el override `DM_VK_X_BC_CPU` incluido), no el feature crudo.
- `vkimg_t` gana un marcador `transcoded` (p. ej. `uint8_t transcoded;`
  junto a `fixed_fmt` en `gfx_vk.h:122-152`): lo necesita el guard de
  `copy_b2t` (§3.3) y los logs de diagnóstico. `im->fmt` sigue siendo
  `f->vk` (el destino), `im->nvn_format` sigue siendo el NVN: nada cambia
  en la clave de almacenamiento ni en el aliasing.
- El comentario de `vkfmt_t` (`gfx_vk.h:115-116`) se actualiza en la Fase 1:
  para un formato transcodificado, `bpb` es el del formato destino y `dec`
  es 0; el `bpb` origen se obtiene de `nvn_fmt_bpb(nvn_format)`.

### 3.2 Subida: `pkg_upload_()` con dos pitches

En `pkg_upload_()` (`gfx_vk_tex.c:328`):

- Hoy: `pitch = bx * f->bpb` es a la vez el pitch del deswizzle (origen) y
  el de la copia (destino), porque sin transcode coinciden. Con transcode
  difieren cuando el `bpb` cambia (BC1 8 → ASTC 16).
- Nuevo flujo por nivel/capa: deswizzlear con el pitch de **origen**
  (`nvn_fmt_bpb(nvn_format)`), transcodificar bloque a bloque al scratch
  de **destino** (pitch destino, `nvn_bc_transcode()` con la firma del
  stub), y `vkCmdCopyBufferToImage` con el buffer destino y las
  dimensiones en texels. Si `nvn_bc_transcode()` devuelve -1 en algún
  bloque → abortar el nivel y caer al path `bc_decode()` entero de esa
  textura (no mezclar mitades transcodificadas y decodificadas en la misma
  imagen), con una línea `[RED]`.
- Las métricas ya existen y no se tocan: `g_pkg_n`, `g_pkg_bytes`,
  `g_pkg_ns` (tiempo de CPU de subida por textura) son la base del
  benchmark de la Fase 4.
- Bloques borde (texturas no múltiplo de 4): el transcodificador recibe el
  bloque 4×4 decodificado completo (lo que `bcdec` ya produce, con el
  recorte solo al escribir — `nvn_bc.c`); los texels de relleno se codifican
  también y nunca se muestrean (fuera del extent). Verificar con un test
  de borde 5×3 como el de `test_bc_decode.py` (R7).

### 3.3 Copias buffer ↔ textura: segundo punto + guard nuevo

En `copy_b2t()` (`gfx_vk_exec_copies.inc:25-118`):

- Buffer → textura con textura transcodificada: el buffer trae bloques BC
  del huesped; hay que transcodificarlos en CPU antes del
  `vkCmdCopyBufferToImage` (el mismo `nvn_bc_transcode()`, con el pitch
  origen del buffer y el pitch destino de la imagen). Sin esto, se copiarían
  bytes BC en una imagen ETC2/ASTC: basura silenciosa.
- Textura → buffer con textura transcodificada: **guard nuevo, obligatorio**.
  Hoy el skip `if (f->dec && !to_texture)` (L56) no se dispara porque
  `f->dec` es 0; sin guard, `vkCmdCopyImageToBuffer` copiaría bytes
  ETC2/ASTC en un buffer que el juego lee como BC. La Fase 1 añade
  `if (im->transcoded && !to_texture) { VKRED_ONCE(...); return; }`, mismo
  comportamiento que hoy para los decodificados (R2).
- El resto de `copy_b2t` (spans, `copy_buffer_span()`) usa `f->bpb` para el
  lado de la IMAGEN: con el diseño A (§3.1) eso ya es el `bpb` destino,
  correcto. El lado del BUFFER usa el `bpb` origen (vía `nvn_fmt_bpb`),
  como el branch `decode` ya hace con `f->bpb` (que para `dec` es el del
  huesped).

### 3.4 Lo que NO cambia

- `copy_t2t()` y los resolves/blits: ven el formato destino en ambos lados
  (vía `vk_fmt`), así que una copia entre dos texturas del mismo formato NVN
  sigue siendo de igual formato (`sf->vk == df->vk`) y preserva bytes. El
  path de temporales (`s->fmt != sf->vk`) no se dispara para transcodificadas
  (R5: verificar con test).
- `vk_tex_view_as()` / stand-in / `bc_fill()` / `bc_draw_back()`: agnósticos
  al formato comprimido (§1.5), salvo las guardas de `bpb` (R1).
- `vk_tex_prepare()`, `vk_tex_sweep()`, `evict_overlaps()`, `cpu_content_tex()`:
  sin cambio. `cpu_content_tex()` ya trata igual una textura comprimida y una
  transcodificada (`compressed=1, dec=0`).
- Familias, aliasing, `t2t_lin_back()`, clears de backing: §1.4/§1.6.
- El path OpenGL (`gl_android.c`), `targetSdk` 28, `minSdk` 26, los
  `porter/*.py` verbatim: no se tocan.

## 4. Tabla de mapeo BC → ETC2/ASTC

Bloque 4×4 en origen y destino siempre. La columna "bpb" es lo que decide
el destino (R1): el destino conserva los bytes por bloque del origen para
no romper el dibujo dentro de la textura.

| NVN | Formato | bpb origen | Destino ETC2/EAC | bpb | Destino ASTC 4×4 | bpb | Nota |
|---|---|---|---|---|---|---|---|
| 0x41, 0x45 | BC1 RGB (+SRGB) | 8 | ETC2 RGB8 (`VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK` / `_SRGB_BLOCK`) | 8 | — (16, rompe bpb) | 16 | ASTC no vale aquí: cambiaría el bpb |
| 0x42, 0x46 | BC1 RGBA (+SRGB, alfa 1 bit) | 8 | ETC2 RGB8A1 (`VK_FORMAT_ETC2_R8G8B8A1_UNORM_BLOCK` / `_SRGB_BLOCK`) | 8 | — (16, rompe bpb) | 16 | Punch-through: ETC2 A1, no RGBA8 |
| 0x43, 0x47 | BC2 (+SRGB) | 16 | ETC2 RGBA8 (`VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK` / `_SRGB_BLOCK`) | 16 | ASTC 4×4 RGBA | 16 | Ambos conservan bpb |
| 0x44, 0x48 | BC3 (+SRGB) | 16 | ETC2 RGBA8 | 16 | ASTC 4×4 RGBA | 16 | Ambos conservan bpb |
| 0x49 | BC4 UNORM | 8 | EAC R11 (`VK_FORMAT_EAC_R11_UNORM_BLOCK`) | 8 | — (16, rompe bpb) | 16 | R replicado en RGBA si fuera ASTC |
| 0x4a | BC4 SNORM | 8 | EAC R11 SNORM (`VK_FORMAT_EAC_R11_SNORM_BLOCK`) | 8 | — | 16 | Igual |
| 0x4b | BC5 UNORM | 16 | EAC RG11 (`VK_FORMAT_EAC_R11G11_UNORM_BLOCK`) | 16 | ASTC 4×4 RGBA | 16 | Ambos conservan bpb |
| 0x4c | BC5 SNORM | 16 | EAC RG11 SNORM (`VK_FORMAT_EAC_R11G11_SNORM_BLOCK`) | 16 | ASTC 4×4 RGBA | 16 | Igual |
| 0x4d, 0x4e | BC7 (+SRGB) | 16 | ETC2 RGBA8 (con pérdida de calidad frente a BC7) | 16 | **ASTC 4×4 RGBA (preferido)** | 16 | Fase 3 (hecha): ASTC es el destino |
| 0x4f, 0x50 | BC6H UFLOAT/SFLOAT | 16 | — | — | **ASTC 4×4 HDR SFLOAT** | 16 | Fase 3 (hecha): ASTC HDR; el gate exige `textureCompressionASTC_HDR` |

- sRGB: el destino usa su variante `_SRGB_BLOCK` cuando el origen es SRGB;
  la vista hace la conversión, igual que hoy hace `bc_decode()` (los bytes
  del bloque se preservan; `nvn_bc.h`: "sRGB bytes are preserved; the image
  view does the conversion").
- Memoria: BC1 → ETC2 RGB mantiene 4 bpp (igual que BC1, frente a 32 bpp
  de RGBA8); BC3 → ETC2 RGBA mantiene 8 bpp; ASTC 4×4 = 8 bpp. El texto
  comprimido sigue comprimido.
- BC6H ya no queda fuera: la Fase 3 abrió el path ASTC HDR (decisión que esta nota dejaba abierta).
  `nvn_tex_transcode_dst()` devuelve ASTC para BC6H cuando el dispositivo tiene ASTC, y el gate
  (`tex_transcode_dst_for`) exige además `textureCompressionASTC_HDR`; sin él, BC6H sigue en CPU
  decode a RGBA16F. El cap se sondea donde realmente vive: en `VkPhysicalDeviceVulkan13Features`
  en dispositivos Vulkan 1.3, y en el struct de `VK_EXT_texture_compression_astc_hdr` en dispositivos
  anteriores (`gfx_vk_core.c` sigue el patrón de `has_dynrender`); no es miembro de
  `VkPhysicalDeviceFeatures` (la Fase 3 lo leyó de ahí por error y el CI lo cazó). Limitación del formato, no del wrapper: ASTC HDR no representa valores negativos
  (sus endpoints LNS son sin signo), así que astcenc los clamp a 0 — un BC6H SFLOAT con texels negativos
  pierde esos valores (los demás canales sobreviven exactos); en la práctica los negativos en contenido
  HDR de juegos son raros y pequeños. `bc_target()` sigue decodificando a RGBA16F cuando no hay transcode.
- La tabla de arriba es la que la Fase 1 implementa. **Revisión obligada
  del stub**: `nvn_tex_transcode_target()` hoy devuelve ASTC primero para
  todo; con esta tabla, la elección es por formato, no global. La Fase 1
  debe reescribir esa función (o sustituirla por una por formato) y
  documentar el cambio en su comentario.
- **Fase 2 (hecha):** la tabla ya cubre BC2 → ETC2 RGBA8 (mismo path que
  BC3), BC4 UNORM → EAC R11 y BC5 UNORM → EAC RG11, con el encoder EAC de
  etcpak (`CompressEacR`/`CompressEacRg`, por bloque, con NEON en
  `ProcessAlpha_ETC2`). Dos filas de la tabla quedan en CPU decode: BC4/BC5
  SNORM, porque el EAC de etcpak es UNORM-only (entrada uint8, mínimo de
  error sin signo) y no hay encoder EAC SNORM en el set vendoreado; BC1
  RGBA sigue esperando un encoder ETC2 RGB8A1, que tampoco existe en el set
  vendoreado. `copy_b2t()` deriva el destino del formato de la imagen, así
  que las copias buffer → textura de BC4/BC5 transcodificadas también
  funcionan (Fase 1 solo conocía los destinos ETC2).
- **Fase 3 (hecha):** la tabla ya cubre BC7 → ASTC 4x4 LDR (UNORM/SRGB) y BC6H → ASTC 4x4 HDR
  SFLOAT, con astcenc 6.0.0 vendoreado (`nxnative/dm/third_party/astcenc/`, wrapper `nvn_astc.cpp`,
  contextos cacheados por perfil, preset `ASTCENC_PRE_FASTEST`). El gate exige `textureCompressionASTC_HDR`
  para BC6H. Dos filas de la tabla quedan en CPU decode: BC4/BC5 SNORM (sin encoder EAC SNORM) y BC1
  RGBA (sin encoder ETC2 RGB8A1). `copy_b2t()` deriva el destino ASTC del formato de la imagen, así que
  las copias buffer → textura de BC7/BC6H transcodificadas también funcionan. Benchmark medido en host
  (§8): BC7 3.5 Mpx/s, BC6H 0.7 Mpx/s; la mitigación del coste de BC6H es la caché de la Fase 4.

## 5. Riesgos abiertos

### R1 — Bytes por bloque y dibujar dentro de texturas BC (EL RIESGO)

`bc_standin_ok()` (`gfx_vk_tex.c:711`) y `block_view` (L796) exigen que el
`bpb` del formato de la imagen sea igual al del formato de la vista con la
que el juego dibuja dentro de ella. Un BC de 8 bytes transcodificado a ASTC
4×4 (16 bytes) rompe las dos guardas: el juego que dibuja en esa textura
(Breath of the Wild: ruido BC4; otros: ver el comentario de `vk_tex_view_as`)
caería al path directo con una vista comprimida como attachment, que Vulkan
no permite dibujar. La tabla del §4 lo resuelve eligiendo el destino por
`bpb` (ETC2/EAC para los de 8 bytes, ASTC para los de 16). **Decisión
propuesta: destino por formato con conservación de `bpb`; la regla "ASTC
primero" del stub y de `TextureTranscodePolicy` queda revisada en la Fase 1
(y el predictor de la app en la Fase 5: su "destino ASTC" es una predicción
a nivel de dispositivo, no por formato — hay que reescribirlo o hacerlo por
formato, no dejarlo mentir).** Si la Fase 1 encuentra un juego que dibuja
en un BC1/BC4 y el destino ETC2 no está soportado en ese dispositivo,
ese formato cae a CPU decode (fallback), nunca a ASTC.

### R2 — Copia textura → buffer de una transcodificada

Sin guard nuevo, `copy_b2t()` copiaría bytes ETC2/ASTC donde el juego espera
BC: basura silenciosa, peor que el skip actual. Guard obligatorio en la
Fase 1 (§3.3), con `[RED]`, mismo comportamiento que hoy para los
decodificados.

### R3 — Blits entre texturas comprimidas

Vulkan no permite blitear formatos comprimidos. Un blit entre dos texturas
transcodificadas se salta con `[RED]` 75, igual que un blit entre dos BC
hoy. Sin regresión, pero hay que documentarlo: un juego que haga blit
BC→BC de distinto tamaño seguirá sin hacerlo. No es un objetivo de esta
misión arreglarlo (haría falta un blit por GPU vía temporal descomprimido,
fuera de alcance).

### R4 — Clears de imágenes comprimidas

`clear_tex()` (`gfx_vk_exec_copies.inc:321`) llama `vkCmdClearColorImage`
sobre la imagen. Verificar en la Fase 1 si es válido para ETC2/ASTC en los
drivers destino (hoy el caso solo se ejerce con RGBA8 decodificado o BC
nativo). Si no lo es, saltar con `[RED]` como las demás transferencias
imposibles.

### R5 — Formato de la imagen vs formato lógico en transferencias

Bajo el diseño A, `im->fmt == vk_fmt(nvn_format)->vk` siempre, y el path de
temporales (`s->fmt != sf->vk`) no se dispara para transcodificadas. Es una
afirmación del diseño, no un hecho medido: la Fase 1 lo verifica con un test
de transferencias (copia t2t entre dos texturas transcodificadas del mismo
formato y un blit que se salta).

### R6 — Familias y aliasing

Sin cambio (§1.4): las familias se deciden por formato NVN y el aliasing
por rangos de memoria. Verificar en la Fase 1 que un alias entre una
textura BC transcodificada y una RGBA8 sobre la misma memoria se sigue
detectando (el test de alias existe: `tests/vk_texture_aliases.c`).

### R7 — Bloques borde y mipmaps

El transcodificador recibe el bloque 4×4 decodificado completo; los texels
de relleno se codifican y nunca se muestrean. Verificar con un test de borde
(5×3) como el de `test_bc_decode.py`, y con mipmaps (cada nivel se
transcodifica por separado en `pkg_upload_()`).

### R8 — El encoder es image-level, el transcode es block-level

etcpak y astcenc comprimen imágenes RGBA enteras; el transcode trabaja
bloque a bloque sobre bloques BC. La Fase 1 debe verificar cómo se usa cada
encoder por bloque (contexto persistente + scratch 4×4, o adaptar su
función interna de bloque), y medirlo. Basis Universal es el único de los
tres diseñado para esto (su transcoder `.DDS` lee BC1-7 y escribe
ASTC/ETC2). Ver §6.

### R9 — Probar sin un Mali

`DM_VK_X_BC_CPU=1` fuerza `V.has_bc = 0` en un Adreno (el Y700): el path
transcodificado se ejerce con el driver Adreno, que sí soporta ETC2/ASTC.
Sirve para verificar función, logs y memoria; NO sirve para medir el
rendimiento que tendrá en un Mali (otro driver, otra velocidad de encode).
El benchmark real es en Mali/Dimensity (Fase 4).

### R10 — Rendimiento del encode en frío

El encode por bloque puede ser más lento que el decode. La caché de la Fase
4 lo amortiza en el segundo arranque; el gate de la Fase 4 es no empeorar el
framerate de forma inaceptable. Si el modo rápido de astcenc no da para
tiempo real, se usa un perfil de encode más ligero o solo caché. Ninguna
caída de framerate se acepta sin documentarla y mitigarla.

## 6. Encoder elegido y por qué

Licencias verificadas en las fuentes reales (no de memoria) el 2026-12-05:

| Encoder | Licencia verificada | Origen | Para qué |
|---|---|---|---|
| **etcpak 2.1** | **BSD-3-Clause** (Copyright 2013-2022, Bartosz Taudul; texto de la licencia citado en los `COPYRIGHT.txt` de Godot y en terceros avisos) | https://github.com/wolfpld/etcpak | ETC2/EAC (Fase 1/2) |
| **astcenc 6.0.0** | **Apache-2.0** (ARM-software/astc-encoder, head `a16dfe1`; `LICENSE.txt` leído en la Fase 3, no de memoria) | https://github.com/ARM-software/astc-encoder | ASTC 4×4 LDR/HDR (Fase 3) |
| **Basis Universal** | **Apache-2.0** (BinomialLLC/basis_universal; transcoder en un solo `.cpp` sin dependencias de terceros) | https://github.com/BinomialLLC/basis_universal | Transcodificador BC→ASTC/ETC2 (candidato principal) |

Matices honestos:

- **etcpak**: GitHub marca su licencia como "Other (NOASSERTION)" — el
  `LICENSE.txt` existe en el repo pero GitHub no lo reconoce automáticamente.
  La Fase 1 debe leer ese archivo textual del vendoreo y registrarlo
  exactamente (no fiarse de este resumen). Su forma pública es un compresor
  de imágenes enteras (benchmarks del README: ETC2 single-thread 356 Mpx/s
  en Ryzen 9 7950X, 101 Mpx/s en Apple M3 Max — números x86/Apple, NO
  ARM64). Su reuso por bloque 4×4 debe verificarse en la Fase 1 (leer
  `ProcessRGB.hpp` / `ProcessDxtc.hpp`); si su función de bloque no es
  separable, hay que adaptar su interior (la licencia BSD lo permite) o
  descartarlo para el transcode.
- **astcenc**: API a nivel de imagen (`astcenc_compress_image`) con contexto
  persistente y presets `fastest`/`fast`/`medium`/`thorough`/`exhaustive`.
  Para usarlo por bloque hace falta un contexto persistente y una imagen
  scratch 4×4 por bloque, con benchmark obligatorio (Fase 3). Es el
  encoder de referencia de ASTC y el único con soporte HDR serio (BC6H).
  Verificado en la Fase 3: versión 6.0.0, C++20 obligatorio, NEON en
  `astcenc_vecmathlib_neon_4.h`, preset `ASTCENC_PRE_FASTEST` en el wrapper
  `nvn_astc.cpp` (un contexto cacheado por perfil: LDR, LDR_SRGB, HDR).
  Limitación medida: ASTC HDR no representa valores negativos (endpoints
  LNS sin signo), así que astcenc los clamp a 0 (ver §4, BC6H).
- **Basis Universal (recomendación principal para el motor de transcode)**:
  su transcoder v2.5 lee archivos `.DDS` en BC1-7 y transcodifica a ASTC
  LDR 4×4 (casi sin pérdida) y a ETC1/2 en tiempo real — es decir, ya hace
  exactamente BC→ASTC/ETC2 desde datos de bloque, que es lo que el propio
  `nvn_transcode.h` llama "the standard one". Es Apache-2.0 y su transcoder
  es un solo `.cpp` sin dependencias. Advertencias: es C++17 y el host es C
  (hace falta un envoltorio C o compilarlo como C++; el build del host es
  `nxnative/dm/android/build.py` — verificar en la Fase 1); el transcoder
  `.DDS` de v2.5 es nuevo y su documentación está en curso; es grande
  (el `.cpp` del transcoder son miles de líneas — vendorear solo lo
  necesario, no el repo entero).
- **Precedente en el repo**: `bcdec` ya está vendoreado en
  `nxnative/dm/third_party/bcdec/` (MIT o Unlicense, 0.985) y se usa desde
  `nvn_bc.c`. El patrón a seguir es ese: directorio propio en
  `nxnative/dm/third_party/`, su archivo de licencia al lado, entrada en
  `nxnative/dm/third_party/README.md` y fila en `THIRD_PARTY_NOTICES.md`
  (tabla Componente | Licencia | Versión | Origen | Texto de licencia).
- Decisión: la Fase 1 evalúa Basis Universal como motor principal (porque
  ya transcodifica BC→ASTC/ETC2) y etcpak como alternativa para ETC2 si el
  transcoder `.DDS` no encaja; la Fase 3 usa astcenc para BC7/BC6H. La
  vendorización es de las Fases 1 y 3, no de esta fase. Ninguna de las tres
  licencias es GPL-incompatible; nada de binarios sin fuente.

## 7. Plan de fallback (intocable)

- Cualquier fallo (formato no mapeado, encoder que devuelve error, destino
  no soportado por `VkFormatProperties`, memoria insuficiente) → `bc_decode()`
  como hoy, con una línea `[RED]` de diagnóstico, sin crashear. Nunca se
  mezcla media textura transcodificada con media decodificada: el fallback
  es por textura entera.
- Con el toggle apagado (`DM_VK_TEX_TRANSCODE=0` o ausente) o con BC nativo
  (`V.has_bc=1`), el comportamiento es byte-idéntico a hoy: mismo `vk_fmt`,
  mismo `pkg_upload_`, mismo `copy_b2t`.
- `DM_VK_X_BC_CPU=1` sigue forzando el CPU decode cuando el transcode está
  apagado (es el override de diagnóstico que ya existe).
- BC6H siempre va por CPU decode (HDR, §4). Un BC con formato NVN fuera de
  `0x41`-`0x50` no se transcodifica (el stub ya lo excluye).

## 8. Plan de benchmark

Lo que ya existe para medir (sin añadir nada): `g_pkg_n`, `g_pkg_bytes`,
`g_pkg_ns` (tiempo de CPU de subida por textura, `pkg_upload()`); `g_img_n`,
`g_img_bytes` (imágenes vivas y sus bytes, `vk_tex_sweep()`); el framerate
del juego (contador FPS de la app).

- **Fase 1** (función, no rendimiento): en el Y700 con `DM_VK_X_BC_CPU=1` +
  `DM_VK_TEX_TRANSCODE=1`, verificar que una textura BC1/BC3 se sube como
  ETC2 (log + `im->fmt` + memoria de texturas ~igual que BC, no 8×), que se
  ve correcta (sin artefactos) y que el fallback con el toggle apagado es
  idéntico a hoy. Roundtrip en CI: BC sintético → ETC2 → decode
  independiente → comparación de píxeles con tolerancia (patrón
  `test_bc_decode.py`). **Advertencia**: Pillow solo decodifica BC; el
  harness de la Fase 1 necesita un decodificador ETC2/ASTC independiente
  (opciones: el decodificador del propio encoder vendoreado — no
  independiente —, o KTX-Software/libktx; decidir en la Fase 1 y
  documentarlo).
- **Fase 4** (caché, medido en host, `tests/bench_bc_cache.py`, mismo host
  que la Fase 3): por textura 1024×1024, decode CPU vs transcode en frío
  (encode + guardado) vs transcode en caliente (carga de la caché):
  BC1→ETC2 8.5 ms / 20.7 ms / 7.9 ms; BC3→ETC2 9.4 ms / 359.5 ms / 15.1 ms;
  BC7→ASTC 19.1 ms / 332.8 ms / 15.0 ms; BC6H→ASTC HDR 204.9 ms / 1526 ms /
  15.1 ms. La caché amortiza el encode en frío en el segundo arranque:
  3× (BC1), 24× (BC3), 22× (BC7), 101× (BC6H); y la textura transcodificada
  ocupa 4×–8× menos memoria que el decode RGBA8/RGBA16F. Gate cumplido en
  host. El benchmark de framerate en Mali/Dimensity real sigue pendiente:
  no hay tal dispositivo en este entorno (el Nova 10 es Adreno con BC
  nativo); el procedimiento exacto está en `transcode-bc/fase4/NOTAS.md`.
- **Fase 3** (medido en host, `tests/bench_bc_astc.py`, AMD EPYC 9D25 x86_64 AVX2, vCPU compartido):
  end-to-end `nvn_bc_transcode()` con `ASTCENC_PRE_FASTEST`: BC7 → ASTC LDR 4.5 µs/bloque (3.5 Mpx/s;
  una textura 1024×1024 cuesta ~300 ms); BC6H → ASTC HDR 22.6 µs/bloque (0.7 Mpx/s; 1024×1024 cuesta
  ~1.5 s). El decode bcdec es 0.3 µs/bloque (BC7) y 2.3–3.3 µs/bloque (BC6H): el encode domina. El alloc
  del contexto HDR cuesta ~53 ms la primera vez, una sola vez por perfil y por arranque. Son números de
  host, no del teléfono: el teléfono corre ARM64 NEON y sus números serán distintos; el benchmark en
  dispositivo real sigue pendiente tras la Fase 4. Mitigación del coste de BC6H: es una sola vez por subida (no por frame) y
  la caché de la Fase 4 lo amortiza entre arranques (medido en host: BC6H 1526 ms en frío, 15.1 ms en caliente); no hay preset más ligero que FASTEST.
- Números de referencia (no del teléfono): etcpak ETC2 single-thread 356
  Mpx/s (Ryzen 7950X) / 101 Mpx/s (M3 Max); BC7 12.1 / 5.47 Mpx/s. Son
  números de escritorio; en ARM64 sigue sin haber números (el benchmark de
  dispositivo real está pendiente tras la Fase 4).

## 9. Qué cambia en cada fase (resumen)

- **Fase 1** — BC1/BC3 → ETC2: `has_etc2` en `V`; lector de
  `DM_VK_TEX_TRANSCODE` (columna "when read" a `start`); transcode en
  `vk_fmt()` + dos pitches en `pkg_upload_()` + guard de `copy_b2t()` +
  marcador `transcoded` en `vkimg_t`; reescritura de
  `nvn_tex_transcode_target()` por formato (§4); encoder vendoreado
  (Basis o etcpak); tests de roundtrip, gating y fallback.
- **Fase 2** — BC4/BC5 → EAC R/RG11: el mapeo ya está en la tabla (§4); el
  trabajo es el encoder EAC (etcpak y Basis lo tienen) + tests. Hecha:
  BC2 → ETC2 RGBA8, BC4 UNORM → EAC R11, BC5 UNORM → EAC RG11 (etcpak);
  BC4/BC5 SNORM quedan en CPU decode (el EAC de etcpak es UNORM-only) y
  BC1 RGBA sigue esperando un encoder RGB8A1.
- **Fase 3** — BC6H/BC7 → ASTC: astcenc 6.0.0 vendoreado; BC7 → ASTC 4×4 LDR (UNORM/SRGB);
  BC6H → ASTC 4×4 HDR (SFLOAT), con gate que exige `textureCompressionASTC_HDR` para BC6H.
  Decisión cerrada (la nota la dejaba abierta): BC6H sí va a ASTC HDR. Limitación documentada:
  ASTC HDR no representa valores negativos (clamp a 0). Benchmark obligatorio hecho (§8):
  BC7 3.5 Mpx/s, BC6H 0.7 Mpx/s en host; mitigación, la caché de la Fase 4. Tests: roundtrip
  BC7/BC6H con decodificador independiente (texcomp ASTC/HDR), gating y fallback (25 tests).
- **Fase 4** — Caché hecha: `nvn_transcode_cache.{h,c}` (hash SHA-256 de
  contenido + formato destino + versión del encoder, un archivo por entrada
  en `$DM_ROOT/tex_transcode_cache/`, escritura atómica, tope 256 MB con
  desalojo por mtime, kill-switch `DM_VK_NOPCACHE`), enganchada dentro de
  `nvn_bc_transcode()`; benchmark de host hecho (§8): la caché amortiza el
  encode en frío 3×–101× en el segundo arranque. El benchmark de framerate
  en Mali/Dimensity real sigue pendiente (sin dispositivo aquí).
- **Fase 5** — App y docs. Hecha: el interruptor de Builds deja de ser
  inerte (sale de `InertControls.ALL`: el host transcodifica desde las
  Fases 1–4) y su hint dice lo que el host hace hoy (mapeo por formato,
  primera vez más lenta, caché en disco); el predictor refleja el estado
  real y su "ASTC primero" se revisa por formato (R1): la decisión es por
  familia — BC7/BC6H a ASTC, BC1–BC5 a ETC2 o EAC, MIXED cuando el
  controlador tiene los dos — y documenta que BC6H exige ASTC HDR, que la
  sonda de la app no mide; README y `CONTRIBUTING.md` Path B dejan de
  decir "Mali/PowerVR no" como limitación absoluta (con el toggle, el host
  transcodifica en Mali/PowerVR); `docs/ARCHITECTURE.md` documenta el
  transcoder, el mapeo, el gating, la caché y el fallback; tests del
  cableado toggle→env.txt→host→transcode (`tests/test_transcode_wiring.py`).
  Sin medir en teléfono real: el benchmark de framerate en Mali/Dimensity
  sigue pendiente.

## 10. Fuentes leídas para esta nota

- `AGENTS.md` (§0 entornos, §2 build, §4 restricciones, §6 idioma, §8
  anti-drift), `CONTRIBUTING.md` (reglas, Path B, Path C), `docs/ARCHITECTURE.md`
  L16-44 (capas; texturas: familias y transferencias con formato lógico),
  L167-181 (Settings).
- `nxnative/dm/android/gfx_vk_tex.c` (FT L25-51, `bc_target` L63-80,
  `bc_decode` L81-94, `vk_fmt` L97-143, `img_new` L239-310,
  `pkg_upload_` L328, `vk_tex_` L417, `cpu_content_tex` L591,
  `bc_standin_ok` L711, `vk_tex_view_as` L721, `block_view` L796),
  `gfx_vk_core.c:332-334` (features), `gfx_vk.h:60,116,122-152` (V,
  `vkfmt_t`, `vkimg_t`), `gfx_vk_exec_copies.inc` (`copy_b2t` L25-118,
  `copy_t2t` L202, `clear_tex` L321), `gfx_vk_exec_passes.inc`
  (`bc_fill` L403, `bc_draw_back` L413).
- `nxnative/dm/gfx/tex/nvn_transcode.h` (stub), `nvn_bc.h`/`nvn_bc.c`
  (decode, bcdec), `nxnative/dm/gfx/nvn/nvn_tex.c:12,30` (`nvn_fmt_bpb`,
  ASTC nativo), `nxnative/dm/settings.tsv:380` (fila, leída en vivo),
  `tests/test_settings.py:32-42,82-100`, `tests/test_bc_decode.py`,
  `tests/test_vk_cpu_texture.py`.
- `porter/phone_port.py:251,488-499,516` (el portador escribe la fila),
  `android/.../TextureTranscodePolicy.kt` (predictor ASTC primero),
  `android/app/src/main/cpp/jni_vkprobe.c:377` (sonda ETC2),
  `values-es/strings.xml:1592-1599` (predict + toggle + hint).
- Licencias: etcpak (BSD-3-Clause, wolfpld/etcpak; GitHub: "Other
  (NOASSERTION)" — leer `LICENSE.txt` en la Fase 1), astcenc 6.0.0
  (Apache-2.0, ARM-software/astc-encoder, head `a16dfe1`, `LICENSE.txt`
  leído en la Fase 3), Basis Universal (Apache-2.0,
  BinomialLLC/basis_universal, transcoder `.DDS` v2.5).
