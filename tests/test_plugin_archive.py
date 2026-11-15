"""Bounded production plugin export against synthetic SSH, never a HU."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/dev/nbt/workbench'
DRIVER=r'''
package dev.nbt.workbench;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
final class SshClient {
 record Result(int exitCode,String output,String stderr){}
 String mode;long generation;int reads;Map<String,byte[]> files=new LinkedHashMap<>();Map<String,Integer> metadata=new HashMap<>();
 SshClient(String mode){
  this.mode=mode;String[] r=QnxReadCommands.PLUGIN_ROOTS;
  files.put(r[0]+"/Alpha/Alpha.manifest","<plugin>original</plugin>".getBytes(StandardCharsets.UTF_8));
  files.put(r[0]+"/Alpha/libAlpha.so",new byte[]{0,1,2,(byte)255});
  files.put(r[0]+"/Alpha/resources/space ' $(touch PWN).txt","unchanged".getBytes(StandardCharsets.UTF_8));
  files.put(r[0]+"/Alpha/.hidden",new byte[0]);
  files.put(r[1]+"/Stock/Stock.xml","<stock/>".getBytes(StandardCharsets.UTF_8));
  files.put(r[2]+"/User/User.manifest","<user/>".getBytes(StandardCharsets.UTF_8));
 }
 long generation(){return generation;}
 boolean isEthernetConnection(){return !mode.equals("no-enet");}
 boolean remote(){return mode.equals("remote");}
 Set<String> directories(){
  Set<String> out=new LinkedHashSet<>();
  for(String file:files.keySet())for(int p=file.lastIndexOf('/');p>0;p=file.lastIndexOf('/',p-1)){
   String d=file.substring(0,p);if(Arrays.stream(QnxReadCommands.PLUGIN_ROOTS).anyMatch(r->d.equals(r)||d.startsWith(r+"/")))out.add(d);
  }return out;
 }
 Result execute(String command,byte[] input,int timeout){
  if(input!=null || timeout<1 || timeout>15000)throw new AssertionError("Input/timeout");
  if(command.equals(BootstrapPreflight.NODE_PROBE))return new Result(0,"QNX\n"+(mode.equals("wrong-node")?"other":remote()?"hu-jacinto":"hu-omap"),"");
  if(QnxReadCommands.allowed(command,true))throw new AssertionError("Unbounded/loggable plugin read");
  Set<String> dirs=directories();
  for(String d:dirs)if(command.equals(QnxReadCommands.pluginCommand(remote(),QnxReadCommands.PluginOp.LIST,d))){
   if(mode.equals("directory-failure") && d.equals(QnxReadCommands.PLUGIN_ROOTS[1]))return new Result(72,"","");
   Map<String,Character> children=new TreeMap<>();
   for(String path:files.keySet())if(path.startsWith(d+"/")){
    String relative=path.substring(d.length()+1);int slash=relative.indexOf('/');children.put(slash<0?relative:relative.substring(0,slash),slash<0?'F':'D');
   }
   if(mode.equals("symlink") && d.equals(QnxReadCommands.PLUGIN_ROOTS[0]))children.put("outside",'L');
   if(mode.equals("special") && d.equals(QnxReadCommands.PLUGIN_ROOTS[0]))children.put("fifo",'O');
   StringBuilder text=new StringBuilder("NBTPM-PLUGIN-DIR-1\n");
   for(var e:children.entrySet())text.append(e.getValue()).append('|').append(e.getKey()).append('\n');
   if(mode.equals("listing-limit"))text.append("X|entry_limit\n");
   text.append("END-NBTPM-PLUGIN-DIR\n");return new Result(0,text.toString(),"");
  }
  for(String r:QnxReadCommands.PLUGIN_ROOTS)if(command.equals(QnxReadCommands.pluginCommand(remote(),QnxReadCommands.PluginOp.LIST,r)))return new Result(71,"status=absent\n","");
  for(var e:files.entrySet())if(command.equals(QnxReadCommands.pluginCommand(remote(),QnxReadCommands.PluginOp.METADATA,e.getKey()))){
   String path=e.getKey();int n=metadata.merge(path,1,Integer::sum);boolean selected=path.endsWith("libAlpha.so");
   int uid=selected && mode.equals("owner")?1:0;
   String permissions=selected && mode.equals("world-write")?"-rwxrwxrwx":"-rw-r--r--";
   long size=selected && mode.equals("large")?PluginArchive.MAX_FILE+1:e.getValue().length;
   if(selected && n>1 && mode.equals("late-cancel"))generation++;
   return new Result(0,"NBTPM-FILE-1\n"+permissions+" 1 "+uid+" 0 "+size+" Nov 15 "+(selected && n>1 && mode.equals("changed")?"12:01":"12:00")+" "+path+"\nEND-NBTPM-FILE\n","");
  }
  throw new AssertionError("Unknown command");
 }
 Result streamRead(String command,OutputStream output,long limit,int timeout)throws Exception{
  if(!QnxReadCommands.allowed(command,true) || timeout<1 || timeout>90000)throw new AssertionError("Read policy");
  for(var e:files.entrySet())if(command.equals(QnxReadCommands.pluginCommand(remote(),QnxReadCommands.PluginOp.FILE,e.getKey()))){
   reads++;byte[] bytes=e.getValue();if(limit!=Math.max(1,bytes.length))throw new AssertionError("Wrong limit");
   if(mode.equals("cancel"))generation++;
   if(e.getKey().endsWith("libAlpha.so")){
    output.write(bytes,0,mode.equals("short")?bytes.length-1:bytes.length);
    if(mode.equals("oversize"))output.write(42);
    return new Result(mode.equals("read-exit")?72:0,"","");
   }
   output.write(bytes);return new Result(0,"","");
  }throw new AssertionError("Read outside inventory");
 }
}
public final class PluginArchiveDriver {
 public static void main(String[] args)throws Exception{
  if(args[0].equals("script")){System.out.print(QnxReadCommands.pluginScript(QnxReadCommands.PluginOp.valueOf(args[1]),args[2]));return;}
  if(args[0].equals("policy")){
   String path=args[1];try{
    String read=QnxReadCommands.pluginCommand(false,QnxReadCommands.PluginOp.FILE,path);
    if(!QnxReadCommands.allowed(read,true) || QnxReadCommands.allowed(read+"; echo bad",true))throw new AssertionError("Read allowlist");
    System.out.print("ACCEPTED");
   }catch(IllegalArgumentException e){System.out.print("REFUSED");}return;
  }
  if(args[0].equals("inventory")){try{PluginArchive.children(args[1]);System.out.print("ACCEPTED");}catch(IOException e){System.out.print("REFUSED");}return;}
  SshClient ssh=new SshClient(args[0]);
  try(OutputStream file=new FileOutputStream(args[1])){
   OutputStream target=args[0].equals("full")?new OutputStream(){public void write(int b)throws IOException{throw new IOException("disk full");}}:file;
   try{System.out.println("OK\n"+PluginArchive.write(ssh,0,target,"test",s->{}));target.write(new byte[0]);}
   catch(Exception e){System.out.println("ERROR\n"+e.getMessage());}
  }System.out.println("READS="+ssh.reads);
 }
}
'''

class PluginArchiveTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);cls.folder=Path(cls.temp.name)
  source=cls.folder/'PluginArchiveDriver.java';source.write_text(DRIVER,encoding='utf-8')
  names=('PluginArchive','QnxReadCommands','ShellReportReader','HuDiagnosticReport','BootstrapPreflight')
  subprocess.run(['javac','-encoding','UTF-8','-d',str(cls.folder),str(source),*[str(JAVA/(n+'.java')) for n in names]],check=True,capture_output=True)

 def java(self,*args):
  return subprocess.run(['java','-cp',str(self.folder),'dev.nbt.workbench.PluginArchiveDriver',*map(str,args)],check=True,capture_output=True,text=True).stdout

 def collect(self,mode):
  path=self.folder/(mode+'.zip');return path,self.java(mode,path)

 def test_all_four_roots_original_bytes_hashes_structure_and_empty_files(self):
  for mode in ('normal','remote'):
   path,output=self.collect(mode);self.assertTrue(output.startswith('OK\n'),output)
   with zipfile.ZipFile(path) as z:
    self.assertEqual(z.namelist()[-1],'review.json');review=json.loads(z.read('review.json'))
    self.assertTrue(review['all_files_captured']);self.assertTrue(review['archive_complete'])
    self.assertFalse(review['hu_writes_requested']);self.assertFalse(review['restore_supported'])
    self.assertEqual(review['copied_files'],6);self.assertEqual(len(review['roots']),4)
    captured=[r for r in review['records'] if r['status']=='captured']
    for r in captured:
     data=z.read(r['entry']);self.assertEqual(len(data),r['size']);self.assertEqual(hashlib.sha256(data).hexdigest(),r['sha256'])
     self.assertEqual(r['entry'],'files'+r['path']);self.assertNotIn('../',r['entry'])
    self.assertTrue(any(r['size']==0 for r in captured))
    self.assertTrue(any("space ' $(touch PWN).txt" in r['path'] for r in captured))

 def test_symlinks_special_files_inventory_limits_and_untrusted_files_are_explicit_gaps(self):
  for mode,status in (('symlink','not_followed'),('special','not_followed'),('listing-limit','entry_limit'),('owner','metadata_refused'),('world-write','metadata_refused'),('large','metadata_refused'),('directory-failure','unavailable')):
   with self.subTest(mode=mode):
    path,output=self.collect(mode);self.assertTrue(output.startswith('OK\n'),output)
    with zipfile.ZipFile(path) as z:
     review=json.loads(z.read('review.json'));self.assertFalse(review['all_files_captured']);self.assertGreater(review['skipped_items'],0)
     self.assertTrue(any(r['status']==status and 'entry' not in r for r in review['records']))

 def test_changed_short_failed_or_cancelled_reads_never_write_completion(self):
  for mode in ('changed','short','oversize','read-exit','cancel','late-cancel','full','no-enet','wrong-node'):
   with self.subTest(mode=mode):
    path,output=self.collect(mode);self.assertTrue(output.startswith('ERROR\n'),output)
    if zipfile.is_zipfile(path):
     with zipfile.ZipFile(path) as z:self.assertNotIn('review.json',z.namelist())

 def test_path_scope_quotes_and_read_commands_cannot_be_extended(self):
  root='/fs/sda0/opt/hmi/ID5/data/ro/Plugins'
  self.assertEqual(self.java('policy',root+"/App/space ' $(touch PWN).txt"),'ACCEPTED')
  for path in ('/etc/passwd',root+'Elsewhere/file',root+'/../private',root+'/App//file',root+'/App/a\nF|x',root+'/App/bad|name',root+'/App/x\\y',root+'/App/'+('x'*129)):
   self.assertEqual(self.java('policy',path),'REFUSED',path)

 def test_malformed_duplicate_and_traversal_inventory_is_rejected(self):
  for body in ('F|../escape','F|App/file','F|one\nF|one','F|one\nD|one','X|unknown','Z|one'):
   self.assertEqual(self.java('inventory','NBTPM-PLUGIN-DIR-1\n'+body+'\nEND-NBTPM-PLUGIN-DIR\n'),'REFUSED',body)

 def test_real_shell_scripts_read_hidden_and_quoted_names_without_executing_them(self):
  shell=r'C:\Program Files\Git\usr\bin\sh.exe' if os.name=='nt' else '/bin/sh'
  with tempfile.TemporaryDirectory() as folder:
   root=Path(folder)
   posix=subprocess.run([r'C:\Program Files\Git\usr\bin\cygpath.exe','-u',folder],check=True,capture_output=True,text=True).stdout.strip() if os.name=='nt' else folder
   testbin=root/'test-bin';testbin.mkdir()
   (testbin/'uname').write_text('#!/bin/sh\ncase "$1" in -s) echo QNX;; -n) echo hu-omap;; *) exit 1;; esac\n',newline='\n')
   (testbin/'uname').chmod(0o755)
   logical='/fs/sda0/opt/hmi/ID5/data/ro/Plugins/App'
   directory=root/logical.lstrip('/');directory.mkdir(parents=True)
   name="space ' $(touch PWN).bin";payload=b'original\0\xffbinary'
   (directory/name).write_bytes(payload);(directory/'.hidden').write_bytes(b'')
   (directory/'nested').mkdir()
   def run(op,path):
    script=self.java('script',op,path).replace('/fs',posix+'/fs')
    script=script.replace('PATH=/proc/boot:/bin:/usr/bin:/sbin:/usr/sbin; export PATH;',"PATH='"+posix+"/test-bin':/usr/bin:/bin; export PATH;")
    script='printf() { echo printf-unavailable >&2; return 126; }\n'+script
    source=root/'read.sh';source.write_text(script,newline='\n')
    return subprocess.run([shell,posix+'/read.sh'],cwd=root,capture_output=True,timeout=10)
   listed=run('LIST',logical);self.assertEqual(listed.returncode,0,listed.stderr)
   self.assertIn(('F|'+name+'\n').encode(),listed.stdout.replace(b'\r\n',b'\n'));self.assertIn(b'F|.hidden',listed.stdout)
   self.assertIn(b'D|nested',listed.stdout)
   read=run('FILE',logical+'/'+name);self.assertEqual(read.returncode,0,read.stderr);self.assertEqual(read.stdout,payload)
   meta=run('METADATA',logical+'/'+name);self.assertEqual(meta.returncode,0,meta.stderr);self.assertIn(b'NBTPM-FILE-1',meta.stdout)
   self.assertFalse((root/'PWN').exists());self.assertEqual((directory/name).read_bytes(),payload)
   if os.name!='nt':
    (directory/'bad|name').write_bytes(b'keep')
    listed=run('LIST',logical);self.assertIn(b'X|unsupported_name',listed.stdout);self.assertNotIn(b'bad|name',listed.stdout)


if __name__=='__main__':unittest.main()
