"""Production Java installation/transfer with in-memory SSH channels, never a vehicle."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_enet_status import STUBS
from test_manager_bundle import archive, fixture

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/"app/src/main/java/dev/nbt/workbench"
SESSION=r'''
package com.jcraft.jsch;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public final class TransferSession extends Session {
 public final Map<String,byte[]> files=new HashMap<>();
 public final List<String> commands=new ArrayList<>();
 public int sftpOpens,uploads,restores,publications,creates;
 public boolean unsafeSftp,corrupt,extra,failCreate,failRestore,failUpload;
 public TransferSession()throws JSchException{super(new JSch(),"root","fixture",22);}
 @Override public boolean isConnected(){return true;}
 @Override public void disconnect(){}
 @Override public Channel openChannel(String type){
  if(type.equals("sftp")){sftpOpens++;return new ChannelSftp(){
   @Override public void connect(int timeout)throws JSchException{if(!unsafeSftp)throw new JSchException("failed to send channel request");}
   @Override public SftpATTRS lstat(String path){return FakeAttrsFactory.create(0,0,0,0040755,1);}
   @Override public void disconnect(){}
  };}
  if(!type.equals("exec"))throw new AssertionError("Unexpected channel");
  return new Exec();
 }
 final class Exec extends ChannelExec {
  String command;InputStream input=new ByteArrayInputStream(new byte[0]);OutputStream output,error;int code;
  @Override public void setCommand(String value){command=value;}
  @Override public void setInputStream(InputStream value){input=value;}
  @Override public void setOutputStream(OutputStream value){output=value;}
  @Override public void setErrStream(OutputStream value){error=value;}
  void emit(String value)throws IOException{output.write(value.getBytes(StandardCharsets.UTF_8));}
  @Override public void connect(int timeout)throws JSchException{
   commands.add(command);
   try{
    byte[] bytes=input.readAllBytes();String script=new String(bytes,StandardCharsets.US_ASCII);
    if(command.equals("uname -s; uname -n")){emit("QNX\nhu-jacinto\n");return;}
    if(script.contains("echo NBTPM-PREFLIGHT-2")){
     emit("NBTPM-PREFLIGHT-2\nNODE=hu-omap\nROOT=verified\nLAYOUT=ID5\nPENDING=0\nUNCERTAIN=0\nMANAGER=0\nANDROID_AUTO=1\nCORE=1\nPROFILE=1\nSETUP_LOCK=0\nGUARD_STATE=0\nEND-PREFLIGHT\n");return;
    }
    if(script.contains("echo PARENTS_OK")){emit("PARENTS_OK\n");return;}
    if(script.contains("Unresolved plugin operation:"))return;
    if(script.contains("NBTPM-READONLY-REMOUNT-ACK")){restores++;if(failRestore){code=1;error.write("synthetic RO failure".getBytes());}else emit("NBTPM-READONLY-REMOUNT-ACK\n");return;}
    if(script.contains("mkdir '/fs/sda0/opt/nbtpm-")){
     creates++;if(!script.contains("chmod 700"))throw new AssertionError("Nonprivate stage");
     if(failCreate){code=1;error.write("synthetic mkdir failure".getBytes());}return;
    }
    if(script.contains("PLUGIN_INSTALLED=")){
     if(uploads!=5)throw new AssertionError("Publication before all plugin uploads");
     publications++;Matcher op=Pattern.compile("OPERATION='([0-9a-f]{32})'").matcher(script);if(!op.find())throw new AssertionError();
     emit("PLUGIN_INSTALLED="+op.group(1)+"\n");return;
    }
    Matcher path=Pattern.compile("/fs/sda0/opt/nbtpm-(?:setup|plugin)-[0-9a-f]{32}/[A-Za-z0-9._-]+").matcher(command);
    if(!path.find())throw new AssertionError("Unexpected exec script");String target=path.group();
    if(!command.startsWith("on -f /net/hu-omap/ /bin/sh -c "))throw new AssertionError("Remote cat must run on hu-omap");
    if(command.contains("exec cat >")){
     if(!command.contains("set -C") || !command.contains("drwx------"))throw new AssertionError("Missing shell upload guards");
     if(failUpload){code=1;error.write("synthetic upload failure".getBytes());return;}
     if(files.putIfAbsent(target,bytes)!=null)throw new AssertionError("Existing file overwritten");uploads++;
    }else{
     byte[] payload=files.get(target);if(payload==null)throw new AssertionError("Readback without upload");payload=payload.clone();
     if(corrupt && payload.length>0)payload[0]^=1;
     output.write(payload);if(extra)output.write(42);
    }
   }catch(IOException failure){throw new JSchException("Synthetic channel failure",failure);}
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
import com.jcraft.jsch.TransferSession;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

public final class StagingTransferDriver {
 static final String OP="a".repeat(32);
 static void require(boolean value){if(!value)throw new AssertionError();}
 interface Checked{void run()throws Exception;}
 static Exception rejected(Checked action)throws Exception{try{action.run();throw new AssertionError("Expected rejection");}catch(IOException|com.jcraft.jsch.JSchException expected){return expected;}}
 static void field(Object target,String name,Object value)throws Exception{Field member=target.getClass().getDeclaredField(name);member.setAccessible(true);member.set(target,value);}
 static SshClient client(TransferSession session)throws Exception{
  Network network=new Network();ConnectivityManager cm=new ConnectivityManager();cm.networks=new Network[]{network};cm.caps.put(network,new NetworkCapabilities(3));
  cm.links.put(network,new LinkProperties(List.of(new LinkAddress("10.89.71.121",24)),List.of()));
  SshClient ssh=new SshClient();field(ssh,"session",session);field(ssh,"ethernetConnection",true);field(ssh,"ethernetManager",cm);field(ssh,"ethernetNetwork",network);return ssh;
 }
 public static void main(String[] args)throws Exception{
  TransferSession remote=new TransferSession();SshClient ssh=client(remote);File source=Path.of(args[1],"source.bin").toFile();Files.write(source.toPath(),new byte[]{1,2,3,4});
  String stage=StagingTarget.directory(OP,true,true);
  switch(args[0]){
   case "paths" -> {
    for(boolean plugin:new boolean[]{false,true})for(boolean network:new boolean[]{false,true}){
     String directory=StagingTarget.directory(OP,plugin,network);var parsed=StagingTarget.parse(directory,plugin?"libNpmManager.so":"nbtpm-inspect");require(parsed.remote()==network && parsed.plugin()==plugin);
    }
    for(String invalid:List.of(stage+"/..",stage+";reboot",stage.replace(OP,"../bad"),stage.replace("hu-omap","other-node")))rejected(()->StagingTarget.parse(invalid,"libNpmManager.so"));
    rejected(()->StagingTarget.parse(stage,"nbtpm-inspect"));rejected(()->StagingTarget.parse(stage,"../libNpmManager.so"));require(remote.commands.isEmpty());
   }
   case "plugin_stream" -> {
    for(String file:List.of("libNpmManager.so","NpmManager.manifest","NpmManager.xml","NpmManager_ALL_Texts.zip","NpmManager_ALL_Images.zip"))ssh.uploadRam(source,stage,file,100);
    require(remote.uploads==5 && remote.sftpOpens==1 && remote.files.size()==5);
   }
   case "helper_stream" -> {
    String helper=StagingTarget.directory(OP,false,true);ssh.uploadRam(source,helper,"nbtpm-inspect",100);require(remote.uploads==1 && remote.files.size()==1);
   }
   case "unsafe_sftp" -> {
    remote.unsafeSftp=true;rejected(()->ssh.uploadRam(source,stage,"libNpmManager.so",100));require(remote.commands.isEmpty() && remote.uploads==0);
   }
   case "bad_readback" -> {
    remote.corrupt=true;rejected(()->ssh.uploadRam(source,stage,"libNpmManager.so",100));require(remote.uploads==1 && remote.sftpOpens==1);
   }
   case "oversized_readback" -> {
    remote.extra=true;rejected(()->ssh.uploadRam(source,stage,"libNpmManager.so",100));require(remote.uploads==1);
   }
   case "stage_fail" -> {
    remote.failCreate=true;
    rejected(()->{try(StagingTransaction transaction=new StagingTransaction(ssh,"on -f /net/hu-omap/ /bin/sh -s")){transaction.beginPlugin(stage);}});
    require(remote.creates==1 && remote.restores==1 && remote.uploads==0);
   }
   case "upload_cleanup" -> {
    remote.failUpload=true;
    rejected(()->{try(StagingTransaction transaction=new StagingTransaction(ssh,"on -f /net/hu-omap/ /bin/sh -s")){transaction.beginPlugin(stage);ssh.uploadRam(source,stage,"libNpmManager.so",100);}});
    require(remote.restores==1 && remote.publications==0);
   }
   case "cleanup_fail" -> {
    remote.failUpload=true;remote.failRestore=true;
    Exception failure=rejected(()->{try(StagingTransaction transaction=new StagingTransaction(ssh,"on -f /net/hu-omap/ /bin/sh -s")){transaction.beginPlugin(stage);ssh.uploadRam(source,stage,"libNpmManager.so",100);}});
    require(failure.getSuppressed().length==1 && failure.getSuppressed()[0].getMessage().contains("read-only restoration"));
   }
   case "controller" -> {
    ManagerBundle.ImportedBundle bundle;
    try(InputStream input=new FileInputStream(args[2])){bundle=ManagerBundle.importZip(input,Path.of(args[1],"bundle").toFile());}
    String template=Files.readString(Path.of(args[3]));
    String result=ManagerSetup.installPlugin(ssh,bundle,OP,template,message->{});
    require(result.endsWith("/Plugins/NpmManager") && remote.uploads==5 && remote.publications==1 && remote.restores==1 && remote.sftpOpens==1);
   }
   default -> throw new AssertionError();
  }
  System.out.println("PASS");
 }
}
'''


class StagingTransferTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        jar=next((ROOT/".gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26").rglob("jsch-0.2.26.jar"))
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);directory=Path(cls.temp.name)
        cls.classpath=os.pathsep.join((str(directory),str(jar)));sources=[]
        for name,body in {**STUBS,"TransferSession":SESSION,"StagingTransferDriver":DRIVER}.items():
            path=directory/(name+".java");path.write_text(body,encoding="utf-8");sources.append(path)
        sources.append(ROOT/"tests/report-fixtures/com/jcraft/jsch/FakeAttrsFactory.java")
        sources.extend(JAVA/(name+".java") for name in ("SshClient","EthernetAccess","StagingTarget","RecoveryRamTarget","TransportRamTarget","StagingTransaction","ManagerSetup","ManagerBundle","BootstrapPreflight","StoreStartPermission","QnxReadCommands","Commands","SshHostTrust","SshTrustRepository"))
        subprocess.run(["javac","-encoding","UTF-8","-cp",cls.classpath,"-d",str(directory),*map(str,sources)],check=True,capture_output=True,text=True)
        cls.bundle=directory/"bundle.zip";cls.bundle.write_bytes(archive(fixture()))

    def invoke(self,scenario):
        with tempfile.TemporaryDirectory() as directory:
            result=subprocess.run(["java","-cp",self.classpath,"dev.nbt.workbench.StagingTransferDriver",scenario,directory,str(self.bundle),str(ROOT/"app/src/main/assets/plugin-install.sh")],check=True,capture_output=True,text=True,timeout=15)
            self.assertEqual(result.stdout.strip(),"PASS")

    def test_both_exact_staging_paths_are_shared_by_all_transports(self):self.invoke("paths")
    def test_all_five_plugin_files_transfer_without_sftp(self):self.invoke("plugin_stream")
    def test_helper_transfer_still_works(self):self.invoke("helper_stream")
    def test_unsafe_sftp_metadata_does_not_trigger_shell_overwrite(self):self.invoke("unsafe_sftp")
    def test_corrupt_readback_is_rejected(self):self.invoke("bad_readback")
    def test_readback_cannot_exceed_the_declared_file_size(self):self.invoke("oversized_readback")
    def test_readonly_restore_runs_even_when_staging_creation_fails(self):self.invoke("stage_fail")
    def test_readonly_restore_runs_when_upload_fails(self):self.invoke("upload_cleanup")
    def test_cleanup_failure_is_not_lost_behind_upload_error(self):self.invoke("cleanup_fail")
    def test_real_controller_reaches_publication_after_five_verified_uploads(self):self.invoke("controller")


if __name__=="__main__":unittest.main()
