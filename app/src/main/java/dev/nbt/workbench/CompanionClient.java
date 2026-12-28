package dev.nbt.workbench;

import java.io.*;
import java.util.*;
import java.util.function.Consumer;

/** Synchronous single-request client. Run off the UI thread; close transport on cancellation. */
final class CompanionClient implements AutoCloseable {
    record Status(String session,String firmware,long secondsRemaining,String storeDigest,long hmiPid,int storeMapping,boolean mutationsAvailable){}
    record Plugin(String id,String version,int enabled,int autostart,int kind,int source){}
    record Inventory(List<Plugin> plugins,int omitted){}
    record AgentState(boolean installed,boolean autostart,String message){}
    record Offer(String operation,String digest,int size,String kind,String app,String version){
        Offer {if(!operation.matches("[0-9a-f]{32}") || !digest.matches("[0-9a-f]{64}") || size<1 || size>CompanionProtocol.MAX_ARCHIVE || !kind.matches("store|plugin|nbtpkg|agent") || !app.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") || app.length()>64 || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,39}"))throw new IllegalArgumentException("Invalid offer");}
    }
    private final InputStream input;private final OutputStream output;private final AutoCloseable transport;private final String session;
    private int nextId=1;private boolean closed,pingSupported,storeOnly;
    boolean storeOnly(){return storeOnly;}
    CompanionClient(InputStream in,OutputStream out,AutoCloseable connection,String session){if(!session.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Session identity");input=in;output=out;transport=connection;this.session=session;}
    static final class ReplyException extends IOException {
        ReplyException(String message){super(message);}
    }

    private synchronized CompanionProtocol.Reader request(int type,CompanionProtocol.Fields fields)throws IOException{
        if(closed || nextId==0)throw new IOException("Companion connection is closed");int id=nextId++;
        try{
            CompanionProtocol.write(output,new CompanionProtocol.Frame(type,0,id,fields.data()));
            CompanionProtocol.Frame frame=CompanionProtocol.read(input);
            if(frame.id()!=id || frame.type()!=type || (frame.flags()&1)==0)throw new IOException("Uncorrelated companion response");
            CompanionProtocol.Reader reader=new CompanionProtocol.Reader(frame.data());long code=reader.number();String message=reader.message(4096);
            if(code!=0 || (frame.flags()&2)!=0){
                reader.end();
                throw new ReplyException("HU: "+message+" ("+code+")");
            }
            if(type==CompanionProtocol.STATUS){
                storeOnly=message.equals("OK STORE PING");
                pingSupported=storeOnly||message.equals("OK PING");
            }
            return reader;
        }catch(ReplyException reply){throw reply;}
        catch(IOException failure){close();throw failure;}
    }
    Status status()throws IOException{
        var r=request(CompanionProtocol.STATUS,new CompanionProtocol.Fields());String remote=r.text(32),firmware=r.text(64);long remaining=r.number();String kit=r.text(64);long pid=r.number();int mapping=r.count(2);boolean mutations=r.count(1)==1;r.end();
        if(!session.equals(remote) || !firmware.matches("[0-9a-f]{64}") || !kit.matches("[0-9a-f]{64}|"))throw new IOException("Unexpected HU identity");
        return new Status(remote,firmware,remaining,kit,pid,mapping,mutations);
    }
    void endSession()throws IOException{
        if(pingSupported)request(CompanionProtocol.PING,new CompanionProtocol.Fields().text("disconnect")).end();
    }
    void ping()throws IOException{
        if(pingSupported)request(CompanionProtocol.PING,new CompanionProtocol.Fields()).end();
    }
    Inventory inventory()throws IOException{
        var r=request(CompanionProtocol.INVENTORY,new CompanionProtocol.Fields());
        try{return decodeInventory(r);}
        catch(IOException malformed){throw new ReplyException("Invalid plugin list: "+malformed.getMessage());}
    }
    static Inventory wiredInventory(String frame,String request)throws IOException{
        String[] lines=frame.replace("\r\n","\n").split("\n");
        if(lines.length<3 || !lines[0].equals("NBTPM-UI-CATALOG-2") ||
                !lines[lines.length-1].equals("END-NBTPM-UI-CATALOG"))
            throw new IOException("Update Store on the HU to read plugins over ENET.");
        String[] header=lines[1].split(" ");
        if(header.length!=4 || !header[0].equals("1") || !header[1].equals(request) ||
                !header[2].equals(Integer.toString(lines.length-3)) || !header[3].matches("[0-9]{1,4}"))
            throw new IOException("Unexpected ENET inventory header");
        var fields=new CompanionProtocol.Fields().number(lines.length-3).number(Integer.parseInt(header[3]));
        for(int i=2;i<lines.length-1;i++){
            String[] row=lines[i].split(" ");
            if(row.length!=6 || !row[0].matches("[012]") || !row[2].matches("[012]") ||
               !row[3].matches("[012]") || !row[4].matches("[02345]") || !row[5].matches("[A-Za-z0-9._-]{1,64}"))
                throw new IOException("Invalid ENET inventory row");
            fields.text(row[1]).text(row[5]).number(Integer.parseInt(row[2])).number(Integer.parseInt(row[3]))
                .number(row[4].equals("5")?4:Integer.parseInt(row[4])).number(Integer.parseInt(row[0]));
        }
        return decodeInventory(new CompanionProtocol.Reader(fields.data()));
    }
    private static Inventory decodeInventory(CompanionProtocol.Reader r)throws IOException{
        int count=r.count(32),omitted=r.count(4096);List<Plugin> plugins=new ArrayList<>();Set<String> keys=new HashSet<>();
        for(int i=0;i<count;i++){
            String id=r.text(64),version=r.text(73);
            int enabled=r.count(2),autostart=r.count(2),kind=r.count(4),source=r.count(2);
            boolean program=source==1 && kind==2 && enabled==2 && autostart==2 &&
                    id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") && !id.startsWith("NpmManager") && !id.equals("NbtAad");
            boolean plugin=source!=1 && id.length()<=40 && id.matches("NbtAad|Npm(?!Manager)[A-Za-z0-9]+") &&
                    (kind==0 || kind==3 || kind==4);
            if(!(program||plugin) || !keys.add(source+":"+id))throw new IOException("Unexpected/protected inventory row");
            plugins.add(new Plugin(id,version,enabled,autostart,kind,source));
        }
        r.end();return new Inventory(List.copyOf(plugins),omitted);
    }
    private static CompanionProtocol.Fields identity(Offer o)throws IOException{return new CompanionProtocol.Fields().text(o.operation()).text(o.digest()).number(o.size()).text(o.kind()).text(o.app()).text(o.version());}
    int offer(Offer o)throws IOException{var r=request(CompanionProtocol.OFFER,identity(o));int offset=r.count(o.size());r.end();return offset;}
    void transfer(Offer o,File archive,Consumer<Integer> progress)throws IOException{
        if(archive.length()!=o.size())throw new IOException("Archive changed");int position=-1;
        String stage="offer";
        try{
        position=offer(o);progress.accept(position);
        stage="transfer";
        try(RandomAccessFile file=new RandomAccessFile(archive,"r")){
            file.seek(position);byte[] data=new byte[Math.min(8192,CompanionProtocol.MAX_CHUNK)];
            while(position<o.size()){
                int n=file.read(data,0,Math.min(data.length,o.size()-position));if(n<=0)throw new EOFException("Archive shortened");
                var fields=identity(o).number(position).bytes(Arrays.copyOf(data,n));var r=request(CompanionProtocol.CHUNK,fields);int confirmed=r.count(o.size());r.end();
                if(confirmed!=position+n)throw new IOException("Unexpected transfer offset");position=confirmed;progress.accept(position);
            }
        }
        stage="verification";
        var r=request(CompanionProtocol.VERIFY,identity(o));r.end();
        }catch(ReplyException refused){throw refused;}
        catch(IOException interrupted){
            throw new IOException(o.app()+" "+stage+" failed at "+Math.max(0,position)+" of "+o.size()+
                    " bytes ("+interrupted.getClass().getSimpleName()+"). Tap Install or Update again.",interrupted);
        }
    }
    String commit(Offer o)throws IOException{var r=request(CompanionProtocol.COMMIT,identity(o));String state=r.message(8192);r.end();return state;}
    String operation(Offer o)throws IOException{var r=request(CompanionProtocol.OPERATION,identity(o));String state=r.message(8192);r.end();return state;}
    void stopAgent()throws IOException{var r=request(CompanionProtocol.STOP,new CompanionProtocol.Fields());r.end();close();}
    private Boolean corePluginControl;
    private boolean corePlugins()throws IOException{
        if(corePluginControl==null){
            if(!pingSupported)return false;
            try{
                var reply=request(CompanionProtocol.PING,new CompanionProtocol.Fields().text("capabilities"));
                var features=java.util.Arrays.asList(reply.text(256).split(" "));
                reply.end();
                corePluginControl=features.contains("core/1") && features.contains("plugin-control/1");
            }catch(ReplyException legacy){
                corePluginControl=false;
            }
        }
        return corePluginControl;
    }
    String applyAction(String kit,String action,Plugin plugin)throws IOException{
        if(plugin!=null && corePlugins())kit="";
        var fields=new CompanionProtocol.Fields().text(java.util.UUID.randomUUID().toString().replace("-",""))
                .text(kit).text(action).number(plugin==null?0:plugin.source())
                .text(plugin==null?"NpmManager":plugin.id()).text(plugin==null?"store":plugin.version());
        var reply=request(CompanionProtocol.APPLY,fields);
        String result=reply.message(8192);reply.end();return result;
    }
    String startSsh()throws IOException{var r=request(CompanionProtocol.SSH_START,new CompanionProtocol.Fields());String message=r.message(8192);r.end();return message;}
    void ownerKey(boolean exporting,String value)throws IOException{
        var reply=request(CompanionProtocol.AGENT_MANAGE,new CompanionProtocol.Fields()
                .text(exporting?"backup":"restore").text(value));
        if(reply.count(1)!=1 || reply.count(1)!=0)throw new IOException("HU did not confirm the backup");
        reply.message(512);reply.end();
        if(!exporting){status();if(storeOnly)throw new IOException("Owner access not confirmed");}
    }
    AgentState manageAgent(String action)throws IOException{
        if(!action.matches("status|enable|disable|remove|details"))throw new IllegalArgumentException("Unknown agent action");
        var r=request(CompanionProtocol.AGENT_MANAGE,new CompanionProtocol.Fields().text(action));boolean installed=r.count(1)==1,autostart=r.count(1)==1;String message=r.message(8192);r.end();
        if(autostart&&!installed)throw new IOException("Invalid agent state");return new AgentState(installed,autostart,message);
    }
    @Override public synchronized void close(){if(closed)return;closed=true;try{transport.close();}catch(Exception ignored){}}
}
