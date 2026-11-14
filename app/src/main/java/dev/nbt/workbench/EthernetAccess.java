package dev.nbt.workbench;

import android.net.*;
import java.io.IOException;
import java.net.*;
import java.util.*;

/** The vehicle transport is always a single, non-VPN Android Ethernet network. */
final class EthernetAccess {
    private EthernetAccess(){}
    static Network select(ConnectivityManager cm)throws IOException{
        Network selected=null;
        for(Network network:cm.getAllNetworks()){
            if(!ethernet(cm.getNetworkCapabilities(network)))continue;
            if(selected!=null)throw new IOException("Multiple Ethernet networks; disconnect extra adapters");
            selected=network;
        }
        if(selected==null){
            String adapters=adapters();
            throw new IOException(adapters.isEmpty()?"No Ethernet network. Connect the USB-C Ethernet adapter and ENET cable.":
                "Possible wired adapter: "+adapters+". Android exposes no usable Ethernet Network; tethering/downstream access may be unavailable to this app.");
        }
        return selected;
    }
    static boolean ethernet(NetworkCapabilities caps){return caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);}
    static void require(ConnectivityManager cm,Network network)throws IOException{
        if(network==null || !ethernet(cm.getNetworkCapabilities(network)) || !network.equals(select(cm)))throw new IOException("The selected ENET network was lost or changed");
        LinkProperties links=cm.getLinkProperties(network);
        if(links==null || links.getLinkAddresses().stream().noneMatch(link->link.getAddress() instanceof Inet4Address))throw new IOException("Ethernet is detected, waiting for an IPv4 address");
    }
    static String signature(LinkProperties links){return links==null?"unavailable":links.getInterfaceName()+" "+links.getLinkAddresses()+" "+links.getRoutes();}
    static String adapters(){
        List<String> values=new ArrayList<>();
        try{
            Enumeration<NetworkInterface> items=NetworkInterface.getNetworkInterfaces();
            while(items!=null && items.hasMoreElements()){
                NetworkInterface item=items.nextElement();
                if(item.getName().matches("eth[0-9]+|enx[0-9a-fA-F]+|usb[0-9]+|rndis[0-9]+") && item.isUp())values.add(item.getName()+" "+item.getInterfaceAddresses());
            }
        }catch(Exception ignored){}
        return values.toString().equals("[]")?"":String.join(", ",values);
    }
}
