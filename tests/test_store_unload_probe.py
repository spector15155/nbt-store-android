"""Unload-only controller and reply validation with production SSH and synthetic channels."""
from pathlib import Path
import json,os,subprocess,tempfile,unittest
import test_recovery_probe as shared
from test_registered_store_start import FRAME as BASE
ROOT=shared.ROOT;JAVA=shared.JAVA
FRAME=BASE.replace('NBTPM-MANUAL-REGISTERED-1','NBTPM-STORE-UNLOAD-1').replace('END-NBTPM-MANUAL-REGISTERED','END-NBTPM-STORE-UNLOAD').replace('stage=load_reply','stage=unload_observation').replace('most_messages_requested=2','most_messages_requested=1')
for old,new in [('load_requests=1','load_requests=0'),('load_send_rc=0','load_send_rc=-999'),('load_seen=1','load_seen=0'),('load_operation=13','load_operation=0'),('load_result=0','load_result=255'),('load_source=8227','load_source=0'),('load_destination=8285','load_destination=0'),('trial_renewed=1','trial_renewed=0')]:
 FRAME=FRAME.replace('\n'+old+'\n','\n'+new+'\n')
EXTRA='hmi_pid=123\nhmi_start_time_ns=111\nhmi_after_pid=123\nhmi_after_start_time_ns=111\nkit_digest='+'a'*64+'\nlibrary_sha256='+'b'*64+'\nmapping_before=present\nmapping_after=not_observed\nobservations=21\nobservation_seconds=20\nobservation_status=unmapped\n'
FRAME=FRAME.replace('persistent_writes_requested=1',EXTRA+'persistent_writes_requested=1')
SESSION=shared.SESSION.replace('RecoverySession','UnloadSession')
SESSION=SESSION.replace('    if(!command.startsWith(',r'''    if(command.contains("pidin -p HmiMain3D")){emit("123 HmiMain3D\n");return;}
    if(!command.startsWith(''')
a=SESSION.index('     String[] keys={');b=SESSION.index('return;',a)+len('return;')
SESSION=SESSION[:a]+'     if(!command.contains("unload-store 123") || command.contains("load-check") || command.contains("registered-start"))throw new AssertionError("Wrong unload-only argument");\n     emit('+json.dumps(FRAME)+');return;\n'+SESSION[b:]
DRIVER=shared.DRIVER.replace('RecoveryDriver','UnloadDriver').replace('RecoverySession','UnloadSession')
a=DRIVER.index('  byte[] bytes=payload();');b=DRIVER.index('  System.out.println("COUNTS',a)
DRIVER=DRIVER[:a]+r'''
  byte[] bytes=java.nio.file.Files.readAllBytes(java.nio.file.Path.of(args[1]));
  StringBuilder sha=new StringBuilder();for(byte v:MessageDigest.getInstance("SHA-256").digest(bytes))sha.append(String.format("%02x",v&255));
  var result=StoreUnloadProbe.collect(ssh,new TransportProbeBinary.Verified(bytes,sha.toString()),"a".repeat(32),ignored->{});
  System.out.println(result.summary());System.out.println(result.report());
'''+DRIVER[b:]
FRAME_DRIVER=r'''
package dev.nbt.workbench;
public class UnloadFrameDriver {
 public static void main(String[] a)throws Exception {
  try{var f=StoreUnloadProbe.parse(java.nio.file.Files.readString(java.nio.file.Path.of(a[0])));System.out.print(f.get("status")+"|"+f.get("observation_status"));}
  catch(java.io.IOException error){System.out.print("REFUSED");}
 }
}
'''
class StoreUnloadProbeTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);folder=Path(cls.temp.name)
  jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'));cls.cp=os.pathsep.join((str(folder),str(jar)));sources=[]
  for name,body in {**shared.STUBS,'UnloadSession':SESSION,'UnloadDriver':DRIVER,'UnloadFrameDriver':FRAME_DRIVER}.items():
   path=folder/(name+'.java');path.write_text(body,encoding='utf-8');sources.append(path)
  sources.extend(JAVA/(name+'.java') for name in ['StoreUnloadProbe','StoreInstaller','StoreReview','ManagerBundle','SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','TransportProbeBinary','RegisteredStoreStart','BootstrapPreflight','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository'])
  result=subprocess.run(['javac','-encoding','UTF-8','-cp',cls.cp,'-d',str(folder),*map(str,sources)],capture_output=True)
  if result.returncode:raise AssertionError(result.stderr.decode('utf-8','replace'))
 def parse(self,frame):
  path=Path(self.temp.name)/'frame.txt';path.write_text(frame,encoding='ascii')
  return subprocess.run(['java','-cp',self.cp,'dev.nbt.workbench.UnloadFrameDriver',str(path)],check=True,capture_output=True,text=True).stdout
 def invoke(self,mode):return subprocess.run(['java','-cp',self.cp,'dev.nbt.workbench.UnloadDriver',mode,str(ROOT/'app/src/main/assets/store-unload/unload.bin')],check=True,capture_output=True,text=True).stdout
 def test_one_unload_only_execution_and_confirmed_observation(self):
  text=self.invoke('normal');self.assertIn('COUNTS 1 1 1',text);self.assertIn('Unload acknowledged.',text);self.assertIn('same HMI PID/start time',text);self.assertEqual(self.parse(FRAME),'complete|unmapped')
 def test_acknowledgement_without_observation_is_not_health_confirmation(self):
  raw=FRAME.replace('observation_status=unmapped','observation_status=unconfirmed').replace('mapping_after=not_observed','mapping_after=unknown').replace('hmi_after_start_time_ns=111','hmi_after_start_time_ns=222')
  self.assertEqual(self.parse(raw),'complete|unconfirmed')
  self.assertEqual(self.parse(raw.replace('observation_status=unconfirmed','observation_status=unmapped')),'REFUSED')
 def test_still_mapped_and_short_observation_are_distinguished(self):
  raw=FRAME.replace('observation_status=unmapped','observation_status=still_mapped').replace('mapping_after=not_observed','mapping_after=present')
  self.assertEqual(self.parse(raw),'complete|still_mapped');self.assertEqual(self.parse(FRAME.replace('observation_seconds=20','observation_seconds=19')),'REFUSED')
 def test_no_load_permission_renewal_or_uncorrelated_success(self):
  for old,new in [('load_requests=0','load_requests=1'),('trial_renewed=0','trial_renewed=1'),('unload_source=8227','unload_source=8228'),('unload_result=0','unload_result=4'),('hmi_after_pid=123','hmi_after_pid=124'),('journal_written=1','journal_written=0'),('last_size=35','last_size=36')]:
   with self.subTest(field=old):self.assertEqual(self.parse(FRAME.replace(old,new)),'REFUSED')
 def test_bad_transfer_never_executes_and_unknown_execution_never_retries(self):
  self.assertIn('COUNTS 1 0 1',self.invoke('corrupt'));self.assertIn('COUNTS 1 1 0',self.invoke('unknown-exit'))
if __name__=='__main__':unittest.main()
