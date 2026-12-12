package com.nx.android.game

import android.view.Surface

/**
 * 游戏页与宿主核心（上游前端的中性核心）之间的 JNI 面。收敛后的面很小：
 * 启动、窗口、裸数据输入、生命周期、音频路由、游戏模式——游戏内的设置与面板都是宿主自己的。
 *
 * 每个游戏的运行库一份（libdmhost.so，:play 进程启动时 System.load 进来），JNI 符号与宿主一起静态链接。
 */
object Native {

    init {
        // La sonda Vulkan vive en su propia biblioteca (libvkprobe.so, dentro del APK),
        // no en libdmhost.so: el proceso de la app nunca carga el host del juego
        // (ver NOTAS.md en sonda-vulkan/nativa). Si la biblioteca no está, la sonda
        // simplemente no existe y el resto de Native sigue funcionando.
        runCatching { System.loadLibrary("vkprobe") }
    }

    /** 启动宿主：pack 是数据目录（数据根），internal 是 App 的私有目录（存档与临时文件），env 是启动前的环境行 */
    @JvmStatic external fun start(pack: String, internal: String, titleId: String?, dpi: Int, env: Array<String>, ctx: android.content.Context): Boolean

    /** 游戏的呈现目标（SurfaceView 的 surface；null = 它没了，交换链先销毁再返回） */
    @JvmStatic external fun setSurface(surface: Surface?)

    /** 外接屏的画面（ExternalDisplay 的 Presentation；null = 屏没了，游戏放回手机）。旧运行库没有这个符号：调用方 runCatching */
    @JvmStatic external fun externalSurface(surface: Surface?)

    /** 这个包的运行库支持哪些可选能力（FRONT_CAPS_* 的按位或；旧运行库没有这个符号：调用方 runCatching） */
    @JvmStatic external fun frontCaps(): Int

    /** [frontCaps] 的能力位 bit 2：外接屏（dm_front_external_window） */
    const val FRONT_CAPS_EXTERNAL = 4

    /**
     * Blindaje del Modo Montaje (KYVREN): comprobación previa del montaje
     * con el mismo lector del host (`dm_rom_provider_open`, el que
     * `hle_fs.c` usa al primer acceso a rom), antes de [start]. [dumpList]
     * es la lista base:actualización:DLC de DM_ROMFS_MOUNT, [keysPath] el
     * prod.keys de DM_MOUNT_KEYS y [fallbackDir] la carpeta extraída a la
     * que el host caería. Devuelve "" si montó (o si no había montaje que
     * comprobar), "fallback\n<motivo>" si no montó pero la carpeta sirve, y
     * "failed\n<motivo>" si no montó y no hay respaldo: ahí no se arranca
     * el host, porque entraría a pantalla negra. Un runtime viejo no tiene
     * el símbolo: quien llama envuelve en runCatching y sigue como antes
     * (la biblioteca ya protege con la evidencia del registro).
     */
    @JvmStatic external fun mountCheck(dumpList: String, keysPath: String, fallbackDir: String): String

    /** 游戏性能模式（系统的游戏档位推给宿主，宿主据此换节奏策略） */
    @JvmStatic external fun perfGameMode(mode: Int)

    /** 裸数据的触摸/指针事件（动作沿用 Android 的掩码与指针下标；每根手指一份 id 与窗口坐标） */
    @JvmStatic external fun motion(source: Int, device: Int, action: Int, ids: IntArray, xs: FloatArray, ys: FloatArray, axis: FloatArray): Boolean

    /** 裸数据的按键事件（键码/动作/元状态/重复计数，与 KeyEvent 的字段一一对应） */
    @JvmStatic external fun key(device: Int, source: Int, code: Int, action: Int, meta: Int, repeat: Int): Boolean

    /** 活动生命周期：0 暂停（到后台），1 恢复（回前台），2 窗口焦点，3 失焦（失焦不按住游戏） */
    @JvmStatic external fun lifecycle(ev: Int)

    /** 声音输出：游戏的声音走哪个设备（宿主菜单的音频项回调 openAudioMenu 后，App 把选择送回来）。0 = 跟随系统 */
    @JvmStatic external fun audioSet(id: Int)

    /** 宿主现在的音频输出设备（0 = 跟随系统） */
    @JvmStatic external fun audioGet(): Int

    /**
     * Sonda Vulkan del dispositivo, sin lanzar ningún juego: crea su propia
     * instancia mínima de Vulkan en este proceso y devuelve un JSON con la
     * versión exacta, la clase del controlador, todas las extensiones y las
     * funciones que el host necesita (dynamic rendering, timeline, imageless,
     * BC/ASTC), más dos límites medidos. null = sonda no disponible o falló
     * (sin libvulkan.so, sin GPU, vkCreateInstance falló).
     *
     * La función en C nunca lanza: devuelve null ante cualquier fallo. Pero si
     * libvkprobe.so no se cargó, la llamada en sí lanza UnsatisfiedLinkError:
     * quien llame debe envolverla en runCatching (o usar [probeVulkanCapsSafe]).
     */
    @JvmStatic external fun probeVulkanCaps(): String?

    /** [probeVulkanCaps] sin excepciones: null si la sonda no está o falló. */
    fun probeVulkanCapsSafe(): String? = runCatching { probeVulkanCaps() }.getOrNull()

    /**
     * Sonda Vulkan de un Turnip instalado, sin lanzar ningún juego: lo mismo
     * que [probeVulkanCaps] pero midiendo el controlador de la ruta que se
     * le pase (la .so de un Turnip instalado: la lista de controladores o
     * `GameConfig.vulkanDriver`), cargado por adrenotools — el mismo camino
     * por el que el host lo carga al jugar (gfx_vk_core.c, DM_VK_DRIVER).
     * Devuelve el mismo JSON, o null si no se pudo medir (sin
     * libadrenotools.so, el controlador no carga, no ofrece GPU o
     * vkCreateInstance falló). La ruta tiene que ser absoluta; una ruta
     * vacía o relativa es null. El resultado NO se guarda en la caché: es
     * una medición bajo demanda que la pantalla muestra y olvida.
     *
     * La función en C nunca lanza: devuelve null ante cualquier fallo. Pero si
     * libvkprobe.so no se cargó, la llamada en sí lanza UnsatisfiedLinkError:
     * quien llame debe envolverla en runCatching (o usar [probeVulkanCapsForDriverSafe]).
     */
    @JvmStatic external fun probeVulkanCapsForDriver(path: String): String?

    /** [probeVulkanCapsForDriver] sin excepciones: null si la sonda no está o falló. */
    fun probeVulkanCapsForDriverSafe(path: String): String? =
        runCatching { probeVulkanCapsForDriver(path) }.getOrNull()
}
