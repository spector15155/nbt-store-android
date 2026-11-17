"""Run actual ENET enrollment scripts against temporary RAM with QNX shell/metadata fixtures."""
from pathlib import Path
import subprocess,tempfile,unittest
import test_recovery_ram_scripts as shared
ROOT=shared.ROOT;JAVA=ROOT/'app/src/main/java/dev/nbt/workbench'
DRIVER='''package dev.nbt.workbench;
class SshClient {interface CompanionTransfer {int size();String digest();String upload();String readback();}}
class CompanionAgentAsset {static final int MAX_SIZE=8*1024*1024;}
public class RamScriptDriver {public static void main(String[] a){var t=new CompanionRamTarget("a".repeat(32),false,"agent",a[1],Integer.parseInt(a[2]));System.out.print(switch(a[0]){case "preflight"->t.preflight();case "create"->t.create();case "upload"->t.upload();case "readback"->t.readback();case "run"->t.start("f".repeat(64),1200);default->throw new IllegalArgumentException();});}}
'''
class CompanionRamScripts(unittest.TestCase):
 ram_prefix='nbtpm-bt-'
 @classmethod
 def setUpClass(cls):
  cls.build=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.build.cleanup);folder=Path(cls.build.name);source=folder/'RamScriptDriver.java';source.write_text(DRIVER)
  subprocess.run(['javac','--release','17','-d',str(folder),str(source),str(JAVA/'CompanionRamTarget.java'),str(JAVA/'BootstrapPreflight.java')],check=True)
 def setUp(self):
  shared.RamScriptTests.setUp(self);self.path=self.path.with_name(self.path.name+'-agent');self.claim=self.path.with_name(self.path.name+'.claim')
 def invoke(self,*args,**kwargs):return shared.RamScriptTests.invoke(self,*args,**kwargs)
 def test_claim_transfer_readback_and_qnx_named_objects(self):
  for named in ['0','1']:
   self.assertEqual(self.invoke('create',PROBE_TEST_N=named).returncode,0)
   self.assertEqual(self.invoke('upload',self.payload,PROBE_TEST_N=named).returncode,0)
   result=self.invoke('readback',PROBE_TEST_N=named);self.assertEqual(result.returncode,0,result.stderr);self.assertEqual(result.stdout,self.payload)
   self.assertNotEqual(self.invoke('create').returncode,0)
   self.assertNotEqual(self.invoke('readback',PROBE_BAD_OWNER='1').returncode,0)
   self.path.unlink();self.claim.unlink()
 def test_absent_preload_and_readonly_preload_match_qnx_semantics(self):
  result=self.invoke('create');self.assertEqual(result.returncode,0,result.stderr);self.claim.unlink()
  result=self.invoke('create',PROBE_PRELOAD_REFUSE=True);self.assertNotEqual(result.returncode,0);self.assertFalse(self.claim.exists())
 def test_wrong_or_missing_root_proof_performs_no_ram_write(self):
  for options in [{'PROBE_TEST_UID':'42'},{'PROBE_PIDIN_MODE':'missing'},{'PROBE_PIDIN_MODE':'malformed'},{'PROBE_PIDIN_MODE':'conflicting'}]:
   result=self.invoke('create',**options);self.assertNotEqual(result.returncode,0);self.assertEqual(list(self.path.parent.iterdir()),[])
 def test_changed_claim_cannot_authorize_readback_or_launch(self):
  self.assertEqual(self.invoke('create').returncode,0);self.assertEqual(self.invoke('upload',self.payload).returncode,0)
  self.claim.write_bytes(b'foreign\n')
  for action in ['readback','run']:self.assertNotEqual(self.invoke(action).returncode,0)
  self.assertEqual(self.path.read_bytes(),self.payload)
 def test_previous_agent_payload_blocks_another_ram_allocation(self):
  self.assertEqual(self.invoke('preflight').returncode,0)
  self.path.write_bytes(b'retained executable');before=self.path.read_bytes()
  result=self.invoke('preflight');self.assertNotEqual(result.returncode,0);self.assertIn(b'NBTPM-BT-PREVIOUS-RAM-RETAINED',result.stdout);self.assertEqual(self.path.read_bytes(),before)
if __name__=='__main__':unittest.main()
