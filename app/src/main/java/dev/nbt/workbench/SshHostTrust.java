package dev.nbt.workbench;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Immutable trust snapshot. Remembered endpoint pins take priority over aliases and manual input. */
final class SshHostTrust {
    private final String expected;
    private final Set<String> known;
    private SshHostTrust(String expected,Set<String> known){this.expected=expected;this.known=Set.copyOf(known);}
    static SshHostTrust pinned(String fingerprint){return new SshHostTrust(Commands.pin(fingerprint),Set.of());}
    static SshHostTrust from(String endpoint,String manual,Map<String,String> remembered)throws IOException{
        Set<String> fingerprints=new HashSet<>();
        for(String value:remembered.values())fingerprints.add(Commands.pin(value));
        String saved=remembered.get(endpoint);
        if(manual!=null && !manual.isEmpty()){
            Commands.pin(manual);
            if(saved!=null && !saved.equals(manual))throw new IOException("Manual fingerprint conflicts with the saved key. Inspect the HU before forgetting its saved key.");
            saved=manual;
        }
        return new SshHostTrust(saved,fingerprints);
    }
    boolean accepts(String actual){return expected!=null?expected.equals(actual):known.contains(actual);}
    boolean hasExpected(){return expected!=null;}
}
