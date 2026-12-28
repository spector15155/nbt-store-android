"""Host regression for the Android Store and plugin receipt namespaces."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'app/src/main/java/dev/nbt/workbench'
PREFS = """
package android.content;
import java.util.*;
public class SharedPreferences {
    final Map<String,Object> data=new HashMap<>();
    public Map<String,?> getAll(){return new HashMap<>(data);}
    public String getString(String k,String d){return (String)data.getOrDefault(k,d);}
    public int getInt(String k,int d){return (int)data.getOrDefault(k,d);}
    public Editor edit(){return new Editor();}
    public class Editor {
        final Map<String,Object> updates=new HashMap<>();
        public Editor putString(String k,String v){updates.put(k,v);return this;}
        public Editor putInt(String k,int v){updates.put(k,v);return this;}
        public Editor remove(String k){updates.put(k,null);return this;}
        public void apply(){updates.forEach((k,v)->{if(v==null)data.remove(k);else data.put(k,v);});}
        public boolean commit(){apply();return true;}
    }
}
"""
DRIVER = """
package dev.nbt.workbench;
import android.content.SharedPreferences;
class CompanionClient {
    record Offer(String operation,String digest,int size,String kind,String app,String version){}
}
public class ReceiptTest {
    static PendingReceipt item(String op,String kind,String app,String phase,String lease){
        return new PendingReceipt(new CompanionClient.Offer(op,"d".repeat(64),100,kind,app,"1.0"),phase,"","","",lease);
    }
    public static void main(String[] args){
        SharedPreferences p=new SharedPreferences();
        String car="a".repeat(32),other="b".repeat(32);
        p.edit().putString("receipt_kind","nbtpkg").putString("receipt_operation","legacy")
            .putString("receipt_session",car).putString("receipt_app","aa-tile")
            .putString("receipt_phase","COMMIT_SENT").apply();
        PendingReceipt.migrate(p);
        PendingReceipt.migrate(p);
        assert PendingReceipt.read(p)==null;
        PendingReceipt old=PendingReceipt.plugin(p,car,"aa-tile");
        assert old.offer.operation().equals("legacy") && old.phase.equals("COMMIT_SENT");
        assert PendingReceipt.plugin(p,other,"aa-tile")==null;
        PendingReceipt store=item("s","store","NpmManager","COMMIT_SENT",car);
        assert store.save(p);
        PendingReceipt.migrate(p);
        assert PendingReceipt.read(p).matchesStoreCommit(car,"s");
        assert !PendingReceipt.read(p).matchesStoreCommit(other,"s");
        assert !PendingReceipt.read(p).matchesStoreCommit(car,"other");
        assert PendingReceipt.plugin(p,car,"NbtAad")==null;
        PendingReceipt plugin=item("p","nbtpkg","NbtAad","TRANSFERRED",car);
        assert plugin.save(p);
        assert PendingReceipt.sameState(plugin,PendingReceipt.plugin(p,car,"NbtAad"));
        assert PendingReceipt.sameState(old,PendingReceipt.plugin(p,car,"aa-tile"));
        assert PendingReceipt.sameState(store,PendingReceipt.read(p));
        assert PendingReceipt.hasPendingPlugin(p);
        assert plugin.withQuery("complete","now").save(p);
        assert PendingReceipt.hasPendingPlugin(p);
        assert old.withQuery("unknown","now").save(p);
        assert PendingReceipt.plugin(p,car,"aa-tile").phase.equals("COMMIT_SENT");
        assert old.withQuery("complete","now").save(p);
        assert !PendingReceipt.hasPendingPlugin(p);
        assert PendingReceipt.sameState(store,PendingReceipt.read(p));
    }
}
"""


class ReceiptTests(unittest.TestCase):
    def test_isolated_receipts_and_migration(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp)
            (src/'SharedPreferences.java').write_text(PREFS)
            (src/'ReceiptTest.java').write_text(DRIVER)
            subprocess.run(['javac','--release','17','-d',tmp,src/'SharedPreferences.java',
                            src/'ReceiptTest.java',JAVA/'PendingReceipt.java',JAVA/'CompanionReceiptState.java'],check=True)
            subprocess.run(['java','-ea','-cp',tmp,'dev.nbt.workbench.ReceiptTest'],check=True)

    def test_local_and_catalog_share_plugin_only_gate(self):
        source = (JAVA/'CompanionActivity.java').read_text(encoding='utf-8')
        install = source.split('private void installPackage(',1)[1].split('private void useBundledStore(',1)[0]
        self.assertIn('PendingReceipt.plugin(',install)
        for forbidden in ('StoreOperationJournal','PendingReceipt.read(', 'pendingInstall()', 'NativeRelease.current()'):
            self.assertNotIn(forbidden,install)


if __name__ == '__main__':
    unittest.main()
