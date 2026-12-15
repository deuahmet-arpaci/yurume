package com.yuruyus.rota

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.tasks.await

object GoogleAuth {
    /** Cihazdaki Google hesabı seçici açılır; seçilen hesapla Firebase'e giriş yapılır. */
    suspend fun signIn(ctx: Context): Result<FirebaseUser> = runCatching {
        val id = ctx.resources.getIdentifier("default_web_client_id", "string", ctx.packageName)
        if (id == 0) error("google-services.json içinde web client ID yok. Misafir girişini kullanın veya SHA-1 ekleyip dosyayı yeniden indirin.")
        val opt = GetSignInWithGoogleOption.Builder(ctx.getString(id)).build()
        val req = GetCredentialRequest.Builder().addCredentialOption(opt).build()
        val cred = CredentialManager.create(ctx).getCredential(ctx, req).credential
        val c = cred as? CustomCredential
        if (c == null || c.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
            error("Beklenmeyen kimlik bilgisi türü")
        val idToken = GoogleIdTokenCredential.createFrom(c.data).idToken
        FirebaseAuth.getInstance()
            .signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await().user!!
    }

    /** Hesapsız (misafir) giriş: Firebase Anonymous Auth. Veriler bu cihaz/kurulumla ilişkilidir. */
    suspend fun signInGuest(): Result<FirebaseUser> = runCatching {
        FirebaseAuth.getInstance().signInAnonymously().await().user!!
    }

    suspend fun signOut(ctx: Context) {
        FirebaseAuth.getInstance().signOut()
        runCatching { CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest()) }
    }
}
