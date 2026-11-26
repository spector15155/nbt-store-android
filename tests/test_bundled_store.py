"""Host-side checks for the APK-pinned bundled store loader; requires Python and JDK 17+."""
import hashlib
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets/store"
JAVA_TEST = r'''
import dev.nbt.workbench.BundledStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;

public final class BundledStoreTest {
    public static void main(String[] args) throws Exception {
        File archive = new File(args[0]);
        File metadata = new File(args[1]);
        File cache = new File(args[2]);
        boolean accept = args[3].equals("accept");
        try {
            BundledStore.Loaded first = BundledStore.load(new FileInputStream(archive),
                    new FileInputStream(metadata), cache);
            if (!accept) throw new AssertionError("Expected pinned bundle rejection");
            if (!first.version().equals("0.1.9-dev") || first.digest().length() != 64)
                throw new AssertionError("Unexpected bundle metadata");
            BundledStore.Loaded again = BundledStore.load(new FileInputStream(archive),
                    new FileInputStream(metadata), cache);
            if (!first.bundle().directory().equals(again.bundle().directory()))
                throw new AssertionError("Repeated load created another cache directory");
            if (Files.list(cache.toPath()).count() != 1)
                throw new AssertionError("Repeated load leaked cache files");
        } catch (IOException expected) {
            if (accept) throw expected;
        }
    }
}
'''


def run(class_dir: Path, archive: Path, metadata: Path, cache: Path, accept: bool, label: str) -> None:
    cache.mkdir()
    subprocess.run(["java", "-cp", str(class_dir), "BundledStoreTest", str(archive),
                    str(metadata), str(cache), "accept" if accept else "reject"], check=True)
    print("PASS", label)


def main() -> None:
    archive = ASSETS / "manager.zip"
    metadata = ASSETS / "metadata.properties"
    if not archive.is_file() or not metadata.is_file():
        raise FileNotFoundError("Embedded store assets are missing")
    text = metadata.read_text(encoding="ascii")
    archive_digest = text.split("archive.sha256=", 1)[1].splitlines()[0]
    manifest_digest = text.split("manifest.sha256=", 1)[1].splitlines()[0]
    if hashlib.sha256(archive.read_bytes()).hexdigest() != archive_digest:
        raise AssertionError("Embedded archive digest does not match pinned metadata")

    with tempfile.TemporaryDirectory(prefix="nbt-store-tests-") as temp_name:
        temp = Path(temp_name)
        src = temp / "BundledStoreTest.java"
        src.write_text(JAVA_TEST, encoding="utf-8")
        classes = temp / "classes"
        classes.mkdir()
        subprocess.run(["javac", "--release", "17", "-d", str(classes),
                        str(ROOT / "app/src/main/java/dev/nbt/workbench/ManagerBundle.java"),
                        str(ROOT / "app/src/main/java/dev/nbt/workbench/BundledStore.java"),
                        str(src)], check=True)
        run(classes, archive, metadata, temp / "cache-valid", True, "valid embedded bundle and bounded reuse")

        changed = temp / "changed.zip"
        data = bytearray(archive.read_bytes())
        data[-1] ^= 1
        changed.write_bytes(data)
        run(classes, changed, metadata, temp / "cache-corrupt", False, "archive digest mismatch")

        wrong_manifest = temp / "wrong-manifest.properties"
        wrong_manifest.write_text(
            f"version=0.1.5-dev\narchive.sha256={archive_digest}\nmanifest.sha256={'0' * 64}\n",
            encoding="ascii",
        )
        run(classes, archive, wrong_manifest, temp / "cache-manifest", False, "manifest digest mismatch")

    print("3 bundled store cases passed")


if __name__ == "__main__":
    main()
