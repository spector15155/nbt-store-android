import dev.nbt.workbench.ManagerBundle;
import java.io.File;
import java.io.FileInputStream;

public class ManagerBundleTest {
    public static void main(String[] args) throws Exception {
        File archive = new File(args[0]);
        File destination = new File(args[1]);
        if (args[2].equals("accept")) {
            var result = ManagerBundle.importZip(new FileInputStream(archive), destination);
            ManagerBundle.revalidate(result);
            if (result.files().size() != 9) throw new AssertionError("Expected eight payloads and manifest");
            if (!result.files().get(8).getName().equals("bootstrap.npm")) throw new AssertionError("Manifest order");
            if (result.digest().length() != 64 || !result.summary().contains("validated locally"))
                throw new AssertionError("Missing import summary or digest");
            if (!destination.isDirectory()) throw new AssertionError("Missing staged directory");
            java.nio.file.Files.write(result.files().get(0).toPath(), new byte[] {1, 2, 3});
            try {
                ManagerBundle.revalidate(result);
                throw new AssertionError("Revalidation accepted a modified payload");
            } catch (java.io.IOException expected) {
                if (!destination.isDirectory()) throw new AssertionError("Revalidation changed imported files");
            }
        } else {
            try {
                ManagerBundle.importZip(new FileInputStream(archive), destination);
                throw new AssertionError("Accepted invalid bundle");
            } catch (java.io.IOException expected) {
                if (destination.exists()) throw new AssertionError("Partial destination was not removed");
            }
        }
    }
}
