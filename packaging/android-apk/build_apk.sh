#!/usr/bin/env bash
# Build the phone app: the payload (the rootfs, the build tools, the tool's tree) and the APK.
#
#   bash packaging/android-apk/build_apk.sh [debug|release] [--bundle-payload] [--force-env] [--no-payload] [--kyvren]
#
# --kyvren builds the KYVREN app (the :kyvren module: same engine and environment, its own
# package, signing and console interface) instead of Switch One (:app). The environment parts
# are the same three release assets either way.
#
# The steps:
#   1. the rootfs from the nixport payload release (the patched glibc, Python and the rest of the runtime)
#   2. the build tools: Google's NDK (its sysroot and compiler-rt) + an ARM64 LLVM + glslc from Debian
#   3. the tool's own tree and the Python modules, staged as the app's assets
#   4. the APK (Gradle)
#
# The APK is small by default: the environment is packed once as three separate parts
# (packaging/android-apk/.cache/env-dist/environment-{rootfs,tool,agent}.pkg, with
# environment.json saying what they are) and uploaded beside the APK as release assets; the
# app downloads them on its first start. The parts are only packed again when the environment
# changed (build_assets.py fingerprints the inputs) — so rebuilding the app is a Gradle build,
# not a repack of the environment. --bundle-payload packs the whole environment into the APK
# instead, the old way; --force-env packs the parts again whatever the fingerprint says.
# --no-payload builds only the app (the phone must already have the environment unpacked).
#
# The downloads are kept in packaging/android-apk/.cache (not committed). The payload release is public: the
# download needs the gh CLI signed in (any account), not a token with access to NixPort/nixport-rootfs.
set -euo pipefail
cd -- "$(dirname -- "$0")/../.."
root=$PWD
here=$root/packaging/android-apk
cache=$here/.cache
variant="debug"
# --no-payload: only the app, without the rootfs and the build tools (the phone already has them unpacked)
payload_flag=""
# --bundle-payload: the whole environment in the APK, the old way (a big APK, no download)
bundle_flag=""
# --force-env: pack the environment parts again whatever the fingerprint says
force_env_flag=""
# --kyvren: the KYVREN app module instead of Switch One
module="app"
for a in "$@"; do
    case "$a" in
        debug|release) variant="$a" ;;
        --kyvren) module="kyvren" ;;
        --no-payload) payload_flag="-PnoPayload" ;;
        --bundle-payload) bundle_flag="1" ;;
        --force-env) force_env_flag="--force-env" ;;
        *) echo "usage: bash packaging/android-apk/build_apk.sh [debug|release] [--bundle-payload] [--force-env] [--no-payload] [--kyvren]" >&2; exit 2 ;;
    esac
done
# A failed build must leave no APK that could be uploaded as this build's: the old one goes now,
# not just before Gradle (a failure in the assets would otherwise leave it looking fresh).
rm -f "$root/android/$module/build/outputs/apk/$variant/"*.apk
# The packager reads the built app's version from this module's build file
# (on the kyvren branch the Switch One module does not exist).
export NX2A_APP_MODULE="$module"

die() { echo "android-apk: $*" >&2; exit 1; }

command -v gh >/dev/null || die "the gh CLI is needed (the rootfs comes from the nixport payload release)"
# The scripts need Python 3.11+: macOS's /usr/bin/python3 is 3.9, whose TLS stack stalls on the Debian index.
# The first interpreter that is new enough wins: the Homebrew names, then whatever python3 is.
py=
for c in python3.12 python3.11 python3.13 python3.14 python3; do
    command -v "$c" >/dev/null || continue
    if "$c" -c 'import sys; raise SystemExit(sys.version_info < (3, 11))' 2>/dev/null; then py=$c; break; fi
done
[[ -n $py ]] || die "Python 3.11+ is needed (macOS's own python3 is 3.9): install one or put it first on PATH"
echo ">> python: $py ($("$py" -c 'import platform; print(platform.python_version())'))"

