package com.wumin.wuminpy.apkbuilder;

import android.util.Log;

import java.io.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;

/**
 * APK signing via apksig library with BouncyCastle keystore.
 * Does NOT delete the keystore file when an alias is missing --
 * only overwrites during store().
 */
public class ApkSigner {
    private static final String TAG = "ApkSigner";
    private static final char[] KEYSTORE_PASS = "android".toCharArray();
    private static final String ALIAS = "apkbuilder";

    public static void sign(File unsigned, File signed, File keystoreFile) throws Exception {
        KeyStore ks = loadOrCreateKeystore(keystoreFile);

        X509Certificate cert = (X509Certificate) ks.getCertificate(ALIAS);
        PrivateKey pk = (PrivateKey) ks.getKey(ALIAS, KEYSTORE_PASS);

        com.android.apksig.ApkSigner.SignerConfig cfg =
                new com.android.apksig.ApkSigner.SignerConfig.Builder(
                        ALIAS, pk, Collections.singletonList(cert)).build();

        new com.android.apksig.ApkSigner.Builder(Collections.singletonList(cfg))
                .setInputApk(unsigned)
                .setOutputApk(signed)
                .setMinSdkVersion(26)
                .build()
                .sign();

        Log.i(TAG, "signed: " + signed.length() / 1024 + " KB");
    }

    private static KeyStore loadOrCreateKeystore(File file) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");

        if (file.exists() && file.length() > 0) {
            try (FileInputStream in = new FileInputStream(file)) {
                ks.load(in, KEYSTORE_PASS);
            }
            if (ks.containsAlias(ALIAS)) return ks;
        }

        // Create fresh keystore -- do NOT delete the file (other aliases may exist).
        ks.load(null, null);
        generateSelfSigned(ks, file);
        return ks;
    }

    private static void generateSelfSigned(KeyStore ks, File file) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        long now = System.currentTimeMillis();
        org.bouncycastle.asn1.x500.X500Name dn =
                new org.bouncycastle.asn1.x500.X500Name("CN=WuminPy");
        org.bouncycastle.cert.X509v3CertificateBuilder b =
                new org.bouncycastle.cert.X509v3CertificateBuilder(
                        dn, java.math.BigInteger.valueOf(now),
                        new Date(now - 86400000L),
                        new Date(now + 3650L * 24 * 3600 * 1000),
                        dn,
                        org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
                                .getInstance(kp.getPublic().getEncoded()));
        b.addExtension(org.bouncycastle.asn1.x509.Extension.basicConstraints,
                true, new org.bouncycastle.asn1.x509.BasicConstraints(false));
        b.addExtension(org.bouncycastle.asn1.x509.Extension.keyUsage,
                true, new org.bouncycastle.asn1.x509.KeyUsage(
                        org.bouncycastle.asn1.x509.KeyUsage.digitalSignature));
        org.bouncycastle.operator.ContentSigner s =
                new org.bouncycastle.operator.jcajce.JcaContentSignerBuilder("SHA256WithRSA")
                        .build(kp.getPrivate());
        X509Certificate cert = new org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
                .getCertificate(b.build(s));

        ks.setKeyEntry(ALIAS, kp.getPrivate(), KEYSTORE_PASS,
                new java.security.cert.Certificate[]{cert});
        try (FileOutputStream out = new FileOutputStream(file)) {
            ks.store(out, KEYSTORE_PASS);
        }
    }
}
