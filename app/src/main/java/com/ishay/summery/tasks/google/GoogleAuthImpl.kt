package com.ishay.summery.tasks.google

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.ishay.summery.R
import com.ishay.summery.domain.ConnectStep
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Singleton
internal class GoogleAuthImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : GoogleAuth {

    override suspend fun connect(): ConnectStep = try {
        val result = authorize()
        if (result.hasResolution()) {
            ConnectStep.UserAction(checkNotNull(result.pendingIntent).intentSender)
        } else {
            ConnectStep.Connected
        }
    } catch (e: GoogleTasksException) {
        ConnectStep.Failed(e.message.orEmpty())
    } catch (e: ApiException) {
        ConnectStep.Failed(connectFailed(e))
    }

    override suspend fun completeConnect(result: Intent?): ConnectStep {
        if (result == null) return ConnectStep.Failed(context.getString(R.string.gtasks_err_cancelled))
        return try {
            val authorization = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result)
            if (authorization.accessToken.isNullOrEmpty()) {
                ConnectStep.Failed(context.getString(R.string.gtasks_err_cancelled))
            } else {
                ConnectStep.Connected
            }
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.CANCELED) {
                ConnectStep.Failed(context.getString(R.string.gtasks_err_cancelled))
            } else {
                ConnectStep.Failed(connectFailed(e))
            }
        }
    }

    override suspend fun accessToken(): String {
        val result = try {
            authorize()
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.NETWORK_ERROR) {
                throw GoogleTasksException.Network(context.getString(R.string.gtasks_err_network), e)
            }
            throw GoogleTasksException.Auth(context.getString(R.string.gtasks_err_reconnect), e)
        }
        val token = result.accessToken
        if (result.hasResolution() || token.isNullOrEmpty()) {
            throw GoogleTasksException.Auth(context.getString(R.string.gtasks_err_reconnect))
        }
        return token
    }

    /**
     * Best-effort revoke of the Tasks grant at Google. Failures are logged (never tokens) and swallowed so
     * disconnect always completes locally; cancellation still propagates.
     */
    override suspend fun clear() {
        try {
            val result = authorize()
            if (result.hasResolution()) return
            val account = result.toGoogleSignInAccount()?.account ?: return
            val request = RevokeAccessRequest.builder()
                .setAccount(account)
                .setScopes(listOf(TASKS_SCOPE))
                .build()
            Identity.getAuthorizationClient(context).revokeAccess(request).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            Log.w(TAG, "Google Tasks revoke skipped: Play services status ${e.statusCode}")
        } catch (e: GoogleTasksException) {
            Log.w(TAG, "Google Tasks revoke skipped: authorization unavailable")
        }
    }

    private suspend fun authorize(): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(AUTHORIZATION_REQUEST).await()

    private fun connectFailed(e: ApiException): String =
        context.getString(R.string.gtasks_err_connect_failed, e.statusCode)

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener {
            cont.resumeWithException(GoogleTasksException.Auth(context.getString(R.string.gtasks_err_reconnect)))
        }
    }

    private companion object {
        const val TAG = "GoogleAuth"
        val TASKS_SCOPE = Scope("https://www.googleapis.com/auth/tasks")
        val AUTHORIZATION_REQUEST: AuthorizationRequest = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(TASKS_SCOPE))
            .build()
    }
}