# The Gradle build needs a JDK the Android plugin can make its image with (jlink): a GraalVM fails
# there ("Failed to transform core-for-system-modules.jar"). Android Studio's own runtime is the one
# that is known to work, so it is the default when it is there; a machine without it (CI) keeps the
# JAVA_HOME it was given. NX2A_JDK overrides both.
if [[ -n ${NX2A_JDK:-} ]]; then
    export JAVA_HOME=$NX2A_JDK
else
    for jbr in "/Applications/Android Studio.app/Contents/jbr/Contents/Home" "$HOME/Library/Java/JavaVirtualMachines"; do
        if [[ -x $jbr/bin/jlink ]]; then export JAVA_HOME=$jbr; break; fi
    done
fi
[[ -n ${JAVA_HOME:-} ]] || die "no JDK was found (set JAVA_HOME or NX2A_JDK to one)"

mkdir -p "$cache"

# 1. the rootfs (the supply channel's release)
if [[ ! -s $cache/payload-arm64.tar.gz ]]; then
    echo ">> the payload (nixport-rootfs@payload-latest)"
    gh release download payload-latest -R NixPort/nixport-rootfs -p payload-arm64.tar.gz -D "$cache" \
        || die "the payload is not reachable (gh release download payload-latest -R NixPort/nixport-rootfs)"
fi

# 2. the build tools
echo ">> the build tools"
"$py" "$here/fetch_debs.py" --out "$cache/debs" --cache "$cache/.deb-cache" glslc >/dev/null
"$py" "$here/build_toolchain.py" --out "$cache/toolchain" --cache "$cache" --debs "$cache/debs"

# The Android NDK shader-tools archive may contain a broken libc++.so on Linux runners; use the
# Debian glslc shipped in the toolchain for host shader generation.
export PATH="$cache/toolchain/bin:$PATH"
export LD_LIBRARY_PATH="$cache/toolchain/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"

# 2b. the host's precompiled objects (jugar-sin-portear, Fase 1): the generic
# objects, built with the environment's own NDK (r27c, the cached zip step 2
# fetched) — on Linux only, and only when the NDK is there; otherwise the phone
# compiles the whole host itself (Fase 2's fallback), so a missing NDK or a
# failed build warns and the build goes on without them.
host_objs_flag=""
if [[ $(uname -s) == Linux ]]; then
    ndk_zip="$cache/android-ndk-r27c-linux.zip"
    if [[ -s $ndk_zip ]]; then
        if [[ ! -d $cache/android-ndk-r27c ]]; then
            echo ">> the NDK for the host's precompiled objects (r27c)"
            unzip -q "$ndk_zip" -d "$cache" \
                || die "the NDK zip did not extract ($ndk_zip)"
            # Python's zip extraction does not reliably preserve executable bits.
            # glslc is invoked directly while building host-objs, so restore them.
            find "$cache/android-ndk-r27c" -type f -path '*/shader-tools/*' -exec chmod a+rx {} +
        fi
        # the output holds one <fingerprint> directory per build: a stale one
        # would stop the pack (build_assets.py expects exactly one), so it is
        # rebuilt from scratch here (build.py only recompiles what changed)
        rm -rf "$cache/host-objs"
        if "$py" "$root/nxnative/dm/android/build.py" --prebuilt-objs "$cache/host-objs" \
                --game 0100F43008C44000 --ndk "$cache/android-ndk-r27c" --adrenotools --jobs 4; then
            host_objs_flag="--host-objs $cache/host-objs"
        else
            echo "   (the host's precompiled objects did not build: the phone compiles the whole host itself)"
        fi
    else
        echo "   (no NDK zip in the cache yet: the host's precompiled objects are skipped, the phone compiles the whole host itself)"
    fi
else
    echo "   (the host's precompiled objects are built on Linux only: the phone compiles the whole host itself)"
fi

