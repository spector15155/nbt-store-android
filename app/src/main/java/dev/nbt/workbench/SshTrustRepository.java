package dev.nbt.workbench;

import com.jcraft.jsch.*;
import java.security.MessageDigest;
import java.util.Base64;

/** Rejects an unknown key before password authentication. The UI may explicitly remember it. */
final class SshTrustRepository implements HostKeyRepository {
    private final SshHostTrust trust;
    private String rejected,accepted;
    SshTrustRepository(SshHostTrust trust){this.trust=trust;}
    @Override public int check(String host,byte[] key){
        try{
            String actual=fingerprint(key);
            if(accepted!=null && !accepted.equals(actual)){rejected=actual;return CHANGED;}
            if(trust.accepts(actual)){accepted=actual;return OK;}
            rejected=actual;return trust.hasExpected()?CHANGED:NOT_INCLUDED;
        }catch(Exception e){return CHANGED;}
    }
    static String fingerprint(byte[] key)throws Exception{return "SHA256:"+Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key));}
    String rejected(){return rejected;}
    String accepted(){return accepted;}
    @Override public void add(HostKey key,UserInfo user){}
    @Override public void remove(String host,String type){}
    @Override public void remove(String host,String type,byte[] key){}
    @Override public String getKnownHostsRepositoryID(){return "App-private remembered HU keys";}
    @Override public HostKey[] getHostKey(){return new HostKey[0];}
    @Override public HostKey[] getHostKey(String host,String type){return new HostKey[0];}
}
