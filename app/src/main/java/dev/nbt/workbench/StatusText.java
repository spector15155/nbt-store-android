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

    static String summary(String message,boolean failure){
        String text=message.strip();
        String lower=text.toLowerCase(Locale.ROOT);
        Matcher code=CODE.matcher(text);
        if(code.find()){
            String id=code.group();
            return switch(id){
                case "PM029" -> "Close NBT Store on iDrive and retry. If it persists, restart the HU. (PM029)";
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
