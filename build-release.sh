#!/system/bin/sh
# Gradle-less signed Release APK build for Photo Album Studio.
# System aarch64 aapt2 + kotlinc + d8 + apksixer (no Gradle AAPT2 arch problem).
set -eu

PROJECT=${1:-.}
cd "$PROJECT/app"

MIN_SDK=${MIN_SDK:-29}
TARGET_SDK=${TARGET_SDK:-36}
VERSION_CODE=${VERSION_CODE:-1}
VERSION_NAME=${VERSION_NAME:-1.0}
KEYSTORE=${KEYSTORE:-$HOME/.android/release-keys/photoalbum/photoalbum-release.jks}
KS_ALIAS=${KS_ALIAS:-photoalbum-release}
KS_PASS=${KS_PASS:-photoalbum}
export KS_PASS

ANDROID_SDK=${ANDROID_HOME:-$HOME/android-sdk}
ANDROID_JAR=${ANDROID_JAR:-$(ls -d "$ANDROID_SDK"/platforms/android-*/android.jar 2>/dev/null | sort | tail -n 1)}
GRADLE_CACHE=${GRADLE_CACHE:-$HARNESS_SCRATCH/.gradle/caches/modules-2/files-2.1}
TRANSFORMS=${TRANSFORMS:-$HARNESS_SCRATCH/.gradle/caches/transforms-4}
KOTLIN_HOME=${KOTLIN_HOME:-$HARNESS_SCRATCH/kotlinc1922/kotlinc}
KOTLIN_STDLIB=${KOTLIN_STDLIB:-/data/user/0/com.androidharness.app/files/linux/home/.gradle/wrapper/dists/gradle-8.7-bin/bhs2wmbdwecv87pi65oeuq5iu/gradle-8.7/lib/kotlin-stdlib-1.9.22.jar}

KOTLINC="$KOTLIN_HOME/bin/kotlinc"
for tool in aapt2 d8 apksigner keytool jar unzip; do
    command -v "$tool" >/dev/null 2>&1 || { echo "build-release: $tool not found" >&2; exit 1; }
done
[ -x "$KOTLINC" ] || { echo "build-release: kotlinc not found at $KOTLINC" >&2; exit 1; }
[ -n "${ANDROID_JAR:-}" ] && [ -f "$ANDROID_JAR" ] || { echo "build-release: android.jar not found" >&2; exit 1; }
[ -n "${KOTLIN_STDLIB:-}" ] && [ -f "$KOTLIN_STDLIB" ] || { echo "build-release: kotlin-stdlib not found" >&2; exit 1; }

MANIFEST=src/main/AndroidManifest.xml
RES_DIR=src/main/res
SRC_JAVA=src/main/java

rm -rf build
mkdir -p build/gen build/kotlin_classes build/dex

# 1) Resources first (system aarch64 aapt2) -> generates build/gen/R.java.
if [ -d "$RES_DIR" ] && [ -n "$(ls -A "$RES_DIR" 2>/dev/null)" ]; then
    aapt2 compile --dir "$RES_DIR" -o build/res.zip
    LINK_INPUTS="build/res.zip"
fi
aapt2 link -I "$ANDROID_JAR" --manifest "$MANIFEST" \
    --java build/gen --min-sdk-version "$MIN_SDK" --target-sdk-version "$TARGET_SDK" \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
    -o build/base.apk $LINK_INPUTS

# Compile generated R.java so Kotlin can reference R.
if [ -d build/gen ] && [ -n "$(find build/gen -name '*.java' 2>/dev/null)" ]; then
    javac -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -Xlint:-options \
        -d build/gen $(find build/gen -name '*.java') 2>/dev/null || true
fi

# 2) Compile Kotlin (classpath: android.jar, kotlin-stdlib, conflict-resolved deps from transforms-4, generated R).
CP="$ANDROID_JAR:$KOTLIN_STDLIB:build/gen"
for j in $(find "$TRANSFORMS" -path "*transformed/*/jars/classes.jar" 2>/dev/null | sort -u); do
    CP="$CP:$j"
done
find "$SRC_JAVA" -name '*.kt' > build/kotlin_sources.txt
[ -s build/kotlin_sources.txt ] || { echo "build-release: no Kotlin sources" >&2; exit 1; }
"$KOTLINC" -cp "$CP" -d build/kotlin_classes @build/kotlin_sources.txt

jar cf build/classes.jar -C build/kotlin_classes .

# 3) Dex with d8.
# Collect dependency classes jars for dexing (needed for FileProvider, RecyclerView, ExifInterface, etc.)
DEP_JARS=""
for j in $(find "$TRANSFORMS" -path "*transformed/*/jars/classes.jar" 2>/dev/null | sort -u); do
    DEP_JARS="$DEP_JARS $j"
done
d8 --min-api "$MIN_SDK" --lib "$ANDROID_JAR" --output build/dex build/classes.jar "$KOTLIN_STDLIB" $DEP_JARS

# 4) Package (dex appended last keeps resources.arsc stored & 4-byte aligned).
cp build/base.apk build/unsigned.apk
for dex in build/dex/classes*.dex; do
    [ -f "$dex" ] || continue
    jar --update --file build/unsigned.apk -C build/dex "$(basename "$dex")"
done

# 5) Sign release.
if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KS_PASS" -keypass "$KS_PASS" \
        -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Photo Album Studio,O=Photo Album Studio,C=US" >/dev/null 2>&1
fi

OUT="build/PhotoAlbumStudio-release.apk"
apksigner sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
    --ks-pass env:KS_PASS --key-pass env:KS_PASS --out "$OUT" build/unsigned.apk
apksigner verify "$OUT"

echo "APK: $(pwd)/$OUT"
echo "Package: com.photoalbumstudio"
