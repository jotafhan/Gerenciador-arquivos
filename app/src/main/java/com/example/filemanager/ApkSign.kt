package com.example.filemanager

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * Assina APKs (v1, v2 e v3) com uma chave RSA criada pelo próprio aparelho no Android Keystore.
 * A chave não sai do aparelho e é apagada junto com o app: APKs assinados depois de reinstalar o
 * app terão outra assinatura e não atualizam os assinados antes.
 */
internal object ApkSign {
    private const val ALIAS = "ark_apk_signing"

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun ensureKey() {
        if (keyStore().containsAlias(ALIAS)) return
        val day = 24L * 60 * 60 * 1000
        val now = System.currentTimeMillis()
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .setKeySize(2048)
            .setCertificateSubject(X500Principal("CN=Ark Gerenciador, O=Ark"))
            .setCertificateSerialNumber(BigInteger.valueOf(now))
            .setCertificateNotBefore(Date(now - day))
            .setCertificateNotAfter(Date(now + 30L * 365 * day))
            .build()
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
        generator.initialize(spec)
        generator.generateKeyPair()
    }

    /** Impressão digital (SHA-256) do certificado, ou null se a chave ainda não foi criada. */
    fun fingerprint(): String? = runCatching {
        val cert = keyStore().getCertificate(ALIAS) ?: return null
        MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString(":") { "%02X".format(it) }
    }.getOrNull()

    fun sign(src: File, dest: File) {
        ensureKey()
        val store = keyStore()
        val key = store.getKey(ALIAS, null) as? PrivateKey ?: error("Chave de assinatura indisponível")
        val cert = store.getCertificate(ALIAS) as? X509Certificate ?: error("Certificado indisponível")
        val signer = ApkSigner.SignerConfig.Builder("ark", key, listOf(cert)).build()
        var ok = false
        try {
            ApkSigner.Builder(listOf(signer))
                .setInputApk(src)
                .setOutputApk(dest)
                .setMinSdkVersion(26)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .build()
                .sign()
            ok = true
        } finally {
            if (!ok) dest.delete()
        }
    }
}
