<div align="center">

<img src="docs/images/logo-badge.svg" height="140" alt="nx2Arm">

<h1>nx2Arm</h1>

**Your Switch games, running natively on Android and ARM Linux.**

Not an emulator. Porting, building and running all happen on the device — no computer.

[![Stars](https://img.shields.io/github/stars/zFitness/nx2Arm?style=social)](https://github.com/zFitness/nx2Arm/stargazers)
[![Forks](https://img.shields.io/github/forks/zFitness/nx2Arm?style=social)](https://github.com/zFitness/nx2Arm/network/members)
[![Issues](https://img.shields.io/github/issues/zFitness/nx2Arm?style=flat)](https://github.com/zFitness/nx2Arm/issues)
[![License](https://img.shields.io/github/license/zFitness/nx2Arm?style=flat&label=license)](LICENSE)

[![中文](https://img.shields.io/badge/🇨🇳_中文-available-blue)](README.zh.md)
[![English](https://img.shields.io/badge/🇺🇸_English-current-green)](README.md)

| 🎮 **Games** | 📱 **Android + ARM Linux** | 🤖 **Built-in agent** | 📚 **Porting cases & docs** |
|:---:|:---:|:---:|:---:|
| **[<!-- count:ported -->98 / 205<!-- /count --> profiles](docs/PORT_CHECKLIST.md)**<br>every game can be tried | The phone APK and the ARM64 Linux launcher (AppImage)<br>one porting pipeline, built on the device itself | Runs in the device's own Linux environment<br>an offline case knowledge base that reads the logs itself | [Porting guide](docs/PORTING_GUIDE.md) · [Full checklist](docs/PORT_CHECKLIST.md)<br>[Getting started](docs/GETTING_STARTED.md) |

</div>

Port your own Switch games to Android, natively: the game's own arm64 code runs on the device, with the Switch's system services stood in for by a host and NVN graphics replayed on Vulkan. Pick the game's file, click **Port**, and get the game's data pack, which the nx2Arm app on the phone runs. Bring your own game files and keys; this repository holds no game content and no keys.

This repository is nx2Arm, built on nx2android — the PC tool that ports a Switch game and packages the APK. nx2Arm moves that to the phone: give it the game's files and it compiles and runs them on the device itself, with no computer in the loop.

The app is the whole tool on the phone: it ports the game on the device and plays the pack it makes. The game files it shows are the player's own.

**This repository's releases hold the phone app itself** (the APK, its file named after the version). The PC tool is released upstream, by nx2android; both routes are in [For players](#for-players-port-a-game-without-programming).

## The same game on four screens

### Android phone

| Game library | Build page |
|:---:|:---:|
| <img src="docs/images/android-4.jpg" width="100%" alt="Game library"> | <img src="docs/images/android-3.jpg" width="100%" alt="Build page"> |
| Built-in agent | Game page |
| <img src="docs/images/android-2.jpg" width="100%" alt="Built-in agent"> | <img src="docs/images/android-1.jpg" width="100%" alt="Game page"> |

### DroidDeck (ARM64 tablet)

| Add an app | Build a game on the desktop |
|:---:|:---:|
| <img src="docs/images/droiddeck-1.jpg" width="100%" alt="Add an app"> | <img src="docs/images/droiddeck-2.jpg" width="100%" alt="Build a game on the desktop"> |
| Add to the Steam library | Run the game |
| <img src="docs/images/droiddeck-4.jpg" width="100%" alt="Add to the Steam library"> | <img src="docs/images/droiddeck-3.jpg" width="100%" alt="Run the game"> |

*DroidDeck on-device screenshots.*

### Droidspaces (Ubuntu 26.04 container)

| Build a game in the desktop launcher | Run the game (L3+R2 brings up the menu) |
|:---:|:---:|
| <img src="docs/images/droidspaces-1.png" width="100%" alt="Build a game in the desktop launcher"> | <img src="docs/images/droidspaces-2.png" width="100%" alt="Run the game (L3+R2 brings up the menu)"> |

*Droidspaces container on-device screenshots.*

### Armada OS (a SteamOS-style ARM64 handheld OS)

<img src="docs/images/platforms/armadaos.svg" width="100%" alt="Armada OS placeholder: the launcher's library page on the left, the Steam library on the right">

*Left: the launcher's library page; right: the Steam library. A placeholder, to be replaced with on-device screenshots.*

---

## What changed on this Android branch

This branch closed the loop on "playing it on the phone": the app went from a player to the whole porting tool.

### The app is now the whole tool

Porting used to happen on the computer: install the tools, pick the file, click Port, copy the data pack back to the phone. Now the phone starts the port itself — pick a game file on the **Builds** tab, tap **Start a port**, the port runs in the background (the notification bar shows "Port progress"), the data pack lands in the app's own folder, and the game is playable from the library.

The library got simpler too: it used to take a folder to be the library, and the scan behind it was recursive — one root directory was a long freeze. Now **the library only holds the games registered on the Builds tab**, the whole folder scan is gone, and an empty library shows one line of guidance instead of buttons.

### What the current release added

<details>
<summary>The features this release added</summary>

| Feature | What it is |
|---|---|
| **Porting on the phone** | Pick a file on the Builds tab and the port starts; it runs in the background and the game is playable when it is done — no computer in the loop |
| **A glibc rootfs** | The app carries a glibc rootfs of its own, and the porting tools are Linux binaries that execute on the device itself: no proot, no root, no compatibility layer in between |
| **Renamed nx2Arm** | The project carries the new name; the phone app's releases live in `zFitness/nx2androidX` (the `nx2Arm` repo name in README.zh.md's badges is the in-progress rename — the release links still point at the nx2androidX repo until that lands) |
| **Onboarding fixed** | It can be finished now, the progress is not lost, and the keys picked in step three are the ones the port uses |
| **The game is a page of the app** | Ending the game falls back to the library instead of the home screen, and the recents hold one entry |
| **The app's own language** | Chinese and English, switchable at any time (the game's own language is picked in the game detail page, one game at a time) |
| **Saves you can share** | An export becomes a package handed to the system share sheet; an import takes one in from anywhere; the save it replaces is backed up first |
| **The game's own menu** | The ☰ button (or the Back key) opens it: the gamepad, the game, the counter and the style, drawn by the host over the picture |
| **Frame generation is gone** | The port no longer carries it — the port is the one frame the game draws |
| **One controller, one player** | The multi-player mapping is gone, and with it the gamepad center: a controller's face buttons are one choice for all of them |
| **Vulkan driver management** | Download (Turnip builds), import from a file or remove, in the Settings tab; one Turnip build ships inside the app |
| **Update check on start** | The release page is checked quietly; a newer version says so on the home page, and the Settings tab can check again on demand |
| **Shareable logs** | The game detail page shares the game's runtime log; the Settings tab clears it |
| **APK 460 MB → 272 MB** | The .NET on the phone went from the SDK to the runtime: the two C# tools are pre-built, so the phone only runs them, never builds them |

</details>

### Onboarding

The first launch walks four steps: storage access → environment → keys → done. The environment (rootfs, the build tools and the .NET runtime, about 700 MB) is unpacked once; later updates of the app only carry the new small tools, and that step does not repeat. Skipped steps are not fatal either: they can be made up in the Settings at any time, and the library's entry says what is missing.

### Saves you can share

The save actions in the library panel became a backup-and-share affair: an export writes the save as a package into the downloads folder and hands it to the system share sheet; an import takes a package in from anywhere — another phone, a cloud drive, a console's save tools. An import replaces the save the game has, so the app exports that one first (a folder ending `-before-import`), and the panel lists every package and backup, to restore, share or delete.

An import is not taken on trust: a package carrying another game's title ID is refused, a path pointing out of the folder is refused, and the unpacked size is capped.

### Vulkan drivers on the phone

The drivers are the player's, not the pack's: the **Vulkan driver** section of the Settings tab can download them (Mesa's Turnip builds, from their own addresses), import one from a file, and remove one. One Turnip build — the Adreno 8xx one — ships inside the app: it unpacks itself into the app's own folder when the app starts (no network, no click) and is marked as the built-in one, so it is not the player's to remove.

The driver a game runs with is picked in the game detail page's run options (**Vulkan driver**), the device's own driver first. The choice is kept in the data pack's `env.txt`, so it lasts, and it takes effect the next time the game starts.

---

## The ARM Linux line (early, test delivery)

Beside the phone app there is a second front of this same repository: a desktop launcher
for ARM64 Linux machines (a Qt app shipped as an AppImage) whose **Library** runs the
ported games natively — the same host, built as a Linux ELF — and whose **Build** tab
runs the same port pipeline on the machine itself. This line is real but young: the
runtime has been proven on a Droidspaces container with two games (Mario vs. Donkey Kong,
13 Sentinels: Aegis Rim, both 60 fps); the rest of the catalogue, the shared in-game menu's
finishing work and the packaging migration are in progress. Its entry points are
[launcher/README.md](launcher/README.md), [launcher/SPEC.md](launcher/SPEC.md) and
[packaging/arm-linux/README.md](packaging/arm-linux/README.md). Since v0.4.1-alpha03 the AppImage
rides the same release tag as the APK (the APK remains the formal artifact; the AppImage's build is
allowed to fail without blocking it).

### Building a game on the ARM64 launcher

The **Build** tab runs the port pipeline on the machine itself. The AppImage carries what a
player should not have to install — clang, glslc, the .NET runtime, the C# tools and the
pipeline's Python modules — and the tab's first card lists only what the machine must still
provide, with the command that installs it (**Copy the install command**).

| Piece | What it is for | Debian / Ubuntu | Fedora | Arch |
|---|---|---|---|---|
| SDL3 development headers | the Linux host compiles against `SDL3/SDL.h` | `libsdl3-dev` | `SDL3-devel` | `sdl3` |
| SDL3 runtime | the game window and input (`libSDL3.so.0`) | `libsdl3-0` (pulled by `libsdl3-dev`) | `SDL3` | `sdl3` |
| Vulkan loader and driver | the game picture | `libvulkan1` + the GPU's driver (`mesa-vulkan-drivers`, or the vendor's) | `vulkan-loader` + `mesa-vulkan-drivers` | `vulkan-icd-loader` + `vulkan-radeon` / `vulkan-intel` / the vendor's |
| FFmpeg development libraries (optional) | cutscene movies; without them the game runs and its movies do not | `libavcodec-dev libavutil-dev libswscale-dev pkg-config` | `ffmpeg-devel` | `ffmpeg` |

```sh
# Debian / Ubuntu: everything the Build tab can ask a package run for
sudo apt-get install -y libsdl3-dev libvulkan1 mesa-vulkan-drivers \
    libavcodec-dev libavutil-dev libswscale-dev pkg-config
```

A thin package (an AppImage shape without the toolchain) is the exception: its card also
asks for a compiler (`clang` or `gcc`) and `glslc`, because there the machine is the
toolchain. A missing required piece stops the build at its host stage; a missing optional
one only drops a feature (FFmpeg: no cutscene movies). The card re-checks on demand and
never blocks **Start a build** — the pipeline stays the authority and says why in the log.

---

## Requirements

### Android

- **Android 8.0 (API 26) or newer**.
- **1.5 GB of free space to start**: the APK is about 272 MB, the environment unpacked on the first launch about 700 MB, on top of your own game files and the data packs.
- **A GPU that reads BC-compressed textures**: the app is developed and tested on Qualcomm **Adreno** (Snapdragon) — the tested device is a Lenovo Legion Y700 (Snapdragon 8 Elite, Adreno 830). Xclipse (Exynos 2200 and later) should read BC textures too, but no Xclipse device has been tested.
- **Other GPUs (Mali/Immortalis on Dimensity, PowerVR)**: untested. They do not read BC textures, so the runtime decodes them on the CPU — slower, and more memory. The desktop tool's install step still refuses them by name; the phone route does not. Your own experiment: if a game runs, tell us the device.

### ARM Linux

**ubuntu/debian:** run this first:

```sh
sudo apt-get install -y -qq \
  libsdl3-dev libavcodec-dev libswscale-dev libavutil-dev pkg-config
```

**arch:** run this first:

```sh
sudo pacman -S --needed --noconfirm \
  sdl3 ffmpeg pkgconf
```

- **A full ARM64 Linux machine** (for example a Droidspaces container on a DroidDeck tablet) — not the rootfs the APK carries.
- The system provides **glibc, python3, a desktop session (X11/Wayland)** and a **Vulkan driver** (the game needs it; the launcher does not). The UI dependencies are the ones in [launcher/README.md](launcher/README.md) and [packaging/arm-linux/README.md](packaging/arm-linux/README.md): a thin package carries only the code, a thick one (`--with-toolchain`) carries the Qt wheels, the clang toolchain and the .NET runtime.
- On a machine without FUSE, run it extracted: `APPIMAGE_EXTRACT_AND_RUN=1 ./nx2Arm-arm64.AppImage`.
- The player flow needs neither ADB nor root; ADB is a development/testing channel only. Profiles come from the release's profiles package import, or from a thick package that carries them.

### In common

- **Your own game files and `prod.keys`**, dumped from your own Switch: the tool never downloads either, and this project provides no method or link to obtain keys.

## Games

The porter carries **<!-- count:ported -->98 / 205<!-- /count -->** profiles, and every game can be tried. The state, version, tested device and credit of each game are in [docs/PORT_CHECKLIST.md](docs/PORT_CHECKLIST.md). The 70 games marked `playable` there are listed in full below, in Spanish, for Switch One.

## Juegos 100% funcionales (playable) — Switch One

Lista verificada el 2026-12-01 en el repositorio original zFitness/nx2androidX, archivo `docs/PORT_CHECKLIST.md` (rama `arm`, commit `99c66f25`).

**70 de 205 juegos** están marcados como `playable`: se portaron y se jugaron de principio a fin en el dispositivo de prueba que indica cada fila. Los otros 28 portados están en `wip`, `experimental` o `boots` (arrancan pero no están completos), y 107 perfiles todavía no tienen port para Android.

> ⚠️ **Importante:** `playable` es en el dispositivo de prueba de cada fila, casi siempre un teléfono potente con Adreno 740/750/830 y driver Turnip Vulkan 1.3. No es garantía en todos los teléfonos. En un Huawei Nova 10 (Adreno 642L, Vulkan 1.1, 8 GB de RAM) muchos de estos juegos no arrancan o van lentos, aunque estén en esta lista.

> 🍄 **Super Mario Bros. Wonder sí está en la lista:** `010015100B514000`, `playable`, update **1.2.1**, 60 fps con bajadas a 40. Fue probado el 2026-10-29 en un Lenovo Legion Y700 (Snapdragon 8 Elite, Adreno 830, Android 16), con unos 1,1–1,35 GB de uso. Solo vale la **update 1.2.1**; con el juego base solo (v0) solo se probó el mapa del mundo en un Galaxy Z Fold7. En el Nova 10 falla por el hardware, no porque falte el perfil.

| Juego | Title ID | Versión | FPS | Notas |
|---|---|---|---|---|
| 13 Sentinels: Aegis Rim | `01003FC01670C000` | update 1.10 | 60 fps | por @shirai91 |
| 13 Sentinels: Aegis Rim (Asia) | `01008D7016438000` | base game 1.00 | 60 fps | the Asian release (Japanese, Korean, Chinese) · tested on the Xiaomi 23117RK66C (Android 16) · por @zfitness |
| Advance Wars 1+2: Re-Boot Camp | `0100300012F2A000` | base game 1.0.0 | 60 fps | por @shirai91 |
| Animal Crossing: New Horizons | `01006F8002326000` | update 3.0.3 | 30 fps | local play over Wi-Fi with Switches that run ldn_mitm (Atmosphère 1.11.2 needs ldn_mitm 1.21.2) · por @shirai91 |
| Blasphemous 2 | `010040801A4C8000` | update 1.0.8 | 60 fps | por @shirai91 |
| Captain Toad: Treasure Tracker | `01009BF0072D4000` | update 1.4.2 | 60 fps | por @shirai91 |
| Cardfight!! Vanguard Dear Days 2 | `0100B6F01DAF6000` | update 1.7.2 | 30 fps | , 60 with the 60 fps box · tested on the AYN Odin 2 with a Turnip driver · por @rospec14 |
| Castlevania: Belmont's Curse | `0100BA4026E94000` | update 1.1.0 | 60 fps | por @shirai91 |
| Celeste | `01002B30028F6000` | update 1.4.1.1 | 60 fps | por @shirai91 |
| Dark Souls: Remastered | `01004AB00A260000` | update 1.0.3 | 30 fps | por @shirai91 |
| Disco Elysium - The Final Cut | `01006C5015E84000` | base game 1.0.7 | 30 fps | tested on the Sony XQ-DQ72 and the OnePlus 15 · por @C1oudust |
| Divinity: Original Sin 2 - Definitive Edition | `010027400CDC6000` | v786432 | — | Legion Y700 Gen 4 (Snapdragon 8 Elite, Adreno 830, Android 16) · por @shirai91 |
| Donkey Kong Country Returns HD | `01009D901BC56000` | update 1.1.0 | 60 fps | por @shirai91 |
| Final Fantasy Resonance | `0100606026F12000` | update 1.0.1 | 60 fps | Asian release: tested on the Legion Y700 TB321FU (Adreno 750) with a Turnip Vulkan driver · por @shirai91 |
| FINAL FANTASY RESONANCE (Asian release) | `0100B8A026F14000` | v65536 | — | Lenovo Legion Y700 TB321FU (Snapdragon 8 Gen 3, Adreno 750, Android 16) · por @zFitness |
| Fire Emblem Engage | `0100A6301214E000` | update 2.0.0 | 60 fps | tested on the AYN Thor (Adreno 740) with a Turnip Vulkan driver; Qualcomm's own driver mis-draws Engage Attacks (#122) · por @intermission88 |
| Fire Emblem: Three Houses | `010055D009F78000` | v327680 | — | Lenovo Legion Y700 TB322FC (Snapdragon 8 Elite, Adreno 830, Android 16) · por @shirai91 |
| FM24 Touch | `01008B101B87A000` | update 1.0.1 | 60 fps | OpenGL ES · touch or controller · por @shirai91 |
| Football Manager 26 Touch | `0100D4A023450000` | update 1.0.2 | 30 fps | played by touch · port with a Turnip Vulkan driver (the crowd glitches on Qualcomm's driver) · por @shirai91 |
| Graveyard Keeper 2 | `0100005027A18000` | update 1.0.4 | 60 fps | por @shirai91 |
| Hades II | `0100A00019DE0000` | update 1.0 | 60 fps | por @shirai91 |
| Hollow Knight: Silksong | `010013C00E930000` | update 1.0.30000 | 60 fps | por @shirai91 |
| Kirby and the Forgotten Land | `01004D300C5AE000` | update 1.1.0 | 30 fps | tested on the AYN Thor (Adreno 740) with a Turnip Vulkan driver · por @DPR |
| Kirby's Return to Dream Land Deluxe | `01006B601380E000` | — | 60 fps | tested on the AYN Thor (Adreno 740) with a Turnip Vulkan driver · needs your console's firmware for its fonts (`--firmware`) · por @DPR |
| Layton's Mystery Journey: Katrielle and the Millionaires' Conspiracy DX+ | `0100FDB00AA80000` | v65536 | — | iQOO 9 V2171A (Snapdragon 8 Gen 1, Adreno 730, Android 15) · por @Bokyer |
| Lonely Mountains: Downhill | `0100A0C00E0DE000` | base game 1.0.5 | 60 fps | on Retroid Pocket 6 with PurpleVK · work in progress: brief transition glitch and occasional black/white flashes · por @alexsg91 |
| Mario vs. Donkey Kong | `0100B99019412000` | update 1.0.1 | 60 fps | por @shirai91 |
| Mega Man Battle Network Legacy Collection Vol. 1 | `010038E016264000` | update 1.0.2 | 60 fps | , held · tested on the AYN Odin 2 (Adreno 740) with a Turnip Vulkan driver (Qualcomm's driver crashes or runs at 30) · Battle Network 1, 2 a |
| Mega Man Battle Network Legacy Collection Vol. 2 | `0100734016266000` | update 1.0.3 | 60 fps | , held · tested on the AYN Odin 2 (Adreno 740) with a Turnip Vulkan driver · Battle Network 4, 5 and 6 played: saving, loading, battles, gal |
| Metroid Dread | `010093801237C000` | update 2.1.0 | 60 fps | por @shirai91 |
| NEO: The World Ends with You | `010043B013C5C000` | update 1.03 | — | por @shirai91 |
| NOBUNAGA'S AMBITION: Shinsei | `01007AB012872000` | v65536 | — | Lenovo Legion Y700 TB321FU (Snapdragon 8 Gen 3, Adreno 750, Android 16) · por @mijuu |
| OCTOPATH TRAVELER 0 | `01005270232F2000` | update 1.0.5 | 60 fps | tested on the AYN Thor (Adreno 740) with a Turnip Vulkan driver · por @intermission88 |
| OCTOPATH TRAVELER 0 (Chinese release) | `01001300232F4000` | update 1.0.5 | 60 fps | the Chinese and Korean release · tested on the Xiaomi 23117RK66C (Android 16) · port with Game language: Chinese (Simplified) (`--language z |
| OCTOPATH TRAVELER II | `0100A3501946E000` | update 1.1.1 | 30 fps | (the game's own cap) · tested on the Xiaomi 23117RK66C (Android 16, Adreno 750) with a Turnip Vulkan driver · por @zfitness |
| Paper Mario: The Origami King | `0100A3900C3E2000` | update 1.0.1 | 60 fps | por @shirai91 |
| Paper Mario: The Thousand-Year Door | `0100ECD018EBE000` | update 1.0.1 | 60 fps | work in progress: playable, but lighting flickers (walls go black for single frames after a fall) · por @shirai91 |
| Picross S+ | `0100D7B01AE58000` | update 1.0.1 | — | Retroid Pocket 6 / PurpleVK · menu and puzzle verified; Mali rendering issues · por @alexsg91 |
| Pokémon Brilliant Diamond | `0100000011D90000` | update 1.3.0 | 60 fps | tested on the AYN Thor (Adreno 740) with a Turnip Vulkan driver · por @intermission88 |
| Pokémon Legends: Arceus | `01001F5010DFA000` | update 1.1.1 | 30 fps | tested on the AYN Thor (Adreno 740) with a Turnip Vulkan driver · por @shirai91 |
| Pokémon Legends: Z-A | `0100F43008C44000` | update 2.0.2 | 30 fps | tested to Lumiose station: the city and battles not checked yet · por @shirai91 |
| Pokémon Mystery Dungeon Rescue Team DX | `01003D200BAA2000` | update 1.0.2 | 30 fps | , 60 with the 60 fps option · tested on the AYN Odin 2 (Adreno 740) with a Turnip Vulkan driver · por @rospec14 |
| Pokémon Shield | `01008DB008C2C000` | update 1.3.2 | 30 fps | (as on Switch; 60 runs the game twice as fast) · tested on the AYN Odin 2 (Adreno 740) with a Turnip Vulkan driver · tested to Postwick and  |
| Pokémon Sword | `0100ABF008968000` | update 1.3.2 | 30 fps | (as on Switch; 60 runs the game twice as fast) · tested on the AYN Odin 2 (Adreno 740) with a Turnip Vulkan driver · tested to the Wild Area |
| Pokémon Violet | `01008F6008C5E000` | — | — | 4.0.0 AYN Odin 2 (Adreno 740, Android 13, Turnip) · por @rospec14 |
| Rhythm Heaven Groove | `0100D9F01D474000` | base game 1.0.0 | 60 fps | tested on the Xiaomi 15 (Adreno 830) · por @Flying-dragon-boxing |
| ROMANCE OF THE THREE KINGDOMS XIV | `0100CD4012DCA000` | v786432 | — | Xiaomi 2410DPN6CC haotian (Snapdragon 8 Elite, Adreno 830, Android 16) · por @shirai91 |
| Silver Pines | `0100D5B026844000` | v131072 | — | POCO X3 Pro (Snapdragon 860, Adreno 640, Android 13), community test · por @zfitness |
| South Park: The Stick of Truth | `010043600B6A6000` | base game 1.0.0 | 30 fps | a Vulkan 1.3 driver is needed (Turnip packed on the Adreno 640) · por @Absenti |
| Super Mario 3D World + Bowser's Fury | `010028600EBDA000` | update 1.2.2 | 60 fps | tested on the AYN Thor (Adreno 740) with a Turnip Vulkan driver · por @DPR |
| Super Mario Bros. Wonder | `010015100B514000` | update 1.2.1 | 60 fps | , dips to 40 · por @shirai91 |
| Super Mario Odyssey | `0100000000010000` | update 1.4.1 | 60 fps | shake the device to throw Cappy · por @shirai91 |
| Super Robot Wars 30 | `0100ECB0129BE000` | v655360 | — | Lenovo Legion Y700 TB321FU (Snapdragon 8 Gen 3, Adreno 750, Android 16) · por @mijuu |
| Tales of Berseria Remastered | `01003FD01F22E000` | v262144 | — | (1.0.5) Sony XQ-DQ72 (Adreno 740) and OnePlus 15 (Snapdragon 8 Elite Gen 5) · por @C1oudust |
| Tales of Eternia Remastered | `010006E0230AC000` | update 2.0.0 | 60 fps | por @shirai91 |
| Teenage Mutant Ninja Turtles: Shredder's Revenge | `0100BB8017F24000` | v589824 | — | Xiaomi 23117RK66C (Android 16) · por @zFitness |
| The Binding of Isaac: Afterbirth+ | `010021C000B6A000` | v524288 | — | OnePlus 11 CPH2449 (Snapdragon 8 Gen 2, Adreno 740, Android 15) · por @randall-liao |
| The Legend of Zelda: Echoes of Wisdom | `01008CF01BAAC000` | version 1.1.0 | — | playable on Retroid Pocket 6 with PurpleVK · work in progress: minor transparency artifacts around rifts · por @alexsg91 |
| The Legend of Zelda: Link's Awakening | `01006BB00C6F0000` | update 1.1.0 | 60 fps | (drops to 30 on slow frames by default; uncomment the two NOPs in `patches.py` to hold 60 on fast chips — may cause judder and slow-motion o |
| The World Ends with You -Final Remix- | `0100C1500B82E000` | base game 1.0.0 | 60 fps | played by touch · por @shirai91 |
| Tomodachi Life: Living the Dream | `010051F0207B2000` | update 1.0.4 | 60 fps | por @shirai91 |
| Toy Story 3 Complete Edition | `01001DC025BC4000` | v196608 | — | Samsung Galaxy S23 Ultra SM-S918B (Snapdragon 8 Gen 2, Adreno 740, Android 17) · por @christianoguedes |
| Trails in the Sky the 2nd (Korean release) | `0100E8B028B54000` | update 1.0.3 | 60 fps | a · 60 fps in the opening scene · tested on the Xiaomi 23117RK66C (Android 16, Adreno 750) with a Turnip Vulkan driver · por @zFitness |
| Ultra Kaiju Monster Rancher | `01008E0019388000` | update 1.0.1 | 30 fps | (60 runs the game twice as fast) · tested on the AYN Odin 2 (Adreno 740) with a Turnip Vulkan driver · handheld 3D resolution by default, do |
| UNDER NIGHT IN-BIRTH Exe:Late[cl-r] | `010038C00EC34000` | update 1.0.3 | 60 fps | por @shirai91 |
| UNDER NIGHT IN-BIRTH II Sys:Celes | `0100BD401D18A000` | update 1.42 | 60 fps | por @shirai91 |
| Unpacking | `0100701015846000` | update 2.01 | 60 fps | played by touch · por @shirai91 |
| Untitled Goose Game | `010082400BCC6000` | update 1.1.2 | 60 fps | por @christianoguedes |
| Viractal: Will You Trust Your Party? | `0100FD501F95A000` | update 1.4.5 | — | por @shirai91 |
| Xenoblade Chronicles: Definitive Edition | `0100FF500E34A000` | update 2.0.0 | 30 fps | tested on the AYN Odin 2 with a Turnip driver · tested to Colony 9, the pause menu and saving: later maps not checked yet · the scene drops  |

Fuente: [docs/PORT_CHECKLIST.md](docs/PORT_CHECKLIST.md) — ahí están también los juegos en `wip`, `experimental` y `boots`, y los 107 sin portar todavía. Esta lista se genera de ese archivo; si el original cambia, hay que actualizarla.


## For players: port a game without programming

### Route one: port on the phone (recommended)

1. **Install the app**: download `nx2arm-<version>.apk` from [Releases](https://github.com/zFitness/nx2androidX/releases/latest) and install it with the system's own installer.
2. **First start**: walk the onboarding (storage access → environment → keys → done); the environment step downloads and unpacks about 700 MB.
3. **Builds tab**: tap **Choose a game file**, pick the base game (the updates and the DLC next to it are taken along), then tap **Start a port**. The port runs in the background; the notification bar keeps the progress.
4. **Library tab**: when the port is done the data pack is in the library — tap **Run** and play.

The port's own options sit on the Builds tab too: **Touch game** (the on-screen gamepad starts hidden), **60 fps** and **Experimental port** (a game that is not adapted yet).

### Route two: port on an ARM64 Linux machine (the AppImage)

This repository's own desktop package, for the DroidDeck tablet line and other ARM64 Linux machines: download `nx2arm-<version>-linux-arm64-with-profiles.AppImage` from [Releases](https://github.com/zFitness/nx2androidX/releases/latest), make it executable and run it — the **Build** tab ports the game on the machine itself, the **Library** runs it. The machine provides SDL3, Vulkan and (optionally) FFmpeg; the Build tab's first card lists what is missing, with the command that installs it ([the ARM Linux line](#the-arm-linux-line-early-test-delivery)).

### Route three: port on a PC or a Mac

The PC tool is released upstream, by nx2android; this repository's releases hold the APK, the profiles package and the ARM64 AppImage.

1. Download `nx2android-<version>-windows-x64.zip` (Windows), `nx2android-<version>-macos-arm64.zip` (Mac with Apple silicon), `nx2android-<version>-linux-x64.zip` (Linux on a PC) or `nx2android-<version>-linux-arm64.zip` (Linux on ARM) from the upstream [nx2android Releases](https://github.com/shirai91/nx2android/releases/latest), unzip it and start **nx2android** (on a Mac, see [packaging/INSTALL.md](packaging/INSTALL.md#1-start-the-app) first).
2. **Setup** tab: click **Download missing tools** (the Android NDK, the .NET SDK and platform-tools, about 1 GB, from Google and Microsoft), then set your **prod.keys**. Every line turns green.
3. **Port** tab: choose the folder with the game's NSP, XCI, NSZ or XCZ files (base game, update, DLC) and click **Port**.
4. The port leaves the game's data pack (`<Game>-data/`) in the game folder. The phone app keeps its own data packs in its own private folder and does not read that one — to play on the phone, port the game on the phone (route one).

   A computer is not needed at all: the app ports the game itself, see route one.

### Common switches

- **A game played by touch**: tick **Touch game** on the Builds tab (phone) or the Port tab (PC, `--touch`). The on-screen gamepad then starts hidden and every touch but one on the menu button goes to the game; the pause menu shows the gamepad again.
- **A game slowed by its draw calls in busy scenes**: tick **Multithread replay** on the Port tab (`--mt-replay`). The game's Vulkan commands are then recorded on a thread of their own. It stays on until you port the game again without it.
- **Experimental 2× frame generation**: supply your own `Lossless.dll` (a Lossless Scaling 3.2.2 or newer DLL with the LSFG 3.1 Performance shaders). In the game's pause menu, open the **Picture** tab and choose **Import Lossless.dll**; the app's document picker copies it into the game's own files folder. You can also place the DLL there directly. **Frame generation** stays off until you turn it on, and is unavailable when the DLL is missing or incompatible. **Target FPS** offers **60 FPS** (the default) and **No limit**; the frame counter reports render, display and submitted frame rates separately. If the DLL disappears during play the ordinary presentation resumes and your switch setting is kept. The app ships no DLL; the integration code is MIT-licensed and its notice travels with the APK.
- **To arrange the on-screen controls**: open the pause menu's **Gamepad** tab and choose **Edit layout**: drag a control to move it, pinch or use **− / +** to resize it. **Save** keeps the layout for the next launch and **Cancel** discards your edits. **Snap to grid** (off at first, and remembered) shows a square grid and snaps each control's center to it as you drag.
- **The game opens from the app's library page**: it shows the game, where its files are, and the language and the Vulkan driver to run it with. The main action starts the game, and the choices are kept in the data pack's `env.txt`, so they last.
- **To run a game with a Vulkan driver the device's own does not** (Mesa's Turnip on Adreno GPUs): set **Vulkan driver folder** on the Port tab (`--vulkan-driver-dir`); the pack carries them all and the app lets the player pick one, the device's own driver being the first choice. On the phone the drivers are managed in the app's own **Vulkan driver** section — see [Vulkan drivers on the phone](#vulkan-drivers-on-the-phone) above.
- **A game that crashes with "AllocateAddressRegion … refused (0x1803)" in its log** needs more address space: raise **Extra address space** on the Port tab (`--alias-headroom` on the command line), for example 16 GB, then 24 GB. [packaging/INSTALL.md](packaging/INSTALL.md#when-something-goes-wrong) says more.
- **The app looks for a newer release too**: when it starts, it checks the release page quietly, and if there is a newer version it opens a popup that says which version is out and what changed in it. **Later** puts it away until the next start; the **Settings** tab has a **Check for updates** entry that checks again on demand. The app downloads nothing by itself — the popup leads to the release page, where the APK is.
- **Pokémon Legends: Arceus and Pokémon Legends: Z-A keep their shaders in Oodle-compressed archives**, which only the game's own decoder can open. On the phone the port decodes them here — the phone is the ARM64 machine that runs the game's own code — so nothing else is needed. On the desktop tool the same decode runs on a device you plug in: have platform-tools (adb) from the Setup tab, and connect the device with USB debugging on before you click **Port**.
- **Chinese or Korean text drawn as `???`** (the PC tool): choose a TrueType font with those characters as **System font** on the Port tab (`--shared-font`, a single `.ttf`, not a `.ttc`). It goes in the data pack; the tool ships none. The font needs Latin letters too, and a static one is safest: Super Mario Odyssey crashed at start with a phone's Hangul-only variable font. `devtools/make_shared_font.py` merges fonts you have into one such font, for example your Android phone's own Roboto and Korean font with `--adb` (`python devtools/make_shared_font.py --adb -o korean.ttf`).
- **A game that reads system data from the console's firmware** (`sysdata` in its profile; Mario Kart 8 Deluxe builds its Mii heads from MiiModel; a profile that lists the shared font titles 0100000000000811 and 0100000000000810 needs the same folder for its text and button icons): the PC tool cannot ship the console's own system content files. Copy them (`.nca`) to a folder on the PC and give it with `--firmware <folder>` (or `porter config firmware <folder>` once). Without it the host's empty stand-in is used (the fonts: Android's own font and generated icons).
- **The game is already on the device for an emulator** (the PC tool): the app can read the game's files (its RomFS, most of its size) from that dump's folder instead of a second copy: type the dump's RomFS folder in the app's **RomFS on the device** field (or give it to `--romfs-at`) before you install, which must be the same game version as the port.

## Saves

**On the phone**: the library page → the game → the detail page → **Saves**. **Export the saves** asks the system file manager where the package goes and writes the save there as a zip; **Import the saves…** takes a zip from anywhere the file manager can see.

An import replaces the save the game has, so the app asks before it does it: the package's name, and the fact that the progress it replaces cannot be brought back. A package carrying another game's title ID is refused, and the unpacked size is capped. Uninstalling the app deletes its saves: copy them out first.

**On a computer** (the desktop tool's **Saves** tab): the saves travel between the device and the PC over adb. An export is a folder in `Android/data/<package>/files/saves/` on the device, the save's files as a console's save tools copy them, so a save from a console imports the same way.

## For developers

Start here: [docs/GETTING_STARTED.md](docs/GETTING_STARTED.md) — the tools to install, the two working loops (the desktop tool and the phone app), the tests and the release steps.

Running from the repository, the command line, the repository layout, building the bundle, tests and commit messages: [docs/DEVELOPMENT_GUIDE.md](docs/DEVELOPMENT_GUIDE.md). How it is put together: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Contributing

Contributions are welcome, and the first one does not have to be code.

- **A game runs on your device?** Open a **Game report** issue: the game, your device, the version and the frame rate. It puts the game on the list, with your name on it.
- **A game does not run yet?** Open a **Port request** issue. Some games cannot be ported at all; the issue says which ones, so the next person does not lose an evening over it.
- **A game to port?** [docs/PORTING_GUIDE.md](docs/PORTING_GUIDE.md) — the whole flow, on the phone or on a computer, and no computer is needed at all.
- **Code, docs or translations?** [CONTRIBUTING.md](CONTRIBUTING.md) — the rules, the repository map, the tests and the commit messages.

Still on the todo list — community contributions welcome:

- [ ] **Hardware decoding on Linux**
- [ ] **Cheats and mods**
- [ ] **More games**
- [ ] **Build success rate**

A question that fits no template is welcome too: the **Question** form is the way in. A game that runs goes through the **Game report** form, a game that does not through the **Port request** form.

Every issue starts from a form: an issue with nothing in it is closed by a bot, and the comment on it points back at the forms.

## Keys and game files

Reading your game files while it ports them needs your `prod.keys` — the keys your own console uses. This repository and its releases contain no keys, no game files, no firmware and nothing extracted from them; the tool never downloads any of them, and this project provides no method or link to obtain keys. Dump both from your own Switch, and don't share them or the data packs built from them.

The tool is for running personal backups of the games you own. How you obtain the game files and the keys, and whether that is legal where you live, is for you to judge and to answer for.

The game profiles under `nxnative/dm/games/` hold interoperation metadata only: the hashes that identify a game's shaders, the offsets inside a module, and patch stubs of a few bytes of machine code that make a particular game build run. They are the information the host needs to work with a game, not the game itself.

## Contributors

Everyone who is in this repository's history, and everyone who comes with a pull request: a game brought up, a device bug fixed, a document corrected. A report that a game runs counts too.

<!-- ALL-CONTRIBUTORS-LIST:START - Do not remove or modify this section -->
<!-- prettier-ignore-start -->
<!-- markdownlint-disable -->
<table>
  <tbody>
    <tr>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/shirai91"><img src="https://avatars.githubusercontent.com/u/8848513?v=4&size=100" width="100px" height="100px" alt="Tung Pham"/><br /><sub><b>Tung Pham</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=shirai91" title="Code">💻</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=shirai91" title="Documentation">📖</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=shirai91" title="Tests">⚠️</a> <a href="https://github.com/zFitness/nx2androidX/pulls?q=is%3Apr+reviewed-by%3Ashirai91" title="Reviewed Pull Requests">👀</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/zFitness"><img src="https://avatars.githubusercontent.com/u/41500499?v=4&size=100" width="100px" height="100px" alt="zfitness"/><br /><sub><b>zfitness</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=zFitness" title="Code">💻</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=zFitness" title="Documentation">📖</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=zFitness" title="Tests">⚠️</a> <a href="https://github.com/zFitness/nx2androidX/pulls?q=is%3Apr+reviewed-by%3AzFitness" title="Reviewed Pull Requests">👀</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/15622162922"><img src="https://avatars.githubusercontent.com/u/49612681?v=4&size=100" width="100px" height="100px" alt="15622162922"/><br /><sub><b>15622162922</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=15622162922" title="Code">💻</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/mijuu"><img src="https://avatars.githubusercontent.com/u/3092175?v=4&size=100" width="100px" height="100px" alt="Raymond"/><br /><sub><b>Raymond</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=mijuu" title="Code">💻</a> <a href="https://github.com/zFitness/nx2androidX/commits?author=mijuu" title="Tests">⚠️</a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/MWadstein"><img src="https://avatars.githubusercontent.com/u/5479920?v=4&size=100" width="100px" height="100px" alt="Mathew Wadstein"/><br /><sub><b>Mathew Wadstein</b></sub></a><br /><a href="https://github.com/zFitness/nx2androidX/commits?author=MWadstein" title="Code">💻</a></td>
    </tr>
  </tbody>
</table>

<!-- markdownlint-restore -->
<!-- prettier-ignore-end -->

<!-- ALL-CONTRIBUTORS-LIST:END -->

## License

The code this repository owns and maintains — the porter, the desktop app, the phone app, the packaging, the docs and the nxnative engine tree this fork maintains — is GPL-3.0-or-later: [LICENSE](LICENSE). [NOTICE.md](NOTICE.md) says what those terms cover, who holds the copyright on what, and which upstream code this repository continues. The third-party code in the tree keeps its own license; every component is listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

The phone app carries no further copyleft component: the frame generation is not in this build. The third-party components it does use are permissive, and each one is listed with its license text in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). What that means for the app is in [android/NOTICE.md](android/NOTICE.md).

## Acknowledgements

This project is one branch of a family, and it stands on other people's work:

- **[nx2android](https://github.com/shirai91/nx2android)** — the project this repository is built on: it ports a game on the PC and packages the APK; this repository is its phone side. Its maintainers and contributors are where the assistant's knowledge base comes from: several hundred of their pull requests, distilled into a diagnosis that ships with the app.
- **[seedds/nxnative](https://github.com/seedds/nxnative)** — the engine underneath it: the host that stands in for the console's services, the NVN-on-Vulkan replay, the shader translator, and the game profiles that many of these ports were brought up against. MIT licensed upstream; our fork of it, which lives in `nxnative/`, is GPL-3.0-or-later like the rest of this repository.
- **The nxnative contributors** — for the engine, the tooling and the profiles.
- **The maintainers of both upstreams** — for reviewing pull requests from strangers and keeping the door open for a branch like this one.
- **[NX2Apple](https://github.com/LNPANDY/NX2Apple)** — the Apple route of the same engine: the macOS builder and the shared iPhone/iPad library. Thanks for keeping the line alive on Apple devices.
- **[BananaNative](https://github.com/Raphix91/BananaNative)** — the branch that takes the engine to Android and runs a few Switch 2 games natively on a phone. Thanks for taking it further than we did.
- **[Mesa](https://www.mesa3d.org/)** — for Turnip, the Vulkan driver the app can download for Adreno GPUs.
- **Lossless Scaling** — for Lossless.dll, the frame generator the app can use; its resources are neither bundled here nor downloaded by us.
- **Everyone who filed an issue, sent a patch, wrote a game profile or translated the docs** — this branch stands on their work too.

Everything shipped in the tree keeps its own license; the index is [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Trademarks

Switch, NVN and the game names in this README are trademarks of Nintendo and of the respective publishers and developers; they are used here only to identify the games this tool is compatible with and to explain technical details. The screenshot is of the app itself, running the player's own game files. This project is not affiliated with, endorsed by or sponsored by them.
