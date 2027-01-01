#!/usr/bin/env bash
set -euo pipefail

# Shared release build for both release workflows. The caller checks out the
# requested tag, installs Java + the Android SDK, and passes signing secrets via
# the environment. This script only builds and verifies the signed APK; each
# workflow decides where that APK is published.

TAG="${TAG:?TAG is required}"

echo "Building release ${TAG} from $(git rev-parse --short HEAD)"

if ! git rev-parse -q --verify "refs/tags/${TAG}" >/dev/null; then
  echo "::error::Tag ${TAG} does not exist."
  exit 1
fi

TAG_COMMIT=$(git rev-parse "refs/tags/${TAG}^{commit}")
HEAD_COMMIT=$(git rev-parse HEAD)
if [ "${TAG_COMMIT}" != "${HEAD_COMMIT}" ]; then
  echo "::error::Checked-out commit ${HEAD_COMMIT} does not match tag ${TAG} (${TAG_COMMIT})."
  exit 1
fi

CURRENT_VC=$(grep -E '^[[:space:]]*versionCode[[:space:]]*=' app/build.gradle.kts | sed -E 's/.*=[[:space:]]*([0-9]+).*/\1/')
echo "Current versionCode=${CURRENT_VC}"

# Previous release tag is the previous version tag; compare its versionCode
# directly so both channels share the same monotonic-version gate.
PREV_TAG=$(git tag -l 'v[0-9]*' --sort=-version:refname | grep -v "^${TAG}$" | head -1 || true)
echo "Previous version tag: ${PREV_TAG:-none}"
if [ -n "${PREV_TAG}" ]; then
  PREV_VC=$(git show "${PREV_TAG}:app/build.gradle.kts" 2>/dev/null \
    | grep -E '^[[:space:]]*versionCode[[:space:]]*=' \
    | sed -E 's/.*=[[:space:]]*([0-9]+).*/\1/' \
    | head -1 || true)
  PREV_VC=${PREV_VC:-0}
  echo "Previous versionCode=${PREV_VC}"
  if [ "${CURRENT_VC}" -le "${PREV_VC}" ]; then
    echo "::error::versionCode ${CURRENT_VC} is not greater than previous tag ${PREV_TAG}'s ${PREV_VC}. Bump it in app/build.gradle.kts."
    exit 1
  fi
fi

# `/app/version` is served from wrangler vars, not from the APK. Keep them in
# step for whichever channel is selected; the PhonePe workflow simply does not
# deploy the Worker.
APP_VC="${CURRENT_VC}"
APP_VN=$(grep -E '^[[:space:]]*versionName[[:space:]]*=' app/build.gradle.kts | sed -E 's/.*=[[:space:]]*"([^"]+)".*/\1/')
CF_VC=$(grep -E '"APP_VERSION_CODE"' worker/wrangler.jsonc | sed -E 's/.*"APP_VERSION_CODE"[[:space:]]*:[[:space:]]*"([0-9]+)".*/\1/')
CF_VN=$(grep -E '"APP_VERSION_NAME"' worker/wrangler.jsonc | sed -E 's/.*"APP_VERSION_NAME"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
echo "APK: ${APP_VC} (${APP_VN}) · Worker: ${CF_VC} (${CF_VN})"
if [ "${APP_VC}" != "${CF_VC}" ]; then
  echo "::error::worker APP_VERSION_CODE (${CF_VC}) != app versionCode (${APP_VC})"
  exit 1
fi
if [ "${APP_VN}" != "${CF_VN}" ]; then
  echo "::error::worker APP_VERSION_NAME (${CF_VN}) != app versionName (${APP_VN})"
  exit 1
fi

# The published APK must be signed with the release key, otherwise every
# in-app update installs a build Android won't accept over the old one.
if [ -z "${ANDROID_KEYSTORE_BASE64:-}" ]; then
  echo "::error::ANDROID_KEYSTORE_BASE64 secret is missing — refusing to publish an unsigned APK. Add ANDROID_KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD."
  exit 1
fi

KEYSTORE_PATH="${RUNNER_TEMP}/teramera-release.jks"
printf '%s' "${ANDROID_KEYSTORE_BASE64}" | base64 --decode > "${KEYSTORE_PATH}"
export KEYSTORE_PATH
ls -la "${KEYSTORE_PATH}"

./gradlew :app:assembleRelease --console=plain --no-daemon

APK=app/build/outputs/apk/release/app-release.apk
APKSIGNER=$(ls "${ANDROID_SDK_ROOT}"/build-tools/*/apksigner | tail -1)
"${APKSIGNER}" verify --print-certs "${APK}" || {
  echo "::error::release APK is not signed"
  exit 1
}
echo "Built and verified ${APK}"
