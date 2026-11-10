package dev.nbt.workbench;

public final class Commands {
    private Commands() {}
    public static final String INVENTORY = "uname -a; ls /net/hu-omap/fs/sda0/opt/hmi/ID5/data/ro/Plugins; ls /fs/sda0/opt/hmi/ID5/data/ro/Plugins";
    public static final String LOGS = "tail -n 100 /var/opt/nbtpm/manager.log; tail -n 100 /net/hu-omap/var/opt/nbtpm/manager.log";
    public static final String STATUS = "cat /var/opt/nbtpm/status; cat /net/hu-omap/var/opt/nbtpm/status";
    public static String host(String s) {
        if (!s.matches("[0-9]{1,3}([.][0-9]{1,3}){3}")) throw new IllegalArgumentException("Enter an IPv4 address");
        for (String part : s.split("[.]")) if (Integer.parseInt(part) > 255) throw new IllegalArgumentException("Invalid IPv4 address");
        return s;
    }
    public static String pin(String s) {
        if (!s.matches("SHA256:[A-Za-z0-9+/]{43}")) throw new IllegalArgumentException("Enter a verified SHA256 SSH host fingerprint");
        return s;
    }
}
