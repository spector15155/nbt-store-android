package dev.nbt.workbench;

import java.net.*;
import okhttp3.OkHttpClient;

/** Applies only to app-owned internet clients, never to HU transports or the process default. */
final class InternetProxy {
    private static volatile Proxy selected=Proxy.NO_PROXY;

    static void validate(String host,String port){
        if(!host.matches("[A-Za-z0-9.-]{1,253}") || host.contains("..") || host.startsWith("."))
            throw new IllegalArgumentException("Enter a host name or IP without a scheme.");
        if(!port.matches("[0-9]{1,5}") || Integer.parseInt(port)<1 || Integer.parseInt(port)>65535)
            throw new IllegalArgumentException("Port must be between 1 and 65535.");
    }

    static void configure(String host,String port,boolean enabled){
        if(!enabled){selected=Proxy.NO_PROXY;return;}
        validate(host,port);
        selected=new Proxy(Proxy.Type.HTTP,InetSocketAddress.createUnresolved(host,Integer.parseInt(port)));
    }

    static OkHttpClient client(OkHttpClient base){
        Proxy proxy=selected;
        return proxy==Proxy.NO_PROXY?base:base.newBuilder().proxy(proxy).build();
    }
}
