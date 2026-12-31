package com.aurapos

import dev.gitlive.firebase.FirebaseOptions

/*
 * Web Firebase config for the GARMENTS project. Use a separate Firebase project from any other shop
 * or app, otherwise they would share data and security rules.
 *
 * Firebase console > Project settings > Your apps > Web app. These values are not secrets;
 * Firestore security rules protect the data.
 */
val firebaseConfig = FirebaseOptions(
    applicationId = "YOUR_WEB_APP_ID",
    apiKey = "YOUR_API_KEY",
    projectId = "your-project-id",
    authDomain = "your-project-id.firebaseapp.com",
    storageBucket = "your-project-id.firebasestorage.app",
    gcmSenderId = "YOUR_SENDER_ID",
)
