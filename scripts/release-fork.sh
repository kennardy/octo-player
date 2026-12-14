#!/usr/bin/env bash
set -euo pipefail

# Build, sign (Ed25519), verify, and optionally publish a CalVer fork release
# for kennardy/octo-player (macOS arm64 DMG + signed Android APK).
#
# Usage:
#   ./scripts/release-fork.sh 26.12.1 [--notes "..."] [--publish] [--skip-build]

REPO="kennardy/octo-player"
KEY_FILE="${OCTO_UPDATE_SIGNING_KEY_FILE:-$HOME/.config/octo-fork/update-ed25519.pem}"
ANDROID_ENV="${OCTO_ANDROID_ENV_FILE:-$HOME/.config/octo-fork/android-release.env}"
TRUSTED_KEYS="shared/core/src/commonMain/resources/app/winters/octo/update/trusted-keys.txt"

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <calver-version, e.g. 26.12.1> [--notes \"...\"] [--publish] [--skip-build]" >&2
  exit 1
fi

VERSION="$1"
shift
NOTES="Fork release ${VERSION} (kennardy/octo-player)."
PUBLISH=0
SKIP_BUILD=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --notes)
      NOTES="$2"
      shift 2
      ;;
    --publish)
      PUBLISH=1
      shift
      ;;
    --skip-build)
      SKIP_BUILD=1
      shift
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

if [[ ! "$VERSION" =~ ^[1-9][0-9]*\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]]; then
  echo "Invalid version '$VERSION' (expected e.g. 26.12.1)" >&2
  exit 1
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if [[ ! -f "$KEY_FILE" ]]; then
  echo "Missing Ed25519 signing key: $KEY_FILE" >&2
  exit 1
fi

BUILD_NUM="$(git rev-list --count HEAD)"
OUT_DIR="$ROOT/dist/$VERSION"
DESKTOP_DIR="$OUT_DIR/desktop"
ANDROID_DIR="$OUT_DIR/android"
mkdir -p "$DESKTOP_DIR" "$ANDROID_DIR"

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

DMG_NAME="Octo-${VERSION}-macos-arm64.dmg"
APK_NAME="Octo-${VERSION}.apk"

if [[ "$SKIP_BUILD" -eq 0 ]]; then
  echo "==> Building macOS DMG ($VERSION, build $BUILD_NUM)..."
  ./gradlew :desktop:packageDmg \
    -PoctoBuild="$BUILD_NUM" \
    -PoctoDesktopVersion="$VERSION" \
    -PoctoAllowUnsignedRelease=true \
    -Pcompose.desktop.packaging.checkJdkVendor=false \
    -Duser.language=en -Duser.country=US

  SRC_DMG="$ROOT/desktop/build/compose/binaries/main/dmg/Octo-${VERSION}.dmg"
  if [[ ! -f "$SRC_DMG" ]]; then
    echo "Expected DMG not found: $SRC_DMG" >&2
    exit 1
  fi
  cp -f "$SRC_DMG" "$DESKTOP_DIR/$DMG_NAME"

  echo "==> Building signed Android APK ($VERSION, build $BUILD_NUM)..."
  if [[ ! -f "$ANDROID_ENV" ]]; then
    echo "Missing Android signing env file: $ANDROID_ENV" >&2
    exit 1
  fi
  set -a
  # shellcheck disable=SC1090
  source "$ANDROID_ENV"
  set +a
  ./gradlew :app:assembleRelease \
    -PoctoBuild="$BUILD_NUM" \
    -PoctoAndroidVersion="$VERSION" \
    -Duser.language=en -Duser.country=US

  SRC_APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
  if [[ ! -f "$SRC_APK" ]]; then
    echo "Expected APK not found: $SRC_APK" >&2
    exit 1
  fi
  cp -f "$SRC_APK" "$ANDROID_DIR/$APK_NAME"
fi

