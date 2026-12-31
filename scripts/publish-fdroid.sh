#!/usr/bin/env bash
# build signed release apks, generate the f-droid repo and publish it to gh-pages (fdroid/repo/).
# usage: scripts/publish-fdroid.sh [--no-push]
set -euo pipefail

push=1
for arg in "$@"; do
  case "$arg" in
    --no-push) push=0 ;;
    -h|--help) echo "usage: $0 [--no-push]"; exit 0 ;;
    *) echo "unknown option: $arg" >&2; exit 2 ;;
  esac
done

root="$(git rev-parse --show-toplevel)"
cd "$root"

secrets="${OPS_SECRETS_DIR:-/home/box/secrets/open-page-sync}"
export OPS_KEYSTORE_PROPERTIES="$secrets/keystore.properties"
for f in keystore.properties fdroid-repo.p12 fdroid-repo-store.pass fdroid-repo-key.pass; do
  [ -f "$secrets/$f" ] || { echo "missing $secrets/$f (set OPS_SECRETS_DIR)" >&2; exit 1; }
done

export ANDROID_HOME="${ANDROID_HOME:-/home/box/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"

apk_dir=app/build/outputs/apk/release
# drop stale outputs so an earlier unsigned build is never picked up
rm -rf "$apk_dir"
./gradlew :app:assembleRelease

shopt -s nullglob
apks=("$apk_dir"/*.apk)
[ ${#apks[@]} -gt 0 ] || { echo "no release apks in $apk_dir" >&2; exit 1; }

apksigner="$(ls -d "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -n 1)"
[ -n "$apksigner" ] || { echo "apksigner not found in $ANDROID_HOME/build-tools" >&2; exit 1; }
for apk in "${apks[@]}"; do
  if ! "$apksigner" verify "$apk" >/dev/null 2>&1; then
    echo "apk is not signed: $apk" >&2
    exit 1
  fi
  echo "signed: $(basename "$apk")"
done

work="$(mktemp -d)"
wt=""
cleanup() {
  [ -n "$wt" ] && git worktree remove --force "$wt" >/dev/null 2>&1 || true
  rm -rf "$work" "$wt"
}
trap cleanup EXIT

cp fdroid/config.yml "$work/config.yml"
chmod 600 "$work/config.yml"
cp -r fdroid/metadata "$work/metadata"
# fdroid reads repo_icon relative to its working dir and copies it to repo/icons/
cp fdroid/metadata/org.openpagesync.app/en-US/icon.png "$work/icon.png"
mkdir -p "$work/repo"
cp "${apks[@]}" "$work/repo/"

export OPS_FDROID_KEYSTORE="$secrets/fdroid-repo.p12"
OPS_FDROID_KEYSTOREPASS="$(<"$secrets/fdroid-repo-store.pass")"
OPS_FDROID_KEYPASS="$(<"$secrets/fdroid-repo-key.pass")"
export OPS_FDROID_KEYSTOREPASS OPS_FDROID_KEYPASS

(cd "$work" && fdroid update --create-metadata --pretty)

# fingerprint: sha-256 of the repo signing certificate (from the signed index jar)
fingerprint=""
if command -v openssl >/dev/null && [ -f "$work/repo/index-v1.jar" ]; then
  fingerprint="$(cd "$work" && unzip -p repo/index-v1.jar 'META-INF/*.RSA' 'META-INF/*.DSA' 'META-INF/*.EC' 2>/dev/null \
    | openssl pkcs7 -inform DER -print_certs 2>/dev/null \
    | openssl x509 -outform DER 2>/dev/null | openssl dgst -sha256 | awk '{print toupper($NF)}' || true)"
fi
echo "repo fingerprint (sha-256): ${fingerprint:-unknown}"
echo "add-repo link: https://fdroid.link/#https://philipp0205.github.io/open-page-sync/fdroid/repo?fingerprint=${fingerprint,,}"

# keep a local copy of the generated repo (gitignored)
rm -rf fdroid/repo
mkdir -p fdroid
cp -r "$work/repo" fdroid/repo

if [ "$push" -eq 0 ]; then
  echo "--no-push: repo generated in fdroid/repo, nothing published"
  exit 0
fi

# publish via a worktree so the current working tree stays untouched
wt="$(mktemp -d)"
if git ls-remote --exit-code --heads origin gh-pages >/dev/null 2>&1; then
  git fetch origin gh-pages
  git worktree add -f -B gh-pages "$wt" origin/gh-pages
else
  git worktree add -f --detach "$wt"
  git -C "$wt" checkout --orphan gh-pages
  git -C "$wt" rm -rf --quiet . || true
  find "$wt" -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
fi
rm -rf "$wt/fdroid/repo"
mkdir -p "$wt/fdroid"
cp -r "$work/repo" "$wt/fdroid/repo"
touch "$wt/.nojekyll"
git -C "$wt" add -A .
if git -C "$wt" diff --cached --quiet; then
  echo "nothing changed on gh-pages"
else
  git -C "$wt" commit -q -m "publish f-droid repo"
fi
git -C "$wt" push origin gh-pages
