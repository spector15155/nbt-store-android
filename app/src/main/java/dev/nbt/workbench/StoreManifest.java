package dev.nbt.workbench;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The single supported mutable field; all other bytes remain covered by kit pins. */
final class StoreManifest {
    static byte[] canonical(byte[] bytes)throws IOException{
        if(bytes.length>4096)throw new IOException("Store manifest exceeds limit");
        String text=new String(bytes,StandardCharsets.UTF_8),yes="<autoStart>yes</autoStart>",no="<autoStart>no</autoStart>";
        int at=text.indexOf("<autoStart>");
        if(at<0||text.indexOf("<autoStart>",at+1)>=0)throw new IOException("Invalid store autostart field");
        if(text.startsWith(yes,at))text=text.substring(0,at)+no+text.substring(at+yes.length());
        else if(!text.startsWith(no,at))throw new IOException("Unsupported store autostart value");
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
