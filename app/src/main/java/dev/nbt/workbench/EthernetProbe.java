package dev.nbt.workbench;

import android.net.*;
import java.io.*;
import java.net.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Foreground, cancellable read-only ENET check. Never logs in or activates SSH. */
final class EthernetProbe implements AutoCloseable {
    record Result(Network network,String signature,String ethernet,String car,String hu,String gateway,String capturedAt){
        String text(){return "Captured UTC: "+capturedAt+"\nEthernet: "+ethernet+"\nLink: "+signature+"\nCar: "+car+"\nHU: "+hu+"\nGateway: "+gateway+"\nSSH availability/authentication is a separate check.\n";}
    }
    private volatile boolean closed;
    private DatagramSocket udp;
    private Socket tcp;
    private synchronized void track(DatagramSocket socket)throws IOException{if(closed){socket.close();throw new IOException("Check cancelled");}udp=socket;}
    private synchronized void track(Socket socket)throws IOException{if(closed){socket.close();throw new IOException("Check cancelled");}tcp=socket;}
    Result check(ConnectivityManager cm)throws Exception{
        Network network=EthernetAccess.select(cm);LinkProperties links=cm.getLinkProperties(network);String signature=EthernetAccess.signature(links);
        EthernetAccess.require(cm,network);
        Map<String,VehicleDiscovery.Vehicle> found=new LinkedHashMap<>();
        try(DatagramSocket socket=new DatagramSocket(null)){
            track(socket);
            for(int attempt=0;;attempt++){
                try{network.bindSocket(socket);break;}catch(SocketException e){if(closed || attempt==2 || e.getMessage()==null || !e.getMessage().contains("EPERM"))throw e;Thread.sleep(200);}
            }
            socket.setReuseAddress(true);socket.setBroadcast(true);socket.bind(new InetSocketAddress(7811));
            byte[] request={0,0,0,0,0,0x11};int sends=0;IOException last=null;
            Set<InetAddress> targets=new LinkedHashSet<>(AutoDiscovery.broadcasts(links));
            for(String host:AutoDiscovery.gatewayCandidates(links))targets.add(InetAddress.getByName(host));
            for(InetAddress target:targets)try{socket.send(new DatagramPacket(request,request.length,target,6811));sends++;}catch(IOException e){last=e;}
            if(sends==0)throw new IOException("No identification query could be sent",last);
            long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(1800);byte[] buffer=new byte[65507];
            while(!closed && System.nanoTime()<deadline){
                socket.setSoTimeout((int)Math.max(1,Math.min(250,TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()))));
                DatagramPacket reply=new DatagramPacket(buffer,buffer.length);
                try{socket.receive(reply);}catch(SocketTimeoutException ignored){continue;}
                if(!AutoDiscovery.isUsableOnLink(reply.getAddress(),links) || AutoDiscovery.isLocal(reply.getAddress().getHostAddress(),links))continue;
                try{
                    VehicleDiscovery.Vehicle vehicle=VehicleDiscovery.parseReply(reply.getAddress().getHostAddress(),buffer,reply.getOffset(),reply.getLength());
                    VehicleDiscovery.Vehicle previous=found.putIfAbsent(vehicle.gateway(),vehicle);
                    if(previous!=null && !previous.equals(vehicle))throw new IOException("Conflicting vehicle identities; use explicit vehicle search");
                }catch(IllegalArgumentException ignored){}
                if(found.size()>8)throw new IOException("Too many identification responders");
            }
        }
        if(closed)throw new IOException("Check cancelled");
        EthernetAccess.require(cm,network);
        if(!signature.equals(EthernetAccess.signature(cm.getLinkProperties(network))))throw new IOException("Ethernet addresses/routes changed during the check");
        if(found.isEmpty())return new Result(network,signature,"Connected","No identity reply yet; check ENET and ignition","Not checked: no identified vehicle","",Instant.now().toString());
        if(found.size()>1)return new Result(network,signature,"Connected","Multiple vehicle identities; select explicitly before activation","Not checked: ambiguous vehicle","",Instant.now().toString());
        VehicleDiscovery.Vehicle vehicle=found.values().iterator().next();String hu;
        try(Socket socket=network.getSocketFactory().createSocket()){
            track(socket);socket.connect(new InetSocketAddress(vehicle.gateway(),6801),600);socket.setSoTimeout(1400);
            socket.getOutputStream().write(HuReachability.REQUEST);socket.getOutputStream().flush();
            long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(1400);
            InputStream bounded=new FilterInputStream(socket.getInputStream()){
                private void prepare()throws IOException{
                    long remaining=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
                    if(remaining<1 || closed || Thread.currentThread().isInterrupted())throw new InterruptedIOException("HU check cancelled or timed out");
                    socket.setSoTimeout((int)Math.min(1400,remaining));
                }
                @Override public int read()throws IOException{prepare();return in.read();}
                @Override public int read(byte[] bytes,int offset,int length)throws IOException{prepare();return in.read(bytes,offset,length);}
            };
            hu=HuReachability.read(bounded,deadline).detail();
        }catch(IOException e){hu="Not confirmed: "+e.getClass().getSimpleName()+": "+e.getMessage();}
        if(closed)throw new IOException("Check cancelled");
        EthernetAccess.require(cm,network);
        if(!signature.equals(EthernetAccess.signature(cm.getLinkProperties(network))))throw new IOException("Ethernet addresses/routes changed during the check");
        return new Result(network,signature,"Connected","Identified at "+vehicle.gateway()+" (diagnostic address "+vehicle.diag()+")",hu,vehicle.gateway(),Instant.now().toString());
    }
    @Override public synchronized void close(){closed=true;if(udp!=null)udp.close();if(tcp!=null)try{tcp.close();}catch(IOException ignored){}}
}
