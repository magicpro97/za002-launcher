package com.magicpro97.za002launcher.update

import android.content.Context
import android.os.Build
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.domain.update.FullUpdatePackageVerifier
import com.magicpro97.za002launcher.domain.update.PublisherAttestationVerifier
import com.magicpro97.za002launcher.domain.update.parsePublisherPublicKey
import com.magicpro97.za002launcher.domain.update.unavailableUpdateVerifier
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.PublicKey
import javax.inject.Inject
import javax.inject.Singleton

/** Public-only pinned build provision. No private key, secret, arbitrary provider trust or fallback. */
@Singleton
internal class UpdaterTrust @Inject constructor(@ApplicationContext context: Context) {
    val publicKey: PublicKey? = if (Build.VERSION.SDK_INT >= 29 && "arm64-v8a" in Build.SUPPORTED_ABIS &&
        !BuildConfig.FAKE_SIGNALS) parsePublisherPublicKey(BuildConfig.UPDATE_PUBLISHER_PUBLIC_SPKI) else null
    val fullVerifier: FullUpdatePackageVerifier = if (publicKey == null) unavailableUpdateVerifier else
        PublisherAttestationVerifier(publicKey, { System.currentTimeMillis() / 1000 }) { file, manifest ->
            archiveMatchesUpdateMetadata(context, file, context.packageName, manifest.versionCode, manifest.signerSha256,
                manifest.versionName)
        }
    val fingerprint: String? = publicKey?.let { java.security.MessageDigest.getInstance("SHA-256")
        .digest(it.encoded).joinToString("") { b -> "%02x".format(b) } }
    val verifierAvailable: Boolean get() = publicKey != null
    val configured: Boolean get() = publicKey != null && verifierAvailable
}
