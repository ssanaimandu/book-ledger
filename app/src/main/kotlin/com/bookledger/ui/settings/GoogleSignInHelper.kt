package com.bookledger.ui.settings

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.bookledger.domain.model.HomeServerConfig
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

sealed interface GoogleSignInResult {
    data class Success(val idToken: String) : GoogleSignInResult
    data object Cancelled : GoogleSignInResult
    data class Error(val message: String) : GoogleSignInResult
}

object GoogleSignInHelper {
    suspend fun requestIdToken(
        context: Context,
        webClientId: String = HomeServerConfig.GOOGLE_WEB_CLIENT_ID
    ): GoogleSignInResult {
        return try {
            val credentialManager = CredentialManager.create(context)
            val option = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val response = credentialManager.getCredential(
                request = request,
                context = context
            )
            val googleCredential = GoogleIdTokenCredential.createFrom(response.credential.data)
            GoogleSignInResult.Success(googleCredential.idToken)
        } catch (_: GetCredentialCancellationException) {
            GoogleSignInResult.Cancelled
        } catch (_: NoCredentialException) {
            GoogleSignInResult.Error("기기에 등록된 Google 계정을 찾을 수 없습니다.")
        } catch (e: GetCredentialException) {
            GoogleSignInResult.Error("Google 계정 선택 실패: ${e.message ?: e::class.simpleName}")
        } catch (e: Exception) {
            GoogleSignInResult.Error("Google 로그인 오류: ${e.message ?: e::class.simpleName}")
        }
    }
}
