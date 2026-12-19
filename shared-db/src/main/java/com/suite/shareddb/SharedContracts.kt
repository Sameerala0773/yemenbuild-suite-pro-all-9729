package com.suite.shareddb

data class SharedBuildRecord(
    val id: String,
    val appModule: String,
    val status: String,
    val sha1Fingerprint: String,
    val createdAt: Long = System.currentTimeMillis()
)

enum class DatabaseSyncProvider(val labelAr: String) {
    LOCAL_ROOM("محلي فقط (Room)"),
    FIREBASE_FIRESTORE("Firebase Firestore"),
    SUPABASE("Supabase (PostgreSQL)"),
    APPS_SCRIPT("Google Sheets (Apps Script)")
}

data class SyncResult(
    val provider: DatabaseSyncProvider,
    val success: Boolean,
    val message: String,
    val syncedCount: Int = 0
)
