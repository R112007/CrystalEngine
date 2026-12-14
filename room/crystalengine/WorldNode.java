package crystalengine;

import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Only JDK values cross the class loader boundary. Each visit has a fresh link. */
public interface WorldNode{
    record Frame(byte[] data, boolean reliable){}

    final class Link{
        public final String address;
        public volatile boolean owner;
        public final ConcurrentLinkedQueue<Frame> output = new ConcurrentLinkedQueue<>();
        public final AtomicInteger queued = new AtomicInteger();
        public volatile boolean accepted, closed;
        public volatile String destination;

        public Link(String address, boolean owner){
            this.address = address;
            this.owner = owner;
        }
    }

    CompletableFuture<Void> start(Path root, String id, Path source, java.util.Map<String, WorldNode> worlds, int port);
    CompletableFuture<Void> barrier();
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
