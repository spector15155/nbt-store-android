"""Host tests for stable catalog rules and downloaded package verification (JDK 17+)."""
import hashlib
import io
from pathlib import Path
import subprocess
import tempfile
import zipfile

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/"app/src/main/java/dev/nbt/workbench"
STUBS=ROOT/"tests/catalog-host-stubs"

def package():
    files={"libNpmDemo.so":b"library", "NpmDemo.manifest":b"manifest", "NpmDemo.xml":b"xml", "NpmDemo_ALL_Texts.zip":b"texts", "NpmDemo_ALL_Images.zip":b"images"}
    rows=["NBTPM-PACKAGE-1", "NpmDemo 1.2.3 pluginapp", "firmware deferred", "requires 0"]
    rows += [f"{hashlib.sha256(data).hexdigest()} {len(data)} {name}" for name,data in files.items()]
    return {"package.npm":("\n".join(rows)+"\n").encode(),**files}

def archive(entries, symlink=False):
    out=io.BytesIO()
    with zipfile.ZipFile(out,"w",zipfile.ZIP_DEFLATED) as z:
        for name,data in entries.items():
            if symlink and name=="NpmDemo.xml":
                info=zipfile.ZipInfo(name); info.create_system=3; info.external_attr=(0o120777 << 16)
                z.writestr(info,data)
            else: z.writestr(name,data)
    return out.getvalue()

def main():
    cases=[("valid",archive(package()),"accept")]
    bad=package(); bad["NpmDemo.xml"]=b"changed"; cases.append(("payload hash mismatch",archive(bad),"reject"))
    bad=package(); bad["package.npm"]=bad["package.npm"].replace(b"firmware deferred",b"a"*64); cases.append(("nondeferred firmware",archive(bad),"reject"))
    cases.append(("extra script",archive({**package(),"install.sh":b"unsafe"}),"reject"))
    cases.append(("traversal entry",archive({**package(),"../escape":b"unsafe"}),"reject"))
    cases.append(("symlink entry",archive(package(),True),"reject"))
    invalid_tags=["demo/v1.2.1000","demo/v1.2","../x/v1.2.3","demo/v1.2.3/other","Demo/v1.2.3"]
    valid_tags=["demo/v0.0.0","aa-tile/v5.0.0"]
    digest=hashlib.sha256(b"asset bytes").hexdigest()
    with tempfile.TemporaryDirectory(prefix="nbt-catalog-") as tmp:
        tmp=Path(tmp); sources=[str(p) for p in STUBS.rglob("*.java")]
        classes=[JAVA/"CatalogRelease.java",JAVA/"CatalogPackage.java",JAVA/"CatalogRepository.java",ROOT/"tests/CatalogRepositoryTest.java"]
        subprocess.run(["javac","--release","17","-d",str(tmp),*map(str,classes),*sources],check=True)
        for index,(name,data,mode) in enumerate(cases):
            path=tmp/f"case-{index}.zip"; path.write_bytes(data)
            subprocess.run(["java","-cp",str(tmp),"dev.nbt.workbench.CatalogRepositoryTest",str(path),mode],check=True)
            print("PASS",name)
        subprocess.run(["java","-cp",str(tmp),"dev.nbt.workbench.CatalogRepositoryTest","-","version"],check=True)
        for tag in valid_tags+invalid_tags:
            accepted=tag in valid_tags
            subprocess.run(["java","-cp",str(tmp),"dev.nbt.workbench.CatalogRepositoryTest","-","tag",tag,str(accepted).lower()],check=True)
        asset=tmp/"asset.bin"; asset.write_bytes(b"asset bytes")
        for name,data,size,hash_value,mode in [("asset digest",b"asset bytes",11,digest,"accept"),("asset corrupt",b"altered",7,digest,"reject"),("asset size",b"asset bytes",10,digest,"reject")]:
            src=tmp/(name.replace(" ","-")+".bin"); src.write_bytes(data)
            subprocess.run(["java","-cp",str(tmp),"dev.nbt.workbench.CatalogRepositoryTest",str(src),"asset",str(tmp/"downloaded.bin"),str(size),hash_value,mode],check=True)
            print("PASS",name)
        subprocess.run(["java","-cp",str(tmp),"dev.nbt.workbench.CatalogRepositoryTest",str(tmp/"cancel-cache"),"cancel"],check=True)
        print("PASS cancelled download leaves no temporary file")
    print(f"{len(cases)+len(valid_tags)+len(invalid_tags)+5} catalog cases passed")

if __name__=="__main__": main()
