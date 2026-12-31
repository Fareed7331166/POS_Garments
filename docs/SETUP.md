# Setup from your laptop

## 1. Install
- JDK 17 or newer (21 if you want the local emulators)
- Node.js 20 or newer, then `npm install -g firebase-tools`
- Android Studio (for Android); Xcode and `brew install xcodegen` (for iOS, Mac only)

```bash
git clone https://github.com/Fareed7331166/POS_Garments.git
cd POS_Garments
```

## 2. Connect your Firebase project
Use a **new** project, not the restaurant one: the two apps have different data and rules.

### Option A: one script (macOS, Linux, or Git Bash on Windows)
```bash
firebase login
scripts/setup-firebase.sh your-project-id --create    # leave out --create if the project exists
```
It registers the web and Android apps, writes `FirebaseConfig.kt`, `google-services.json` and
`.firebaserc`. Then continue at step 3.

### Option B: by hand, in the Firebase console
1. Create a project.
2. Add a **Web app**. Copy its values into
   `composeApp/src/jsMain/kotlin/com/aurapos/FirebaseConfig.kt`
   (`appId` goes in `applicationId`, `messagingSenderId` in `gcmSenderId`).
3. Add an **Android app** with package name `com.aurapos.garments`. Download
   `google-services.json` into `composeApp/`.
4. iOS only: add an **iOS app** with bundle id `com.aurapos.garments`. Download
   `GoogleService-Info.plist` into `iosApp/iosApp/`.
5. Put your project id in `.firebaserc` instead of `demo-garments`.

| File | Commit it? |
|---|---|
| `FirebaseConfig.kt`, `.firebaserc` | Yes. These values are not secrets; the rules protect the data. |
| `google-services.json`, `GoogleService-Info.plist` | No, already in `.gitignore`. |
| A service account key (contains `private_key`) | Never. The app does not need one. |

## 3. Turn on the services (console)
1. **Authentication > Sign-in method:** enable **Email/Password**.
2. **Firestore Database > Create database**, production mode, a region near you (e.g. `asia-south1`).
3. **Storage > Get started.** New projects need the Blaze (pay as you go) plan for Storage.
   Without it, selling works; product photo upload and cloud copies of Excel files do not.

## 4. Publish the security rules
```bash
firebase deploy --only firestore,storage --project your-project-id
```
Do this before first use.

## 5. Run
```bash
./gradlew :composeApp:jsBrowserDevelopmentRun     # web
./gradlew :composeApp:installDebug                # Android device or emulator
```
iOS: `cd iosApp && xcodegen generate && open AuraGarments.xcodeproj`, choose your signing team, Run.

On Windows use `gradlew.bat` instead of `./gradlew`.

## 6. First sign-in
Tap **First time? Set up AURA Garments** and create the admin. **Do this straight after deploying**:
whoever does it first owns the shop. Then:
1. **Settings:** shop name, address, tax rate and whether ticket prices include it, return days,
   discount limit, loyalty points, printer.
2. **Products:** add your stock, or **Load sample shop** to practise (do that in a test project,
   as sample data is not removed automatically).
3. **Staff:** create a login for each person.

Optional: in Authentication > Settings, review who can sign up. Anyone who signs up on their own
stays "Waiting for approval" and can read nothing until the admin gives a role.

## 7. Publish the web app
```bash
./gradlew :composeApp:jsBrowserDistribution
firebase deploy --only hosting --project your-project-id
```

## Publish from GitHub, without a laptop
1. Firebase console > Project settings > **Service accounts** > **Generate new private key**.
2. GitHub repository > Settings > Secrets and variables > Actions > **New repository secret**, named
   `FIREBASE_SERVICE_ACCOUNT`, with the whole file as its value. Then delete the downloaded file.
3. GitHub > Actions > **Deploy to Firebase** > **Run workflow**.

It publishes the rules, then the site at `https://<project-id>.web.app`. After that every push to
`main` deploys again. If a run fails with "permission denied", give the service account the
**Firebase Admin** and **Service Usage Consumer** roles in Google Cloud console > IAM.
Email/Password sign-in and the Firestore database still have to be switched on in the console.

## GitHub Actions
Every push tests and builds the app. To get an APK connected to your project, add the contents of
`google-services.json` as the repository secret `GOOGLE_SERVICES_JSON`.

## Printing and scanners
- Android and iOS print ESC/POS to a network thermal printer: set its IP and port in Settings
  (paper width 48 characters for 80 mm, 32 for 58 mm).
- Web uses the browser's print dialog.
- Use a USB or Bluetooth barcode scanner in keyboard (HID) mode with an **Enter** suffix, which is
  the usual factory setting. On the Sell screen a scan adds the piece to the bill. While a text box
  has the cursor, the scan is typed into that box. Camera scanning is not included.
