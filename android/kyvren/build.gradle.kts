// KYVREN: la app nueva de la capa universal (jugar sin portear, sin perfil), con interfaz de
// consola moderna negra y roja. Es la única app de esta rama (Switch One vive en arm y su
// módulo no existe aquí): comparte el código fuente de android/app/src entero (mismo
// namespace com.nx.android, para que R, BuildConfig, Hilt y los símbolos JNI
// del host funcionen sin tocar nada) y se separa en lo que la hace otra app: applicationId
// propio, firma propia, nombre e icono propios (res/ de este módulo; AGP 9 rechaza recursos
// duplicados entre los dos res del sourceSet, así que cada recurso vive en uno solo) y
// APP_IDENTITY="kyvren", que es lo que MainActivity lee para montar la interfaz KYVREN en vez de
// la de Switch One. El entorno que descarga es el mismo de los releases del proyecto
// (environment.json + las tres partes): su filesDir es otro sandbox, así que baja y desempaqueta
// su propia copia y tiene sus propios paquetes, guardados y ajustes.
//
// The app is a shell: it unpacks the environment (the rootfs from the nixport payload, the toolchain and the
// tool's own tree) into its files folder, and runs the porter inside it. The UI is Android's own.
//
// The environment travels in parts since the split (item 5): the APK is small and carries only the
// environment's manifest (assets/environment.json, a few hundred bytes); the parts themselves
// (environment-rootfs.pkg, environment-tool.pkg, environment-agent.pkg) are release assets the app
// downloads, checks and unpacks on its first start. A build with --bundle-payload still packs the
// whole environment into the APK as payload.pkg, the old way.
plugins {
    id("com.android.application")
    // The Compose compiler: from Kotlin 2.0 it is a plugin of its own
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

// The payload (the environment in parts, the driver) is built by packaging/android-apk/build_assets.py and
// staged outside the source tree: it is a few hundred megabytes and not committed. The working tree the build
// stages the tool's tree in is .cache/assets; what goes into the APK is .cache/apk-assets — normally only the
// environment's manifest (environment.json) and the small assets (the profiles' manifest, the font, the
// drivers), not the parts themselves: those are release assets, and the app downloads them. A build with
// --bundle-payload packs the whole environment into .cache/apk-assets as payload.pkg instead.
val assetsDir = rootProject.layout.projectDirectory.dir("../packaging/android-apk/.cache/apk-assets")

// The Vulkan driver loader (libadrenotools.so), built by packaging/android-apk/build_adrenotools.py and staged
// outside the source tree as well. It is the app's own native library: the host dlopens it by name, and the
// Android linker looks a bare name up in LD_LIBRARY_PATH, in the caller's DT_RUNPATH and in the namespace's
// default library paths — the app's native library folder is the only one of those the app controls.
val jniLibsDir = rootProject.layout.projectDirectory.dir("../packaging/android-apk/.cache/jniLibs")

// The app's own signing key: a keystore of the project's, so that every build of the app (this machine, CI, the
// release) carries the same signature and installs over the one before it. Android refuses an update whose
// signature differs (INSTALL_FAILED_UPDATE_INCOMPATIBLE), and the debug keystore of a machine is that machine's:
// two builds from two machines can never replace each other. The keystore is not in the repository: it lives in
// ~/.android/nx2android.keystore (or wherever NX2A_KEYSTORE points), and CI gets it from the secret
// NX2A_KEYSTORE_B64. Without it the build falls back to the machine's debug key, which is good enough for a
// build nobody installs over another.
fun envOf(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }
val kyvrenKeystore = File(envOf("KYVREN_KEYSTORE") ?: "${System.getProperty("user.home")}/.android/kyvren.keystore")


// The list of the games the porter knows (docs/PORT_CHECKLIST.md): the build page shows it, so the
// doc goes into the app's assets. The doc is made from the profiles (docs/gen_tables.py) and copied
// here at build time: the app shows the list of the commit it was built from, and the repo keeps one
// copy of the list, not two.
val gameListAssets = layout.buildDirectory.dir("generated/gameList")
val copyGameList by tasks.registering(Copy::class) {
    from(rootProject.file("../docs/PORT_CHECKLIST.md"))
    into(gameListAssets.get().asFile.resolve("docs"))
    rename { "port_checklist.md" }
}

tasks.named("preBuild").configure { dependsOn(copyGameList) }

android {
    namespace = "com.nx.android"
    compileSdk = 37

    signingConfigs {
        if (kyvrenKeystore.isFile) {
            create("kyvren") {
                storeFile = kyvrenKeystore
                storePassword = envOf("KYVREN_KEYSTORE_PASSWORD") ?: "kyvren"
                keyAlias = envOf("KYVREN_KEYSTORE_ALIAS") ?: "kyvren"
                keyPassword = envOf("KYVREN_KEY_PASSWORD") ?: envOf("KYVREN_KEYSTORE_PASSWORD") ?: "kyvren"
            }
        }
    }

    defaultConfig {
        applicationId = "com.huevoman77.kyvren"
        minSdk = 26
        // SDK 29 from the platform enforces W^X for app data: the guest programs under files/rootfs could not
        // be exec'd at all. The app is not on Google Play (it ships as an APK from the project's releases).
        targetSdk = 28
        // The version the release's tag carries, without the "v": v0.3.0-alpha02 -> 0.3.0-alpha02. The update
        // check compares the two, so the app can tell which release is newer than the one running.
        versionCode = 1
        versionName = "1.0-beta"
        // Qué app es esta compilación: en esta rama solo KYVREN (:kyvren);
        // MainActivity monta la interfaz que toca según este campo.
        buildConfigField("String", "APP_IDENTITY", "\"kyvren\"")
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // La sonda Vulkan (libvkprobe.so) es la única biblioteca nativa que compila
    // Gradle: un CMakeLists.txt pequeño en src/main/cpp. libdmhost.so NO se
    // compila aquí: lo construye nxnative/dm/android/build.py --play (un
    // libdmhost.so por juego) y la app lo carga por ruta absoluta en :play.
    // Sin versión de CMake fijada: Android Studio usa la que tiene instalada;
    // fijar una que no esté instalada rompería la compilación.
    externalNativeBuild {
        cmake {
            path = file("../app/src/main/cpp/CMakeLists.txt")
        }
    }

    sourceSets {
        getByName("main") {
            // El código compartido (android/app/src, sin módulo :app en esta rama): una sola
            // fuente de verdad para el motor,
            // el porter, el entorno y el lanzamiento. Lo propio de KYVREN (icono) va en este
            // módulo; el nombre vive una sola vez en el res compartido. AGP 9 rechaza recursos
            // duplicados entre los dos res (packageReleaseResources: Duplicate resources), así
            // que ningún tipo+nombre+calificador puede existir en ambos: el arte de icono de
            // Switch One se borró del res compartido en esta rama.
            java.srcDirs("src/main/java", "../app/src/main/java")
            kotlin.directories.add("../app/src/main/java")
            res.srcDirs("src/main/res", "../app/src/main/res")
            assets.srcDirs("src/main/assets", "../app/src/main/assets")
            // The list of the games the porter knows: copied into the assets by the task above
            assets.srcDir(gameListAssets.get().asFile)
            // The payload (the environment's manifest, the driver): built by packaging/android-apk/build_assets.py.
            // -PnoPayload leaves it out: a quick build of the app itself, for a phone that already has the
            // environment unpacked (the unpacked tree is in the app's own folder, so it survives the update).
            // Note it leaves the manifest out too: such a build cannot download an environment it does not
            // have, so it is only for a phone whose environment is already there.
            if (!project.hasProperty("noPayload") && assetsDir.asFile.exists()) {
                assets.directories.add(assetsDir.asFile.absolutePath)
            }
            // The Vulkan driver loader, in the app's own native library folder: the host dlopens it by name and
            // that folder is where the linker looks (jniLibs.useLegacyPackaging keeps it extracted there).
            if (jniLibsDir.asFile.exists()) {
                jniLibs.srcDir(jniLibsDir.asFile.absolutePath)
            }
        }
    }

    // The payload is big in a bundled build: no compression of the assets that are already compressed (the
    // environment's archive), and the whole thing is a single big blob the app unpacks on the first start.
    // A small build carries no such blob (only the manifest), so this costs nothing there.
    androidResources {
        noCompress += listOf("gz", "so", "zip", "pkg")
    }
    packaging {
        jniLibs.useLegacyPackaging = true
    }

    lint {
        // targetSdk = 28 is deliberate: SDK 29 and later enforce W^X for app data, and the guest programs
        // under files/rootfs could not be exec'd at all. This check only says the target is old - it is
        // not an error here, and it is the one check that stands between the tree and a release build.
        disable += "ExpiredTargetSdkVersion"
    }

    // The screen is Jetpack Compose (Material 3).
    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        // The project's own key when it is there (the machine's, or the one CI restores from the secret), the
        // machine's debug key otherwise: the app is not on Google Play, and a build nobody installs over another
        // needs no key of its own.
        getByName("debug") { signingConfig = signingConfigs.findByName("kyvren") ?: signingConfigs.getByName("debug") }
        release {
            // R8 solo en release (Fase 3 de la misión): minimiza el código y quita los
            // recursos res/ sin usar. Debug queda sin minimizar, para que el ciclo de
            // desarrollo siga rápido y los símbolos legibles. Las keep rules que el juego
            // necesita viven en proguard-rules.pro (la superficie JNI por nombre: si R8
            // renombra com.nx.android.game.Native, org.nx2a.GameFiles o los tres métodos
            // de GameActivity que el host busca por nombre, el juego no arranca).
            // targetSdk sigue en 28 a propósito y minSdk en 26: R8 no toca ninguno.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "../app/proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("kyvren") ?: signingConfigs.getByName("debug")
        }
    }

    // the app's own network stack is the platform's (HttpURLConnection): the agent's engine runs in
    // the guest, not in this process, so there is no HTTP client here
    configurations.all {
        // The MCP SDK 0.17.x ships the io.modelcontextprotocol.json package in both mcp-core and mcp-json;
        // the assistant never speaks MCP on the phone, so one of the twins simply goes.
        exclude(group = "io.modelcontextprotocol.sdk", module = "mcp-json")
    }

    dependencies {
        implementation(platform("androidx.compose:compose-bom:2026.09.00"))
        implementation("androidx.compose.ui:ui")
        implementation("androidx.compose.ui:ui-tooling-preview")
        // The preview runtime: the IDE's Compose Preview renders the @Preview functions with it (debug only,
        // it never goes into the APK)
        debugImplementation("androidx.compose.ui:ui-tooling")
        implementation("androidx.compose.material3:material3")
        implementation("androidx.compose.material:material-icons-extended")
        // the assistant's answers are markdown (ADR-009): full renderer — tables, links, nested lists
        implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0")
        implementation("com.mikepenz:multiplatform-markdown-renderer-coil3:0.46.0")
        // the agent drawer's frosted glass (磨砂): the page behind is captured and blurred (API 31+,
        // older devices fall back to the solid tint)
        implementation("dev.chrisbanes.haze:haze:2.1.0")
        implementation("dev.chrisbanes.haze:haze-blur:2.1.0")
        implementation("androidx.activity:activity-compose:1.13.0")
        // keep these at the version the runtime graph resolves anyway: androidx.core 1.19 brings
        // lifecycle 2.11 in through the family's atomic group constraint, and the compile classpath
        // has to follow. It has to: 2.11 turned ViewModelStore.put's key from String into Object, so
        // a test compiled against 2.9 died with NoSuchMethodError against the 2.11 runtime
        implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
        implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
        implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
        implementation("androidx.hilt:hilt-lifecycle-viewmodel-compose:1.3.0")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
        implementation("com.google.dagger:hilt-android:2.60.1")
        ksp("com.google.dagger:hilt-compiler:2.60.1")
        // adb's wireless debugging pairing needs the TLS session's keying material, which the
        // platform's Conscrypt does not export: the app pairs with itself to switch off Android's
        // child-process limit (data/PhantomFix.kt)
        implementation("org.conscrypt:conscrypt-android:2.7.0")
        testImplementation("junit:junit:4.13.2")
        testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        // the porter's progress events and the data pack's manifest are JSON: the JVM tests parse them with
        // the real org.json (the android.jar the tests run against only has the stubs)
        testImplementation("org.json:json:20240303")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // AgentScope rides on OkHttp 5, whose -jvm and -android modules both carry the same native-image
        // descriptors (and the framework's server-side jars carry more desktop-only metadata): none of it
        // belongs in an APK.
        resources {
            excludes += "META-INF/native-image/**"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            excludes += "META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// The one boundary the build enforces: the ":play" process's liveness is the ledger's own fact
// (appstate/PlayerState.kt). The launch gate, the busy checks and the crash detection all ask the ledger,
// and no other file scans the process itself. data/Player.kt holds the scan; appstate/PlayerState.kt is the
// one consumer.
//
// The package directions in docs/ARCHITECTURE.md (domain/ stays free of Android, Compose, data/ and
// feature/; feature/ reaches for data/ through domain contracts) are design rules kept by review, not by
// the build.
val checkArchitectureBoundaries by tasks.registering {
    group = "verification"
    description = "Checks that only the player ledger asks whether the :play process is alive."
    doLast {
        val sourceRoot = file("../app/src/main/java/com/nx/android")
        val processAliveAllowed = setOf("data/Player.kt", "appstate/PlayerState.kt")
        val processAliveViolations = sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filterNot { it.relativeTo(sourceRoot).path in processAliveAllowed }
            .flatMap { source ->
                source.readLines().mapIndexedNotNull { index, line ->
                    if ("playProcessAlive" in line) "${source.relativeTo(sourceRoot)}:${index + 1}: $line" else null
                }
            }.toList()

        check(processAliveViolations.isEmpty()) {
            "Only the ledger (appstate/PlayerState.kt) may ask whether the :play process is alive:\n${processAliveViolations.joinToString("\n")}"
        }
    }
}

tasks.named("check") { dependsOn(checkArchitectureBoundaries) }

// The assets are merged before the preBuild runs when the build is only asked for the assets: the
// merge task waits for the copy itself, so the list is in the APK whatever the task graph looks like.
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(copyGameList)
}