# 3. the payload the app ships (small by default: the environment as separate artifacts)
echo ">> the app's assets"
env_reused=""
if [[ -n $payload_flag ]]; then
    echo "   skipped (--no-payload): the phone must already have the environment"
elif [[ -n $bundle_flag ]]; then
    "$py" "$here/build_assets.py" --out "$cache/assets" --apk-out "$cache/apk-assets" \
        --payload "$cache/payload-arm64.tar.gz" --toolchain "$cache/toolchain" $host_objs_flag
    # nx_extract for the phone, built here (the phone's .NET SDK cannot): after the assets, which it joins
    "$py" "$here/build_nx_extract.py" || echo "   (no nx_extract for the phone: the .NET SDK is missing)"
    # The phone runs the C# tools but cannot build them: without them it would try to build the shader
    # translator itself and wait for a network that is not there.
    for t in "$cache/assets/tool/tools/nx_extract/nx_extract" "$cache/assets/tool/tools/dmsh_xlate/dmsh_xlate.dll"; do
        [[ -f $t ]] || die "the app's C# tools are missing: $t (build_nx_extract.py needs the .NET SDK: install it or set DOTNET=/path/to/dotnet)"
    done
else
    # The environment as three parts, beside the APK: packed again only when it changed
    # (build_assets.py fingerprints the inputs). When it is reused, the C# tools and the
    # loader's hooks are already in the parts, so they are not built again either.
    "$py" "$here/build_assets.py" --out "$cache/assets" --apk-out "$cache/apk-assets" \
        --env-out "$cache/env-dist" $force_env_flag $host_objs_flag \
        --payload "$cache/payload-arm64.tar.gz" --toolchain "$cache/toolchain"
    if [[ -f "$cache/env-dist/.env-reused" ]]; then
        env_reused="1"
        echo "   reused: the environment did not change, so no repack (and no C# tools rebuild)"
    else
        # nx_extract for the phone, built here (the phone's .NET SDK cannot): after the assets, which it joins
        "$py" "$here/build_nx_extract.py" || echo "   (no nx_extract for the phone: the .NET SDK is missing)"
        # The phone runs the C# tools but cannot build them: without them it would try to build the shader
        # translator itself and wait for a network that is not there.
        for t in "$cache/assets/tool/tools/nx_extract/nx_extract" "$cache/assets/tool/tools/dmsh_xlate/dmsh_xlate.dll"; do
            [[ -f $t ]] || die "the app's C# tools are missing: $t (build_nx_extract.py needs the .NET SDK: install it or set DOTNET=/path/to/dotnet)"
        done
    fi
fi

# The Vulkan driver loader: the host dlopens it by name, so it goes into the app's own native library folder
# (the one the Android linker searches). Its four hooks go into the app's assets, where the porter takes them
# for the data pack (the host hands the loader the folder it sits in, and the loader looks the hooks up there).
# The phone has no C++ compiler, so it is built here. Not part of the payload: the app needs it either way.
# When the environment was reused, the hooks are already in the parts and the loader is already in the
# native library folder from the last build — it is only checked, not built again.
if [[ -n $env_reused ]]; then
    [[ -f "$cache/jniLibs/arm64-v8a/libadrenotools.so" ]] || die "the driver loader is missing from the cache (run with --force-env to rebuild the environment)"
    echo ">> the Vulkan driver loader (reused)"
else
    echo ">> the Vulkan driver loader"
    "$py" "$here/build_adrenotools.py" --out "$cache/assets/tool/tools/adrenotools" --jni-out "$cache/jniLibs/arm64-v8a" \
        || die "the driver loader did not build: a Vulkan driver the player picks would not load"
    [[ -f "$cache/jniLibs/arm64-v8a/libadrenotools.so" ]] || die "the driver loader is not in the app's native library folder"
fi

