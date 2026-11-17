"""Exercise the one-shot controller through the real SSH timeout validator, without a vehicle."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import test_staging_transfer as shared

ROOT=shared.ROOT;JAVA=shared.JAVA
SESSION=shared.SESSION.replace('TransferSession','StartSession')
SESSION=SESSION.replace(' public int sftpOpens,uploads,restores,publications,creates;',
 ''' public int sftpOpens,uploads,restores,publications,creates;
 public String scenario="normal";
 public final List<String> actions=new ArrayList<>();''')
HANDLER=r'''
    if(script.contains("nbtpm-boot-guard")){
     if(!command.equals("on -f /net/hu-omap/ /bin/sh -s"))throw new AssertionError("Wrong guard route");
     String action=script.endsWith(" capabilities\n")?"capabilities":script.endsWith(" status\n")?"status":script.endsWith(" arm\n")?"arm":script.endsWith(" gate\n")?"gate":"invalid";
     actions.add(action);
     if(action.equals("capabilities")){
      if(scenario.equals("old-guard")){code=30;return;}
      emit("NBTPM-GUARD-2 settings-operation-lock\n");return;
     }
     if(action.equals("status")){
      if(scenario.equals("status-fail")){code=30;error.write("synthetic status failure".getBytes());return;}
      emit("trial="+(scenario.equals("prepared")?"1":"0")+" attempt="+(scenario.equals("attempt")?"1":"0")+
       " disabled="+(scenario.equals("disabled")?"1":"0")+" manifest="+(scenario.equals("missing")?"0":"1")+
       " usb_stop="+(scenario.equals("usb")?"1":"0")+" hmi_arm="+(scenario.equals("existing-arm")?"1":"0")+"\n");return;
     }
     if(action.equals("arm")){
      if(scenario.equals("arm-fail")){code=30;error.write("synthetic arm failure".getBytes());return;}
      if(scenario.equals("arm-unknown"))throw new JSchException("synthetic completion unknown");
      emit("ARMED: no HMI started or boot file changed\n");return;
     }
     if(action.equals("gate")){
      if(scenario.equals("gate-fail")){code=30;error.write("synthetic gate failure".getBytes());return;}
      emit("TRIAL_ALLOWED: HMI arm issued for at most 60s; no HMI started\n");return;
     }
     throw new AssertionError("Unknown guard action");
    }
'''
SESSION=SESSION.replace('    if(script.contains("echo NBTPM-PREFLIGHT-2")){',HANDLER+'    if(script.contains("echo NBTPM-PREFLIGHT-2")){')
DRIVER=r'''
package dev.nbt.workbench;
import android.net.*;
import com.jcraft.jsch.StartSession;
import java.lang.reflect.*;
import java.util.*;
public final class StartDriver {
 static void field(Object target,String name,Object value)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
 public static void main(String[] args)throws Exception{
  StartSession session=new StartSession();session.scenario=args[0];
  Network network=new Network();ConnectivityManager cm=new ConnectivityManager();cm.networks=new Network[]{network};cm.caps.put(network,new NetworkCapabilities(3));
  cm.links.put(network,new LinkProperties(List.of(new LinkAddress("10.89.71.121",24)),List.of()));
  SshClient ssh=new SshClient();field(ssh,"session",session);field(ssh,"ethernetConnection",true);field(ssh,"ethernetManager",cm);field(ssh,"ethernetNetwork",network);
  try{System.out.println("OK\n"+ManagerSetup.allowOneStart(ssh));}
  catch(Exception e){System.out.println("ERROR\n"+e.getClass().getSimpleName()+": "+e.getMessage());}
  if(session.sftpOpens!=0 || session.uploads!=0 || session.restores!=0 || session.publications!=0 || session.creates!=0)throw new AssertionError("Unexpected install/upload/remount");
  System.out.println("ACTIONS="+String.join(",",session.actions));
 }
}
'''

class AllowOneStartTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);folder=Path(cls.temp.name)
  jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'))
  cls.classpath=os.pathsep.join((str(folder),str(jar)));sources=[]
  for name,body in {**shared.STUBS,'StartSession':SESSION,'StartDriver':DRIVER}.items():
   p=folder/(name+'.java');p.write_text(body,encoding='utf-8');sources.append(p)
  sources.append(ROOT/'tests/report-fixtures/com/jcraft/jsch/FakeAttrsFactory.java')
  names=('SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','StagingTransaction','ManagerSetup','ManagerBundle','BootstrapPreflight','StoreStartPermission','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository')
  sources.extend(JAVA/(name+'.java') for name in names)
  subprocess.run(['javac','-encoding','UTF-8','-cp',cls.classpath,'-d',str(folder),*map(str,sources)],check=True,capture_output=True)

 def invoke(self,scenario):
  return subprocess.run(['java','-cp',self.classpath,'dev.nbt.workbench.StartDriver',scenario],check=True,capture_output=True,text=True,timeout=15).stdout

 def test_new_trial_reaches_arm_and_gate_through_real_ssh_timeout_validation(self):
  output=self.invoke('normal');self.assertTrue(output.startswith('OK\n'),output)
  self.assertIn('One start is allowed for 60 seconds',output);self.assertIn('ACTIONS=capabilities,status,arm,gate',output)

 def test_prepared_trial_does_not_repeat_arm(self):
  output=self.invoke('prepared');self.assertTrue(output.startswith('OK\n'),output);self.assertIn('ACTIONS=capabilities,status,gate',output)

 def test_failure_or_unknown_completion_never_continues_or_retries(self):
  for scenario,actions in (('status-fail','status'),('arm-fail','status,arm'),('arm-unknown','status,arm'),('gate-fail','status,arm,gate')):
   with self.subTest(scenario=scenario):
    output=self.invoke(scenario);self.assertTrue(output.startswith('ERROR\n'),output);self.assertIn('ACTIONS=capabilities,'+actions+'\n',output)
    self.assertNotIn('One start is allowed',output)

 def test_existing_permission_is_not_reissued_and_stop_markers_block_writes(self):
  output=self.invoke('existing-arm');self.assertIn('No new arm was issued',output);self.assertIn('ACTIONS=capabilities,status\n',output)
  for scenario in ('attempt','disabled','usb','missing'):
   output=self.invoke(scenario);self.assertTrue(output.startswith('ERROR\n'),output);self.assertIn('ACTIONS=capabilities,status\n',output)

 def test_old_guard_stops_before_any_status_or_arm_command(self):
  output=self.invoke('old-guard');self.assertTrue(output.startswith('ERROR\n'),output)
  self.assertIn('needs the settings-lock update',output);self.assertIn('ACTIONS=capabilities\n',output)

if __name__=='__main__':unittest.main()
