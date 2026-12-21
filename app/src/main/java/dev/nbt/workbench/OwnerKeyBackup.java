package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;

/** An encrypted, single-use recovery grant. No AndroidKeyStore key is serialized. */
final class OwnerKeyBackup {
    private static final byte[] MAGIC="NBTS-KEY-1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int SIZE=MAGIC.length+16+12+32+64+64+16;
    private static final SecureRandom RANDOM=new SecureRandom();

    static String randomKey(){return hex(random(32));}
    static String digest(String key)throws GeneralSecurityException{
        return hex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.US_ASCII)));
    }
    private static byte[] random(int size){byte[] data=new byte[size];RANDOM.nextBytes(data);return data;}
    private static String hex(byte[] data){
        StringBuilder text=new StringBuilder();
        for(byte b:data)text.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        return text.toString();
    }
    private static Cipher cipher(int mode,char[] password,byte[] salt,byte[] nonce)throws GeneralSecurityException{
        PBEKeySpec spec=new PBEKeySpec(password,salt,600000,256);
        byte[] raw=null;
        try{
            raw=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,new SecretKeySpec(raw,"AES"),new GCMParameterSpec(128,nonce));
            cipher.updateAAD(MAGIC);
            return cipher;
        }finally{spec.clearPassword();if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    static byte[] encode(char[] password,String session,String pin,String key)throws Exception{
        if(!session.matches("[0-9a-f]{32}")||!pin.matches("[0-9a-f]{64}")||!key.matches("[0-9a-f]{64}"))
            throw new IOException("Invalid backup identity");
        byte[] salt=random(16),nonce=random(12);
        ByteArrayOutputStream out=new ByteArrayOutputStream(SIZE);
        out.write(MAGIC);out.write(salt);out.write(nonce);
        out.write(cipher(Cipher.ENCRYPT_MODE,password,salt,nonce).doFinal((session+pin+key).getBytes(StandardCharsets.US_ASCII)));
        return out.toByteArray();
    }
    static String decode(InputStream stream,char[] password,String session,String pin)throws Exception{
        DataInputStream in=new DataInputStream(stream);
        byte[] magic=new byte[MAGIC.length],salt=new byte[16],nonce=new byte[12],data=new byte[176];
        try{in.readFully(magic);in.readFully(salt);in.readFully(nonce);in.readFully(data);}
        catch(EOFException bad){throw new IOException("Incomplete backup file");}
        if(in.read()!=-1||!Arrays.equals(magic,MAGIC))throw new IOException("Invalid NBT Store backup");
        String payload;
        try{payload=new String(cipher(Cipher.DECRYPT_MODE,password,salt,nonce).doFinal(data),StandardCharsets.US_ASCII);}
        catch(BadPaddingException bad){throw new IOException("Incorrect password or damaged backup");}
        if(!payload.matches("[0-9a-f]{160}")||!payload.substring(0,96).equals(session+pin))
            throw new IOException("Backup belongs to another HU or agent installation");
        return payload.substring(96);
    }
}
