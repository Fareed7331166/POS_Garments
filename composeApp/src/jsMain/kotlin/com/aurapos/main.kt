package com.aurapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.aurapos.data.Endpoints
import com.aurapos.platform.WebFileSaver
import com.aurapos.platform.WebReceiptPrinter
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.FirebaseOptions
import dev.gitlive.firebase.auth.auth
import dev.gitlive.firebase.firestore.firestore
import dev.gitlive.firebase.firestore.firestoreSettings
import dev.gitlive.firebase.initialize
import kotlinx.browser.document
import kotlinx.browser.window

/** http://localhost:8081/?emulator runs against the local Firebase emulators with a throwaway project. */
private val useEmulators: Boolean
    get() = window.location.hostname == "localhost" && window.location.search.contains("emulator")

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val emulators = useEmulators
    if (!emulators && firebaseConfig.apiKey.startsWith("YOUR_")) {
        document.body?.innerHTML =
            "<p style='font:16px sans-serif;margin:40px'>AURA Garments is not connected to Firebase yet. " +
                "Put your web app config in composeApp/src/jsMain/kotlin/com/aurapos/FirebaseConfig.kt (see docs/SETUP.md).</p>"
        return
    }
    Firebase.initialize(
        options = if (!emulators) firebaseConfig else FirebaseOptions(
            applicationId = "1:1:web:1", apiKey = "demo-key", projectId = "demo-garments",
            authDomain = "demo-garments.firebaseapp.com", storageBucket = "demo-garments.appspot.com", gcmSenderId = "1",
        ),
    )
    // Settings must be applied before first use. The default settings keep a persistent local cache,
    // so bills made while offline survive a page reload. (useEmulator also needs settings applied first.)
    val db = Firebase.firestore
    db.settings = firestoreSettings { }
    if (emulators) {
        Firebase.auth.useEmulator("localhost", 9099)
        db.useEmulator("localhost", 8080)
        Endpoints.auth = "http://localhost:9099/identitytoolkit.googleapis.com"
        Endpoints.storage = "http://localhost:9199"
    }
    val container = AppContainer(WebFileSaver(), WebReceiptPrinter(), db)
    ComposeViewport { App(container) }
}