# Finalize after the C# tools and hooks have joined the tree: the archive is packed again, so it holds them.
# In the small build the parts are packed instead (with the tools and the hooks in them). When the
# environment was reused there is nothing to pack.
if [[ -z $payload_flag ]]; then
    if [[ -n $bundle_flag ]]; then
        "$py" "$here/build_assets.py" --out "$cache/assets" --apk-out "$cache/apk-assets" --finalize $host_objs_flag
    elif [[ -z $env_reused ]]; then
        "$py" "$here/build_assets.py" --out "$cache/assets" --apk-out "$cache/apk-assets" \
            --env-out "$cache/env-dist" --finalize $host_objs_flag
    fi
fi

# 4. the APK
echo ">> the APK"
# The old APK goes first: the packaging task writes the new zip over the old file, and a smaller build
# would leave the old bytes in it (a 380 MB APK that holds 215 MB of content).
rm -f "$root/android/$module/build/outputs/apk/$variant/"*.apk
cd "$root/android"
./gradlew ":$module:assemble$("$py" -c "print('Debug' if '$variant' == 'debug' else 'Release')")" $payload_flag --console=plain
apks=("$root/android/$module/build/outputs/apk/$variant"/*.apk)
[[ ${#apks[@]} -eq 1 && -f ${apks[0]} ]] || die "expected exactly one APK in android/$module/build/outputs/apk/$variant, found ${#apks[@]}"
apk=${apks[0]}
if [[ -z $payload_flag && -z $bundle_flag ]]; then
    # The four release assets belong together: the manifest inside the APK is the one beside the
    # parts, and every part is there whole with the size and SHA-256 the manifest promises.
    # A mismatch dies here, not on the player's phone.
    "$py" - "$apk" "$cache/env-dist" <<'PYEOF' || die "the APK and the environment parts do not belong together (see above): do not upload them"
import hashlib, json, sys, zipfile
from pathlib import Path
apk, env = Path(sys.argv[1]), Path(sys.argv[2])
manifest_file = env / 'environment.json'
if not manifest_file.is_file():
    print(f'no {manifest_file}', file=sys.stderr); raise SystemExit(1)
text = manifest_file.read_bytes()
with zipfile.ZipFile(apk) as z:
    try: inside = z.read('assets/environment.json')
    except KeyError:
        print('the APK carries no assets/environment.json', file=sys.stderr); raise SystemExit(1)
if inside != text:
    print('assets/environment.json in the APK is not the environment.json beside the parts', file=sys.stderr); raise SystemExit(1)
manifest = json.loads(text)
for part in manifest.get('parts', []):
    f = env / part['name']
    if not f.is_file():
        print(f'missing part {f}', file=sys.stderr); raise SystemExit(1)
    data_hash = hashlib.sha256(f.read_bytes()).hexdigest()
    if f.stat().st_size != part['sizeBytes'] or data_hash != part['sha256']:
        print(f'part {part["name"]} does not match the manifest (size or SHA-256)', file=sys.stderr); raise SystemExit(1)
print(f'>> verified: the APK manifest and the {len(manifest.get("parts", []))} environment parts belong together')
PYEOF
fi
echo
echo "APK: $apk ($(du -m "$apk" | cut -f1) MB)"
if [[ -z $payload_flag && -z $bundle_flag ]]; then
    echo "Environment: $cache/env-dist ($(du -m "$cache/env-dist" | cut -f1) MB: the three parts and environment.json)"
    echo "   upload beside the APK as release assets: environment-rootfs.pkg, environment-tool.pkg,"
    echo "   environment-agent.pkg (environment.json already rides inside the APK)"
    echo "   all four from THIS build, together: parts from another build do not match"
    echo "   the APK's manifest, and the app refuses them"
    echo "   plus the game profiles package ($cache/profiles/nx2arm-profiles-*.zip): the app's"
    echo "   online profile update downloads it from the release, and a re-port alone never"
    echo "   brings a new android.tsv: the porter reads the profile from the player's"
    echo "   imported package, not from the environment"
fi
