"""One-shot HMIVersionInfo controller over a synthetic SSH endpoint. No HU calls."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import test_transport_probe as shared
import test_registration_probe as registration

ROOT=shared.ROOT;JAVA=shared.JAVA
SESSION=registration.SESSION.replace('RegistrationSession','VersionSession')
SESSION=SESSION.replace('"complete","unregister_client"','"complete","version_reply"')
SESSION=SESSION.replace('NBTPM-MANUAL-REGISTRATION-1','NBTPM-MANUAL-VERSION-1')
SESSION=SESSION.replace('END-NBTPM-MANUAL-REGISTRATION','END-NBTPM-MANUAL-VERSION')
SESSION=SESSION.replace('register-check','version-check')
SESSION=SESSION.replace('"1","2","1","3221225473","514","128","8"','"1","1","1","2147483649","512","128","34"')
SESSION=SESSION.replace('if(mode.equals("timeout"))values[0]="timeout";','if(mode.equals("timeout"))values[0]="timeout";if(mode.equals("version-error"))values[0]="version_error";')
SESSION=SESSION.replace(
    'most_messages_requested="+(mode.equals("most-request")?"1":"0")+"\\n");',
    'most_messages_requested="+(mode.equals("no-message")?"0":"1")+"\\nversion_requests=1\\nversion_send_rc=0\\nversion_seen=1\\nversion_operation="+(mode.equals("version-error")?"15":"12")+"\\nversion_source="+(mode.equals("wrong-source")?"258":"257")+"\\nversion_destination=8192\\n");')
DRIVER=registration.DRIVER.replace('RegistrationDriver','VersionDriver').replace('RegistrationSession','VersionSession').replace('TransportProbe.collectRegistration(','TransportProbe.collectVersion(')
FRAME_DRIVER=r'''
package dev.nbt.workbench;
public final class VersionFrameDriver{
 public static void main(String[] args)throws Exception{
  try{var fields=TransportProbe.parseVersion(java.nio.file.Files.readString(java.nio.file.Path.of(args[0])));System.out.println(fields.get("status"));}
  catch(java.io.IOException error){System.out.println("REFUSED");}
 }
}
'''

class VersionProbeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);folder=Path(cls.temp.name)
        jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'))
        cls.classpath=os.pathsep.join((str(folder),str(jar)));sources=[]
        for name,body in {**shared.shared.STUBS,'VersionSession':SESSION,'VersionDriver':DRIVER,'VersionFrameDriver':FRAME_DRIVER}.items():
            path=folder/(name+'.java');path.write_text(body,encoding='utf-8');sources.append(path)
        sources.extend(JAVA/(name+'.java') for name in ('SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','TransportProbeBinary','TransportProbe','BootstrapPreflight','StoreStartPermission','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository'))
        result=subprocess.run(['javac','-encoding','UTF-8','-cp',cls.classpath,'-d',str(folder),*map(str,sources)],capture_output=True)
        if result.returncode:raise AssertionError(result.stderr.decode('utf-8','replace'))

    def invoke(self,mode):
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.VersionDriver',mode,
                               str(ROOT/'app/src/main/assets/manual/version.bin')],check=True,capture_output=True,text=True).stdout

    def parse(self,text):
        p=Path(self.temp.name)/'frame.txt';p.write_text(text,encoding='ascii')
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.VersionFrameDriver',str(p)],check=True,capture_output=True,text=True).stdout.strip()

    def frame(self):
        return self.invoke('normal').split('Exit: 0\n',1)[1].split('\nSTDERR:',1)[0]

    def test_one_status_does_not_approve_startup(self):
        text=self.invoke('normal');self.assertIn('COUNTS 1 1 1',text)
        self.assertIn('HMIVersionInfo Status received',text);self.assertIn('does not approve store launch',text)
        self.assertIn('startup_approved=0',text);self.assertIn('RAM cleanup: confirmed',text)
        self.assertEqual(self.parse(self.frame()),'complete')

    def test_wrong_correlation_or_a_missing_send_is_refused(self):
        frame=self.frame()
        for old,new in (('most_messages_requested=1','most_messages_requested=0'),
                        ('version_operation=12','version_operation=15'),
                        ('version_source=257','version_source=258'),
                        ('version_destination=8192','version_destination=8193'),
                        ('last_id=2147483649','last_id=3221225473'),
                        ('comm=1','comm=2'),('startup_approved=0','startup_approved=1')):
            with self.subTest(field=old):self.assertEqual(self.parse(frame.replace(old,new,1)),'REFUSED')

    def test_error_status_stays_distinct_from_success(self):
        text=self.invoke('version-error')
        self.assertIn('error status for HMIVersionInfo',text)
        self.assertNotIn('Status received',text)
        frame=text.split('Exit: 0\n',1)[1].split('\nSTDERR:',1)[0]
        self.assertEqual(self.parse(frame),'version_error')

if __name__=='__main__':unittest.main()
