"""Registration-only controller over a synthetic SSH endpoint. No HU calls."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import test_transport_probe as shared

ROOT=shared.ROOT;JAVA=shared.JAVA
SESSION=shared.SESSION.replace('TransportSession','RegistrationSession')
SESSION=SESSION.replace('"complete","attributes"','"complete","unregister_client"')
SESSION=SESSION.replace('"NBTPM-MANUAL-DISCOVERY-2\\n"','"NBTPM-MANUAL-REGISTRATION-1\\n"')
SESSION=SESSION.replace('     emit("load_requests="',r'''
     if(!command.contains("register-check"))throw new AssertionError("Wrong native operation");
     emit("registration_requests=1\nregistration_sequence="+(mode.equals("wrong-sequence")?"1":"1313885489")+"\nregistration_send_rc=0\nregistration_seen=1\nregistered_client=17\nregistered_device=8192\nunregister_requests=1\nunregister_send_rc=0\nmost_messages_requested="+(mode.equals("most-request")?"1":"0")+"\n");
     emit("load_requests="''')
SESSION=SESSION.replace('END-NBTPM-MANUAL-DISCOVERY','END-NBTPM-MANUAL-REGISTRATION')
DRIVER=shared.DRIVER.replace('TransportDriver','RegistrationDriver').replace('TransportSession','RegistrationSession').replace('TransportProbe.collect(','TransportProbe.collectRegistration(')
FRAME_DRIVER=r'''
package dev.nbt.workbench;
public final class RegistrationFrameDriver{
 public static void main(String[] args)throws Exception{
  try{var fields=TransportProbe.parseRegistration(java.nio.file.Files.readString(java.nio.file.Path.of(args[0])));System.out.println(fields.get("status")+(args.length>1?"|"+fields.get("registered_client")+"|"+fields.get("registered_device")+"|"+fields.get("device"):""));}
  catch(java.io.IOException error){System.out.println("REFUSED");}
 }
}
'''

class RegistrationProbeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);folder=Path(cls.temp.name)
        jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'))
        cls.classpath=os.pathsep.join((str(folder),str(jar)));sources=[]
        for name,body in {**shared.shared.STUBS,'RegistrationSession':SESSION,'RegistrationDriver':DRIVER,'RegistrationFrameDriver':FRAME_DRIVER}.items():
            path=folder/(name+'.java');path.write_text(body,encoding='utf-8');sources.append(path)
        sources.extend(JAVA/(name+'.java') for name in ('SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','TransportProbeBinary','TransportProbe','BootstrapPreflight','StoreStartPermission','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository'))
        result=subprocess.run(['javac','-encoding','UTF-8','-cp',cls.classpath,'-d',str(folder),*map(str,sources)],capture_output=True)
        if result.returncode:raise AssertionError(result.stderr.decode('utf-8','replace'))

    def invoke(self,mode):
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.RegistrationDriver',mode,
                               str(ROOT/'app/src/main/assets/manual/registration.bin')],check=True,capture_output=True,text=True).stdout

    def test_registration_runs_once_and_exports_verified_reply_without_startup(self):
        text=self.invoke('normal');self.assertIn('COUNTS 1 1 1',text)
        self.assertIn('DSI registration reply verified',text);self.assertIn('startup_approved=0',text)
        self.assertIn('no removal acknowledgement',text);self.assertIn('RAM cleanup: confirmed',text)

    def test_uncertain_execution_and_disconnect_never_retry_or_cleanup(self):
        self.assertIn('COUNTS 1 1 0',self.invoke('unknown-exit'))
        self.assertIn('COUNTS 1 0 0',self.invoke('cancel'))

    def test_bad_readback_never_executes_and_wrong_sequence_or_most_action_is_refused(self):
        for mode in ('corrupt','oversize'):
            text=self.invoke(mode);self.assertIn('COUNTS 1 0 1',text);self.assertNotIn('reply verified',text)
        for mode in ('wrong-sequence','most-request','bad-frame'):
            text=self.invoke(mode);self.assertIn('did not complete',text);self.assertNotIn('reply verified',text)

    def parse(self,text,details=False):
        p=Path(self.temp.name)/'frame.txt';p.write_text(text,encoding='ascii')
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.RegistrationFrameDriver',str(p)]+(['details'] if details else []),check=True,capture_output=True,text=True).stdout.strip()

    def frame(self):
        return self.invoke('normal').split('Exit: 0\n',1)[1].split('\nSTDERR:',1)[0]

    def test_complete_requires_accepted_reply_and_unregister_submission(self):
        frame=self.frame();self.assertEqual(self.parse(frame),'complete')
        for a,b in (('registration_seen=1','registration_seen=0'),('registered_client=17','registered_client=4294967295'),
                    ('registered_device=8192','registered_device=0'),('unregister_requests=1','unregister_requests=0'),
                    ('unregister_send_rc=0','unregister_send_rc=-1'),('registration_send_rc=0','registration_send_rc=-1'),
                    ('registration_requests=1','registration_requests=2'),('load_requests=0','load_requests=1')):
            with self.subTest(field=a):self.assertEqual(self.parse(frame.replace(a,b)),'REFUSED')

    def test_refusal_and_timeout_remain_distinct_from_success(self):
        frame=self.frame().replace('status=complete','status=registration_refused').replace('registered_client=17','registered_client=4294967295').replace('registered_device=8192','registered_device=0').replace('unregister_requests=1','unregister_requests=0').replace('unregister_send_rc=0','unregister_send_rc=-999')
        self.assertEqual(self.parse(frame),'registration_refused')
        self.assertIn('DSI registration check: timeout',self.invoke('timeout'))

    def test_actual_0936_failure_frame_remains_inconclusive(self):
        # Keep the original failure result intact; fixing the native decoder must
        # not reinterpret an old unverified reply as accepted registration.
        frame=(ROOT/'tests/fixtures/manual-registration-ipc-result-ok-rejected.txt').read_text(encoding='ascii')
        self.assertEqual(self.parse(frame),'invalid_registration')
        self.assertEqual(self.parse(frame.replace('status=invalid_registration','status=complete')),'REFUSED')

    def test_actual_0949_success_retains_the_assigned_client_address_separately(self):
        frame=(ROOT/'tests/fixtures/manual-registration-ipc-complete.txt').read_text(encoding='ascii')
        self.assertEqual(self.parse(frame,details=True),'complete|93|8285|8192')
        self.assertIn('target=8227,1\n',frame)
        for old,new in (('unregister_send_rc=0','unregister_send_rc=-1'),('registration_seen=1','registration_seen=0'),
                        ('most_messages_requested=0','most_messages_requested=1'),('startup_approved=0','startup_approved=1')):
            with self.subTest(field=old):self.assertEqual(self.parse(frame.replace(old,new)),'REFUSED')

if __name__=='__main__':unittest.main()