sign_manifest() {
  local dir="$1"
  local product="$2"
  local tag="$3"
  local file_name="$4"
  local os_name="$5"
  local arch_name="$6"
  local kind="$7"

  local file_path="$dir/$file_name"
  if [[ ! -f "$file_path" ]]; then
    echo "Missing artifact to sign: $file_path" >&2
    exit 1
  fi

  local sha size
  sha="$(shasum -a 256 "$file_path" | awk '{print $1}')"
  size="$(stat -f%z "$file_path")"

  python3 - "$dir/update.json" "$product" "$VERSION" "$tag" "$NOTES" "$file_name" "$sha" "$size" "$os_name" "$arch_name" "$kind" <<'PY'
import json, sys, pathlib
out, product, ver, tag, notes, name, sha, size, os_name, arch_name, kind = sys.argv[1:]
manifest = {
    "format": 1,
    "product": product,
    "version": ver,
    "tag": tag,
    "notes": notes,
    "assets": [{
        "name": name,
        "sha256": sha,
        "size": int(size),
        "os": os_name,
        "arch": arch_name,
        "kind": kind,
    }],
}
pathlib.Path(out).write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
PY

  # Sign exact bytes of update.json with Ed25519 and base64-encode the 64-byte signature.
  local sig_raw="$dir/update.json.sig.bin"
  openssl pkeyutl -sign -rawin -inkey "$KEY_FILE" -in "$dir/update.json" -out "$sig_raw"
  base64 < "$sig_raw" | tr -d '\n' > "$dir/update.json.sig"
  printf '\n' >> "$dir/update.json.sig"

  # Verify the signature against the public key committed in trusted-keys.txt.
  local pub_pem="$dir/.pub.pem"
  openssl pkey -in "$KEY_FILE" -pubout -out "$pub_pem" 2>/dev/null
  openssl pkeyutl -verify -rawin -pubin -inkey "$pub_pem" -in "$dir/update.json" -sigfile "$sig_raw" >/dev/null
  local pub_b64
  pub_b64="$(openssl pkey -in "$KEY_FILE" -pubout -outform DER 2>/dev/null | tail -c 32 | base64 | tr -d '\n')"
  if ! grep -Fqx "$pub_b64" "$ROOT/$TRUSTED_KEYS"; then
    echo "ERROR: Signing key public key ($pub_b64) is NOT present in $TRUSTED_KEYS!" >&2
    rm -f "$sig_raw" "$pub_pem"
    exit 1
  fi
  rm -f "$sig_raw" "$pub_pem"
  echo "  Verified $product manifest ($tag) -> $file_name ($size bytes, sha256=${sha:0:12}...)"
}

echo "==> Generating and signing manifests..."
sign_manifest "$DESKTOP_DIR" "desktop" "desktop-v${VERSION}" "$DMG_NAME" "macos" "arm64" "dmg"
sign_manifest "$ANDROID_DIR" "android" "android-v${VERSION}" "$APK_NAME" "android" "any" "apk"

echo "==> Local release artifacts ready in: $OUT_DIR"
ls -lh "$DESKTOP_DIR" "$ANDROID_DIR"

if [[ "$PUBLISH" -eq 1 ]]; then
  echo "==> Publishing GitHub Releases to $REPO..."
  gh release create "desktop-v${VERSION}" \
    --repo "$REPO" \
    --title "Octo Desktop ${VERSION}" \
    --notes "$NOTES" \
    "$DESKTOP_DIR/$DMG_NAME" \
    "$DESKTOP_DIR/update.json" \
    "$DESKTOP_DIR/update.json.sig"

  gh release create "android-v${VERSION}" \
    --repo "$REPO" \
    --title "Octo Android ${VERSION}" \
    --notes "$NOTES" \
    "$ANDROID_DIR/$APK_NAME" \
    "$ANDROID_DIR/update.json" \
    "$ANDROID_DIR/update.json.sig"

  echo "==> Published desktop-v${VERSION} and android-v${VERSION} to $REPO."
fi
