import pathlib
import shutil
import base64
import hashlib
import os
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
ANDROID = ROOT / "nbt-workbench-android"
JAVA_SOURCE = ANDROID / "app" / "src" / "main" / "java" / "dev" / "nbt" / "workbench" / "bluetooth" / "BluetoothTlsStream.java"
HOST_TEST = ANDROID / "tests" / "BluetoothTlsHostTest.java"
NATIVE_CLIENT_TEST = ANDROID / "tests" / "NativeTlsClientHostTest.java"
NATIVE_BUILDER = ROOT / "nbt-plugin-manager" / "tools" / "build_companion_tls.py"


class BluetoothTlsHostTest(unittest.TestCase):
    def test_mutual_tls_and_exact_hu_pin(self):
        java, javac, keytool = (shutil.which(name) for name in ("java", "javac", "keytool"))
        if not all((java, javac, keytool)):
            self.skipTest("JDK java, javac, and keytool are required for the local TLS integration test")
        with tempfile.TemporaryDirectory(prefix="nbt-tls-host-") as tmp_name:
            tmp = pathlib.Path(tmp_name)
            server_store = tmp / "hu.p12"
            client_store = tmp / "phone.p12"
            server_der = tmp / "hu.der"
            client_der = tmp / "phone.der"
            client_trust = tmp / "phone-trust.p12"
            classes = tmp / "classes"
            classes.mkdir()

            def keygen(alias, path, cn, eku):
                subprocess.run([keytool, "-genkeypair", "-noprompt", "-alias", alias,
                                "-keyalg", "RSA", "-keysize", "2048", "-validity", "3",
                                "-dname", "CN=" + cn, "-ext", "EKU=" + eku,
                                "-storetype", "PKCS12", "-keystore", str(path),
                                "-storepass", "changeit", "-keypass", "changeit"],
                               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

            keygen("hu", server_store, "HU Test", "serverAuth")
            keygen("phone", client_store, "Phone Test", "clientAuth")
            for store, alias, destination in ((server_store, "hu", server_der),
                                               (client_store, "phone", client_der)):
                subprocess.run([keytool, "-exportcert", "-alias", alias, "-keystore", str(store),
                                "-storepass", "changeit", "-file", str(destination)],
                               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            subprocess.run([keytool, "-importcert", "-noprompt", "-alias", "phone",
                            "-file", str(client_der), "-storetype", "PKCS12", "-keystore",
                            str(client_trust), "-storepass", "changeit"], check=True,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

            subprocess.run([javac, "-d", str(classes), str(JAVA_SOURCE), str(HOST_TEST)], check=True)
            subprocess.run([java, "-cp", str(classes), "BluetoothTlsHostTest",
                            str(server_store), str(client_store), str(client_der), str(server_der)],
                           check=True, timeout=60)

    def test_native_mbedtls_server_against_android_ssle_engine(self):
        java, javac, keytool = (shutil.which(name) for name in ("java", "javac", "keytool"))
        if not all((java, javac, keytool)):
            self.skipTest("JDK java, javac, and keytool are required for native TLS integration")
        wsl = shutil.which("wsl.exe") if os.name == "nt" else None
        if os.name == "nt" and not wsl:
            self.skipTest("WSL is required to build the Mbed TLS native host fixture on Windows")
        with tempfile.TemporaryDirectory(prefix="nbt-native-tls-") as tmp_name:
            tmp = pathlib.Path(tmp_name)
            classes = tmp / "classes"
            classes.mkdir()
            subprocess.run([javac, "-d", str(classes), str(JAVA_SOURCE), str(NATIVE_CLIENT_TEST)], check=True)
            subprocess.run([sys.executable, str(NATIVE_BUILDER), "--host"], check=True, timeout=300)

            def make_identity(alias, name):
                store = tmp / (name + ".p12")
                der = tmp / (name + ".der")
                pem = tmp / (name + ".pem")
                subprocess.run([keytool, "-genkeypair", "-noprompt", "-alias", alias,
                                "-keyalg", "RSA", "-keysize", "2048", "-validity", "3",
                                "-dname", "CN=" + name, "-ext", "EKU=clientAuth",
                                "-storetype", "PKCS12", "-keystore", str(store),
                                "-storepass", "changeit", "-keypass", "changeit"],
                               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                subprocess.run([keytool, "-exportcert", "-alias", alias, "-keystore", str(store),
                                "-storepass", "changeit", "-file", str(der)],
                               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                encoded = base64.b64encode(der.read_bytes()).decode("ascii")
                pem.write_text("-----BEGIN CERTIFICATE-----\n" +
                               "\n".join(encoded[i:i + 64] for i in range(0, len(encoded), 64)) +
                               "\n-----END CERTIFICATE-----\n", encoding="ascii")
                return store, der, pem

            enrolled_store, enrolled_der, enrolled_pem = make_identity("phone", "phone")
            attacker_store, _, _ = make_identity("attacker", "attacker")
            native_binary = ROOT / "nbt-plugin-manager" / "build" / "companion-tls" / "host" / "native_tls_server"

            def posix_path(path):
                if os.name != "nt": return str(path)
                return subprocess.check_output([wsl, "--exec", "wslpath", "-a", str(path)],
                                               text=True, encoding="utf-8").strip()

            native_posix = posix_path(native_binary)
            client_pin = hashlib.sha256(enrolled_der.read_bytes()).hexdigest()
            # Native server creates its own fresh key/certificate for each run.
            # The client harness reads a supplied SHA-256 pin from the server PEM.
            def case_with_native_pin(client_store, client_enrollment, wrong_client, wrong_hu):
                server_cert = tmp / ("hu-" + str(time.time_ns()) + ".pem")
                with socket.socket() as reservation:
                    reservation.bind(("127.0.0.1", 0)); port = reservation.getsockname()[1]
                args = [native_posix, posix_path(client_enrollment), posix_path(server_cert),
                        client_pin, str(port)]
                rejected = wrong_client or wrong_hu
                if rejected: args.append("--expect-reject")
                process = subprocess.Popen([wsl, "--exec"] + args, cwd=ROOT,
                                           stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
                try:
                    deadline = time.time() + 20
                    while not server_cert.exists() and process.poll() is None and time.time() < deadline:
                        time.sleep(0.05)
                    if process.poll() is not None or not server_cert.exists():
                        raise AssertionError("native Mbed TLS server failed before accepting loopback client")
                    # The fixture PEM is the DER input from CreateServerIdentity; derive the exact pin.
                    der = ssl.PEM_cert_to_DER_cert(server_cert.read_text(encoding="ascii"))
                    hu_pin = hashlib.sha256(der).hexdigest()
                    if wrong_hu:
                        hu_pin = ("00" if hu_pin[:2] != "00" else "01") + hu_pin[2:]
                    chosen_store = attacker_store if wrong_client else client_store
                    run_mode = "reject" if rejected else "accept"
                    subprocess.run([java, "-cp", str(classes), "NativeTlsClientHostTest", str(port),
                                    str(chosen_store), hu_pin, run_mode], check=True, timeout=20)
                    _, stderr = process.communicate(timeout=10)
                    if process.returncode != 0:
                        raise AssertionError("native TLS server failed: " + stderr.decode("utf-8", "replace"))
                finally:
                    if process.poll() is None:
                        process.kill(); process.wait(timeout=5)

            case_with_native_pin(enrolled_store, enrolled_pem, False, False)
            case_with_native_pin(attacker_store, enrolled_pem, True, False)
            case_with_native_pin(enrolled_store, enrolled_pem, False, True)


if __name__ == "__main__":
    unittest.main()
