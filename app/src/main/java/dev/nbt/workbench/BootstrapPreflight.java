package dev.nbt.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Read-only preparation shared by initial installers; never grants installation approval. */
final class BootstrapPreflight {
    static final String NODE_PROBE = "uname -s; uname -n";
    static String omapCommand(String probe) throws IOException {
        String[] lines=probe.trim().split("\\r?\\n");
        if(lines.length!=2 || !lines[0].equals("QNX")) throw new IOException("Expected a QNX head unit");
        if(lines[1].matches("hu-omap(?:\\.[A-Za-z0-9.-]+)?")) return "/bin/sh -s";
        if(lines[1].matches("hu-jacinto(?:\\.[A-Za-z0-9.-]+)?")) return "on -f /net/hu-omap/ /bin/sh -s";
        throw new IOException("Unknown SSH node; expected hu-omap or hu-jacinto");
    }
    // Shared with RAM staging: no dependency on an optional id executable.
    static final String ROOT_CHECK = """
        credentials=$(pidin -p "$$" -F '%a %W') || exit 42
        verified=0
        while read -r p u extra; do
            [ "$p" = "$$" ] || continue
            [ "$u" = 0 ] && [ -z "$extra" ] || exit 43
            verified=1
        done <<CREDENTIALS
        $credentials
        CREDENTIALS
        [ "$verified" = 1 ] || exit 44
        """;
    static final String SCRIPT = """
        set -eu
        LC_ALL=C
        export LC_ALL
        [ "$(uname -s)" = QNX ] || exit 40
        case "$(uname -n)" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac
        """ + ROOT_CHECK + """
        for path in /fs /fs/sda0 /fs/sda0/opt /fs/sda0/opt/hmi /fs/sda0/opt/hmi/ID5 /fs/sda0/opt/hmi/ID5/bin /fs/sda0/opt/hmi/ID5/lib /fs/sda0/opt/hmi/ID5/data /fs/sda0/opt/hmi/ID5/data/ro /fs/sda0/opt/hmi/ID5/data/ro/Plugins; do
            [ -d "$path" ] && [ ! -L "$path" ] || exit 45
        done
        for path in /fs/sda0/opt/hmi/ID5/bin/HmiMain3D /fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so /fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so; do
            [ -f "$path" ] && [ ! -L "$path" ] && [ -s "$path" ] || exit 46
        done
        echo NBTPM-PREFLIGHT-2
        echo NODE=hu-omap
        echo ROOT=verified
        echo LAYOUT=ID5
        if [ -e /fs/sda0/opt/nbtpm/pending ] || [ -L /fs/sda0/opt/nbtpm/pending ]; then echo PENDING=1; else echo PENDING=0; fi
        if [ -e /var/opt/nbtpm/volume-uncertain ] || [ -L /var/opt/nbtpm/volume-uncertain ]; then echo UNCERTAIN=1; else echo UNCERTAIN=0; fi
        if [ -e /fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager ] || [ -L /fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager ]; then echo MANAGER=1; else echo MANAGER=0; fi
        if [ -e /fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad/NbtAad.manifest ]; then echo ANDROID_AUTO=1; else echo ANDROID_AUTO=0; fi
        if [ -e /fs/sda0/opt/nbtpm ] || [ -L /fs/sda0/opt/nbtpm ]; then echo CORE=1; else echo CORE=0; fi
        if [ -e /var/opt/nbtpm/device.conf ] || [ -L /var/opt/nbtpm/device.conf ]; then echo PROFILE=1; else echo PROFILE=0; fi
        if [ -e /var/opt/nbtpm-bootstrap.lock ] || [ -L /var/opt/nbtpm-bootstrap.lock ]; then echo SETUP_LOCK=1; else echo SETUP_LOCK=0; fi
        guard=0
        for f in hmi-disabled hmi-attempt hmi-arm boot-trial boot-attempt; do
            if [ -e "/var/opt/nbtpm/$f" ] || [ -L "/var/opt/nbtpm/$f" ]; then guard=1; fi
        done
        echo GUARD_STATE=$guard
        echo END-PREFLIGHT
        """;
    static byte[] scriptBytes() { return SCRIPT.getBytes(StandardCharsets.US_ASCII); }
    record Report(boolean pending,boolean uncertain,boolean manager,boolean androidAuto,boolean core,boolean profile,boolean setupLock,boolean guardState) {
        boolean blocked() { return pending||uncertain||manager||core||profile||setupLock||guardState; }
        String summary() {
            return "Initial setup precheck\nNode: hu-omap\nRoot access: verified\nNBT Evo layout: found\nManager manifest: "+(manager?"present":"absent")+
                "\nAndroid Auto manifest: "+(androidAuto?"present":"absent")+
                "\nPending transaction: "+pending+"\nUncertain volume: "+uncertain+"\nManager core present: "+core+"\nDevice profile present: "+profile+"\nSetup lock: "+setupLock+"\nExisting guard state: "+guardState+
                "\n\n"+(blocked()?"Initial installation blocked: existing manager, profile, lock or recovery state requires inspection. No overwrite or automatic retry.":"Read-only state checks passed. SFTP transfer availability and installation-parent permissions have not been checked; installation can still be blocked. Native HMI startup remains restricted by its compiled firmware gate.")+
                "\nNo files, mounts, processes or startup settings were changed.";
        }
    }
    static Report parse(String text) throws IOException {
        String[] lines=text.trim().split("\\r?\\n");
        if(lines.length!=13 || !lines[0].equals("NBTPM-PREFLIGHT-2") || !lines[12].equals("END-PREFLIGHT"))
            throw new IOException("Incomplete or unexpected initial setup response");
        Map<String,String> fields=new LinkedHashMap<>();
        for(int i=1;i<12;i++) {
            String[] pair=lines[i].split("=",-1);
            if(pair.length!=2 || fields.put(pair[0],pair[1])!=null) throw new IOException("Malformed setup response");
        }
        if(!"hu-omap".equals(fields.get("NODE")) || !"verified".equals(fields.get("ROOT")) || !"ID5".equals(fields.get("LAYOUT")))
            throw new IOException("Setup prerequisites not verified");
        // Exact schema: unknown fields are never silently accepted.
        if(fields.size()!=11 || !fields.containsKey("PENDING") || !fields.containsKey("UNCERTAIN") || !fields.containsKey("MANAGER") || !fields.containsKey("ANDROID_AUTO") || !fields.containsKey("CORE") || !fields.containsKey("PROFILE") || !fields.containsKey("SETUP_LOCK") || !fields.containsKey("GUARD_STATE"))
            throw new IOException("Unexpected setup fields");
        return new Report(bit(fields,"PENDING"),bit(fields,"UNCERTAIN"),bit(fields,"MANAGER"),bit(fields,"ANDROID_AUTO"),bit(fields,"CORE"),bit(fields,"PROFILE"),bit(fields,"SETUP_LOCK"),bit(fields,"GUARD_STATE"));
    }
    private static boolean bit(Map<String,String> fields,String key) throws IOException {
        String value=fields.get(key);
        if(!"0".equals(value) && !"1".equals(value)) throw new IOException("Invalid setup state: "+key);
        return "1".equals(value);
    }
}
