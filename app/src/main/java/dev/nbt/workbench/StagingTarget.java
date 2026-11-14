package dev.nbt.workbench;

import java.io.IOException;
import java.util.Set;

/** One path/filename policy shared by the installer, SFTP and shell transports. */
record StagingTarget(String directory,String leaf,boolean remote,boolean plugin) {
    private static final Set<String> HELPERS=Set.of("bootstrap.npm","nbtpm-inspect","nbtpm","nbtpm-boot-guard");
    private static final Set<String> PLUGIN=Set.of("libNpmManager.so","NpmManager.manifest","NpmManager.xml","NpmManager_ALL_Texts.zip","NpmManager_ALL_Images.zip");
    static StagingTarget parse(String directory,String leaf)throws IOException{
        if(directory==null || !directory.matches("(?:/net/hu-omap)?/fs/sda0/opt/nbtpm-(?:setup|plugin)-[0-9a-f]{32}"))throw new IOException("Invalid staging directory");
        boolean plugin=directory.contains("/nbtpm-plugin-");
        if(!(plugin?PLUGIN:HELPERS).contains(leaf==null?"":leaf))throw new IOException("Invalid file for this staging directory");
        return new StagingTarget(directory,leaf,directory.startsWith("/net/hu-omap/"),plugin);
    }
    static String directory(String operation,boolean plugin,boolean remote)throws IOException{
        if(operation==null || !operation.matches("[0-9a-f]{32}"))throw new IOException("Invalid setup operation");
        return (remote?"/net/hu-omap":"")+"/fs/sda0/opt/nbtpm-"+(plugin?"plugin-":"setup-")+operation;
    }
    String localDirectory(){return remote?directory.substring("/net/hu-omap".length()):directory;}
    String file(){return directory+"/"+leaf;}
    String shellCommand(boolean write){
        String dir=localDirectory(),path=dir+"/"+leaf;
        String script="set -eu\numask 077\nLC_ALL=C; export LC_ALL\n[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            "for p in /fs /fs/sda0 /fs/sda0/opt '"+dir+"'; do [ -d \"$p\" ] && [ ! -L \"$p\" ] || exit 71; done\n"+
            "metadata=$(ls -ldn '"+dir+"') || exit 72\nset -- $metadata\n[ \"$1\" = drwx------ ] && [ \"$3\" = 0 ] || exit 73\n";
        if(write)script+="[ ! -e '"+path+"' ] && [ ! -L '"+path+"' ] || exit 74\nset -C\nexec cat > '"+path+"'\n";
        else script+="[ -f '"+path+"' ] && [ ! -L '"+path+"' ] || exit 75\nexec cat '"+path+"'\n";
        return (remote?"on -f /net/hu-omap/ /bin/sh -c ":"/bin/sh -c ")+quote(script);
    }
    private static String quote(String value){return "'"+value.replace("'","'\\''")+"'";}
}
