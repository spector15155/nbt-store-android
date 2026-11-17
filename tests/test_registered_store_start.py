"""Production registered-start controller and strict replies on synthetic SSH; no vehicle."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import test_transport_probe as shared

ROOT=shared.ROOT;JAVA=shared.JAVA
FRAME='''NBTPM-MANUAL-REGISTERED-1
status=complete
stage=load_reply
attached=1
subscriptions=1
device_seen=1
device=8192
comm_seen=1
comm=1
registry_seen=1
last_id=2147483649
last_type=512
last_capacity=128
last_size=35
last_cursor=0
last_error=0
targets=1
target=8227,1
registration_requests=1
registration_sequence=1313885489
registration_send_rc=0
registration_seen=1
registered_client=17
registered_device=8285
unregister_requests=1
unregister_send_rc=0
most_messages_requested=2
load_requests=1
load_send_rc=0
load_seen=1
load_operation=13
load_result=0
load_source=8227
load_destination=8285
unload_requests=1
unload_send_rc=0
unload_seen=1
unload_operation=13
unload_result=0
unload_source=8227
unload_destination=8285
trial_renewed=1
journal_written=1
persistent_writes_requested=1
startup_approved=0
END-NBTPM-MANUAL-REGISTERED
'''
SESSION=shared.SESSION.replace('TransportSession','RegisteredSession')
start=SESSION.index('     String[] keys={');end=SESSION.index('return;',start)+len('return;')
SESSION=SESSION[:start]+'     if(!command.contains("registered-start"))throw new AssertionError("Wrong launcher argument");\n     emit('+json.dumps(FRAME)+');return;\n'+SESSION[end:]
DRIVER=shared.DRIVER.replace('TransportDriver','RegisteredDriver').replace('TransportSession','RegisteredSession').replace('TransportProbe.collect(','RegisteredStoreStart.collect(')
FRAME_DRIVER=r'''
package dev.nbt.workbench;
public final class RegisteredFrameDriver {
 public static void main(String[] args)throws Exception {
  String frame=java.nio.file.Files.readString(java.nio.file.Path.of(args[0]));
  try{System.out.println(RegisteredStoreStart.parse(frame).get("status"));}
  catch(java.io.IOException refused){System.out.println("REFUSED");}
 }
}
'''

class RegisteredStoreStartTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);folder=Path(cls.temp.name)
        jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'))
        cls.classpath=os.pathsep.join((str(folder),str(jar)));sources=[]
        for name,body in {**shared.shared.STUBS,'RegisteredSession':SESSION,'RegisteredDriver':DRIVER,'RegisteredFrameDriver':FRAME_DRIVER}.items():
            path=folder/(name+'.java');path.write_text(body,encoding='utf-8');sources.append(path)
        sources.extend(JAVA/(name+'.java') for name in ('SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','TransportProbeBinary','RegisteredStoreStart','BootstrapPreflight','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository'))
        result=subprocess.run(['javac','-encoding','UTF-8','-cp',cls.classpath,'-d',str(folder),*map(str,sources)],capture_output=True)
        if result.returncode:raise AssertionError(result.stderr.decode('utf-8','replace'))
    def parse(self,text):
        path=Path(self.temp.name)/'frame.txt';path.write_text(text,encoding='ascii')
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.RegisteredFrameDriver',str(path)],check=True,capture_output=True,text=True).stdout.strip()
    def invoke(self,mode):
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.RegisteredDriver',mode,str(ROOT/'app/src/main/assets/manual/registered.bin')],check=True,capture_output=True,text=True).stdout
    def test_one_execution_and_two_confirmed_plugin_operations(self):
        result=self.invoke('normal');self.assertIn('COUNTS 1 1 1',result)
        self.assertIn('unload and subsequent load were acknowledged',result);self.assertIn('UI health remains unverified',result)
        self.assertEqual(self.parse(FRAME),'complete')
    def test_live_success_uses_the_freshly_discovered_target_not_the_previous_trial(self):
        frame=(ROOT/'tests/fixtures/registered-start-live-complete.txt').read_text(encoding='ascii')
        self.assertIn('target=8219,1\n',frame)
        self.assertEqual(self.parse(frame),'complete')
        self.assertEqual(self.parse(frame.replace('target=8219,1','target=8227,1')),'REFUSED')
        self.assertEqual(self.parse(frame.replace('startup_approved=0','startup_approved=1')),'REFUSED')
    def test_no_load_or_renewal_without_a_confirmed_unload(self):
        for old,new in [('unload_seen=1','unload_seen=0'),('unload_result=0','unload_result=4'),('unload_operation=13','unload_operation=9'),('unload_send_rc=0','unload_send_rc=-1'),('journal_written=1','journal_written=0'),('trial_renewed=1','trial_renewed=0')]:
            with self.subTest(field=old):self.assertEqual(self.parse(FRAME.replace(old,new)),'REFUSED')
    def test_reply_correlation_registration_and_counts_are_required(self):
        for old,new in [('unload_source=8227','unload_source=8228'),('load_destination=8285','load_destination=8286'),('registration_sequence=1313885489','registration_sequence=1'),('most_messages_requested=2','most_messages_requested=1'),('unload_requests=1','unload_requests=2'),('persistent_writes_requested=1','persistent_writes_requested=0'),('startup_approved=0','startup_approved=1'),('last_size=35','last_size=36')]:
            with self.subTest(field=old):self.assertEqual(self.parse(FRAME.replace(old,new)),'REFUSED')
    def test_failure_is_never_relabelled_as_completion(self):
        refused=FRAME.replace('status=complete','status=load_error').replace('\nload_operation=13','\nload_operation=9').replace('\nload_result=0','\nload_result=1').replace('last_size=35','last_size=36')
        self.assertEqual(self.parse(refused),'load_error')
        self.assertEqual(self.parse(refused.replace('status=load_error','status=complete')),'REFUSED')
        self.assertEqual(self.parse(FRAME.replace('END-NBTPM-MANUAL-REGISTERED','')),'REFUSED')
    def test_bad_transfer_stops_before_execution(self):
        for mode in ('corrupt','oversize'):
            result=self.invoke(mode);self.assertIn('COUNTS 1 0 1',result);self.assertNotIn('were acknowledged',result)
    def test_unknown_execution_or_changed_session_prevents_ram_cleanup(self):
        self.assertIn('COUNTS 1 1 0',self.invoke('unknown-exit'))
        self.assertIn('COUNTS 1 0 0',self.invoke('cancel'))

if __name__=='__main__':unittest.main()
