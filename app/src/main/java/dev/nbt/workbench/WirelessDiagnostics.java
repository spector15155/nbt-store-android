package dev.nbt.workbench;

import android.content.Context;
import android.net.*;
import android.net.wifi.WifiInfo;
import android.os.Build;
import java.net.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Phone metadata and bounded SSH-banner survey. No login, vehicle payloads or reconfiguration. */
final class WirelessDiagnostics {
    private WirelessDiagnostics(){}
    static String phone(Context context,String label,String version,boolean survey,BooleanSupplier current,Consumer<String> progress){
        StringBuilder text=new StringBuilder("Captured UTC: "+Instant.now()+"\nApp: "+version+"\nContext: "+label+"\n");
        text.append("Android: ").append(Build.VERSION.RELEASE).append(" SDK ").append(Build.VERSION.SDK_INT)
            .append("; target SDK ").append(context.getApplicationInfo().targetSdkVersion)
            .append("\nDevice: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        for(String permission:new String[]{"android.permission.INTERNET","android.permission.ACCESS_NETWORK_STATE","android.permission.ACCESS_WIFI_STATE","android.permission.NEARBY_WIFI_DEVICES","android.permission.ACCESS_FINE_LOCATION","android.permission.ACCESS_LOCAL_NETWORK"})
            text.append("Permission ").append(permission).append('=').append(context.checkSelfPermission(permission)==android.content.pm.PackageManager.PERMISSION_GRANTED?"granted":"not granted / unavailable").append('\n');
        ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        try{
            text.append("Default network: ").append(cm.getActiveNetwork()).append("; background restriction: ").append(cm.getRestrictBackgroundStatus())
                .append("; default metered: ").append(cm.isActiveNetworkMetered()).append('\n');
            Network[] networks=cm.getAllNetworks();text.append("Visible networks: ").append(networks.length).append('\n');
            for(int i=0;i<Math.min(networks.length,16);i++)describeNetwork(cm,networks[i],text);
        }catch(Exception e){text.append("Network metadata error: ").append(error(e)).append('\n');}
        try{
            Enumeration<NetworkInterface> values=NetworkInterface.getNetworkInterfaces();int count=0;
            while(values!=null && values.hasMoreElements() && count++<32){
                NetworkInterface item=values.nextElement();
                text.append("Phone interface: ").append(item.getName()).append(" index=").append(item.getIndex());
                try{text.append(" up=").append(item.isUp()).append(" loopback=").append(item.isLoopback()).append(" mtu=").append(item.getMTU());}catch(Exception e){text.append(" flags unavailable");}
                text.append(" addresses=").append(item.getInterfaceAddresses()).append('\n');
            }
        }catch(Exception e){text.append("Interface enumeration error: ").append(error(e)).append('\n');}
        if(text.length()>16000){String metadata=WirelessEvidence.clip(text.toString(),16000);text.setLength(0);text.append(metadata);}
        if(!survey)return text.append("Active Wi-Fi survey: not requested in this passive snapshot.\n").toString();
        try{
            Network network=CarWifi.network(context);LinkProperties before=cm.getLinkProperties(network);
            List<WifiHostPolicy.Link> links=CarWifi.links(before);List<String> gateways=new ArrayList<>();
            for(RouteInfo route:before.getRoutes())if(route.getGateway() instanceof Inet4Address)gateways.add(route.getGateway().getHostAddress());
            if(Build.VERSION.SDK_INT>=30 && before.getDhcpServerAddress()!=null)gateways.add(before.getDhcpServerAddress().getHostAddress());
            List<String> targets=WifiHostPolicy.surveyCandidates(links,gateways);
            text.append("\nSurvey network: ").append(network).append(" interface=").append(before.getInterfaceName())
                .append("\nSurvey scope: TCP 22 SSH banner only; no login or diagnostic traffic. Max 256 hosts, eight workers, 25 seconds; wide links narrowed to local /24 slices.\nTargets: ").append(targets).append('\n');
            survey(network,targets,current,progress,text);
            LinkProperties after=cm.getLinkProperties(network);
            boolean changed=after==null || cm.getNetworkCapabilities(network)==null || !links.equals(CarWifi.links(after)) || !before.getRoutes().equals(after.getRoutes());
            text.append("Network changed during survey: ").append(changed).append("\nCancellation requested: ").append(!current.getAsBoolean()).append('\n');
            if(changed)text.append("Survey results are historical and cannot establish current reachability.\n");
        }catch(Exception e){text.append("Wi-Fi survey unavailable/incomplete: ").append(error(e)).append('\n');}
        return text.toString();
    }
    private static void describeNetwork(ConnectivityManager cm,Network network,StringBuilder text){
        text.append("\nNetwork ").append(network).append(':');
        try{
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);LinkProperties links=cm.getLinkProperties(network);
            if(caps==null){text.append(" lost\n");return;}
            int[] transports={NetworkCapabilities.TRANSPORT_WIFI,NetworkCapabilities.TRANSPORT_ETHERNET,NetworkCapabilities.TRANSPORT_CELLULAR,NetworkCapabilities.TRANSPORT_VPN,NetworkCapabilities.TRANSPORT_BLUETOOTH};
            String[] names={"WIFI","ETHERNET","CELLULAR","VPN","BLUETOOTH"};
            for(int i=0;i<transports.length;i++)if(caps.hasTransport(transports[i]))text.append(' ').append(names[i]);
            text.append(" internet=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                .append(" validated=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                .append(" captive=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL))
                .append(" not_restricted=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED))
                .append(" not_vpn=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)).append('\n');
            if(links!=null){
                text.append("Interface: ").append(links.getInterfaceName());
                if(Build.VERSION.SDK_INT>=29)text.append("; MTU: ").append(links.getMtu());
                text.append("\nLink addresses: ").append(links.getLinkAddresses())
                    .append("\nRoutes: ").append(links.getRoutes()).append("\nDNS addresses:");
                for(InetAddress dns:links.getDnsServers())text.append(' ').append(dns.getHostAddress());
                text.append("\nHTTP proxy present: ").append(links.getHttpProxy()!=null);
                if(Build.VERSION.SDK_INT>=28)text.append("; private DNS active: ").append(links.isPrivateDnsActive());
                if(Build.VERSION.SDK_INT>=30)text.append("; DHCP server: ").append(links.getDhcpServerAddress());
                text.append('\n');
            }
            if(Build.VERSION.SDK_INT>=29 && caps.getTransportInfo() instanceof WifiInfo){
                WifiInfo wifi=(WifiInfo)caps.getTransportInfo();
                text.append("Wi-Fi radio: frequency_MHz=").append(wifi.getFrequency()).append(" RSSI_dBm=").append(wifi.getRssi())
                    .append(" link_Mbps=").append(wifi.getLinkSpeed()).append(" tx_Mbps=").append(wifi.getTxLinkSpeedMbps()).append(" rx_Mbps=").append(wifi.getRxLinkSpeedMbps());
                if(Build.VERSION.SDK_INT>=30)text.append(" standard_code=").append(wifi.getWifiStandard());
                text.append(" (may be redacted/unavailable to this app)\n");
            }
        }catch(Exception e){text.append(" metadata error: ").append(error(e)).append('\n');}
    }
    private static void survey(Network network,List<String> targets,BooleanSupplier current,Consumer<String> progress,StringBuilder text)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);ExecutorService pool=Executors.newFixedThreadPool(8);
        CompletionService<String> queue=new ExecutorCompletionService<>(pool);List<Future<String>> tasks=new ArrayList<>();int completed=0;StringBuilder results=new StringBuilder();
        try{
            for(String host:targets)tasks.add(queue.submit(()->{
                if(!current.getAsBoolean() || System.nanoTime()>=deadline)return "Probe not started: "+host;
                StringBuilder result=new StringBuilder();AutoDiscovery.hasSshBanner(network,host,deadline,result::append);return result.toString();
            }));
            while(completed<tasks.size() && current.getAsBoolean()){
                long remaining=deadline-System.nanoTime();if(remaining<=0)break;
                Future<String> value=queue.poll(Math.min(remaining,TimeUnit.MILLISECONDS.toNanos(250)),TimeUnit.NANOSECONDS);if(value==null)continue;
                try{results.append(WirelessEvidence.clip(value.get(),350)).append('\n');}catch(ExecutionException e){results.append("Probe error: ").append(error(e)).append('\n');}
                completed++;if(completed%32==0 || completed==tasks.size())progress.accept("Wi-Fi diagnostics: "+completed+" / "+tasks.size()+" probes completed");
            }
        }finally{for(Future<String> task:tasks)task.cancel(true);pool.shutdownNow();}
        text.append("Probe tasks completed: ").append(completed).append(" / ").append(targets.size()).append("; not completed: ").append(targets.size()-completed).append('\n');
        text.append(WirelessEvidence.clip(results.toString(),36000));
    }
    static String error(Exception e){return WirelessEvidence.clip(e.getClass().getSimpleName()+": "+e.getMessage(),500);}
}
