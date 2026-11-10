"""Host regression tests: requires JDK 17+ on PATH; no HU connection."""
import hashlib
import io
from pathlib import Path
import subprocess
import tempfile
import warnings
import zipfile

ROOT = Path(__file__).resolve().parents[1]
def fixture(identifier="NpmDemo"):
    h=bytearray(52); h[:7]=b"\x7fELF\x01\x01\x01"; h[16]=3; h[18]=40
    files={f"lib{identifier}.so":bytes(h), f"{identifier}.manifest":b"manifest", f"{identifier}.xml":b"unique-xml-bytes", f"{identifier}_ALL_Texts.zip":b"texts", f"{identifier}_ALL_Images.zip":b"images"}
    if identifier=="NbtAad":
        h[16]=2; files={"nbt-aad":bytes(h),**files}
    lines=["NBTPM-PACKAGE-1",f"{identifier} 1.2.3 "+("android-auto" if identifier=="NbtAad" else "pluginapp"),"a"*64,"requires 0"]
    lines += [f"{hashlib.sha256(value).hexdigest()} {len(value)} {key}" for key,value in files.items()]
    return {"package.npm":("\n".join(lines)+"\n").encode(),**files}
def archive(files, duplicate=False):
    out=io.BytesIO()
    with zipfile.ZipFile(out,"w",compression=zipfile.ZIP_STORED) as z:
        for name,data in files.items(): z.writestr(name,data)
        if duplicate:
            with warnings.catch_warnings():
                warnings.simplefilter("ignore"); z.writestr("package.npm",files["package.npm"])
    return out.getvalue()
def main():
    cases=[]
    for ident in ("NpmDemo","NbtAad"):
        cases.append((ident,archive(fixture(ident)),True,ident))
    for ident in ("NpmManager","FactoryPlugin"):
        cases.append((ident,archive(fixture(ident)),False,ident))
    good=fixture()
    cases.append(("duplicate",archive(good,True),False,""))
    for name in ("../escape", "/absolute", "dir/file", "dir\\file", "extra"):
        cases.append((name,archive({**good,name:b"data"}),False,""))
    for change in ("hash", "missing", "manifest-size", "empty", "dependencies", "elf"):
        files=fixture()
        if change=="hash": files["NpmDemo.xml"]=b"modified"
        elif change=="missing": del files["NpmDemo.xml"]
        elif change=="manifest-size": files["package.npm"]=b"x"*16385
        elif change=="empty": files["NpmDemo.xml"]=b""
        elif change=="dependencies": files["package.npm"]=files["package.npm"].replace(b"requires 0",b"requires 1")
        else:
            before=files["libNpmDemo.so"]; after=before[:18]+b"\x03"+before[19:]
            files["libNpmDemo.so"]=after
            files["package.npm"]=files["package.npm"].replace(hashlib.sha256(before).hexdigest().encode(),hashlib.sha256(after).hexdigest().encode())
        cases.append((change,archive(files),False,""))
    cases.append(("CRC",archive(good).replace(b"unique-xml-bytes",b"unique-xml-byteX"),False,""))
    cases.append(("not-zip",b"garbage",False,""))
    # Highly compressed input must be bounded by actual expanded bytes.
    out=io.BytesIO()
    with zipfile.ZipFile(out,"w",compression=zipfile.ZIP_DEFLATED) as z:
        z.writestr("bomb",b"0"*(32*1024*1024+1))
    cases.append(("expanded-limit",out.getvalue(),False,""))
    with tempfile.TemporaryDirectory(prefix="nbt-packages-") as tmp:
        subprocess.run(["javac","--release","17","-d",tmp,str(ROOT/"app/src/main/java/dev/nbt/workbench/PackageInspector.java"),str(ROOT/"tests/PackageInspectorTest.java")],check=True)
        for name,data,accepted,ident in cases:
            p=Path(tmp)/"case.zip"; p.write_bytes(data)
            subprocess.run(["java","-cp",tmp,"PackageInspectorTest",str(p),"accept" if accepted else "reject",ident],check=True)
            print("PASS",name)
    print(f"{len(cases)} package cases passed")
if __name__=="__main__": main()
