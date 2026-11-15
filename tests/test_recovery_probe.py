"""Production SSH RAM transfer and recovery controller, with memory channels and no vehicle."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_enet_status import STUBS

ROOT=Path(__file__).resolve().parents[1];JAVA=ROOT/"app/src/main/java/dev/nbt/workbench"
SESSION=r'''
package com.jcraft.jsch;
import java.io.*;
import java.util.*;
public final class RecoverySession extends Session {
 public String mode;public int uploads,runs,cleanups;public byte[] file;public Runnable afterUpload=()->{};
 public RecoverySession(String m)throws JSchException{super(new JSch(),"root","fixture",22);mode=m;}
 @Override public boolean isConnected(){return true;}
 @Override public void disconnect(){}
 @Override public Channel openChannel(String kind){if(!kind.equals("exec"))throw new AssertionError("SFTP is forbidden");return new Exec();}
 final class Exec extends ChannelExec {
  String command;InputStream input=new ByteArrayInputStream(new byte[0]);OutputStream output,error;int code;
  @Override public void setCommand(String v){command=v;}
  @Override public void setInputStream(InputStream v){input=v;}
  @Override public void setOutputStream(OutputStream v){output=v;}
  @Override public void setErrStream(OutputStream v){error=v;}
  void emit(String s)throws IOException{output.write(s.getBytes("UTF-8"));}
  @Override public void connect(int timeout)throws JSchException{
   try{
    if(command.equals("uname -s; uname -n")){emit("QNX\nhu-jacinto\n");return;}
    if(!command.startsWith("on -f /net/hu-omap /bin/sh -c "))throw new AssertionError("Wrong node route");
    if(command.contains("NBTPM-RAM-CLAIMED-1")){emit("NBTPM-RAM-CLAIMED-1\n");return;}
    if(command.contains("exec cat >")){uploads++;file=input.readAllBytes();afterUpload.run();return;}
    if(command.contains("exec cat '")){
     byte[] data=file.clone();if(mode.equals("corrupt"))data[0]^=1;
     output.write(data);if(mode.equals("oversize"))output.write(1);return;
    }
    if(command.contains("chmod 700")){
     runs++;
     if(mode.equals("unknown-exit"))throw new JSchException("Remote completion unknown");
     if(mode.equals("bad-exit")){code=71;error.write("synthetic ELF failure".getBytes());return;}
     String[] keys={"node","diagnostic_only","persistent_writes","hmi_started","application_volume","settings_volume","device.conf","boot-trial","boot-attempt","hmi-arm","hmi-attempt","hmi-disabled","volume-uncertain","pending","boot_order_verified","recovery_verified"};
     String[] values={"hu-omap","1","0","0","ro","rw","present","absent","absent","absent","absent","absent","absent","absent","0","0"};
     if(mode.equals("bad-frame"))values[2]="1";
     if(mode.equals("writable"))values[4]="rw";
     emit("NBTPM-RECOVERY-PROBE-1\n");for(int i=0;i<keys.length;i++)emit(keys[i]+"="+values[i]+"\n");emit("END-NBTPM-RECOVERY-PROBE\n");return;
    }
    if(command.contains("NBTPM-RAM-CLEANED-1")){cleanups++;if(mode.equals("cleanup-fail")){code=1;return;}file=null;emit("NBTPM-RAM-CLEANED-1\n");return;}
    throw new AssertionError("Unexpected or mutating command");
   }catch(IOException e){throw new JSchException("fixture error",e);}
  }
  @Override public boolean isClosed(){return true;}
  @Override public int getExitStatus(){return code;}
  @Override public void disconnect(){}
 }
}
'''
DRIVER=r'''
package dev.nbt.workbench;
import android.net.*;
import com.jcraft.jsch.*;
import java.lang.reflect.*;
import java.nio.*;
import java.security.*;
public final class RecoveryDriver {
 static void set(Object o,String n,Object v)throws Exception{Field f=SshClient.class.getDeclaredField(n);f.setAccessible(true);f.set(o,v);}
 static byte[] payload(){byte[] data=new byte[512];ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);b.put(new byte[]{127,'E','L','F',1,1,1});b.putShort(16,(short)2);b.putShort(18,(short)40);b.putInt(24,0x1000);b.putInt(28,52);b.putShort(42,(short)32);b.putShort(44,(short)1);b.putInt(52,1);b.putInt(56,256);b.putInt(60,0x1000);b.putInt(68,64);b.putInt(72,64);b.putInt(76,5);return data;}
 public static void main(String[]args)throws Exception{
  String mode=args[0];RecoverySession session=new RecoverySession(mode);SshClient ssh=new SshClient();Network network=new Network();ConnectivityManager cm=new ConnectivityManager();
  cm.networks=new Network[]{network};cm.caps.put(network,new NetworkCapabilities(NetworkCapabilities.TRANSPORT_ETHERNET));cm.links.put(network,new LinkProperties(java.util.List.of(new LinkAddress("10.89.71.121",24)),java.util.List.of()));
  set(ssh,"session",session);set(ssh,"ethernetConnection",true);set(ssh,"ethernetManager",cm);set(ssh,"ethernetNetwork",network);
  if(mode.equals("cancel"))session.afterUpload=ssh::close;
  byte[] bytes=payload();StringBuilder sha=new StringBuilder();for(byte v:MessageDigest.getInstance("SHA-256").digest(bytes))sha.append(String.format("%02x",v&255));
  if(mode.equals("bad-elf"))bytes[4]=2;
  try{
   var result=RecoveryProbe.collect(ssh,new RecoveryProbeBinary.Verified(bytes,sha.toString()),"a".repeat(32),"test",ignored->{});
   System.out.println(result.summary());System.out.println(result.report());
  }catch(Exception failure){System.out.println("REJECTED "+failure.getMessage());}
  System.out.println("COUNTS "+session.uploads+" "+session.runs+" "+session.cleanups);
 }
}
'''


class RecoveryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);directory=Path(cls.temp.name)
        jar=next((ROOT/".gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26").rglob("jsch-0.2.26.jar"))
        cls.classpath=os.pathsep.join((str(directory),str(jar)));sources=[]
        for name,body in {**STUBS,"RecoverySession":SESSION,"RecoveryDriver":DRIVER}.items():
            path=directory/(name+".java");path.write_text(body,encoding="utf-8");sources.append(path)
        sources.extend(JAVA/(name+".java") for name in ("SshClient","EthernetAccess","StagingTarget","RecoveryRamTarget","TransportRamTarget","RecoveryProbeBinary","RecoveryProbe","BootstrapPreflight","QnxReadCommands","Commands","SshHostTrust","SshTrustRepository"))
        compiled=subprocess.run(["javac","-encoding","UTF-8","-cp",cls.classpath,"-d",str(directory),*map(str,sources)],capture_output=True)
        if compiled.returncode:raise AssertionError(compiled.stderr.decode("utf-8","replace"))

    def invoke(self,mode):
        return subprocess.run(["java","-cp",self.classpath,"dev.nbt.workbench.RecoveryDriver",mode],check=True,capture_output=True,text=True).stdout

    def test_verified_payload_executes_once_and_cleans_up_without_approving_recovery(self):
        text=self.invoke("normal");self.assertIn("diagnostic process completed",text);self.assertIn("COUNTS 1 1 1",text)
        self.assertIn("RAM cleanup: confirmed",text);self.assertIn("recovery_verified=0",text)

    def test_bad_readback_is_never_executed(self):
        for mode in ("corrupt","oversize"):
            text=self.invoke(mode);self.assertIn("COUNTS 1 0 1",text);self.assertIn("incomplete",text)

    def test_unknown_completion_or_changed_session_never_deletes_possible_running_binary(self):
        self.assertIn("COUNTS 1 1 0",self.invoke("unknown-exit"))
        self.assertIn("COUNTS 1 0 0",self.invoke("cancel"))

    def test_bad_exit_or_unrecognized_frame_does_not_become_success(self):
        for mode in ("bad-exit","bad-frame"):
            text=self.invoke(mode);self.assertIn("incomplete",text);self.assertIn("COUNTS 1 1 1",text)

    def test_cleanup_failure_is_visible(self):
        self.assertIn("RAM cleanup: unconfirmed",self.invoke("cleanup-fail"))

    def test_writable_application_volume_is_not_approved(self):
        self.assertIn("not confirmed read-only",self.invoke("writable"))

    def test_nonstatic_wrong_architecture_asset_stops_before_upload(self):
        text=self.invoke("bad-elf");self.assertIn("REJECTED",text);self.assertIn("COUNTS 0 0 0",text)


if __name__=="__main__":unittest.main()
