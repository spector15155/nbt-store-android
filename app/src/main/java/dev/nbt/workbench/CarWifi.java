package dev.nbt.workbench;

import android.content.Context;
import android.net.*;
import java.io.IOException;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Uses the existing Wi-Fi connection; never joins a network or changes HU configuration. */
final class CarWifi {
    private CarWifi(){}
    static Network network(Context context)throws IOException{
        ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network selected=null;
        for(Network network:cm.getAllNetworks()){
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);
            if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))continue;
            if(selected!=null)throw new IOException("Multiple Wi-Fi networks. Keep only the car connection or use ENET.");
            selected=network;
        }
        if(selected==null)throw new IOException("No accessible Wi-Fi network. Connect to the existing CarPlay Wi-Fi in Android settings; ENET remains available.");
        return selected;
    }
    static List<WifiHostPolicy.Link> links(LinkProperties properties)throws IOException{
        if(properties==null)throw new IOException("Wi-Fi link information is unavailable");
        List<WifiHostPolicy.Link> links=new ArrayList<>();
        for(LinkAddress link:properties.getLinkAddresses())if(link.getAddress() instanceof Inet4Address)
            links.add(new WifiHostPolicy.Link(link.getAddress().getHostAddress(),link.getPrefixLength()));
        if(links.isEmpty())throw new IOException("No IPv4 address on the connected Wi-Fi");
        return links;
    }
    static void requireHost(LinkProperties properties,String host)throws IOException{
        if(!WifiHostPolicy.allowed(host,links(properties)))throw new IOException("Wi-Fi SSH address must be a private IPv4 host on the connected subnet. The Ethernet HU address is not a Wi-Fi address.");
    }
    static List<String> candidates(LinkProperties properties)throws IOException{
        List<WifiHostPolicy.Link> addresses=links(properties);
        List<String> gateways=new ArrayList<>();
        for(RouteInfo route:properties.getRoutes())if(route.isDefaultRoute() && route.getGateway() instanceof Inet4Address)
            gateways.add(route.getGateway().getHostAddress());
        return WifiHostPolicy.candidates(addresses,gateways);
    }
    static List<String> discover(Network network,LinkProperties properties)throws Exception{
        return discover(network,properties,message->{});
    }
    static List<String> discover(Network network,LinkProperties properties,java.util.function.Consumer<String> progress)throws Exception{
        List<String> found=new ArrayList<>();
        List<String> targets=candidates(properties);
        progress.accept("Wi-Fi interface: "+properties.getInterfaceName()+"; phone addresses: "+links(properties)+"; SSH candidates: "+targets);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        for(String candidate:targets){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException("Wi-Fi check cancelled");
            if(AutoDiscovery.hasSshBanner(network,candidate,deadline,progress))found.add(candidate);
        }
        return found;
    }
}
