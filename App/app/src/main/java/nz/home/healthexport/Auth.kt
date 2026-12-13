package nz.home.healthexport

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

class NeedsSignInException : Exception("Google Drive needs you to sign in again: open HealthExport and tap Connect.")

/** Google Drive authorization through Play services, drive.file scope only (plus email to show the account). */
object Auth {
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"

    val request: AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DRIVE_FILE), Scope("email")))
        .build()

    suspend fun authorize(context: Context): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(request).await()

    /** An access token without any UI, or [NeedsSignInException] if Keith has to approve it again. */
    suspend fun tokenForBackground(context: Context): String {
        val result = authorize(context)
        if (result.hasResolution()) throw NeedsSignInException()
        return result.accessToken ?: throw NeedsSignInException()
    }

    @Suppress("DEPRECATION")
    fun accountEmail(result: AuthorizationResult): String? = result.toGoogleSignInAccount()?.email
}
