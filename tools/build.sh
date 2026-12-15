#!/usr/bin/env bash
set -euo pipefail

project=$(cd "$(dirname "$0")/.." && pwd)
build=${TORROUTES_BUILD_DIR:-"$project/.build"}
android_sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
tools=${ANDROID_BUILD_TOOLS:-"$android_sdk/build-tools/35.0.0"}
platform=${ANDROID_PLATFORM_JAR:-"$android_sdk/platforms/android-35/android.jar"}
go_cmd=${TORROUTES_GO:-go}
ndk=${ANDROID_NDK_ROOT:-"$android_sdk/ndk/28.2.13676358"}
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
output=${1:-"$project/Veil-1.2.3-build21.apk"}
tor_version=0.4.9.17.1
geo_version=0.4.9.16-1
work="$build/work"
abis=(arm64-v8a armeabi-v7a x86_64)

mkdir -p "$build/cache" "$work" "$(dirname "$output")"
rm -rf "$work"
mkdir -p "$work/gen" "$work/classes" "$work/dex" "$work/package/assets/notices"
for abi in "${abis[@]}"; do mkdir -p "$work/package/lib/$abi"; done

download() {
    local url=$1 path=$2 hash=$3
    if ! printf '%s  %s\n' "$hash" "$path" | sha256sum --status -c; then
        curl --fail --retry 2 --silent --show-error --location "$url" -o "$path.tmp"
        printf '%s  %s\n' "$hash" "$path.tmp" | sha256sum -c
        mv "$path.tmp" "$path"
    fi
}
previous=${TORROUTES_PREVIOUS_APK:-}
if [[ -n "$previous" ]]; then
    printf '%s  %s\n' \
        254b007e75f7ddf17dedacc6689c12fc31d1a1b5c9c5eddfdff2ab193454d25c "$previous" | sha256sum -c
    for abi in arm64-v8a x86_64; do
        for library in libtor.so liblyrebird.so; do
            unzip -p "$previous" "lib/$abi/$library" > "$work/package/lib/$abi/$library"
        done
    done
    unzip -p "$previous" assets/geoip > "$work/package/assets/geoip"
    unzip -p "$previous" assets/geoip6 > "$work/package/assets/geoip6"
    unzip -p "$previous" assets/notices/lyrebird-dependencies.txt \
        > "$work/package/assets/notices/lyrebird-dependencies.txt"
else
    geo="$build/cache/tor-geoipdb_$geo_version.deb"
    download "https://deb.debian.org/debian/pool/main/t/tor/tor-geoipdb_${geo_version}_all.deb" \
        "$geo" 5f391e15eab804cd7810853d70bdc8415601dc14ee30ba8e2eaea7052a71f390
    dpkg-deb -x "$geo" "$work/geo"
    cp "$work/geo/usr/share/tor/geoip" "$work/geo/usr/share/tor/geoip6" "$work/package/assets/"
fi
# The previous APK only supplies the 64-bit Tor binaries.
aar="$build/cache/tor-android-$tor_version.aar"
download "https://raw.githubusercontent.com/guardianproject/gpmaven/master/info/guardianproject/tor-android/$tor_version/tor-android-$tor_version.aar" \
    "$aar" 74d007c4ed6b5ff4fdadf3e2c3113fe7d7b4026717e633230cd8936a141a9ac3
for abi in "${abis[@]}"; do
    target="$work/package/lib/$abi/libtor.so"
    if [[ ! -s "$target" ]]; then
        unzip -p "$aar" "jni/$abi/libtor.so" > "$target"
    fi
