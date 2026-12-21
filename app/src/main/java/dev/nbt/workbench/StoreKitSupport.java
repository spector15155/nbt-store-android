package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** Local qualification is distinct from ZIP integrity and never relaxes native pins. */
final class StoreKitSupport {
    static String read(InputStream input)throws IOException{
        try(InputStream in=input){ByteArrayOutputStream bytes=new ByteArrayOutputStream();int b;while((b=in.read())!=-1){if(bytes.size()==66)throw new IOException("Invalid installer kit identity");bytes.write(b);}String value=new String(bytes.toByteArray(),StandardCharsets.US_ASCII).trim();
            if(!value.matches("[0-9a-f]{64}"))throw new IOException("Invalid installer kit identity");return value;}
    }
    static void require(String digest,String pinned)throws IOException{
        if(pinned==null||!pinned.matches("[0-9a-f]{64}")||!pinned.equals(digest))throw new IOException("Package checked, but this build is not supported by this installer. Choose the downloaded version or a ZIP of the same build.");
    }
}
