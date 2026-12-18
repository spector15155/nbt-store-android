import subprocess
import tempfile
import unittest
from pathlib import Path

JAVA = Path(__file__).resolve().parents[1] / "app/src/main/java/dev/nbt/workbench"

DRIVER = r"""
package dev.nbt.workbench;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public class RuntimeReportTest {
    static void check(boolean condition){if(!condition)throw new AssertionError();}
    static String export(SessionLog log,int filter)throws Exception{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        log.exportTo(data,"APK: 0.17.26-dev",filter);
        return data.toString("UTF-8");
    }
    public static void main(String[] args)throws Exception{
        String head="NBTPM-HU-OVERVIEW-",body="\n"+"a".repeat(64)+"\noff\n0.2.16-dev\non\nobserved\n";
        String end="END-NBTPM-HU-OVERVIEW\n";
        check(HuOverview.parse(head+"1"+body+end).agentPid()==-1);
        HuOverview state=HuOverview.parse(head+"2"+body+"1337\nrunning\noff\n"+end);
        check(state.agentPid()==1337 && state.managerState().equals("running") && state.omapSsh().equals("off"));
        check(state.withoutStore().agentPid()==1337);
        for(String bad:new String[]{"-2\nrunning\noff\n","3\nx\noff\n","3\ninactive\nmaybe\n","99999999999\nunknown\non\n"}){
            try{HuOverview.parse(head+"2"+body+bad+end);throw new AssertionError();}
            catch(IOException expected){}
        }
        Path dir=Path.of(args[0]);
        Files.writeString(dir.resolve("session.log"),"--- App old started ---\n2026-01-01T10:00:00Z [SSH] old event\n");
        SessionLog log=SessionLog.open(dir.toFile(),"new");
        log.record("BLUETOOTH","Connected","peer ready");
        log.record("INSTALLATION","Install store","staged");
        log.record("ERROR","Failure","first\nsecond\npassword=VALUE_TO_HIDE");
        String recent=export(log,1);
        check(recent.startsWith("APK: ") && !recent.contains("old event") && recent.contains("first\nsecond"));
        check(!recent.contains("VALUE_TO_HIDE"));
        check(export(log,0).contains("old event"));
        check(export(log,2).contains("peer ready") && !export(log,2).contains("staged"));
        check(export(log,3).contains("old event") && !export(log,3).contains("peer ready"));
        check(export(log,4).contains("staged") && !export(log,4).contains("old event"));
        check(export(log,5).contains("first\nsecond") && !export(log,5).contains("peer ready"));
    }
}
"""

class RuntimeReportTests(unittest.TestCase):
    def test_runtime_and_reports(self):
        with tempfile.TemporaryDirectory() as folder:
            driver = Path(folder) / "RuntimeReportTest.java"
            driver.write_text(DRIVER, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", folder, driver,
                            JAVA / "HuOverview.java", JAVA / "StoreBaseline.java", JAVA / "SessionLog.java"], check=True)
            subprocess.run(["java", "-cp", folder, "dev.nbt.workbench.RuntimeReportTest", folder], check=True)

if __name__ == "__main__":
    unittest.main()
