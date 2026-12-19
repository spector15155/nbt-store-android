package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** Application framing inside mutually authenticated TLS; never a plaintext transport. */
final class CompanionProtocol {
    static final int MAX_FRAME=65536,MAX_CHUNK=32768,MAX_ARCHIVE=32*1024*1024;
    static final int STATUS=1,INVENTORY=2,OFFER=3,CHUNK=4,VERIFY=5,COMMIT=6,OPERATION=7,STOP=8,PLAN=9,APPLY=10,SSH_START=11,AGENT_MANAGE=12,PING=13;
    record Frame(int type,int flags,int id,byte[] data){}
    private CompanionProtocol(){}
    static final class Fields {
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private final DataOutputStream output=new DataOutputStream(bytes);
        Fields number(long number)throws IOException{if(number<0 || number>0xffffffffL)throw new IOException("Integer bounds");output.writeInt((int)number);bound();return this;}
        Fields text(String text)throws IOException{
            if(text==null || !text.chars().allMatch(c->c>=32 && c<=126))throw new IOException("Protocol text must be ASCII");
            return bytes(text.getBytes(StandardCharsets.US_ASCII));
        }
        Fields bytes(byte[] value)throws IOException{if(value.length>MAX_FRAME)throw new IOException("Field too large");number(value.length);output.write(value);bound();return this;}
        byte[] data(){return bytes.toByteArray();}
        private void bound()throws IOException{if(bytes.size()>MAX_FRAME)throw new IOException("Frame too large");}
    }
    static final class Reader {
        private final DataInputStream input;private final ByteArrayInputStream bytes;
        Reader(byte[] data)throws IOException{if(data.length>MAX_FRAME)throw new IOException("Frame too large");bytes=new ByteArrayInputStream(data);input=new DataInputStream(bytes);}
        long number()throws IOException{return Integer.toUnsignedLong(input.readInt());}
        int count(int maximum)throws IOException{long n=number();if(n>maximum)throw new IOException("Value "+n+" exceeds limit "+maximum);return (int)n;}
        byte[] bytes(int maximum)throws IOException{int n=count(maximum);if(n>bytes.available())throw new EOFException("Truncated field");byte[] data=new byte[n];input.readFully(data);return data;}
        String text(int maximum)throws IOException{return readText(maximum,false);}
        String message(int maximum)throws IOException{return readText(maximum,true);}
        private String readText(int maximum,boolean lines)throws IOException{byte[] raw=bytes(maximum);for(byte b:raw){int c=b&255;if(c<32 && !(lines && c==10) || c>126)throw new IOException("Invalid protocol text");}return new String(raw,StandardCharsets.US_ASCII);}
        void end()throws IOException{if(bytes.available()!=0)throw new IOException("Unexpected response fields");}
    }
    static void write(OutputStream stream,Frame f)throws IOException{
        if(f.type<STATUS || f.type>PING || f.id==0 || f.flags<0 || f.flags>3 || f.flags==2 || f.data.length>MAX_FRAME)throw new IOException("Invalid frame");
        DataOutputStream output=new DataOutputStream(stream);output.write("NBTPMB01".getBytes(StandardCharsets.US_ASCII));
        output.writeShort(f.type);output.writeShort(f.flags);output.writeInt(f.id);output.writeInt(f.data.length);output.write(f.data);output.flush();
    }
    static Frame read(InputStream stream)throws IOException{
        DataInputStream input=new DataInputStream(stream);byte[] magic=new byte[8];input.readFully(magic);
        if(!java.util.Arrays.equals(magic,"NBTPMB01".getBytes(StandardCharsets.US_ASCII)))throw new IOException("Unknown companion protocol");
        int type=input.readUnsignedShort(),flags=input.readUnsignedShort(),id=input.readInt();long size=Integer.toUnsignedLong(input.readInt());
        if(type<STATUS || type>PING || id==0 || flags>3 || flags==2 || size>MAX_FRAME)throw new IOException("Invalid or oversized frame");
        byte[] data=new byte[(int)size];input.readFully(data);return new Frame(type,flags,id,data);
    }
}
