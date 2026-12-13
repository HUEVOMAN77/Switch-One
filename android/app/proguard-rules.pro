# Switch One: reglas de R8 para el build de release (isMinifyEnabled + isShrinkResources
# en build.gradle.kts, solo release; debug no se minimiza). Cada regla cita dónde se usa
# el nombre que guarda: si R8 renombra o quita una de estas clases o métodos, el proceso
# de juego (:play) o la sonda Vulkan dejan de resolver sus símbolos JNI por nombre.
#
# Lo que ya guardan las reglas por defecto de AGP (proguard-android-optimize.txt): los
# NOMBRES de los métodos native (-keepclasseswithmembernames class * { native <methods>; }).
# Lo que NO guardan: los nombres de las CLASES que los declaran. Eso es lo que guarda este
# archivo: la JVM resuelve Java_com_nx_android_game_Native_* y Java_org_nx2a_GameFiles_*
# por el nombre binario de la clase y el nombre del método.

# --- JNI por nombre: el proceso de juego ---
# com.nx.android.game.Native (android/app/src/main/java/com/nx/android/game/Native.kt):
# object con 13 @JvmStatic external fun. nxnative/dm/android/jni_android.c los implementa
# como Java_com_nx_android_game_Native_start / mountCheck / setSurface / externalSurface /
# frontCaps / perfGameMode / motion / key / lifecycle / audioSet / audioGet, y
# android/app/src/main/cpp/jni_vkprobe.c como
# Java_com_nx_android_game_Native_probeVulkanCaps / probeVulkanCapsForDriver. Sin el nombre
# de la clase, la primera llamada lanza UnsatisfiedLinkError y el juego no arranca.
-keep class com.nx.android.game.Native {
    native <methods>;
}

# org.nx2a.GameFiles (android/app/src/main/java/org/nx2a/GameFiles.java): 3 native privados
# (validLossless, losslessImported, isChinese) que nxnative/dm/android/front_android.c
# implementa como Java_org_nx2a_GameFiles_*. Sin el nombre de la clase, la validación de
# Lossless.dll cae en el catch (LinkageError) de GameFiles.importLossless y la importación
# queda inservible (el mensaje es "no se puede validar").
-keep class org.nx2a.GameFiles {
    native <methods>;
}

# com.nx.android.game.GameActivity (android/app/src/main/java/com/nx/android/game/GameActivity.kt):
# el host busca estos 3 métodos por nombre sobre el objeto Activity con GetMethodID
# (nxnative/dm/android/front_android.c:1914-1918 en dm_front_boot, y openAudioMenu/exitGame
# de nuevo en 1975-1977 para la cáscara standalone; los guarda en g_audio_menu_method,
# g_exit_method y g_lossless_import_method):
# openAudioMenu (el menú de audio del juego), exitGame (salir del juego desde el menú de
# pausa) e importLosslessDll (importar Lossless.dll). La clase en sí la guarda el manifiesto
# (es una activity declarada en AndroidManifest.xml); los métodos, no: sin sus nombres, el
# menú de audio no hace nada y salir del juego termina en _exit(0) en vez de finish().
-keepclassmembers class com.nx.android.game.GameActivity {
    public void openAudioMenu();
    public void exitGame();
    public void importLosslessDll();
}

# --- Lo que NO necesita reglas propias (verificado en el código, no adivinado) ---
# Hilt (@HiltAndroidApp en com.nx.android.NxApp, @AndroidEntryPoint en MainActivity,
# GameActivity, PortService y ExportService, módulos CoreModule, AgentModule,
# StorageUsageModule y UpdateModule): la biblioteca trae sus propias reglas de consumidor
# (consumer-rules.pro) que R8 aplica automáticamente, y el código generado referencia a
# las clases directamente. Los puntos de entrada, además, los guarda el manifiesto.
# Conscrypt (org.conscrypt:conscrypt-android): se usa por llamada directa, sin reflexión —
# Conscrypt.newProvider() y Conscrypt.exportKeyingMaterial(...) en data/AdbChannels.kt y
# data/AdbPairing.kt; SSLContext.getInstance("TLSv1.3", tls.provider) recibe el proveedor
# como objeto, no por nombre. La biblioteca trae sus propias reglas de consumidor.
# multiplatform-markdown-renderer + Coil3 (com.mikepenz.markdown.m3.Markdown, parseMarkdown
# en agent/ui/AgentScreen.kt y AgentMarkdownCache.kt): código Compose referenciado
# directamente; Coil3 solo se usa dentro de la biblioteca del renderizador (cargar las
# imágenes del markdown) y trae sus propias reglas de consumidor.
# haze (dev.chrisbanes.haze, el desenfoque del cajón del agente): código Compose
# referenciado directamente, sin reflexión.
# JSON: la app parsea a mano con org.json (JSONObject.optJSONObject/optDouble, p. ej.
# agent/Usage.kt). No hay kotlinx.serialization, Gson ni Moshi en las dependencias ni en
# el código, y no hay Class.forName ni ServiceLoader en android/app/src/main/java: ningún
# modelo necesita keep por reflexión.
# Licencias: los textos (LICENSE, NOTICE.md, THIRD_PARTY_NOTICES.md, android/NOTICE.md,
# nxnative/dm/android/gfx_vk_lsfg-LICENSE.txt) no viajan en la APK: los copia
# packaging/android-apk/build_assets.py al árbol de la herramienta (la parte
# environment-tool.pkg), fuera del alcance de Gradle. shrinkResources solo quita recursos
# res/ sin usar, nunca assets/: los assets de la APK quedan intactos. Además la app no
# carga ningún recurso por nombre (getIdentifier: 0 usos), así que el shrink no puede
# quitar un string o un drawable que se use. Los META-INF/{AL2.0,LGPL2.1} de las
# dependencias ya se excluyen en build.gradle.kts a propósito: el índice consolidado de
# licencias es THIRD_PARTY_NOTICES.md.
# Los Java_org_nx2a_ExternalActivity_* de front_android.c/gfx_vk_present.c no necesitan
# keep en KYVREN: org.nx2a.ExternalActivity existe en nxnative/dm/android/java (la cáscara
# standalone), pero el sourceSet de :kyvren solo compila android/kyvren/src y
# android/app/src, donde bajo org/nx2a solo está GameFiles.java; nada en el APK los llama.
# Tampoco readKeyboard (keyboard_android.inc lo busca por nombre sobre la Activity):
# com.nx.android.game.GameActivity no lo declara, la búsqueda falla, el host lo cachea
# como ausente (-2) y usa su teclado compartido; la cáscara standalone sí lo declara
# (org.nx2a.GameActivity/KeyboardExternalActivity) y no pasa por R8. Si algún día la
# app declara readKeyboard, hay que agregarlo al keepclassmembers de GameActivity.
