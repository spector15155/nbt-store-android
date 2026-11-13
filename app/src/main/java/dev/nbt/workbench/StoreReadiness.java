package dev.nbt.workbench;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Parses the fixed read-only store-readiness script. It does not approve firmware or boot integration. */
public final class StoreReadiness {
    public static final String SCHEMA = "NBTPM-STORE-READY-1";
    private final boolean complete;
    private final String node;
    private final Map<String, String> tools;
    private final Map<String, String> paths;
    private final List<String> links;
    private final List<String> filesystems;
    private final List<String> mounts;
    private final List<String> usb;
    private final List<String> plugins;
    private final String pluginCount;
    private final List<String> opt;
    private final String optCount;
    private final List<String> hooks;
    private final List<String> restartTools;
    private final List<String> processes;
    private final List<String> issues;

    private StoreReadiness(boolean complete, String node, Map<String, String> tools, Map<String, String> paths,
                           List<String> links, List<String> filesystems, List<String> mounts, List<String> usb,
                           List<String> plugins, String pluginCount, List<String> opt,
                           String optCount, List<String> hooks, List<String> restartTools, List<String> processes,
                           List<String> issues) {
        this.complete = complete;
        this.node = node;
        this.tools = tools;
        this.paths = paths;
        this.links = links;
        this.filesystems = filesystems;
        this.mounts = mounts;
        this.usb = usb;
        this.plugins = plugins;
        this.pluginCount = pluginCount;
        this.opt = opt;
        this.optCount = optCount;
        this.hooks = hooks;
        this.restartTools = restartTools;
        this.processes = processes;
        this.issues = issues;
    }

    public static StoreReadiness parse(String output) {
        String node = "";
        Map<String, String> tools = new LinkedHashMap<>();
        Map<String, String> paths = new LinkedHashMap<>();
        List<String> links = new ArrayList<>();
        List<String> filesystems = new ArrayList<>();
        List<String> mounts = new ArrayList<>();
        List<String> usb = new ArrayList<>();
        List<String> plugins = new ArrayList<>();
        String pluginCount = "";
        List<String> opt = new ArrayList<>();
        String optCount = "";
        List<String> hooks = new ArrayList<>();
        List<String> restartTools = new ArrayList<>();
        List<String> processes = new ArrayList<>();
        List<String> issues = new ArrayList<>();
        boolean began = false;
        boolean ended = false;
        int ignored = 0;
        if (output == null) output = "";
        for (String raw : output.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            String line = clean(raw.trim());
            if (line.isEmpty()) continue;
            if ("NBTPM-STORE-READY-1".equals(line)) { began = true; continue; }
            if ("END-NBTPM-STORE-READY".equals(line)) { ended = true; continue; }
            if (line.startsWith("USB-") || line.startsWith("PLUGINS-") || "hook_scan=skipped".equals(line)) continue;
            if (!began) { ignored++; continue; }
            if (line.startsWith("node=")) node = value(line);
            else if (line.startsWith("tool=")) {
                String rest = value(line);
                int space = rest.indexOf(' ');
                if (space <= 0) issues.add("tool_unparsed");
                else tools.put(rest.substring(0, space), rest.substring(space + 1));
            } else if (line.startsWith("path=")) {
                int eq = line.indexOf('=', 5);
                if (eq <= 5) issues.add("path_unparsed");
                else paths.put(line.substring(5, eq), line.substring(eq + 1));
            } else if (line.startsWith("ls_line=")) links.add(value(line));
            else if (line.startsWith("ls_missing=")) links.add(value(line) + " missing");
            else if (line.startsWith("df_line=")) filesystems.add(value(line));
            else if (line.startsWith("df_done=")) continue;
            else if (line.startsWith("mount_line=")) mounts.add(value(line));
            else if (line.startsWith("usb=")) usb.add(value(line));
            else if (line.startsWith("safe=") || line.startsWith("packages=") || line.startsWith("package=") || line.startsWith("package_count=") || line.startsWith("usb_count=")) usb.add(line);
            else if (line.startsWith("plugin=")) plugins.add(value(line));
            else if (line.startsWith("plugins=")) plugins.add(value(line));
            else if (line.startsWith("plugin_count=")) pluginCount = value(line);
            else if (line.startsWith("opt=")) opt.add(value(line));
            else if (line.startsWith("opt_count=")) optCount = value(line);
            else if (line.startsWith("hook_path=")) hooks.add(value(line));
            else if (line.startsWith("hook_")) hooks.add(line);
            else if (line.startsWith("restart=")) restartTools.add(value(line));
            else if (line.startsWith("proc=")) processes.add(value(line));
            else if (ignored < 20) { ignored++; issues.add("unrecognized_line"); }
        }
        if (!began) issues.add("missing_header");
        if (!ended) issues.add("missing_trailer");
        if (ignored > 0 && !issues.contains("unrecognized_line") && !issues.contains("missing_header")) issues.add("ignored_" + ignored);
        return new StoreReadiness(began && ended && !issues.contains("missing_header") && !issues.contains("missing_trailer"),
                node, tools, paths, links, filesystems, mounts, usb, plugins, pluginCount, opt, optCount, hooks, restartTools, processes, issues);
    }

