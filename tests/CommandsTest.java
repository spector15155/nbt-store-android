import dev.nbt.workbench.Commands;
public class CommandsTest {
 public static void main(String[] args) {
  for (String s : new String[]{"169.254.199.99", "172.16.153.204"}) if (!Commands.host(s).equals(s)) throw new AssertionError();
  for (String s : new String[]{"127.0.0.1;reboot", "999.1.2.3", "host", "1.2.3", "1.2.3.4\n"}) {
   try { Commands.host(s); throw new AssertionError(s); } catch (IllegalArgumentException expected) { }
  }
  String good="SHA256:"+"a".repeat(43); Commands.pin(good);
  for (String s : new String[]{"", "SHA256:short", "MD5:"+"a".repeat(43)}) {
   try { Commands.pin(s); throw new AssertionError(s); } catch (IllegalArgumentException expected) { }
  }
  System.out.println("Host input and fingerprint validation passed");
 }
}
