package com.aistudio.mobile.auth

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.browser.customtabs.CustomTabsIntent
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.aistudio.mobile.data.models.UserProfile
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import java.security.MessageDigest

class GoogleAuthManager(private val context: Context) {

    private val credentialManager = CredentialManager.create(context)

    suspend fun signInWithGoogle(webClientId: String): Result<UserProfile> {
        if (webClientId.isBlank()) {
            return Result.failure(
                IllegalArgumentException(
                    "أدخل Web Client ID من Google Cloud Console أولاً داخل الإعدادات لتفعيل الدخول الرسمي عبر قوقل."
                )
            )
        }
        return try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId.trim())
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(
                request = request,
                context = context
            )
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleId = GoogleIdTokenCredential.createFrom(credential.data)
                Result.success(
                    UserProfile(
                        displayName = googleId.displayName ?: googleId.id,
                        email = googleId.id,
                        photoUrl = googleId.profilePictureUri?.toString() ?: "",
                        idToken = googleId.idToken,
                        isSignedIn = true
                    )
                )
            } else {
                Result.failure(IllegalStateException("نوع بيانات الاعتماد غير مدعوم."))
            }
        } catch (e: GetCredentialException) {
            Result.failure(IllegalStateException("تعذر تسجيل الدخول بحساب قوقل: ${e.message}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun signOut() {
        runCatching {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        }
    }

    companion object {
        const val AI_STUDIO_URL = "https://aistudio.google.com/prompts/new_chat"
        const val API_KEY_URL = "https://aistudio.google.com/apikey"

        fun openInCustomTab(context: Context, url: String) {
            runCatching {
                val intent = CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build()
                intent.launchUrl(context, Uri.parse(url))
            }
        }

        fun getAppSha1Fingerprint(context: Context): String {
            return runCatching {
                val pm = context.packageManager
                val pkg = context.packageName
                val signatureBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                    val signingInfo = info.signingInfo ?: return "غير متاح"
                    val sigs = if (signingInfo.hasMultipleSigners()) {
                        signingInfo.apkContentsSigners
                    } else {
                        signingInfo.signingCertificateHistory
                    }
                    sigs.firstOrNull()?.toByteArray()
                } else {
                    @Suppress("DEPRECATION")
                    val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                    @Suppress("DEPRECATION")
                    info.signatures?.firstOrNull()?.toByteArray()
                } ?: return "غير متاح"

                val digest = MessageDigest.getInstance("SHA-1").digest(signatureBytes)
                digest.joinToString(":") { "%02X".format(it) }
            }.getOrDefault("غير متاح")
        }
    }
}
