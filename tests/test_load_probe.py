"""Exercise guard refusal before upload and load/permission reports on synthetic SSH."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import test_transport_probe as shared

ROOT=shared.ROOT;JAVA=shared.JAVA
SESSION=shared.SESSION.replace('TransportSession','LoadSession')
SESSION=SESSION.replace('public int uploads,runs,cleanups;', 'public int uploads,runs,cleanups,guards;')
gate=r'''
    if(command.endsWith("/bin/sh -s")){
     guards++;String script=new String(input.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII);
     if(!script.contains("nbtpm-boot-guard") || !script.contains("status") || script.contains(" arm") || script.contains(" gate"))throw new AssertionError("Mutating guard precheck");
     if(mode.equals("guard-failed")){code=30;error.write("PM025: Unexpected /var alias target".getBytes());return;}
     emit(mode.equals("no-arm")?"trial=0 attempt=0 disabled=0 manifest=1 usb_stop=0 hmi_arm=0\n":"trial=1 attempt=1 disabled=0 manifest=1 usb_stop=0 hmi_arm=1\n");return;
    }
'''
SESSION=SESSION.replace('    if(!command.startsWith(',gate+'    if(!command.startsWith(',1)
start=SESSION.index('     String[] keys={');end=SESSION.index('return;',start)+len('return;')
SESSION=SESSION[:start]+r'''
     boolean permission=command.contains("permission-check");
     if(permission && guards!=0)throw new AssertionError("Permission inspection called installed guard");
     if(!permission && guards!=1)throw new AssertionError("Load skipped guard precheck");
     String state=permission?(mode.equals("permission-missing")?"permission_missing":"permission_denied"):mode.equals("error-ack")?"load_error":"complete";
     emit("NBTPM-MANUAL-LOAD-1\nstatus="+state+"\nstage="+(permission?"load_permission":"load_reply")+"\n");
     emit(permission?"attached=0\nsubscriptions=0\ndevice_seen=0\ndevice=0\ncomm_seen=0\ncomm=0\nregistry_seen=0\nlast_id=0\nlast_type=0\nlast_capacity=0\nlast_size=0\nlast_cursor=0\nlast_error=0\ntargets=0\n":"attached=1\nsubscriptions=1\ndevice_seen=1\ndevice=8192\ncomm_seen=1\ncomm=1\nregistry_seen=1\nlast_id=2147483649\nlast_type=512\nlast_capacity=128\nlast_size=36\nlast_cursor=0\nlast_error=0\ntargets=1\ntarget=8227,1\n");
     emit("registration_requests="+(permission?"0":"1")+"\nregistration_sequence=1313885489\nregistration_send_rc="+(permission?"-999":"0")+"\nregistration_seen="+(permission?"0":"1")+"\nregistered_client="+(permission?"4294967295":"93")+"\nregistered_device="+(permission?"0":"8285")+"\nunregister_requests="+(permission?"0":"1")+"\nunregister_send_rc="+(permission?"-999":"0")+"\nmost_messages_requested="+(permission?"0":"1")+"\nload_requests="+(permission?"0":"1")+"\nload_send_rc="+(permission?"-999":"0")+"\nload_seen="+(permission?"0":"1")+"\nload_operation="+(permission?"0":mode.equals("error-ack")?"9":"13")+"\nload_result="+(permission?"255":mode.equals("error-ack")?"1":"0")+"\nload_source="+(permission?"0":"8227")+"\nload_destination="+(permission?"0":"8285")+"\npersistent_writes_requested=0\nstartup_approved=0\nEND-NBTPM-MANUAL-LOAD\n");
     if(permission)error.write((mode.equals("permission-missing")?"One-shot permission has not been issued.":"PM025: Unexpected /var alias target: readlink_result=-1 errno=38 bytes_hex=").getBytes());return;
'''+SESSION[end:]
DRIVER=shared.DRIVER.replace('TransportDriver','LoadDriver').replace('TransportSession','LoadSession').replace('TransportProbe.collect(','TransportProbe.collectLoad(')
DRIVER=DRIVER.replace('var result=TransportProbe.collectLoad(', 'var result=mode.startsWith("permission")?TransportProbe.collectPermission(ssh,new TransportProbeBinary.Verified(bytes,sha.toString()),"a".repeat(32),"test",ignored->{}):TransportProbe.collectLoad(')
FRAME_DRIVER=r'''
package dev.nbt.workbench;
public final class LoadFrameDriver {
 public static void main(String[] args)throws Exception{
  String text=java.nio.file.Files.readString(java.nio.file.Path.of(args[0]));
  try{if(args.length>1){StoreStartPermission.validate(text);System.out.println("READY");}
      else System.out.println(TransportProbe.parseLoad(text).get("status"));}
  catch(java.io.IOException refused){System.out.println("REFUSED");}
 }
}
'''

class LoadProbeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);folder=Path(cls.temp.name)
        jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'))
        cls.classpath=os.pathsep.join((str(folder),str(jar)));sources=[]
        for name,body in {**shared.shared.STUBS,'LoadSession':SESSION,'LoadDriver':DRIVER,'LoadFrameDriver':FRAME_DRIVER}.items():
            p=folder/(name+'.java');p.write_text(body,encoding='utf-8');sources.append(p)
        sources.extend(JAVA/(name+'.java') for name in ('SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','TransportProbeBinary','TransportProbe','BootstrapPreflight','StoreStartPermission','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository'))
        result=subprocess.run(['javac','-encoding','UTF-8','-cp',cls.classpath,'-d',str(folder),*map(str,sources)],capture_output=True)
        if result.returncode:raise AssertionError(result.stderr.decode('utf-8','replace'))

    def invoke(self,mode):
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.LoadDriver',mode,str(ROOT/'app/src/main/assets/manual/load.bin')],capture_output=True,text=True,check=True).stdout

    def parse(self,text,guard=False):
        p=Path(self.temp.name)/'frame.txt';p.write_text(text,encoding='ascii')
        return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.LoadFrameDriver',str(p)]+(['guard'] if guard else []),capture_output=True,text=True,check=True).stdout.strip()

    def test_guard_failure_and_missing_arm_stop_before_any_upload_or_execution(self):
        for mode in ('guard-failed','no-arm'):
            result=self.invoke(mode);self.assertIn('Start blocked',result);self.assertIn('COUNTS 0 0 0',result)

    def test_guard_status_is_strict(self):
        line='trial=1 attempt=1 disabled=0 manifest=1 usb_stop=0 hmi_arm=1'
        self.assertEqual(self.parse(line,True),'READY')
        for a,b in (('hmi_arm=1','hmi_arm=0'),('disabled=0','disabled=1'),('usb_stop=0','usb_stop=1'),('manifest=1','manifest=0'),('attempt=1','attempt=0')):
            self.assertEqual(self.parse(line.replace(a,b),True),'REFUSED')
        self.assertEqual(self.parse(line+' hmi_arm=1',True),'REFUSED')

    def test_new_permission_diagnostic_does_not_require_or_change_the_installed_guard(self):
        result=self.invoke('permission');self.assertIn('COUNTS 1 1 1',result)
        self.assertIn('readlink_result=-1 errno=38',result);self.assertIn('No plugin-load request was sent',result)

    def test_load_error_ack_is_reported_and_never_retried(self):
        result=self.invoke('error-ack');self.assertIn('HMI returned ErrorAck',result);self.assertIn('code 1',result)
        self.assertIn('COUNTS 1 1 1',result);self.assertNotIn('acknowledgement received',result)

    def test_missing_permission_is_expected_before_allow_and_is_not_startup_success(self):
        result=self.invoke('permission-missing');self.assertIn('This is expected before Allow one start',result)
        self.assertIn('COUNTS 1 1 1',result);self.assertNotIn('native arm and installed-file checks passed',result)

    def test_old_failure_frame_is_not_relabelled_success(self):
        frame=(ROOT/'tests/fixtures/manual-load-error-ack-unparsed.txt').read_text(encoding='ascii')
        self.assertEqual(self.parse(frame),'unexpected_payload')
        self.assertEqual(self.parse(frame.replace('status=unexpected_payload','status=complete')),'REFUSED')

    def test_live_error_ack_after_confirmed_arm_is_not_relabelled_success(self):
        frame=(ROOT/'tests/fixtures/manual-load-live-error-ack.txt').read_text(encoding='ascii')
        self.assertEqual(self.parse(frame),'load_error')
        self.assertEqual(self.parse(frame.replace('status=load_error','status=complete')),'REFUSED')
        for original,changed in (('load_source=8227','load_source=8228'),('load_destination=8285','load_destination=8192')):
            self.assertEqual(self.parse(frame.replace(original,changed)),'REFUSED')

if __name__=='__main__':unittest.main()
