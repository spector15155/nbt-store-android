"""Task routing, primary actions and shared ENET ownership; no Android, network or HU."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/dev/nbt/workbench'
DRIVER=r'''
package dev.nbt.workbench;
public class SetupStateDriver {
 static int count;static void ok(boolean b){if(!b)throw new AssertionError("case "+count);count++;}
 static StoreSetupState.Primary state(boolean busy,boolean connected,boolean ethernet,boolean kit,boolean blocked,boolean done,String ref){return StoreSetupState.primary(busy,connected,ethernet,kit,blocked,done,ref);}
 public static void main(String[] args)throws Exception{
  ok(state(false,false,false,true,false,false,"UNKNOWN").action()==StoreSetupState.Action.CONNECT&&!state(false,false,false,true,false,false,"UNKNOWN").enabled());
  ok(state(false,false,true,false,true,false,"UNKNOWN").action()==StoreSetupState.Action.CONNECT); // Connect never requires a package, even in recovery.
  ok(state(false,true,true,false,false,false,"UNKNOWN").action()==StoreSetupState.Action.PACKAGE);
  ok(state(false,true,true,true,true,false,"CURRENT").action()==StoreSetupState.Action.REVIEW);
  ok(state(false,true,true,true,false,false,"BASELINE").action()==StoreSetupState.Action.INSTALL);
  ok(state(false,true,true,true,false,false,"BASELINE").label().equals("Update store"));
  ok(state(false,true,true,true,false,false,"CURRENT").action()==StoreSetupState.Action.CHECK);
  ok(state(false,true,true,true,false,false,"OTHER").action()==StoreSetupState.Action.CHECK);
  ok(state(true,true,true,true,false,true,"CURRENT").action()==StoreSetupState.Action.WAIT);
  ok(state(false,true,true,true,false,true,"CURRENT").action()==StoreSetupState.Action.DONE);
  byte[] raw="test reference".getBytes();StringBuilder sha=new StringBuilder();for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(raw))sha.append(String.format("%02x",b&255));
  ok(StoreReference.identify(0,raw,sha.toString()).state().equals("CURRENT"));
  ok(StoreReference.identify(71,new byte[0],sha.toString()).state().equals("NONE"));
  ok(StoreReference.identify(0,new byte[32769],sha.toString()).state().equals("UNKNOWN"));
  ok(StoreReference.identify(0,raw,"0".repeat(64)).state().equals("OTHER"));
  Object catalog=new Object(),view=new Object(),nextView=new Object();
  WorkbenchSession initial=EnetWorkspace.acquire(catalog);ok(EnetWorkspace.acquire(view)==initial);
  EnetWorkspace.release(view,false);ok(initial.ssh.closed==0&&EnetWorkspace.peek()==initial); // Return to Settings keeps access.
  ok(EnetWorkspace.acquire(nextView)==initial);EnetWorkspace.release(catalog,false);ok(initial.ssh.closed==0); // Parent reclaimed under child.
  EnetWorkspace.release(nextView,true);ok(EnetWorkspace.peek()==initial); // Configuration replacement never tears down SSH.
  Object replacement=new Object();ok(EnetWorkspace.acquire(replacement)==initial);EnetWorkspace.release(replacement,false);
  ok(initial.ssh.closed==1&&initial.task.closed==1&&EnetWorkspace.peek()==null);
  WorkbenchSession after=EnetWorkspace.acquire(catalog);ok(after!=initial);EnetWorkspace.release(catalog,false);
  System.out.println(count+" task presentation / ownership cases passed");
 }
}
class WorkbenchSession {int unlockGeneration;UnlockSession activeUnlock;Object sshNetwork;SshClient ssh=new SshClient();RetainedTask task=new RetainedTask();}
class SshClient {int closed;void close(){closed++;}boolean isEthernetConnection(){return false;}void requireWiredInstall(){}}
class RetainedTask {int closed;void close(){closed++;}}
class UnlockSession {void close(){}}
'''

class SetupStateTests(unittest.TestCase):
 def test_presentation_and_workspace_ownership(self):
  with tempfile.TemporaryDirectory() as directory:
   root=Path(directory);driver=root/'SetupStateDriver.java';driver.write_text(DRIVER,encoding='utf-8')
   names=['StoreSetupState','StoreReference','StoreBaseline','EnetWorkspace']
   result=subprocess.run(['javac','-encoding','UTF-8','-d',directory,str(driver),*[str(JAVA/(n+'.java')) for n in names]],capture_output=True,text=True)
   self.assertEqual(result.returncode,0,result.stderr)
   result=subprocess.run(['java','-cp',directory,'dev.nbt.workbench.SetupStateDriver'],capture_output=True,text=True)
   self.assertEqual(result.returncode,0,result.stderr)
   print(result.stdout.strip())

if __name__=='__main__':unittest.main()
