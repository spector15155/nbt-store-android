package dev.nbt.workbench;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only the visible status is shortened. SessionLog keeps the original response. */
final class StatusText {
    private static final Pattern CODE=Pattern.compile("\\b(?:PM|BT)\\d{3}\\b");

    private StatusText(){}

    static String progress(String label){
        if(label==null || label.isBlank())return "Working…";
        return switch(label){
            case "Identify vehicle","Connecting over ENET","Connecting to vehicle","Connect to HU" -> "Connecting to the car…";
            case "Find SSH" -> "Waiting for SSH…";
            case "Enable SSH","Starting stock SSH over Bluetooth" -> "Starting SSH…";
            case "Install / update store","Installing store over Bluetooth" -> "Installing NBT Store…";
            case "Install Bluetooth agent" -> "Setting up Bluetooth…";
            case "Verifying bundled store kit","Checking selected ZIP" -> "Preparing NBT Store…";
            case "Start installed store once" -> "Starting NBT Store…";
            case "Reading HU details over Bluetooth","Reading HU details" -> "Reading versions and autostart…";
            default -> label+"…";
        };
    }

    private static String agentError(String text){
        if(text.contains("another phone") || text.contains("different phone"))return "Agent paired with a different phone. Check enrollment over ENET. (BT011)";
        if(text.contains("has not stopped") || text.contains("cannot stop"))return "Agent is still running. Retry Stop before removal. (BT011)";
        if(text.contains("firmware"))return "Check the HU firmware and agent enrollment. (BT011)";
        if(text.contains("launch") || text.contains("start installed"))return "Agent could not start. Check the log in Tools. (BT011)";
        if(text.contains("running") || text.contains("lease"))return "Agent is busy. Wait and refresh its status. (BT011)";
        return "Agent action failed. Open Tools for details. (BT011)";
    }

    private static String storeInstallError(String detail){
        if(detail.contains("insufficient free space"))return "Not enough space on the HU for Store and its backup. (PM029)";
        if(detail.contains("mapping remained") || detail.contains("store is loaded"))
            return "Could not confirm Store stopped. Open the iDrive home screen and retry. (PM029)";
        if(detail.contains("hmi changed"))return "iDrive restarted during installation. Reconnect and retry. (PM029)";
        if(detail.contains("journal") || detail.contains("unresolved installation") || detail.contains("pending transaction"))
            return "Previous Store installation is unconfirmed. Refresh Manage HU. (PM029)";
        return "Store installation stopped. See the installation log in Tools. (PM029)";
    }

    static String summary(String message,boolean failure){
        String text=message.strip();
        String lower=text.toLowerCase(Locale.ROOT);
        if(lower.contains("store is absent. bluetooth removal unconfirmed"))
            return "Store is absent. Reconnect ENET and tap Remove again to finish removing Bluetooth.";
        if(lower.contains("could not confirm that the store is unloaded") || lower.contains("remains mapped")
                || lower.contains("live unload is unconfirmed") || lower.contains("live unload stopped"))
            return "Store unload unconfirmed. Restart the HU normally, leave Store closed and retry Remove.";
        if(lower.contains("unexpected files in the store folder") || lower.contains("unexpected file in the agent directory"))
            return "Unrecognized files were kept. Check the removal log in Tools.";
        if(lower.contains("store does not match a pinned") || lower.contains("unsafe store file"))
            return "Store files could not be verified. No unrecognized files were deleted.";
        if(lower.contains("timed out. reconnect enet"))
            return "HU timeout. Reconnect ENET and check the result before retrying.";
        int conflict=text.indexOf("serialServices conflict: ");
        if(conflict>=0){
            String service=text.substring(conflict+"serialServices conflict: ".length()).split("[\\r\\n]",2)[0];
            if(service.endsWith(" (1)"))service=service.substring(0,service.length()-4);
            return "Service already in use: "+service;
        }
        Matcher code=CODE.matcher(text);
        if(code.find()){
            String id=code.group();
            return switch(id){
                case "PM029" -> storeInstallError(lower);
                case "PM028" -> "Could not change autostart. Refresh HU details and retry. (PM028)";
                case "BT011" -> agentError(lower);
                default -> "Operation stopped ("+id+"). See Tools for details.";
            };
        }
        if(lower.contains("host key") && failure)return "SSH key verification failed. Check the selected car.";
        if(lower.contains("secure bluetooth") || lower.contains("tls") || lower.contains("ssl="))
            return "Bluetooth verification failed. Check the agent over ENET.";
        if(lower.contains("nearby devices"))return "Allow Nearby devices in Android settings.";
        if(lower.contains("did not call back") || lower.contains("bluetooth dropped") ||
                lower.contains("bluetooth connection failed") || lower.contains("bt socket closed"))
            return "Car unavailable. Check Bluetooth and retry in Connect.";
        if(lower.contains("no vehicle found") || lower.contains("no usable ethernet") ||
                lower.contains("ethernet tethering") || lower.contains("no ethernet"))
            return "Check the ENET cable and Ethernet tethering.";
        if(lower.contains("timed out") || lower.contains("timeout"))
            return "The connection timed out. Check the connection in Connect.";
        if(lower.contains("unknown") && lower.contains("installation"))
            return "Installation unconfirmed. Check its status in Tools.";
        if(lower.startsWith("bluetooth connection verified"))return "Bluetooth connected.";
        if(lower.startsWith("bluetooth agent installed"))return "Bluetooth agent installed.";
        if(lower.startsWith("session log saved"))return "Log saved.";
        String first=text.split("\\R",2)[0].replaceFirst("^([\\w.]+Exception|Error):\\s*","").strip();
        if(first.isEmpty() || "null".equalsIgnoreCase(first) || first.length()>108 || first.contains("STDOUT") || first.contains("0x") ||
                first.contains("operation=") || first.matches(".*[0-9a-fA-F]{24,}.*"))
            return failure?"Operation failed. See Tools for details.":"See Tools for the operation result.";
        return first;
    }
}
