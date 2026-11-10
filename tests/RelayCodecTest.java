import dev.nbt.workbench.RelayCodec;
import java.io.*;
import java.util.Arrays;
public class RelayCodecTest {
 public static void main(String[] args) throws Exception {
  byte[] hello=RelayCodec.identity("10","AABBCCDDEEFF","WBA12345678901234");
  DataInputStream in=new DataInputStream(new ByteArrayInputStream(hello));
  if(in.read()!=1) throw new AssertionError();
  for(String s:new String[]{"10","AABBCCDDEEFF","WBA12345678901234"}) {
   byte[] value=new byte[in.readInt()]; in.readFully(value); if(!new String(value,"US-ASCII").equals(s)) throw new AssertionError();
  }
  byte[] stream={(byte)0x82,3,0,0,0,2,79,75,(byte)0x83,1};
  InputStream shortReads=new FilterInputStream(new ByteArrayInputStream(stream)) {
   public int read(byte[] b,int o,int n) throws IOException { return super.read(b,o,Math.min(n,1)); }
  };
  var log=RelayCodec.read(shortReads); if(log.kind()!=3 || !Arrays.equals(log.payload(),new byte[]{79,75})) throw new AssertionError();
  var done=RelayCodec.read(shortReads); if(done.tag()!=0x83 || done.kind()!=1) throw new AssertionError();
  for(byte[] bad:new byte[][]{{0}, {(byte)0x81,-1,-1,-1,-1}, {(byte)0x81,0,1,0,1}, {(byte)0x82,3,0,0,0,2,79}}) {
   try { RelayCodec.read(new ByteArrayInputStream(bad)); throw new AssertionError(); } catch(IOException expected) { }
  }
  System.out.println("Relay identity, mixed framing, short reads and malformed input passed");
 }
}
