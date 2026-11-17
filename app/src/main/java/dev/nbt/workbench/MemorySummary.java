package dev.nbt.workbench;
import java.util.*;

/** One compact diagnostic, without summing virtual or physical-device mappings. */
final class MemorySummary {
    static String compact(String text){
        StringBuilder out=new StringBuilder();Set<String> rows=new LinkedHashSet<>();int omitted=0;
        for(String line:text.split("\r?\n")){
            String s=line.trim();
            if(s.contains("FreeMem:")||s.startsWith("Processes:")||s.matches("[0-9]+\\s+[0-9]+\\s+.*HmiMain3D.*")){
                if(s.contains("HmiMain3D")&&rows.size()>3){omitted++;continue;}rows.add(s.length()>220?s.substring(0,220):s);
            }else if(s.contains("libNpmManager.so"))rows.add(s.length()>220?s.substring(0,220):s);
            else if(!s.isEmpty())omitted++;
        }
        for(String row:rows)out.append(row).append('\n');
        if(out.length()==0)out.append("No compact process/memory summary recognized.\n");
        return out+"Omitted rows: "+omitted+". Mapping rows are not physical RAM totals; PID presence is not UI health.\n";
    }
}
