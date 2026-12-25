package dev.nbt.workbench;

import android.net.Network;
import android.net.ConnectivityManager;
import com.jcraft.jsch.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

final class SshClient implements AutoCloseable {
    record Result(int exitCode,String output,String stderr) {
        Result(int exitCode,String output){this(exitCode,output,"");}
    }
    private java.util.function.BiConsumer<String,Result> commandObserver=(label,result)->{};
    void observeCommands(java.util.function.BiConsumer<String,Result> observer){commandObserver=observer;}


    private static final ScheduledExecutorService CHANNEL_CLOSER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ssh-channel-deadline");
        t.setDaemon(true);
        return t;
    });
    private volatile Session session;
    private volatile Session sftpUnavailableFor;
    private Socket wiredSocket;
    private volatile long sessionGeneration;
    private volatile String verifiedEndpoint = "";
    private volatile boolean ethernetConnection;
    private volatile ConnectivityManager ethernetManager;
    private volatile Network ethernetNetwork;
    private volatile String verifiedFingerprint="";
    static final class HostKeyRequired extends IOException {
        final String fingerprint;
        HostKeyRequired(String fingerprint){super("Confirm the new HU SSH key before signing in");this.fingerprint=fingerprint;}
    }
    /** An empty trust set always stops key exchange before authentication. */
    static String serverKey(ConnectivityManager cm,Network network,String address)throws IOException{
        SshClient probe=new SshClient();
        try{
            probe.connect(cm,network,address,22,"identity","",SshHostTrust.from(address+":22","",java.util.Map.of()),true);
            throw new IOException("Unexpected SSH key acceptance");
        }catch(HostKeyRequired presented){
            return presented.fingerprint;
        }catch(Exception failed){
            throw new IOException("HU key unavailable",failed);
        }finally{probe.close();}
    }
    void connect(ConnectivityManager cm,Network network,String host,int port,String user,String password,SshHostTrust trust,boolean legacy)throws Exception{
        close(); Commands.host(host);EthernetAccess.require(cm,network);
        final long attemptGeneration = sessionGeneration;
        if (port < 1 || port > 65535 || !user.matches("[a-zA-Z0-9_-]{1,32}")) throw new IllegalArgumentException("Invalid port or username");
        JSch jsch = new JSch();
        SshTrustRepository repository=new SshTrustRepository(trust);
        jsch.setHostKeyRepository(repository);
        Session s = jsch.getSession(user, host, port); session = s;
        s.setConfig("StrictHostKeyChecking", "yes"); s.setConfig("PreferredAuthentications", "password");
        if (legacy) {
            s.setConfig("server_host_key", JSch.getConfig("server_host_key") + ",ssh-rsa");
            s.setConfig("mac.c2s", JSch.getConfig("mac.c2s") + ",hmac-sha1");
            s.setConfig("mac.s2c", JSch.getConfig("mac.s2c") + ",hmac-sha1");
            s.setConfig("kex",JSch.getConfig("kex")+",diffie-hellman-group14-sha1");
        }
        s.setSocketFactory(new com.jcraft.jsch.SocketFactory() {
            public Socket createSocket(String h, int p) throws IOException {
                EthernetAccess.require(cm,network);
                Socket sock = network.getSocketFactory().createSocket();
                try {
                    synchronized(SshClient.this){
                        if(session!=s || sessionGeneration!=attemptGeneration)throw new IOException("SSH connection cancelled");
                        wiredSocket=sock;
                    }
                    sock.connect(new InetSocketAddress(h,p),8000);
                    return sock;
                }catch(IOException | RuntimeException failure){
                    try{sock.close();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                    throw failure;
                }
            }
            public InputStream getInputStream(Socket s) throws IOException { return s.getInputStream(); }
            public OutputStream getOutputStream(Socket s) throws IOException { return s.getOutputStream(); }
        });
        s.setPassword(password); s.setTimeout(15000);
        try {
            s.connect(10000);
            if(repository.accepted()==null)throw new IOException("SSH did not establish a trusted host key");
            synchronized(this) {
                if (session != s || sessionGeneration != attemptGeneration) throw new IOException("SSH connection cancelled");
                EthernetAccess.require(cm,network);
                ethernetManager=cm;ethernetNetwork=network;ethernetConnection=true;
                verifiedEndpoint = host + ":" + port;
                verifiedFingerprint=repository.accepted();
            }
        } catch (Exception e) {
            boolean cancelled=session!=s || sessionGeneration!=attemptGeneration;
            s.disconnect();if(session==s)close();
            if(!cancelled && repository.rejected()!=null){
                if(trust.hasExpected() || repository.accepted()!=null)throw new IOException("SSH key changed or differs from the expected key. Connection blocked; inspect the HU before forgetting its saved key.");
                throw new HostKeyRequired(repository.rejected());
            }
            if(e instanceof JSchException && e.getMessage()!=null && e.getMessage().startsWith("Auth fail"))throw new IOException("SSH login was refused. The HU may use a different password; enter custom credentials in Advanced settings. No alternate passwords were tried.");
            throw e;
        }
    }
    String read(String command) throws Exception {
        Result result=execute(command,null,15000);
        return "Exit: "+result.exitCode()+"\n"+result.output()+(result.stderr().isEmpty()?"":"\nSTDERR:\n"+result.stderr());
    }
    private record NodeCache(long generation,Result result){}
    private volatile NodeCache nodeCache;
    Result execute(String command,byte[] stdin,int timeoutMillis)throws Exception{
        boolean identify=stdin==null && BootstrapPreflight.NODE_PROBE.equals(command);
        long epoch=sessionGeneration;
        NodeCache cached=nodeCache;
        if(identify && cached!=null && cached.generation()==epoch && isEthernetConnection()){
            requireEthernet();
            if(epoch==sessionGeneration)return cached.result();
            throw new IOException("SSH connection changed");
        }
        if(QnxReadCommands.allowed(command,true))throw new IOException("Firmware bytes require the bounded streaming reader");
        ByteArrayOutputStream output=new ByteArrayOutputStream(),error=new ByteArrayOutputStream();
        java.util.concurrent.atomic.AtomicLong bytes=new java.util.concurrent.atomic.AtomicLong();
        int code;
        try{code=runCommand(command,stdin,limited(output,bytes,65536),limited(error,bytes,65536),timeoutMillis);}
        catch(Exception e){commandObserver.accept(commandLabel(command),new Result(-1,output.toString("UTF-8"),error.toString("UTF-8")+"\n"+e.getClass().getSimpleName()+": "+e.getMessage()));throw e;}
        Result result=new Result(code,output.toString("UTF-8"),error.toString("UTF-8"));
        if(identify && code==0 && epoch==sessionGeneration && isEthernetConnection()){
            BootstrapPreflight.omapCommand(result.output());
            nodeCache=new NodeCache(epoch,result);
        }
        String label=commandLabel(command);commandObserver.accept(label,label.contains("HMI_MEMORY")||label.contains("SYSTEM_MEMORY")?new Result(code,MemorySummary.compact(result.output()),result.stderr()):result);return result;
    }
    Result streamRead(String command,OutputStream target,long limit,int timeoutMillis)throws Exception{
        if(!QnxReadCommands.allowed(command,true))throw new IOException("Only fixed firmware reads may stream over SSH");
        if(limit<1 || limit>128L*1024*1024)throw new IOException("Invalid firmware read limit");
        ByteArrayOutputStream error=new ByteArrayOutputStream();
        int code;
        try{code=runCommand(command,null,limited(target,new java.util.concurrent.atomic.AtomicLong(),limit),limited(error,new java.util.concurrent.atomic.AtomicLong(),8192),timeoutMillis);}
        catch(Exception e){commandObserver.accept(commandLabel(command),new Result(-1,"[firmware stream omitted]",error.toString("UTF-8")+"\n"+e.getClass().getSimpleName()+": "+e.getMessage()));throw e;}
        Result result=new Result(code,"[firmware bytes streamed into a hash; not logged]",error.toString("UTF-8"));
        commandObserver.accept(commandLabel(command),result);return result;
    }
    void noteFailure(String phase,Exception error){commandObserver.accept(phase,new Result(-1,"",error.getClass().getSimpleName()+": "+error.getMessage()));}
    private static OutputStream limited(OutputStream target,java.util.concurrent.atomic.AtomicLong bytes,long limit){
        return new OutputStream(){
            public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
            public void write(byte[] data,int offset,int length)throws IOException{
                synchronized(bytes){if(length>limit-bytes.get())throw new IOException("SSH output limit reached");bytes.addAndGet(length);target.write(data,offset,length);}
            }
        };
    }
    private int runCommand(String command,byte[] stdin,OutputStream output,OutputStream error,int timeoutMillis)throws Exception{
        Session s=session;
        if(s==null || !s.isConnected())throw new IOException("Connect first");
        if(command==null || command.isEmpty())throw new IllegalArgumentException("Command is required");
        if(stdin==null)stdin=new byte[0];
        requireEthernet();
        if(stdin.length>128*1024)throw new IllegalArgumentException("Input limit is 128 KiB");
        if(timeoutMillis<1 || timeoutMillis>120000)throw new IllegalArgumentException("Timeout must be between 1 and 120000 ms");
        AtomicReference<IOException> failure=new AtomicReference<>();
        ChannelExec channel=(ChannelExec)s.openChannel("exec");
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        try{
            channel.setCommand(command);channel.setInputStream(new ByteArrayInputStream(stdin));
            channel.setOutputStream(observed(output,failure));channel.setErrStream(observed(error,failure));
            channel.connect(Math.min(timeoutMillis,8000));
            while(!channel.isClosed()){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("SSH command interrupted");
                if(failure.get()!=null)throw failure.get();
                if(System.nanoTime()>=deadline)throw new IOException("SSH command timed out; remote completion unknown");
                Thread.sleep(50);
            }
            if(failure.get()!=null)throw failure.get();
            int code=channel.getExitStatus();if(code<0)throw new IOException("SSH command ended without an exit status");
            return code;
        }finally{channel.disconnect();}
    }
    private static OutputStream observed(OutputStream target,AtomicReference<IOException> failure){
        return new OutputStream(){
            public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
            public void write(byte[] data,int offset,int length)throws IOException{
                try{target.write(data,offset,length);}catch(IOException e){failure.compareAndSet(null,e);throw e;}
            }
        };
    }
    private static String commandLabel(String command){
        if(BootstrapPreflight.NODE_PROBE.equals(command))return "node identification";
        for(int i=0;i<QnxReadCommands.NETWORK_NAMES.length;i++)if(QnxReadCommands.entryNetworkCommand(i).equals(command))return "SSH entry node: network "+QnxReadCommands.NETWORK_NAMES[i];
        for(boolean remote:new boolean[]{false,true})for(QnxReadCommands.Kind kind:QnxReadCommands.Kind.values()){
            int count=QnxReadCommands.itemCount(kind);
            for(int index=0;index<count;index++)if(QnxReadCommands.command(remote,kind,index).equals(command))return (remote?"hu-omap via hu-jacinto: ":"hu-omap: ")+kind+" "+index;
        }
        return "built-in SSH operation [script/input not logged]";
    }

    void uploadRam(File source,String remoteDirectory,String leaf,int maxBytes)throws Exception {
        requireWiredInstall();
        StagingTarget target=StagingTarget.parse(remoteDirectory,leaf);
        if(source==null || !source.isFile())throw new IOException("Source file is unavailable");
        if(maxBytes<1 || maxBytes>32*1024*1024 || source.length()>maxBytes)throw new IOException("Upload exceeds size limit");
        Session current=session;
        if(current==null || !current.isConnected())throw new IOException("Connect first");
        if(sftpUnavailableFor!=current){
            try{uploadRamSftp(current,source,target.directory(),target.leaf(),maxBytes);return;}
            catch(SftpUnavailable unavailable){noteFailure("SFTP unavailable; using verified SSH streaming for this session",unavailable);}
        }
        uploadByShell(current,source,target,maxBytes);
    }
    private volatile Session noLocalHash;
    void uploadRecoveryProbe(byte[] payload,RecoveryRamTarget target)throws Exception {
        requireWiredInstall();
        if(payload==null || payload.length!=target.size() || payload.length>1024*1024)throw new IOException("Invalid diagnostic payload size");
        byte[] expected=MessageDigest.getInstance("SHA-256").digest(payload);
        StringBuilder digest=new StringBuilder();for(byte b:expected)digest.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        if(!digest.toString().equals(target.sha256()))throw new IOException("Diagnostic payload changed before transfer");
        Session current=session;
        boolean staged=false;
        if(target.payloadName()!=null && noLocalHash!=current){
            Result local=execute(target.stageExisting(),null,15000);
            if(local.exitCode()!=0)throw new IOException("Could not stage store file in HU RAM");
            staged=local.output().trim().equals("REUSED");
            if(local.output().trim().equals("UNSUPPORTED"))noLocalHash=current;
        }
        if(current!=session)throw new IOException("SSH connection changed");
        if(!staged)shellTransfer(current,target.upload(),payload,null,0,30000);
        MessageDigest verified=MessageDigest.getInstance("SHA-256");
        long size=shellTransfer(current,target.readback(),null,verified,payload.length,30000);
        if(size!=payload.length || !MessageDigest.isEqual(expected,verified.digest()))throw new IOException("RAM probe readback mismatch; probe was not executed");
    }
    void uploadTransportProbe(byte[] payload,TransportRamTarget target)throws Exception {
        requireWiredInstall();
        if(payload==null || payload.length!=target.size() || payload.length>1024*1024)throw new IOException("Invalid transport probe size");
        byte[] expected=MessageDigest.getInstance("SHA-256").digest(payload);
        StringBuilder digest=new StringBuilder();for(byte b:expected)digest.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        if(!digest.toString().equals(target.sha256()))throw new IOException("Transport probe changed before transfer");
        Session current=session;
        shellTransfer(current,target.upload(),payload,null,0,30000);
        MessageDigest verified=MessageDigest.getInstance("SHA-256");
        long size=shellTransfer(current,target.readback(),null,verified,payload.length,30000);
        if(size!=payload.length || !MessageDigest.isEqual(expected,verified.digest()))throw new IOException("Transport probe readback mismatch; not executed");
    }
    private static final class SftpUnavailable extends IOException {
        SftpUnavailable(Exception cause){super("SFTP subsystem could not be opened",cause);}
    }
    private ChannelSftp openTransferSftp(Session current)throws SftpUnavailable {
        ChannelSftp channel=null;
        try{
            channel=(ChannelSftp)current.openChannel("sftp");channel.connect(8000);return channel;
        }catch(Exception failure){
            if(channel!=null)channel.disconnect();sftpUnavailableFor=current;throw new SftpUnavailable(failure);
        }
    }
    /** Like v0.5: shell streaming when no SFTP subsystem exists, with private staging and bounded readback. */
    private void uploadByShell(Session current,File source,StagingTarget target,int maxBytes)throws Exception {
        byte[] local;
        try(InputStream input=new FileInputStream(source)){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int count;
            while((count=input.read(buffer))!=-1){if(count>maxBytes-bytes.size())throw new IOException("Source grew beyond upload limit");bytes.write(buffer,0,count);}
            local=bytes.toByteArray();
        }
        if(local.length!=source.length())throw new IOException("Source changed before upload");
        byte[] expected=MessageDigest.getInstance("SHA-256").digest(local);
        shellTransfer(current,target.shellCommand(true),local,null,0,180000);
        MessageDigest remote=MessageDigest.getInstance("SHA-256");
        long read=shellTransfer(current,target.shellCommand(false),null,remote,local.length,180000);
        if(read!=local.length || !MessageDigest.isEqual(expected,remote.digest()))throw new IOException("Shell upload readback did not match source");
    }
    interface CompanionTransfer {int size();String digest();String upload();String readback();}
    void uploadCompanionPayload(byte[] payload,CompanionTransfer target)throws Exception{
        requireWiredInstall();
        StringBuilder sourceHash=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(payload))sourceHash.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        if(payload.length!=target.size() || payload.length>8*1024*1024 || !sourceHash.toString().equals(target.digest()))throw new IOException("Companion payload differs");
        Session current=session;shellTransfer(current,target.upload(),payload,null,0,180000);
        MessageDigest digest=MessageDigest.getInstance("SHA-256");long size=shellTransfer(current,target.readback(),null,digest,payload.length,180000);
        StringBuilder remoteHash=new StringBuilder();for(byte b:digest.digest())remoteHash.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        if(size!=payload.length || !remoteHash.toString().equals(target.digest()))throw new IOException("Companion RAM readback mismatch; nothing launched");
    }
    private long shellTransfer(Session current,String command,byte[] stdin,MessageDigest sink,long outputLimit,int timeoutMillis)throws Exception {
        requireWiredInstall();
        if(current!=session)throw new IOException("SSH session changed before transfer");
        ChannelExec channel=(ChannelExec)current.openChannel("exec");
        ByteArrayOutputStream error=new ByteArrayOutputStream();long[] received={0};
        AtomicReference<IOException> failed=new AtomicReference<>();
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        ScheduledFuture<?> closer=CHANNEL_CLOSER.schedule(channel::disconnect,timeoutMillis,TimeUnit.MILLISECONDS);
        String label=stdin==null?"SSH staging readback":"SSH staging upload";
        try{
            channel.setCommand(command);
            if(stdin!=null)channel.setInputStream(new ByteArrayInputStream(stdin));
            channel.setOutputStream(observed(new OutputStream(){
                public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
                public void write(byte[] bytes,int offset,int length)throws IOException{
                    checkTransfer(deadline);
                    if(current!=session)throw new IOException("SSH session changed during transfer");
                    if(length>outputLimit-received[0])throw new IOException("Shell transfer output exceeds declared size");
                    received[0]+=length;if(sink!=null)sink.update(bytes,offset,length);
                }
            },failed));
            channel.setErrStream(observed(limited(error,new java.util.concurrent.atomic.AtomicLong(),8192),failed));
            channel.connect(8000);
            while(!channel.isClosed()){
                checkTransfer(deadline);if(current!=session)throw new IOException("SSH session changed during transfer");
                if(failed.get()!=null)throw failed.get();Thread.sleep(50);
            }
            if(failed.get()!=null)throw failed.get();checkTransfer(deadline);requireWiredInstall();
            int code=channel.getExitStatus();String stderr=error.toString("UTF-8").trim();
            commandObserver.accept(label,new Result(code,"[file bytes omitted; output bytes="+received[0]+"]",stderr));
            if(code!=0)throw new IOException("Shell transfer failed (exit "+code+")"+(stderr.isEmpty()?"":": "+stderr));
            return received[0];
        }catch(Exception failure){
            commandObserver.accept(label,new Result(-1,"[file bytes omitted]",error.toString("UTF-8")+"\n"+failure.getClass().getSimpleName()+": "+failure.getMessage()));throw failure;
        }finally{closer.cancel(false);channel.disconnect();}
    }

    private void uploadRamSftp(Session s, File source, String remoteDirectory, String leaf, int maxBytes) throws Exception {
        ChannelSftp ch = openTransferSftp(s);
        long deadline = System.nanoTime() + 30_000_000_000L;
        AtomicReference<IOException> transferFailure = new AtomicReference<>();
        ScheduledFuture<?> closer = CHANNEL_CLOSER.schedule(ch::disconnect, 30, TimeUnit.SECONDS);
        try {
            checkTransfer(deadline);
            checkTransfer(deadline);
            SftpATTRS directoryAttrs = ch.lstat(remoteDirectory);
            if (directoryAttrs.isLink() || !directoryAttrs.isDir()) throw new IOException("Staging path is not a real directory");
            if (directoryAttrs.getUId() != 0 || (directoryAttrs.getPermissions() & 0077) != 0)
                throw new IOException("Staging directory ownership or permissions are unsafe");
            String suffix = remoteDirectory.substring(remoteDirectory.lastIndexOf('/'));
            String resolvedDirectory = ch.realpath(remoteDirectory);
            if (!resolvedDirectory.equals("/fs/sda0/opt" + suffix)
                    && !resolvedDirectory.equals("/net/hu-omap/fs/sda0/opt" + suffix))
                throw new IOException("Staging directory resolves outside the approved paths");
            String target = remoteDirectory + "/" + leaf;
            try {
                SftpATTRS existing = ch.lstat(target);
                if (existing.isLink()) throw new IOException("Refusing to replace a symbolic link");
                throw new IOException("Staging file already exists");
            } catch (SftpException e) {
                if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e;
            }
            MessageDigest localDigest = MessageDigest.getInstance("SHA-256");
            long expectedLength = source.length();
            final long[] uploaded = {0};
            try (InputStream raw = new FileInputStream(source)) {
                InputStream bounded = new FilterInputStream(raw) {
                    private void beforeRead() throws IOException { checkTransfer(deadline); }
                    private void counted(long n) throws IOException {
                        if (n > 0) {
                            uploaded[0] += n;
                            if (uploaded[0] > maxBytes) throw new IOException("Upload exceeds size limit");
                        }
                    }
                    @Override public int read() throws IOException {
                        beforeRead(); int b = super.read(); counted(b < 0 ? 0 : 1);
                        if (b >= 0) localDigest.update((byte)b);
                        return b;
                    }
                    @Override public int read(byte[] b, int off, int len) throws IOException {
                        beforeRead(); int n = super.read(b, off, len); counted(n);
                        if (n > 0) localDigest.update(b, off, n);
                        return n;
                    }
                };
                ch.put(bounded, target, new SftpProgressMonitor() {
                    public void init(int op, String src, String dst, long max) { }
                    public boolean count(long count) {
                        try { checkTransfer(deadline); return true; }
                        catch (IOException e) { transferFailure.compareAndSet(null, e); return false; }
                    }
                    public void end() { }
                }, ChannelSftp.OVERWRITE);
            }
            IOException failure = transferFailure.get();
            if (failure != null) throw failure;
            if (uploaded[0] != expectedLength) throw new IOException("Source changed during upload");
            checkTransfer(deadline);
            MessageDigest remoteDigest = MessageDigest.getInstance("SHA-256");
            final long[] downloaded = {0};
            OutputStream verified = new OutputStream() {
                public void write(int b) throws IOException {
                    checkTransfer(deadline);
                    if (downloaded[0] >= maxBytes) throw new IOException("Remote readback exceeds size limit");
                    remoteDigest.update((byte)b);
                    downloaded[0]++;
                }
                public void write(byte[] b, int off, int len) throws IOException {
                    checkTransfer(deadline);
                    if (len > maxBytes - downloaded[0]) throw new IOException("Remote readback exceeds size limit");
                    remoteDigest.update(b, off, len);
                    downloaded[0] += len;
                }
            };
            ch.get(target, verified);
            checkTransfer(deadline);
            if (downloaded[0] != expectedLength || !MessageDigest.isEqual(localDigest.digest(), remoteDigest.digest()))
                throw new IOException("Remote upload readback did not match source");
        } finally { closer.cancel(false); ch.disconnect(); }
    }

    void verifyInstallParents(boolean throughOmap) throws Exception {
        requireWiredInstall();Session s=session;
        if(s==null || !s.isConnected())throw new IOException("Connect first");
        if(sftpUnavailableFor==s){verifyInstallParentsShell(throughOmap);return;}
        String prefix=throughOmap?"/net/hu-omap":"";
        ChannelSftp ch;
        try{ch=openTransferSftp(s);}catch(SftpUnavailable failure){noteFailure("SFTP unavailable; checking parents through SSH",failure);verifyInstallParentsShell(throughOmap);return;}
        ScheduledFuture<?> closer=CHANNEL_CLOSER.schedule(ch::disconnect,15,TimeUnit.SECONDS);
        try {
            String[] paths={"/fs","/fs/sda0","/fs/sda0/opt","/fs/sda0/opt/hmi","/fs/sda0/opt/hmi/ID5","/fs/sda0/opt/hmi/ID5/data","/fs/sda0/opt/hmi/ID5/data/ro","/fs/sda0/opt/hmi/ID5/data/ro/Plugins","/var","/var/opt"};
            for(String path:paths){
                SftpATTRS attrs=ch.lstat(prefix+path);
                if("/var".equals(path) && attrs.isLink()){
                    if(!"/fs/sda1".equals(ch.readlink(prefix+"/var"))) throw new IOException("Unexpected /var symlink");
                    continue;
                }
                // This HU's application directories are root-owned and group-writable (0775).
                if(attrs.isLink() || !attrs.isDir() || attrs.getUId()!=0 || (attrs.getPermissions()&0002)!=0)
                    throw new IOException("Unsafe installation parent: "+path);
            }
            try{
                SftpATTRS state=ch.lstat(prefix+"/var/opt/nbtpm");
                if(state.isLink() || !state.isDir() || state.getUId()!=0 || (state.getPermissions()&0022)!=0)throw new IOException("Unsafe manager state directory");
            }catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)throw e;}
        }finally{closer.cancel(false);ch.disconnect();}
    }

    private void verifyInstallParentsShell(boolean throughOmap) throws Exception {
        String script = """
            set -eu
            [ "$(uname -s)" = QNX ] || exit 40
            case "$(uname -n)" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac
            var_link=$(ls -ld /var)
            case "$var_link" in
                *"-> /fs/sda1") ;;
                *) [ -d /var ] && [ ! -L /var ] || exit 47 ;;
            esac
            for p in /fs /fs/sda0 /fs/sda0/opt /fs/sda0/opt/hmi /fs/sda0/opt/hmi/ID5 /fs/sda0/opt/hmi/ID5/data /fs/sda0/opt/hmi/ID5/data/ro /fs/sda0/opt/hmi/ID5/data/ro/Plugins /var/opt; do
                [ -d "$p" ] && [ ! -L "$p" ] || exit 45
            done
            echo PARENTS_OK
            """;
        Result result = execute(throughOmap ? "on -f /net/hu-omap/ /bin/sh -s" : "/bin/sh -s", script.getBytes(java.nio.charset.StandardCharsets.US_ASCII), 15000);
        if (result.exitCode() != 0 || !result.output().contains("PARENTS_OK"))
            throw new IOException("Installation parents were not verified over the shell");
    }

    byte[] readRemoteFile(String path, int maxBytes) throws Exception {
        if (path == null || !path.matches("(?:/net/hu-omap)?(?:/var/opt/nbtpm-stage-[0-9a-f]{32}/(?:bootstrap\\.npm|state\\.txt)|/var/opt/nbtpm-bootstrap-[0-9a-f]{32}\\.state|/fs/sda0/opt/nbtpm/bootstrap\\.npm)"))
            throw new IllegalArgumentException("Invalid reconciliation path");
        if (maxBytes < 1 || maxBytes > 8192) throw new IllegalArgumentException("Read limit must be between 1 and 8192 bytes");
        Session s = session;
        if (s == null || !s.isConnected()) throw new IOException("Connect first");
        ChannelSftp ch = (ChannelSftp)s.openChannel("sftp");
        long deadline = System.nanoTime() + 15_000_000_000L;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ScheduledFuture<?> closer = CHANNEL_CLOSER.schedule(ch::disconnect, 15, TimeUnit.SECONDS);
        try {
            ch.connect(8000);
            checkTransfer(deadline);
            String directory = path.substring(0,path.lastIndexOf('/'));
            SftpATTRS parentAttrs = ch.lstat(directory);
            if(parentAttrs.isLink() || !parentAttrs.isDir() || parentAttrs.getUId()!=0 || (parentAttrs.getPermissions()&(directory.contains("nbtpm-stage-")?0077:0022))!=0)
                throw new IOException("Unsafe reconciliation directory");
            String real = ch.realpath(directory);
            String relative = directory.startsWith("/net/hu-omap/") ? directory.substring("/net/hu-omap".length()) : directory;
            if(!real.equals(relative) && !real.equals("/net/hu-omap"+relative)) throw new IOException("Reconciliation path resolves outside its staging directory");
            SftpATTRS attrs = ch.lstat(path);
            if (attrs.isLink() || !attrs.isReg() || attrs.getUId()!=0 || (attrs.getPermissions()&0077)!=0) throw new IOException("Reconciliation target is not a private regular file");
            if (attrs.getSize() > maxBytes) throw new IOException("Remote file exceeds read limit");
            OutputStream bounded = new OutputStream() {
                public void write(int b) throws IOException {
                    checkTransfer(deadline);
                    if (bytes.size() >= maxBytes) throw new IOException("Remote file exceeds read limit");
                    bytes.write(b);
                }
                public void write(byte[] b, int off, int len) throws IOException {
                    checkTransfer(deadline);
                    if (len > maxBytes - bytes.size()) throw new IOException("Remote file exceeds read limit");
                    bytes.write(b, off, len);
                }
            };
            ch.get(path, bounded);
            checkTransfer(deadline);
            return bytes.toByteArray();
        } finally { closer.cancel(false); ch.disconnect(); }
    }

    ChannelSftp openReportChannel() throws Exception {
        Session current=session;
        if(current==null || !current.isConnected())throw new IOException("Connect first");
        return (ChannelSftp)current.openChannel("sftp");
    }
    long generation() { return sessionGeneration; }
    boolean isEthernetConnection(){return isConnected() && ethernetConnection;}
    private void requireEthernet()throws IOException{
        ConnectivityManager cm=ethernetManager;Network network=ethernetNetwork;
        if(!ethernetConnection || cm==null || network==null)throw new IOException("Commands require a verified ENET SSH connection");
        EthernetAccess.require(cm,network);
    }
    void requireWiredInstall()throws IOException{
        if(!isConnected() || !ethernetConnection)throw new IOException("Initial installation requires a verified ENET SSH session");
        requireEthernet();
    }
    String verifiedEndpoint() { return verifiedEndpoint; }
    String verifiedFingerprint(){return verifiedFingerprint;}

    private static void checkTransfer(long deadline) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("SSH transfer interrupted");
        if (System.nanoTime() >= deadline) throw new InterruptedIOException("SSH transfer timed out");
    }

    boolean isConnected() { Session s=session; return s!=null && s.isConnected(); }
    public synchronized void close() {
        Session s=session;
        session=null;
        Socket socket=wiredSocket;
        wiredSocket=null;
        // JSch does not own the socket yet while SocketFactory.connect is pending.
        if(socket!=null && (s==null || !s.isConnected()))try{socket.close();}catch(IOException ignored){}
        nodeCache=null;noLocalHash=null;sftpUnavailableFor=null; verifiedEndpoint = "";verifiedFingerprint=""; ethernetConnection=false;ethernetManager=null;ethernetNetwork=null; sessionGeneration++;
        try{if(s!=null)s.disconnect();}
        finally{if(socket!=null)try{socket.close();}catch(IOException ignored){}}
    }
}
