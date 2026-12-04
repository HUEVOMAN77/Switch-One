# Sonda Vulkan de Switch One: biblioteca JNI propia (libvkprobe.so).
#
# Destino en el repo: android/app/src/main/cpp/CMakeLists.txt
# (la sonda vive en android/app/src/main/cpp/jni_vkprobe.c).
#
# Por qué una biblioteca propia y no dentro de libdmhost.so: libdmhost.so es
# un .so por juego que solo existe en el proceso :play y solo se carga al
# lanzar un juego (GameActivity.startGame, System.load por ruta absoluta);
# la sonda tiene que correr en el proceso de la app, sin lanzar nada.
# Ver NOTAS.md en sonda-vulkan/nativa.
#
# Compila con el NDK que ya usa Android Studio: <vulkan/vulkan.h> viene en
# el NDK (API 24+; minSdk es 26). No se enlaza -lvulkan: el cargador se abre
# con dlopen en tiempo de ejecución, como hacen el host y probes/vkprobe.c,
# para que la sonda devuelva null en vez de impedir la carga si el teléfono
# no tiene libvulkan.so.
cmake_minimum_required(VERSION 3.18)
project(vkprobe C)

add_library(vkprobe SHARED jni_vkprobe.c)

set_target_properties(vkprobe PROPERTIES
    C_STANDARD 11
    C_STANDARD_REQUIRED ON
)

target_compile_options(vkprobe PRIVATE
    -Wall -Wextra
    -Werror=implicit-function-declaration
    -Werror=return-type
)

# Android 15 runs some devices with a 16 KB page size: a .so whose LOAD
# segments are only 4 KB aligned cannot be mapped there. targetSdk is 28
# on purpose (see build.gradle.kts), so nothing opts the app into 16 KB
# pages by itself; the flag is explicit here, as in nxnative/dm/android/
# build.py (the host) and packaging/android-apk/build_adrenotools.py (the
# driver loader). Newer NDKs may already default to it, but the explicit
# flag makes the library independent of the toolchain that builds it.
target_link_options(vkprobe PRIVATE
    -Wl,-z,max-page-size=16384
)

target_link_libraries(vkprobe log dl)
