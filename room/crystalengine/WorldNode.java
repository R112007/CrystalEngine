package crystalengine;

import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Only JDK values cross the class loader boundary. Each visit has a fresh link. */
public interface WorldNode{
    final class Frame{
        private final byte[] data;
        private final boolean reliable;
        public Frame(byte[] data, boolean reliable){
            this.data = data;
            this.reliable = reliable;
        }
        public byte[] data(){ return data; }
        public boolean reliable(){ return reliable; }
    }

    final class Link{
        public final String address;
        public volatile boolean owner;
        public final ConcurrentLinkedQueue<Frame> output = new ConcurrentLinkedQueue<>();
        public final AtomicInteger queued = new AtomicInteger();
        public volatile boolean accepted, closed, transferred;
        public volatile String destination;

        public Link(String address, boolean owner){
            this.address = address;
            this.owner = owner;
        }
    }

    final class Launch{
        public final String key, schematic, cargo;
        public final int origin;
        public Launch(String key, int origin, String schematic, String cargo){
            this.key = key;
            this.origin = origin;
            this.schematic = schematic;
            this.cargo = cargo;
        }
    }

    /** Append-only achievements. Joining the room and publishing use the same lock
     * so that a concurrent unlock cannot slip between replay and subscription. */
    final class Progress{
        private final java.util.Set<String> keys = new java.util.TreeSet<>();
        private final java.util.List<WorldNode> listeners = new java.util.ArrayList<>();
        private final java.util.Map<String, Integer> paid = new java.util.TreeMap<>();
        private final Path file;
        private boolean dirty;
        public final java.util.List<String> mapOrder = new java.util.concurrent.CopyOnWriteArrayList<>();
        public final java.util.Map<String, String> standby = new ConcurrentHashMap<>();
        public final java.util.Set<String> blocked = ConcurrentHashMap.newKeySet();
        public java.util.function.Function<Launch, CompletableFuture<String>> open;

        public Progress(Path root) throws java.io.IOException{
            file = root.resolve("data/campaign.txt");
            if(Files.exists(file)) for(String line : Files.readAllLines(file)){
                if(!line.startsWith("paid\t")){
                    keys.add(line);
                    continue;
                }
                int split = line.lastIndexOf('\t');
                if(split <= 5) continue;
                try{
                    int amount = Integer.parseInt(line.substring(split + 1));
                    if(amount > 0) paid.put(line.substring(5, split), amount);
                }catch(NumberFormatException ignored){}
            }
            Path captures = root.resolve("captured.txt");
            if(Files.exists(captures)) dirty = keys.addAll(Files.readAllLines(captures));
            Path host = root.resolve("host-progress.txt");
            if(Files.exists(host)) for(String line : Files.readAllLines(host)){
                String[] fields = line.split("\t", 3);
                if(fields.length != 3 || !fields[0].equals("paid")) continue;
                try{
                    setPaid(fields[1], Math.max(paid(fields[1]), Integer.parseInt(fields[2])));
                }catch(NumberFormatException ignored){}
            }
        }

        public synchronized int paid(String key){ return paid.getOrDefault(key, 0); }

        public synchronized void setPaid(String key, int amount){
            if(amount == paid(key)) return;
            if(amount == 0) paid.remove(key);
            else paid.put(key, amount);
            dirty = true;
            for(var node : listeners) node.researchProgress(key, amount);
        }

        public synchronized void sendPaid(java.util.function.BiConsumer<String, Integer> send){
            paid.forEach(send);
        }

        public synchronized boolean contains(String key){ return keys.contains(key); }

        public synchronized void add(String key){
            if(!keys.add(key)) return;
            dirty = true;
            for(var node : listeners) apply(node, key);
        }

        public synchronized void subscribe(WorldNode node){
            for(String key : keys) apply(node, key);
            listeners.add(node);
        }

        private void apply(WorldNode node, String key){
            String[] parts = key.split("\\t", 3);
            if(parts.length != 3) return;
            if(parts[0].equals("capture")){
                try{ node.capture(parts[1], Integer.parseInt(parts[2])); }
                catch(NumberFormatException ignored){}
            }else if(parts[0].equals("unlock")) node.unlock(parts[1], parts[2]);
        }

        public synchronized void flush() throws java.io.IOException{
            if(!dirty) return;
            Path temp = file.resolveSibling("campaign.tmp");
            var lines = new java.util.ArrayList<>(keys);
            paid.forEach((key, amount) -> lines.add("paid\t" + key + "\t" + amount));
            Files.write(temp, lines);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        }
    }

    /** Immutable campaign location published after loading, empty for custom maps. */
    String sectorKey();
    String sectorSnapshot();
    void launching(Launch launch);
    void refreshMaps();
    void configure(Progress progress, String owner, Object context);
    CompletableFuture<Void> start(Path root, String id, Path source, java.util.Map<String, WorldNode> worlds, int port);
    CompletableFuture<Void> barrier();
    void researchProgress(String key, int amount);
    void unlock(String type, String name);
    void capture(String planet, int sector);
    void ban(String value, boolean ip, boolean banned);
    void admin(String uuid, String usid, boolean grant);
    CompletableFuture<Boolean> deliver(String item, int amount);
    void broadcast(String message);
    void join(Link link, byte[] handshake, boolean transfer);
    void receive(Link link, byte[] data);
    void leave(Link link);
    void message(Link link, String text);
    byte[] discovery();
    CompletableFuture<Void> stop();
}
