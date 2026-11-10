import dev.nbt.workbench.PackageInspector;
import java.io.*;
public class PackageInspectorTest {
 public static void main(String[] args) throws Exception {
  try(InputStream in=new FileInputStream(args[0])) {
   try {
    var report=PackageInspector.inspect(in);
    if(!args[1].equals("accept")) throw new AssertionError("Accepted invalid package");
    if(!report.id().equals(args[2])) throw new AssertionError("Wrong ID");
   } catch(IOException e) {
    if(args[1].equals("accept")) throw e;
   }
  }
 }
}
