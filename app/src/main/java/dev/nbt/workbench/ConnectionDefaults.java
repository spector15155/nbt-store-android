package dev.nbt.workbench;

/** Public NBT Evo defaults used by the inspected installer. Never a password reset. */
final class ConnectionDefaults {
    static final String USER="root";
    private static final String PASSWORD="ts&SK412";
    record Credentials(String username,String password){
        @Override public String toString(){return "SSH credentials [redacted]";}
    }
    private ConnectionDefaults(){}
    static Credentials credentials(boolean custom,String username,String password){
        if(!custom)return new Credentials(USER,PASSWORD);
        if(username==null || !username.matches("[a-zA-Z0-9_-]{1,32}"))throw new IllegalArgumentException("Enter a valid SSH username in Advanced settings");
        if(password==null)throw new IllegalArgumentException("Missing custom password");
        return new Credentials(username,password);
    }
}
