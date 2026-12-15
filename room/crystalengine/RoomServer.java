package crystalengine;

import arc.net.*;
import arc.util.Ratekeeper;
import mindustry.net.ArcNetProvider.PacketSerializer;
import crystalengine.WorldNode.*;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static mindustry.Vars.*;

/** One public ArcNet endpoint. Only the selector thread changes routing. */
public final class RoomServer implements NetListener{
    private final Map<String, WorldNode> worlds = new ConcurrentSkipListMap<>();
    private final Server server = new Server(256 * 1024, 16384, new PacketSerializer(){
        public Object read(ByteBuffer buffer){
            if(!buffer.hasRemaining() || buffer.get(buffer.position()) == -2) return super.read(buffer);
            // Defer deserialization until the correct world's entity registry is available.
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            return bytes;
        }
    });
    private WorldNode entryWorld;
    private volatile boolean running = true;
    private final String owner;
    private final boolean managed;
    private final Object context;
    private final java.util.function.Supplier<ClassLoader> loaders;

    public RoomServer(String owner, Object context, java.util.function.Supplier<ClassLoader> loaders){
        this.owner = owner;
        this.managed = owner != null;
        this.context = context;
        this.loaders = loaders;
    }

    public void shutdown(){ running = false; }
    private boolean ownerConnected;

    public static void main(String[] args){
        try{
            new RoomServer(System.getenv("CRYSTAL_OWNER"), null, null).run(Paths.get(args[0]).toAbsolutePath(), Integer.parseInt(args[1]), () -> {});
            System.exit(0);
        }catch(Throwable error){
            error.printStackTrace();
            System.exit(1);
        }
    }

    private ClassLoader desktopLoader() throws Exception{
        String[] paths = System.getProperty("java.class.path").split(File.pathSeparator);
        URL[] urls = new URL[paths.length];
        for(int i = 0; i < paths.length; i++) urls[i] = new File(paths[i]).toURI().toURL();
        // Isolate Vars, Groups, Arc globals and mod statics. Share only the bridge.
        return new URLClassLoader(urls, RoomServer.class.getClassLoader().getParent()){
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException{
                if(name.equals(WorldNode.class.getName()) || name.startsWith(WorldNode.class.getName() + "$")){
                    return RoomServer.class.getClassLoader().loadClass(name);
                }
                return super.loadClass(name, resolve);
            }
        };
    }

    private WorldNode createWorld() throws Exception{
        ClassLoader loader = loaders == null ? desktopLoader() : loaders.get();
        Thread thread = Thread.currentThread();
        ClassLoader old = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try{
            return (WorldNode)loader.loadClass("crystalengine.Simulation").getConstructor().newInstance();
        }finally{
            thread.setContextClassLoader(old);
        }
    }

