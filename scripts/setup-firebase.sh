#!/usr/bin/env bash
# Creates (or reuses) a Firebase project for this shop, writes the web and Android config into the
# app, and deploys the security rules. Run it on your own computer after `firebase login`.
#
#   scripts/setup-firebase.sh <project-id> [--create]
#
set -euo pipefail
cd "$(dirname "$0")/.."

PROJECT="${1:-}"
[[ -n "$PROJECT" ]] || { echo "usage: $0 <project-id> [--create]" >&2; exit 1; }
command -v firebase >/dev/null || { echo "Install the Firebase CLI first: npm install -g firebase-tools" >&2; exit 1; }
command -v node >/dev/null || { echo "Node.js is required" >&2; exit 1; }

if [[ "${2:-}" == "--create" ]]; then
  firebase projects:create "$PROJECT" --display-name "AURA Garments"
fi

# Id of the first app of a platform, or empty.
app_id() {
  firebase apps:list "$1" --project "$PROJECT" --json |
    node -e 'const a=JSON.parse(require("fs").readFileSync(0)).result||[];const m=a.find(x=>!process.argv[1]||x.packageName===process.argv[1]||x.namespace===process.argv[1]);process.stdout.write(m?m.appId:"")' "${2:-}"
}

[[ -n "$(app_id WEB)" ]] || firebase apps:create WEB "AURA Garments web" --project "$PROJECT"
[[ -n "$(app_id ANDROID com.aurapos.garments)" ]] ||
  firebase apps:create ANDROID "AURA Garments Android" --package-name com.aurapos.garments --project "$PROJECT"

TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
firebase apps:sdkconfig WEB "$(app_id WEB)" --project "$PROJECT" --json > "$TMP/web.json"
node - "$TMP/web.json" <<'JS'
const fs = require('fs');
const r = JSON.parse(fs.readFileSync(process.argv[2])).result;
const c = r.sdkConfig || r;
const file = 'composeApp/src/jsMain/kotlin/com/aurapos/FirebaseConfig.kt';
let s = fs.readFileSync(file, 'utf8');
const set = (name, value) => { s = s.replace(new RegExp(name + ' = "[^"]*"'), `${name} = "${value}"`); };
set('applicationId', c.appId);
set('apiKey', c.apiKey);
set('projectId', c.projectId);
set('authDomain', c.authDomain);
set('storageBucket', c.storageBucket);
set('gcmSenderId', c.messagingSenderId);
fs.writeFileSync(file, s);
JS
rm -f composeApp/google-services.json
firebase apps:sdkconfig ANDROID "$(app_id ANDROID com.aurapos.garments)" --project "$PROJECT" --out composeApp/google-services.json
printf '{\n  "projects": {\n    "default": "%s"\n  }\n}\n' "$PROJECT" > .firebaserc

cat <<MSG

Config written. Now, in https://console.firebase.google.com/project/$PROJECT :
  1. Authentication > Sign-in method: enable Email/Password.
  2. Firestore Database: create the database (production mode), if it does not exist.
  3. Storage: Get started (needs the Blaze plan on new projects).
Then deploy the rules:
  firebase deploy --only firestore,storage --project $PROJECT
MSG
