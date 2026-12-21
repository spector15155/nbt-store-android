"""Production one-button controller, verified SSH transfers and strict launch frames; no HU."""
from pathlib import Path
import json, os, subprocess, tempfile, unittest
import test_recovery_probe as shared
from test_registered_store_start import FRAME as OLD_FRAME
ROOT=shared.ROOT;JAVA=shared.JAVA
DIGEST=(ROOT/'app/src/main/assets/store-install/kit.sha256').read_text().strip()
FRAME=OLD_FRAME.replace('NBTPM-MANUAL-REGISTERED-1','NBTPM-STORE-INSTALL-1').replace('END-NBTPM-MANUAL-REGISTERED','END-NBTPM-STORE-INSTALL').replace('persistent_writes_requested=1','kit_digest='+DIGEST+'\nfresh_install=0\nfiles_installed=1\npersistent_writes_requested=1')
SESSION=shared.SESSION.replace('RecoverySession','InstallSession').replace('if(mode.equals("unknown-exit"))','if(mode.equals("unknown-exit") && command.contains("install-store-live "))')
SESSION=SESSION.replace('    if(!command.startsWith(', r'''    if(command.contains("pidin -p HmiMain3D")){emit(mode.equals("ambiguous")?"123 HmiMain3D\n124 HmiMain3D\n":"123 HmiMain3D\n");return;}
    if(command.contains("ram_phase=reuse")){
     if(!command.contains("sha256sum") || !command.contains("set -C") || !command.contains("/fs/sda0/opt/"))throw new AssertionError("Unsafe reuse command");
     if(mode.equals("reuse-failure")){code=50;return;}
     emit("UNSUPPORTED\n");return;
    }
    if(command.contains("exec pidin info")){throw new AssertionError("Unexpected install memory snapshot");}
    if(!command.startsWith(''')