    public String json() {
        StringBuilder out = new StringBuilder(2048);
        out.append('{');
        field(out, "schema", SCHEMA).append(',');
        out.append("\"read_only_collection\":true,");
        out.append("\"writes_performed_by_collector\":false,");
        out.append("\"native_compatibility_verified\":false,");
        out.append("\"recovery_verified\":false,");
        out.append("\"boot_integration_verified\":false,");
        out.append("\"volume_flag_source\":\"mount_text_not_statvfs\",");
        out.append("\"collection_complete\":").append(complete).append(',');
        field(out, "node", node).append(',');
        out.append("\"tools\":{");
        int index = 0;
        for (Map.Entry<String, String> entry : tools.entrySet()) {
            if (index++ != 0) out.append(',');
            appendString(out, entry.getKey()).append(':');
            appendString(out, entry.getValue());
        }
        out.append("},");
        map(out, "paths", paths).append(',');
        array(out, "links", links).append(',');
        array(out, "filesystems", filesystems).append(',');
        array(out, "mounts", mounts).append(',');
        array(out, "usb", usb).append(',');
        array(out, "plugins", plugins).append(',');
        field(out, "plugin_count", pluginCount).append(',');
        array(out, "opt", opt).append(',');
        field(out, "opt_count", optCount).append(',');
        array(out, "hooks", hooks).append(',');
        array(out, "restart_tools", restartTools).append(',');
        array(out, "processes", processes).append(',');
        array(out, "issues", issues);
        return out.append('}').toString();
    }

    public String summary() {
        int missing = 0;
        StringBuilder gaps = new StringBuilder();
        for (Map.Entry<String, String> entry : tools.entrySet()) {
            if (!"unavailable".equals(entry.getValue())) continue;
            if (missing++ != 0) gaps.append(", ");
            gaps.append(entry.getKey());
        }
        int hookPresent = 0;
        for (String hook : hooks) if (hook.startsWith("hook_status=present")) hookPresent++;
        StringBuilder text = new StringBuilder();
        text.append(complete ? "Store readiness collected" : "Store readiness incomplete");
        text.append(". Node ").append(node.isEmpty() ? "unknown" : node).append('.');
        if (missing > 0) text.append(" Missing tools: ").append(gaps).append('.');
        text.append(" USB notes: ").append(usb.size()).append('.');
        text.append(" Plugin names: ").append(plugins.size()).append('.');
        text.append(" Boot-file markers present: ").append(hookPresent).append('.');
        if (!issues.isEmpty()) text.append(" Parser notes: ").append(issues.size()).append('.');
        text.append(" Mount text is not a statvfs proof.");
        return text.toString();
    }

    public static String errorJson(String message) {
        return "{\"schema\":\"" + SCHEMA + "\",\"collection_complete\":false,\"read_only_collection\":true,"
                + "\"writes_performed_by_collector\":false,\"error\":" + appendString(new StringBuilder(), clean(message)) + "}";
    }

    public static String plan(String appVersion, String collectedAtUtc, String huJson, String readinessJson) {
        if (huJson == null || !huJson.startsWith("{") || !huJson.endsWith("}")) huJson = "null";
        if (readinessJson == null || !readinessJson.startsWith("{") || !readinessJson.endsWith("}")) readinessJson = "null";
        StringBuilder out = new StringBuilder(huJson.length() + readinessJson.length() + 256);
        out.append("{\"schema\":\"NBTPM-STORE-PLAN-1\",\"read_only_collection\":true,\"writes_performed_by_collector\":false,");
        out.append("\"native_compatibility_verified\":false,\"recovery_verified\":false,\"boot_integration_verified\":false,");
        field(out, "app_version", appVersion).append(',');
        field(out, "collected_at_utc", collectedAtUtc).append(',');
        out.append("\"hu_report\":").append(huJson).append(',');
        out.append("\"readiness\":").append(readinessJson).append('}');
        return out.toString();
    }

    private static String value(String line) {
        int eq = line.indexOf('=');
        return eq < 0 ? "" : line.substring(eq + 1);
    }

    static String clean(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length() && out.length() < 180; i++) {
            char c = value.charAt(i);
            if (c >= 32 && c < 127) out.append(c);
        }
        return out.toString()
                .replaceAll("(?i)\\b(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\\b", "[mac]")
                .replaceAll("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b", "[ip]");
    }

    private static StringBuilder map(StringBuilder out, String name, Map<String, String> values) {
        appendString(out, name).append(':').append('{');
        int index = 0;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (index++ != 0) out.append(',');
            appendString(out, entry.getKey()).append(':');
            appendString(out, entry.getValue());
        }
        return out.append('}');
    }

    private static StringBuilder array(StringBuilder out, String name, List<String> values) {
        appendString(out, name).append(':').append('[');
        for (int i = 0; i < values.size(); i++) {
            if (i != 0) out.append(',');
            appendString(out, values.get(i));
        }
        return out.append(']');
    }

    private static StringBuilder field(StringBuilder out, String name, String value) {
        appendString(out, name).append(':');
        return appendString(out, value);
    }

    private static StringBuilder appendString(StringBuilder out, String value) {
        if (value == null) return out.append("null");
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"');
    }
}