done
cp "$project"/licenses/*.txt "$work/package/assets/notices/"
cp "$project/CHANGELOG.md" "$work/package/assets/CHANGELOG.md"

(
    cd "$project/native"
    CGO_ENABLED=0 GOOS=android GOARCH=arm64 "$go_cmd" build -buildvcs=false -buildmode=pie -trimpath \
        -ldflags '-s -w' -o "$work/package/lib/arm64-v8a/libpacket.so" .
    CGO_ENABLED=1 GOOS=android GOARCH=arm GOARM=7 CC="$llvm/armv7a-linux-androideabi29-clang" \
        "$go_cmd" build -buildvcs=false -buildmode=pie -trimpath \
        -ldflags '-s -w' -o "$work/package/lib/armeabi-v7a/libpacket.so" .
    CGO_ENABLED=0 GOOS=linux GOARCH=amd64 "$go_cmd" build -buildvcs=false -buildmode=pie -trimpath \
        -ldflags '-s -w -I /system/bin/linker64 -R 16384' -o "$work/package/lib/x86_64/libpacket.so" .
)

(
    cd "$project/transport"
    build_lyrebird() {
        local architecture=$1 compiler=$2 abi=$3
        # anet uses the Go IPv6 zone cache when Android restricts interface enumeration.
        CGO_ENABLED=1 GOOS=android GOARCH="$architecture" CC="$llvm/$compiler" \
            "$go_cmd" build -mod=vendor -buildvcs=false -buildmode=pie -trimpath \
            -ldflags '-s -w -checklinkname=0 -X main.lyrebirdVersion=0332f937b740 -extldflags=-Wl,-z,max-page-size=16384' \
            -o "$work/package/lib/$abi/liblyrebird.so" ./cmd/lyrebird
    }

    GOARM=7 build_lyrebird arm armv7a-linux-androideabi29-clang armeabi-v7a &
    armv7_pid=$!
    if [[ -z "$previous" ]]; then
        build_lyrebird arm64 aarch64-linux-android29-clang arm64-v8a &
        arm64_pid=$!
        build_lyrebird amd64 x86_64-linux-android29-clang x86_64 &
        x86_pid=$!
        wait "$arm64_pid"
        wait "$x86_pid"
    fi
    wait "$armv7_pid"
)

if [[ -z "$previous" ]]; then
    (
        cd "$project/transport/vendor"
        find . -type f \( -name LICENSE -o -name LICENSE.txt -o -name LICENSE.md -o -name COPYING -o -name NOTICE \) \
            -print0 | sort -z | while IFS= read -r -d '' notice; do
                printf '\n--- %s ---\n' "$notice"
                cat "$notice"
            done
    ) > "$work/package/assets/notices/lyrebird-dependencies.txt"
fi

"$tools/aapt2" compile --dir "$project/app/src/main/res" -o "$work/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest "$project/app/src/main/AndroidManifest.xml" \
    --custom-package net.torroutes --java "$work/gen" -o "$work/unsigned.apk" "$work/resources.zip"
mapfile -d '' -t sources < <(find "$project/app/src/main/java" "$work/gen" -name '*.java' -print0)
if [[ -n ${TORROUTES_ECJ_JAR:-} ]]; then
    java -jar "$TORROUTES_ECJ_JAR" -8 -proc:none -encoding UTF-8 -bootclasspath "$platform:$tools/core-lambda-stubs.jar" \
        -d "$work/classes" "${sources[@]}"
else
    javac --release 8 -proc:none -encoding UTF-8 -classpath "$platform" \
        -d "$work/classes" "${sources[@]}"
fi
(cd "$work/classes" && zip -q -r "$work/classes.jar" .)
"$tools/d8" --min-api 29 --lib "$platform" --output "$work/dex" "$work/classes.jar"
cp "$work/dex/classes.dex" "$work/package/"
(cd "$work/package" && zip -q -9 -r "$work/unsigned.apk" .)
"$tools/zipalign" -f -P 16 4 "$work/unsigned.apk" "$work/aligned.apk"

key=${TORROUTES_KEYSTORE:-"$build/debug.keystore"}
password=pass:android
if [[ -n ${TORROUTES_PASSWORD_FILE:-} ]]; then
    password="file:$TORROUTES_PASSWORD_FILE"
fi
if [[ ! -s "$key" && -n ${TORROUTES_KEYSTORE:-} ]]; then
    echo "Requested signing key is missing" >&2
    exit 1
fi
if [[ ! -s "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android \
        -alias androiddebugkey -dname 'CN=Tor Routes Test' -keyalg RSA -keysize 2048 -validity 3650
fi
"$tools/apksigner" sign --ks "$key" --ks-key-alias androiddebugkey --ks-pass "$password" \
    --v4-signing-enabled false --out "$output" "$work/aligned.apk"
"$tools/apksigner" verify --verbose "$output"
