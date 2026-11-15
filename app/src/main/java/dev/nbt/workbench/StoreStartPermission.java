package dev.nbt.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read-only precheck. The pinned native sender checks the actual arm again before sending. */
final class StoreStartPermission {
    private static final Pattern STATUS=Pattern.compile("trial=([01]) attempt=([01]) disabled=([01]) manifest=([01]) usb_stop=([01]) hmi_arm=([01])");
    static void requireReady(SshClient ssh,String command,long generation)throws Exception {
        ssh.requireWiredInstall();
        if(ssh.generation()!=generation)throw new IOException("SSH changed; start permission must be checked again");
        String script="set -eu\nLC_ALL=C; export LC_ALL\n"+
                "[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
                "tool=/fs/sda0/opt/nbtpm/nbtpm-boot-guard\n"+
                "[ -f \"$tool\" ] && [ ! -L \"$tool\" ] && [ -x \"$tool\" ] || exit 44\nexec \"$tool\" status\n";
        SshClient.Result result=ssh.execute(command,script.getBytes(StandardCharsets.US_ASCII),30000);
        if(ssh.generation()!=generation || !ssh.isEthernetConnection())throw new IOException("ENET SSH changed; no load request sent");
        if(result.exitCode()!=0)throw new IOException("Start blocked: guard status failed (exit "+result.exitCode()+"). No loader was uploaded or run. Use Check start permission for RAM diagnostics.\n"+result.output()+"\n"+result.stderr());
        validate(result.output());
    }
    static void validate(String text)throws IOException {
        Matcher m=STATUS.matcher(statusLine(text));m.matches();
        if(!m.group(1).equals("1") || !m.group(2).equals("1") || !m.group(3).equals("0") ||
           !m.group(4).equals("1") || !m.group(5).equals("0") || !m.group(6).equals("1"))
            throw new IOException("Start blocked: no active one-shot permission, installed manifest, or safe guard state. No load request sent.\n"+text.trim());
    }
    static String statusLine(String text)throws IOException {
        if(text==null || text.length()>512 || !STATUS.matcher(text.trim()).matches())throw new IOException("Start blocked: unrecognized guard status");
        return text.trim();
    }
}
