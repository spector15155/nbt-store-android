package dev.nbt.workbench;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.security.auth.x500.X500Principal;

/** AndroidKeyStore client identity for the enrolled companion TLS channel. */
public final class CompanionCredentials {
    private static final String PREFS="nbt_companion_credentials";
    private static final String ALIAS_KEY="temporary_client_alias";
    private static final String ALIAS_PREFIX="nbt-companion-";
    private static final String SUBJECT="CN=NBT Store Debug Phone";

    private CompanionCredentials() { }

    /** Public certificate metadata only. The private key stays inside AndroidKeyStore. */
    public static final class Identity {
        public final String alias;
        public final String certificatePem;
        public final String certificateSha256;
        private final X509Certificate certificate;

        private Identity(String alias, X509Certificate certificate) throws GeneralSecurityException {
            this.alias=alias;
            this.certificate=certificate;
            this.certificatePem=pem(certificate);
            this.certificateSha256=sha256(certificate.getEncoded());
        }
    }

    /** Returns the current app identity or creates one with a unique, non-reused alias. */
    public static synchronized Identity create(Context context) throws GeneralSecurityException {
        Context app=context.getApplicationContext();
        Identity existing=get(app);
        if(existing!=null) return existing;
        SharedPreferences prefs=app.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        String obsolete=prefs.getString(ALIAS_KEY,null);
        if(obsolete!=null && obsolete.startsWith(ALIAS_PREFIX)) removeKey(obsolete);
        String alias=ALIAS_PREFIX+UUID.randomUUID().toString();
        Calendar start=Calendar.getInstance(); start.add(Calendar.DAY_OF_YEAR,-1);
        Calendar end=Calendar.getInstance(); end.add(Calendar.DAY_OF_YEAR,3650);
        BigInteger serial=new BigInteger(159,new SecureRandom()).add(BigInteger.ONE);
        KeyGenParameterSpec spec=new KeyGenParameterSpec.Builder(alias,
                    android.security.keystore.KeyProperties.PURPOSE_SIGN | android.security.keystore.KeyProperties.PURPOSE_VERIFY)
                .setCertificateSubject(new X500Principal(SUBJECT))
                .setCertificateSerialNumber(serial)
                .setCertificateNotBefore(start.getTime())
                .setCertificateNotAfter(end.getTime())
                .setKeySize(2048)
                // Conscrypt hashes the handshake before calling the KeyStore signer.
                .setDigests(android.security.keystore.KeyProperties.DIGEST_NONE,
                        android.security.keystore.KeyProperties.DIGEST_SHA256,
                        android.security.keystore.KeyProperties.DIGEST_SHA384)
                .setSignaturePaddings(android.security.keystore.KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, android.security.keystore.KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                .setUserAuthenticationRequired(false)
                .build();
        KeyPairGenerator generator=KeyPairGenerator.getInstance("RSA","AndroidKeyStore");
        generator.initialize(spec);
        generator.generateKeyPair();
        if(!prefs.edit().putString(ALIAS_KEY,alias).commit()) {
            removeKey(alias);
            throw new GeneralSecurityException("Could not save the temporary client identity reference");
        }
        Identity identity=readIdentity(alias);
        if(identity==null) {
            forget(app);
            throw new GeneralSecurityException("AndroidKeyStore did not return the generated certificate");
        }
        return identity;
    }

    /** Explicit installed-agent enrollment replaces a short-lived debug certificate. */
    public static synchronized Identity createPersistent(Context context)throws GeneralSecurityException{
        Identity identity=get(context);
        if(identity!=null && identity.certificate.getNotAfter().getTime()<=System.currentTimeMillis()+365L*86400000){
            forget(context);
            identity=null;
        }
        Identity selected=identity==null?create(context):identity;
        try {
            Signature signer=Signature.getInstance("NONEwithRSA");
            signer.initSign(new FixedClientKeyManager(selected).getPrivateKey(selected.alias));
            signer.update("NBT Store TLS signing check".getBytes(StandardCharsets.US_ASCII));
            signer.sign();
        } catch(GeneralSecurityException failure) {
            throw new GeneralSecurityException(identity==null
                    ? "Android KeyStore could not sign the Bluetooth connection check."
                    : "This phone key cannot sign Bluetooth connections. Over ENET, use Remove agent, then Install / connect agent.",failure);
        }
        return selected;
    }

    /** Returns null when no usable temporary identity is stored. */
    public static synchronized Identity get(Context context) throws GeneralSecurityException {
        String alias=context.getApplicationContext().getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString(ALIAS_KEY,null);
        if(alias==null || !alias.startsWith(ALIAS_PREFIX)) return null;
        return readIdentity(alias);
    }

    /** Creates a key manager that can present only this identity as a TLS client. */
    public static X509ExtendedKeyManager keyManagers(Identity identity) throws GeneralSecurityException {
        if(identity==null) throw new GeneralSecurityException("No companion client identity is available");
        return new FixedClientKeyManager(identity);
    }

    /** Removes this app's temporary identity. Call only from an explicit user action. */
    public static synchronized void forget(Context context) throws GeneralSecurityException {
        SharedPreferences prefs=context.getApplicationContext().getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        String alias=prefs.getString(ALIAS_KEY,null);
        if(alias!=null && alias.startsWith(ALIAS_PREFIX)) removeKey(alias);
        if(!prefs.edit().remove(ALIAS_KEY).commit()) throw new GeneralSecurityException("Could not clear the temporary client identity reference");
    }

    private static Identity readIdentity(String alias) throws GeneralSecurityException {
        try {
            KeyStore store=KeyStore.getInstance("AndroidKeyStore"); store.load(null);
            Certificate certificate=store.getCertificate(alias);
            if(!(certificate instanceof X509Certificate) || !(store.getKey(alias,null) instanceof PrivateKey)) return null;
            X509Certificate x509=(X509Certificate)certificate;
            if(!x509.getSubjectX500Principal().equals(new X500Principal(SUBJECT))) return null;
            try { x509.checkValidity(); } catch(java.security.cert.CertificateExpiredException | java.security.cert.CertificateNotYetValidException expired) { return null; }
            return new Identity(alias,x509);
        } catch(java.io.IOException e) { throw new GeneralSecurityException("Could not read AndroidKeyStore",e); }
        catch(java.security.KeyStoreException e) { throw new GeneralSecurityException("Could not read AndroidKeyStore",e); }
        catch(java.security.UnrecoverableKeyException e) { return null; }
    }

    private static void removeKey(String alias) throws GeneralSecurityException {
        try {
            KeyStore store=KeyStore.getInstance("AndroidKeyStore"); store.load(null);
            if(store.containsAlias(alias)) store.deleteEntry(alias);
        } catch(Exception e) { throw new GeneralSecurityException("Could not remove temporary AndroidKeyStore identity",e); }
    }

    private static String pem(X509Certificate certificate) throws GeneralSecurityException {
        try {
            String encoded=Base64.getMimeEncoder(64,new byte[]{'\n'}).encodeToString(certificate.getEncoded());
            return "-----BEGIN CERTIFICATE-----\n"+encoded+"\n-----END CERTIFICATE-----\n";
        } catch(java.security.cert.CertificateEncodingException e) { throw new GeneralSecurityException("Could not encode client certificate",e); }
    }

    private static String sha256(byte[] data) throws GeneralSecurityException {
        byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder value=new StringBuilder(digest.length*2);
        for(byte b:digest) value.append(String.format(Locale.ROOT,"%02x",b&255));
        return value.toString();
    }

    private static final class FixedClientKeyManager extends X509ExtendedKeyManager {
        private final String alias;
        private final X509Certificate[] chain;
        private final PrivateKey privateKey;

        FixedClientKeyManager(Identity identity) throws GeneralSecurityException {
            alias=identity.alias; chain=new X509Certificate[]{identity.certificate};
            try {
                KeyStore store=KeyStore.getInstance("AndroidKeyStore"); store.load(null);
                java.security.Key key=store.getKey(alias,null);
                if(!(key instanceof PrivateKey)) throw new GeneralSecurityException("Private key is not available in AndroidKeyStore");
                privateKey=(PrivateKey)key;
            } catch(java.io.IOException e) { throw new GeneralSecurityException("Could not load AndroidKeyStore client key",e); }
            catch(java.security.KeyStoreException e) { throw new GeneralSecurityException("Could not load AndroidKeyStore client key",e); }
            catch(java.security.UnrecoverableKeyException e) { throw new GeneralSecurityException("Could not load AndroidKeyStore client key",e); }
        }

        private boolean matches(String keyType, java.security.Principal[] issuers) {
            if(keyType==null || !(keyType.equalsIgnoreCase("RSA") || keyType.toUpperCase(Locale.ROOT).startsWith("RSA_"))) return false;
            if(issuers==null || issuers.length==0) return true;
            for(java.security.Principal issuer:issuers) if(chain[0].getIssuerX500Principal().equals(issuer) || chain[0].getSubjectX500Principal().equals(issuer)) return true;
            return false;
        }
        private String choose(String[] keyTypes, java.security.Principal[] issuers) {
            if(keyTypes==null) return null;
            for(String type:keyTypes) if(matches(type,issuers)) return alias;
            return null;
        }
        @Override public String[] getClientAliases(String keyType, java.security.Principal[] issuers) { return matches(keyType,issuers)?new String[]{alias}:null; }
        @Override public String chooseClientAlias(String[] keyType, java.security.Principal[] issuers, Socket socket) { return choose(keyType,issuers); }
        @Override public String chooseEngineClientAlias(String[] keyType, java.security.Principal[] issuers, SSLEngine engine) { return choose(keyType,issuers); }
        @Override public X509Certificate[] getCertificateChain(String requestedAlias) { return alias.equals(requestedAlias)?chain.clone():null; }
        @Override public PrivateKey getPrivateKey(String requestedAlias) { return alias.equals(requestedAlias)?privateKey:null; }
        @Override public String[] getServerAliases(String keyType, java.security.Principal[] issuers) { return null; }
        @Override public String chooseServerAlias(String keyType, java.security.Principal[] issuers, Socket socket) { return null; }
        @Override public String chooseEngineServerAlias(String keyType, java.security.Principal[] issuers, SSLEngine engine) { return null; }
    }
}
