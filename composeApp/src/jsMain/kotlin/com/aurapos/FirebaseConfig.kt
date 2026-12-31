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
    applicationId = "1:389624896425:web:b49ddc24d8a70eefa982b8",
    apiKey = "AIzaSyAta2neEhuxWFrHQe7WZI-eCDX3gqX2lus",
    projectId = "posgarments-e1769",
    authDomain = "posgarments-e1769.firebaseapp.com",
    storageBucket = "posgarments-e1769.firebasestorage.app",
    gcmSenderId = "389624896425",
)
