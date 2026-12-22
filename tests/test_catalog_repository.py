"""Run after Gradle resolves the Android dependencies. Pass --live for GitHub checks."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"


def dependency(group, name, version):
    for base in (Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle")), ROOT/".gradle-user"):
        jars = base.glob(f"caches/modules-2/files-2.1/{group}/{name}/{version}/*/{name}-{version}.jar")
        jar = next(jars, None)
        if jar:
            return jar
    raise FileNotFoundError(f"Run assembleDebug to resolve {name} {version}")


def main():
    with tempfile.TemporaryDirectory() as work:
        tmp = Path(work)
        jar = Path(os.environ.get("JSON_JAR", tmp/"json.jar"))
        if not jar.exists():
            urllib.request.urlretrieve("https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar", jar)
        assert hashlib.sha256(jar.read_bytes()).hexdigest() == "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed"
        cp = os.pathsep.join(map(str, (tmp, jar, dependency("com.squareup.okhttp3","okhttp","3.14.9"),
                                        dependency("com.squareup.okio","okio","1.17.2"))))
        sources = [JAVA/(name+".java") for name in ("InternetProxy","GitHubLimit","NativeRelease","CatalogSource","CatalogRelease","CatalogRepository","AndroidRelease",
                    "NbtpkgManifest","NbtpkgArchive","NbtpkgFormatException")]
        subprocess.run(["javac","-encoding","UTF-8","-cp",cp,"-d",tmp,*sources,ROOT/"tests/CatalogRepositoryTest.java",ROOT/"tests/OfflineKitsTest.java"],check=True)
        if "--kits" in sys.argv:
            kits = sys.argv[sys.argv.index("--kits")+1:]
            if len(kits) != 3:
                raise ValueError("--kits requires three distinct signed .nbtkit files")
            subprocess.run(["java","-ea","-cp",cp,"dev.nbt.workbench.OfflineKitsTest",tmp/"kits",*kits],check=True)
        subprocess.run(["java","-ea","-cp",cp,"dev.nbt.workbench.CatalogRepositoryTest",tmp,*sys.argv[1:]],check=True)


if __name__ == "__main__":
    main()