SESSION=SESSION.replace('     runs++;', '     runs++;\n     if(command.contains("review-store ")){if(mode.equals("unknown-review"))throw new JSchException("Review completion unknown");emit("NBTPM-STORE-REVIEW-1\\nstatus="+(mode.equals("precheck-blocked")?"blocked":"ready")+"\\nkit_digest='+DIGEST+'\\nhmi_pid=123\\nhmi_start_ns=1000000000\\nhistorical_unload=0\\npersistent_writes=0\\nruntime_requests=0\\nreason="+(mode.equals("precheck-blocked")?"PM029: Historical marker needs a new HMI":"")+"\\nEND-NBTPM-STORE-REVIEW\\n");return;}')
a=SESSION.index('     String[] keys={');b=SESSION.index('return;',a)+len('return;')
SESSION=SESSION[:a]+'     if(!command.contains("install-store-live "+"a".repeat(32)+" 123"))throw new AssertionError("Wrong install arguments");\n     if(mode.equals("no-status")){code=-1;return;}\n     emit('+json.dumps(FRAME)+');return;\n'+SESSION[b:]
DRIVER=shared.DRIVER.replace('RecoveryDriver','InstallDriver').replace('RecoverySession','InstallSession')
a=DRIVER.index('  byte[] bytes=payload();');b=DRIVER.index('  System.out.println("COUNTS',a)
DRIVER=DRIVER[:a]+r'''
  java.io.File temp=java.nio.file.Files.createTempDirectory("kit").toFile();
  var kit=ManagerBundle.importZip(new java.io.FileInputStream(args[1]),new java.io.File(temp,"unpacked"));
  byte[] launcher=java.nio.file.Files.readAllBytes(java.nio.file.Path.of(args[2]));
  StringBuilder sha=new StringBuilder();for(byte v:MessageDigest.getInstance("SHA-256").digest(launcher))sha.append(String.format("%02x",v&255));
  try{var result=StoreInstaller.install(ssh,kit,new TransportProbeBinary.Verified(launcher,sha.toString()),mode.equals("wrong-kit")?"0".repeat(64):kit.digest(),"a".repeat(32),ignored->{},System.out::println,()->{if(mode.equals("journal-fail"))throw new java.io.IOException("Phone receipt write failed");});System.out.println(result.summary());}
  catch(Exception e){System.out.println("REJECTED "+e.getMessage());}
'''+DRIVER[b:]
FRAME_DRIVER=r'''
package dev.nbt.workbench;
public class InstallFrameDriver {
 public static void main(String[] a)throws Exception {
  try{System.out.print(a[0].equals("start")?StoreSessionStart.parse(java.nio.file.Files.readString(java.nio.file.Path.of(a[1])),a[2]).get("status"):a[0].equals("reason")?StoreInstaller.nativeFailure(a[1],"unload_permission (permission_denied)"):a[0].equals("pid")?StoreInstaller.pid(a[1]):StoreInstaller.parse(java.nio.file.Files.readString(java.nio.file.Path.of(a[0])),a[1]).get("status"));}
  catch(java.io.IOException error){System.out.print("REFUSED");}
 }
}
'''
class StoreInstallerTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);folder=Path(cls.temp.name)
  jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'));cls.cp=os.pathsep.join((str(folder),str(jar)));sources=[]
  for name,body in {**shared.STUBS,'InstallSession':SESSION,'InstallDriver':DRIVER,'InstallFrameDriver':FRAME_DRIVER}.items():
   path=folder/(name+'.java');path.write_text(body,encoding='utf-8');sources.append(path)
  sources.extend(JAVA/(name+'.java') for name in ['StoreSessionStart','StoreInstaller','StoreReview','ManagerBundle','SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','TransportProbeBinary','RegisteredStoreStart','BootstrapPreflight','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository'])
  result=subprocess.run(['javac','-encoding','UTF-8','-cp',cls.cp,'-d',str(folder),*map(str,sources)],capture_output=True)
  if result.returncode:raise AssertionError(result.stderr.decode('utf-8','replace'))
 def parse(self,frame,digest=DIGEST):
  path=Path(self.temp.name)/'frame.txt';path.write_text(frame,encoding='ascii')
  return subprocess.run(['java','-cp',self.cp,'dev.nbt.workbench.InstallFrameDriver',str(path),digest],check=True,capture_output=True,text=True).stdout
 def invoke(self,mode):
  return subprocess.run(['java','-cp',self.cp,'dev.nbt.workbench.InstallDriver',mode,str(ROOT/'app/src/main/assets/store/manager.zip'),str(ROOT/'app/src/main/assets/store-install/installer.bin')],check=True,capture_output=True,text=True).stdout
 def test_real_preflight_refusal_is_readable_and_not_success(self):
  frame=(ROOT/'tests/fixtures/store-preflight-refused.txt').read_text(encoding='utf-8')
  captured=next(line.split('=',1)[1] for line in frame.splitlines() if line.startswith('kit_digest='))
  self.assertEqual(self.parse(frame,captured),'adapter_failed')
  self.assertEqual(self.parse(frame,'0'*64),'REFUSED')
 def test_failed_local_staging_never_publishes(self):
  text=self.invoke("reuse-failure");self.assertIn("REJECTED",text);self.assertNotIn("Store installed.",text)
 def test_one_launch_after_nine_verified_payloads(self):
  text=self.invoke('normal');self.assertIn('COUNTS 10 2 10',text);self.assertIn('Store installed.',text);self.assertEqual(self.parse(FRAME),'complete')
 def test_manual_start_requires_current_kit_and_no_file_publication(self):
  frame=FRAME.replace('NBTPM-STORE-INSTALL-1','NBTPM-STORE-START-1').replace('END-NBTPM-STORE-INSTALL','END-NBTPM-STORE-START').replace('files_installed=1','files_installed=0')
  for text,expected in [(frame,'complete'),(frame.replace('files_installed=0','files_installed=1'),'REFUSED'),(frame.replace('kit_digest='+DIGEST,'kit_digest='+'0'*64),'REFUSED'),(frame.replace('load_send_rc=0','load_send_rc=-1'),'REFUSED')]:
   path=Path(self.temp.name)/'start.txt';path.write_text(text,encoding='ascii');result=subprocess.run(['java','-cp',self.cp,'dev.nbt.workbench.InstallFrameDriver','start',str(path),DIGEST],check=True,capture_output=True,text=True);self.assertEqual(result.stdout,expected)
 def test_permission_error_exposes_the_native_preparation_failure(self):
  trace='libs: irrelevant loader output\n'*400+'Registered start refused: PM010: Application volume is still read-only\n'
  result=subprocess.run(['java','-cp',self.cp,'dev.nbt.workbench.InstallFrameDriver','reason',trace],check=True,capture_output=True,text=True)
  self.assertEqual(result.stdout,'PM010: Application volume is still read-only')
 def test_blocked_review_sends_only_the_readonly_helper(self):
  text=self.invoke('precheck-blocked');self.assertIn('COUNTS 1 1 1',text);self.assertIn('No store payloads',text);self.assertNotIn('Store installed.',text)
 def test_unknown_review_keeps_its_possible_running_helper(self):
  text=self.invoke('unknown-review');self.assertIn('COUNTS 1 1 0',text);self.assertNotIn('Store installed.',text)
 def test_journal_failure_stops_before_native_execution(self):
  text=self.invoke("journal-fail");self.assertIn("COUNTS 10 1 10",text);self.assertNotIn("Store installed.",text)
 def test_bad_transfer_stops_before_installer_execution(self):
  text=self.invoke('corrupt');self.assertIn('COUNTS 1 0 1',text);self.assertNotIn('Store installed.',text)
 def test_wrong_kit_or_ambiguous_pid_send_no_payload(self):
  for mode in ['wrong-kit','ambiguous']:
   text=self.invoke(mode);self.assertIn('COUNTS 0 0 0',text);self.assertIn('REJECTED',text)
 def test_unknown_execution_keeps_inputs_and_never_retries(self):
  for mode in ['unknown-exit','no-status']:
   text=self.invoke(mode);self.assertIn('COUNTS 10 2 0',text);self.assertNotIn('Store installed.',text)
 def test_frame_requires_matching_kit_publication_and_launch_correlation(self):
  for old,new in [('kit_digest='+DIGEST,'kit_digest='+'0'*64),('files_installed=1','files_installed=0'),('unload_seen=1','unload_seen=0'),('load_source=8227','load_source=1'),('trial_renewed=1','trial_renewed=0'),('journal_written=1','journal_written=0')]:
   with self.subTest(field=old):self.assertEqual(self.parse(FRAME.replace(old,new)),'REFUSED')
 def test_missing_registration_is_allowed_only_for_fresh_install(self):
  missing=FRAME.replace('unload_operation=13','unload_operation=9').replace('unload_result=0','unload_result=4')
  self.assertEqual(self.parse(missing),'REFUSED');self.assertEqual(self.parse(missing.replace('fresh_install=0','fresh_install=1')),'complete')
 def test_already_installed_requires_no_launch_or_publication(self):
  current=FRAME.replace('status=complete','status=already_installed').replace('stage=load_reply','stage=registered_preflight')
  for key in ['registration_requests','registration_seen','unregister_requests','load_requests','load_seen','unload_requests','unload_seen','trial_renewed','journal_written','files_installed']:
   current=current.replace(key+'=1\n',key+'=0\n')
  current=current.replace('targets=1\ntarget=8227,1\n','targets=0\n').replace('most_messages_requested=2','most_messages_requested=0')
  self.assertEqual(self.parse(current),'already_installed')
  self.assertEqual(self.parse(current.replace('load_requests=0','load_requests=1')),'REFUSED')
if __name__=='__main__':unittest.main()
