#!/usr/bin/env bash
set -euo pipefail

# Generates a release Android upload keystore with alias "upload"
# matching app/build.gradle.kts (KEYSTORE_PATH, STORE_PASSWORD, KEY_PASSWORD).
# Output is written to ./keystore-output/ (gitignored).

OUT_DIR="${1:-./keystore-output}"
mkdir -p "${OUT_DIR}"
chmod 700 "${OUT_DIR}"

KEYSTORE_FILE="${OUT_DIR}/my-upload-key.jks"
SECRETS_FILE="${OUT_DIR}/github-secrets.txt"

if [ -f "${KEYSTORE_FILE}" ]; then
  echo "ERROR: ${KEYSTORE_FILE} sudah ada. Hapus atau pilih folder output lain agar keystore lama tidak tertimpa."
  exit 1
fi

gen_pass() {
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 24
  else
    LC_ALL=C tr -dc 'A-Za-z0-9' < /dev/urandom | head -c 24
  fi
}

STORE_PASS="${STORE_PASSWORD:-$(gen_pass)}"
KEY_PASS="${KEY_PASSWORD:-$(gen_pass)}"
OWNER_CN="${KEYSTORE_CN:-Xplor Developer}"
OWNER_O="${KEYSTORE_ORG:-Xplor}"
OWNER_C="${KEYSTORE_COUNTRY:-ID}"

keytool -genkeypair -v \
  -keystore "${KEYSTORE_FILE}" \
  -storetype PKCS12 \
  -alias upload \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -storepass "${STORE_PASS}" \
  -keypass "${KEY_PASS}" \
  -dname "CN=${OWNER_CN}, OU=Mobile, O=${OWNER_O}, C=${OWNER_C}"

KEYSTORE_B64="$(base64 < "${KEYSTORE_FILE}" | tr -d '\r\n')"

cat > "${SECRETS_FILE}" <<EOF
# Simpan file ini di tempat aman (password manager) dan JANGAN commit ke Git!
# Masukkan 3 nilai berikut ke GitHub: Settings -> Secrets and variables -> Actions -> New repository secret

KEYSTORE_BASE64=${KEYSTORE_B64}
STORE_PASSWORD=${STORE_PASS}
KEY_PASSWORD=${KEY_PASS}

# Untuk build lokal (Gradle di PC):
KEYSTORE_PATH=$(cd "${OUT_DIR}" && pwd)/my-upload-key.jks
EOF
chmod 600 "${KEYSTORE_FILE}" "${SECRETS_FILE}"

echo ""
echo "Selesai! Keystore alias 'upload' dibuat di: ${KEYSTORE_FILE}"
echo "Nilai GitHub Secrets tersimpan di: ${SECRETS_FILE}"
echo "PENTING: Backup file my-upload-key.jks dan password-nya di tempat aman."
