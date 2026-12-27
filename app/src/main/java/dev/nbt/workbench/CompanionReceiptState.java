package dev.nbt.workbench;

/** A query must never turn a sent/unknown commit back into permission to send it again. */
final class CompanionReceiptState {
    private CompanionReceiptState(){}
    // The agent checks service ownership before staging or publishing any files.
    static boolean serialConflict(String reply){
        return reply!=null && reply.matches("(?:unknown\\nInstaller error: |HU: )BT011: serialServices conflict: [A-Za-z0-9_.-]{1,32}(?: \\(owner: [A-Za-z0-9_.-]{1,128}\\))?(?: \\(1\\)|\\n)?");
    }
    static boolean storeDidNotStart(String result){
        // Older agents recorded the RAM claim validation failure as an unknown commit.
        return "unknown\nInstaller error: PM003: Unsafe path component\n".equals(result)
                || result!=null && result.startsWith("not_started\n");
    }
    static String afterQuery(String previous,String response){
        String first=response==null?"":response.split("\n",2)[0];
        if(first.equals("complete") || first.equals("already_installed"))return "COMPLETE";
        if(!canResumeTransfer(previous))return "COMMIT_SENT";
        if(first.equals("verified"))return "TRANSFERRED";
        if(first.equals("receiving"))return "RECEIVING";
        return "COMMIT_SENT";
    }
    static boolean canResumeTransfer(String phase){
        return phase.equals("TRANSFER_INTENT") || phase.equals("RECEIVING") || phase.equals("QUERY_FAILED") || phase.equals("TRANSFERRED");
    }
}
