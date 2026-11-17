"""Run the production cleanup script only after rooting every HU path in a temp tree."""
from pathlib import Path
import os, shutil, subprocess, tempfile, unittest
from test_recovery_probe import STUBS, ROOT, JAVA

DRIVER=r'''
package dev.nbt.workbench;
public class CleanupScriptDriver {
 public static void main(String[] args)throws Exception {
  try{System.out.print(ManagerSetup.deleteRemovedScript(java.util.List.of(args)));}
  catch(java.io.IOException expected){System.out.print("REFUSED");}
 }
}
'''
OLD='nbtpm-removed-'+'a'*32
class OldVersionCleanupTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
    cls.build=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.build.cleanup);folder=Path(cls.build.name)
    jar=next((ROOT/'.gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26').rglob('jsch-0.2.26.jar'))
    cls.cp=os.pathsep.join((str(folder),str(jar)));sources=[]
    for name,body in {**STUBS,'CleanupScriptDriver':DRIVER}.items():
        p=folder/(name+'.java');p.write_text(body,encoding='utf-8');sources.append(p)
    names=('SshClient','MemorySummary','EthernetAccess','StagingTarget','RecoveryRamTarget','TransportRamTarget','StagingTransaction','ManagerSetup','ManagerBundle','BootstrapPreflight','StoreStartPermission','QnxReadCommands','Commands','SshHostTrust','SshTrustRepository')
    sources.extend(JAVA/(name+'.java') for name in names)
    result=subprocess.run(['javac','-encoding','UTF-8','-cp',cls.cp,'-d',str(folder),*map(str,sources)],capture_output=True)
    if result.returncode:raise AssertionError(result.stderr.decode('utf-8','replace'))
 def script(self,*names):
    return subprocess.run(['java','-cp',self.cp,'dev.nbt.workbench.CleanupScriptDriver',*names],check=True,capture_output=True,text=True).stdout
 def fixture(self):
    temp=tempfile.TemporaryDirectory();self.addCleanup(temp.cleanup);root=Path(temp.name).resolve()
    self.assertTrue(root.is_relative_to(Path(tempfile.gettempdir()).resolve()))
    (root/'fs/sda0/opt').mkdir(parents=True);(root/'var/opt/nbtpm').mkdir(parents=True)
    for name in [OLD,'nbtpm-store-'+'b'*32,'nbtpm','hmi/ID5/data/ro/Plugins/NpmManager','hmi/ID5/data/ro/Plugins/NbtAad']:
        p=root/'fs/sda0/opt'/name;p.mkdir(parents=True,exist_ok=True);(p/'keep').write_text(name)
    shell=shutil.which('sh');shell_root=str(root)
    if os.name=='nt':
        shell=r'C:\Program Files\Git\usr\bin\sh.exe'
        shell_root=subprocess.run([r'C:\Program Files\Git\usr\bin\cygpath.exe','-u',str(root)],check=True,capture_output=True,text=True).stdout.strip()
    self.assertTrue(shell_root.startswith('/'));self.assertNotEqual(shell_root,'/')
    return root,shell,shell_root
 def run_cleanup(self,fail_delete=False,fail_ro=False,pending=False):
    root,shell,shell_root=self.fixture()
    if pending:(root/'var/opt/nbtpm/volume-uncertain').write_text('stop')
    # Replace /fs first and /var once; no HU literals may remain in the script.
    body=self.script(OLD).replace('/fs',shell_root+'/fs').replace('/var',shell_root+'/var')
    prefix='''uname(){ if [ "$1" = -s ]; then echo QNX; else echo hu-omap; fi; }
pidin(){ echo "$$ 0"; }
mount(){ echo "$*" >> 'MOUNTLOG'; case "$*" in *ro*) [ FAILRO = 0 ];; *) return 0;; esac; }
rm(){ [ FAILDELETE = 0 ] || return 1; command rm "$@"; }
'''.replace('MOUNTLOG',shell_root+'/mount.log').replace('FAILRO','1' if fail_ro else '0').replace('FAILDELETE','1' if fail_delete else '0')
    result=subprocess.run([shell,'-c',prefix+body],check=False,capture_output=True,text=True,timeout=15)
    return root,result
 def test_deletes_only_the_confirmed_legacy_copy(self):
    root,result=self.run_cleanup();self.assertEqual(result.returncode,0,result.stderr);self.assertEqual(result.stdout.strip(),'DELETED=1')
    self.assertFalse((root/'fs/sda0/opt'/OLD).exists())
    for name in ['nbtpm-store-'+'b'*32,'nbtpm','hmi/ID5/data/ro/Plugins/NpmManager','hmi/ID5/data/ro/Plugins/NbtAad']:
        self.assertTrue((root/'fs/sda0/opt'/name/'keep').is_file())
 def test_failed_delete_still_requests_readonly(self):
    root,result=self.run_cleanup(fail_delete=True);self.assertNotEqual(result.returncode,0);self.assertNotIn('DELETED=',result.stdout)
    self.assertIn('remount ro',(root/'mount.log').read_text());self.assertTrue((root/'fs/sda0/opt'/OLD/'keep').is_file())
 def test_failed_readonly_remount_is_not_reported_as_success(self):
    root,result=self.run_cleanup(fail_ro=True);self.assertNotEqual(result.returncode,0);self.assertNotIn('DELETED=',result.stdout)
    self.assertIn('read-only remount unconfirmed',result.stderr);self.assertIn('remount,ro',(root/'mount.log').read_text())
 def test_pending_operation_blocks_cleanup_before_remount(self):
    root,result=self.run_cleanup(pending=True);self.assertNotEqual(result.returncode,0);self.assertFalse((root/'mount.log').exists());self.assertTrue((root/'fs/sda0/opt'/OLD/'keep').is_file())
 def test_paths_new_backups_duplicates_and_arbitrary_names_are_refused(self):
    for names in [(),(OLD,OLD),('../escape',),('nbtpm-store-'+'a'*32,),('NpmManager',),('nbtpm-removed-'+'a'*31,),('nbtpm-removed-'+'g'*32,)]:
        with self.subTest(names=names):self.assertEqual(self.script(*names),'REFUSED')

if __name__=='__main__':unittest.main()