    public void run(Path root, int port, Runnable onReady) throws Exception{
        Files.createDirectories(root.resolve("data"));
        try(var channel = java.nio.channels.FileChannel.open(root.resolve("data/room.lock"),
            StandardOpenOption.CREATE, StandardOpenOption.WRITE); var lock = channel.tryLock()){
            if(lock == null) throw new IOException("Room already running");
            boolean local = managed && Files.exists(root.resolve("host-progress.txt"));
            var catalog = new RoomCatalog(new arc.files.Fi(root.toFile()), local);
            if(catalog.entry == null) throw new IOException("No enabled .msav files in " + root);
            for(String id : catalog.files.keySet()){
                if(!catalog.disabled.contains(id)) worlds.put(id, createWorld());
            }
            Progress progress = new Progress(root);
            progress.mapOrder.addAll(worlds.keySet());
            Path manifest = root.resolve("standby.txt");
            if(managed && Files.exists(manifest)){
                for(String line : Files.readAllLines(manifest)){
                    String[] pair = line.split("\\t");
                    if(pair.length == 1) progress.blocked.add(pair[0]);
                    else if(pair[1].matches("sector-[0-9]+-[0-9]+")) progress.standby.put(pair[0], pair[1]);
                }
            }
            entryWorld = worlds.get(catalog.entry);
            for(var entry : worlds.entrySet()){
                String id = entry.getKey();
                entry.getValue().configure(progress, owner, context);
                entry.getValue().start(root, id, local ? root.resolve(id + ".msav") : catalog.files.get(id).file().toPath(),
                    Collections.unmodifiableMap(worlds), port).get(120, TimeUnit.SECONDS);
            }
            for(var node : worlds.values()) node.barrier().get(10, TimeUnit.SECONDS);
            progress.flush();
            var worker = Executors.newSingleThreadExecutor();
            progress.open = request -> CompletableFuture.supplyAsync(() -> {
                try{
                    if(!running) throw new IOException("Room closing");
                    for(var node : worlds.values()) if(request.key.equals(node.sectorKey())) throw new IOException("Already open");
                    String saved = progress.standby.get(request.key);
                    if((saved == null) != (request.schematic != null)) throw new IOException("Sector changed");
                    String id = saved == null ? "sector-" + UUID.randomUUID().toString().substring(0, 8) : saved;
                    if(catalog.files.containsKey(id) || worlds.containsKey(id) || (!(local && saved != null) && Files.exists(root.resolve("data").resolve(id))))
                        throw new IOException("Duplicate map " + id);
                    WorldNode node = createWorld();
                    node.configure(progress, owner, context);
                    node.launching(request);
                    node.start(root, id, root.resolve(id + ".msav"), Collections.unmodifiableMap(worlds), port).get(120, TimeUnit.SECONDS);
                    node.barrier().get(10, TimeUnit.SECONDS);
                    worlds.put(id, node);
                    progress.mapOrder.add(id);
                    progress.standby.remove(request.key);
                    for(var world : worlds.values()) world.refreshMaps();
                    return id;
                }catch(Exception error){
                    throw new CompletionException(error);
                }
            }, worker);
            server.setMulticast(multicastGroup, multicastPort);
            server.setDiscoveryHandler((address, handler) -> handler.respond(ByteBuffer.wrap(entryWorld.discovery())));
            server.addListener(this);
            server.bind(port, port);
            System.out.println("CRYSTAL_READY " + port + " " + worlds.keySet());
            Thread input = new Thread(() -> {
                try{
                    var reader = new BufferedReader(new InputStreamReader(System.in));
                    String line;
                    while((line = reader.readLine()) != null){
                        if(line.equals("stop")){ running = false; return; }
                    }
                }catch(IOException ignored){}
                if(managed) running = false;
            });
            input.setDaemon(true);
            if(context == null) input.start();
            onReady.run();
            ClajRelay relay = null;
            if(context == null && System.getenv("CRYSTAL_CLAJ") != null){
                try{
                    relay = new ClajRelay(this, System.getenv("CRYSTAL_CLAJ_JAR"));
                    relay.open(System.getenv("CRYSTAL_CLAJ"), System.getenv("CRYSTAL_CLAJ_VERSION"));
                }catch(Exception | LinkageError failure){
                    failure.printStackTrace();
                    System.out.println("CRYSTAL_CLAJ_END initialization failed");
                }
            }
            try{
                long ownerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
                while(running){
                    if(managed && !ownerConnected && System.nanoTime() > ownerDeadline) break;
                    server.update(5);
                    progress.flush();
                    for(Connection c : server.getConnections()) pump(c);
                    if(relay != null) relay.update();
                }
            }finally{
                running = false;
                server.close();
                worker.shutdown();
                worker.awaitTermination(135, TimeUnit.SECONDS);
                if(relay != null){
                    try{ relay.close(); }catch(Exception e){ e.printStackTrace(); }
                }
                // Flush inbound commands, deliveries and any returned inventory before saving.
                for(int i = 0; i < 3; i++){
                    CompletableFuture.allOf(worlds.values().stream().map(WorldNode::barrier)
                        .toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
                }
                progress.flush();
                CompletableFuture.allOf(worlds.values().stream().map(WorldNode::stop)
                    .toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
            }
        }
    }

    void pump(Connection c){
        if(c.getArbitraryData() instanceof Visit visit) visit.pump();
    }

    public void connected(Connection c){
        c.setArbitraryData(new Visit(c));
    }

    public void disconnected(Connection c, DcReason reason){
        if(c.getArbitraryData() instanceof Visit visit) visit.detach();
    }

    public void received(Connection c, Object object){
        if(object instanceof byte[] bytes && c.getArbitraryData() instanceof Visit visit) visit.accept(bytes);
    }

    private final class Visit{
        final Connection socket;
        final Ratekeeper rate = new Ratekeeper();
        final String address;

        byte[] hello;
        WorldNode current = entryWorld, next;
        Link active, pending;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

        Visit(Connection socket){
            this.socket = socket;
            InetAddress remote = socket.getRemoteAddressTCP().getAddress();
            address = remote.getHostAddress();
            active = new Link(address, false);
        }

        void accept(byte[] bytes){
            if(!rate.allow(3000, 300)){
                socket.close(DcReason.closed);
            }else if(hello == null){
                hello = bytes;
                current.join(active, hello, false);
            }else if(pending == null && active.accepted){
                current.receive(active, bytes);
            }
        }

        void pump(){
            if(!active.accepted && System.nanoTime() > deadline){
                socket.close(DcReason.timeout);
                return;
            }
            // World data can be queued before the login handler returns. Wait until
            // replies can be routed, otherwise a fast local client's confirm is dropped.
            if(!active.accepted && !active.closed) return;
            if(active.owner && active.accepted) ownerConnected = true;
            String target = active.destination;
            if(target != null && pending == null && !active.closed){
                next = worlds.get(target);
                if(next == null || next == current){
                    active.destination = null;
                    current.message(active, "[scarlet]Unknown world.[] /world");
                }else{
                    pending = new Link(address, active.owner);
                    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    next.join(pending, hello, true);
                }
            }
            if(pending != null){
                if(pending.closed || System.nanoTime() > deadline){
                    next.leave(pending);
                    pending = null;
                    active.destination = null;
                    current.message(active, "[scarlet]Transfer failed.");
                }else if(pending.accepted && !active.closed){
                    active.transferred = true;
                    current.leave(active);
                    active = pending;
                    current = next;
                    pending = null;
                }
            }
            while(socket.isConnected() && socket.getTcpWriteBufferSize() < 64 * 1024){
                Frame frame = active.output.poll();
                if(frame == null) break;
                active.queued.addAndGet(-frame.data().length);
                ByteBuffer buffer = ByteBuffer.wrap(frame.data());
                if(frame.reliable()) socket.sendTCP(buffer);
                else socket.sendUDP(buffer);
            }
            if(active.closed && active.output.isEmpty() && socket.getTcpWriteBufferSize() == 0) socket.close(DcReason.closed);
        }

        void detach(){
            current.leave(active);
            if(pending != null) next.leave(pending);
            if(active.owner) running = false;
        }
    }
}
