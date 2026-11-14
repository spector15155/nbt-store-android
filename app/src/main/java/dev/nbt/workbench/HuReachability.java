package dev.nbt.workbench;

import java.io.*;
import java.util.concurrent.TimeUnit;

/** ReadDataByIdentifier F190, tester F4 to HU 63. No session, security or write requests. */
final class HuReachability {
    static final byte[] REQUEST={0,0,0,5,0,1,(byte)0xf4,0x63,0x22,(byte)0xf1,(byte)0x90};
    record Reply(boolean visible,String detail){}
    private HuReachability(){}
    static Reply read(InputStream input,long deadline)throws IOException{
        DataInputStream in=new DataInputStream(input);
        for(int count=0;count<32;count++){
            if(Thread.currentThread().isInterrupted() || System.nanoTime()>=deadline)throw new InterruptedIOException("HU reply deadline reached");
            long size=Integer.toUnsignedLong(in.readInt());int control=in.readUnsignedShort();
            if(size>65536)throw new IOException("Oversized diagnostic response");
            byte[] body=new byte[(int)size];in.readFully(body);
            if(control==0x43 || control==0x45)return new Reply(false,"Gateway reports HU unreachable/not ready (0x"+Integer.toHexString(control)+")");
            // ACK, request echo and responses from other ECUs do not establish HU visibility.
            if(control!=1 || body.length<5 || (body[0]&255)!=0x63 || (body[1]&255)!=0xf4)continue;
            if((body[2]&255)==0x62 && (body[3]&255)==0xf1 && (body[4]&255)==0x90){
                if(body.length<22)throw new IOException("Incomplete HU identification response");
                return new Reply(true,"Visible: HU answered a read-only identification query");
            }
            if((body[2]&255)==0x7f && (body[3]&255)==0x22){
                int code=body[4]&255;if(code==0x78)continue;
                return new Reply(true,String.format(java.util.Locale.ROOT,"Visible: HU replied, identification refused (NRC 0x%02X)",code));
            }
        }
        return new Reply(false,"No addressed HU reply within the response limit");
    }
}
