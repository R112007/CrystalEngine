package crystalengine;

import arc.func.Cons;
import arc.net.*;
import arc.util.io.*;
import java.io.*;
import java.lang.reflect.*;
import java.net.URLClassLoader;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;

/** Optional desktop adapter. Only the host-selected CLaJ jar supplies protocol classes. */
final class ClajRelay implements NetListener, AutoCloseable{
    private final RoomServer room;
    private final URLClassLoader loader;
    private final ArrayBlockingQueue<Runnable> events = new ArrayBlockingQueue<>(1024);
    private final Set<Connection> connections = new HashSet<>();
    private Client proxy;
    private volatile boolean closing;

    ClajRelay(RoomServer room, String jar) throws IOException{
        this.room = room;
        loader = new URLClassLoader(new java.net.URL[]{new File(jar).toURI().toURL()}, getClass().getClassLoader());
    }

    private Class<?> type(String name) throws Exception{
        return loader.loadClass("com.xpdustry.claj." + name);
    }

    void open(String address, String version) throws Exception{
        var uri = new java.net.URI("claj://" + address);
        if(uri.getHost() == null || uri.getPort() <= 0 || uri.getPort() > 65535) throw new IOException("Invalid relay address");
        type("common.ClajPackets").getMethod("init").invoke(null);
        Class<?> payload = type("common.packets.ConnectionPayloadPacket");
        Field object = payload.getField("object"), serializer = payload.getField("serializer");
        serializer.set(null, Proxy.newProxyInstance(loader, new Class<?>[]{serializer.getType()}, (p, method, args) -> {
            if(method.getName().equals("read")){
                ByteBuffer buffer = ((ByteBufferInput)args[1]).buffer;
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                object.set(args[0], bytes);
            }else if(method.getName().equals("write")){
                ((ByteBufferOutput)args[1]).buffer.put((ByteBuffer)object.get(args[0]));
            }
            return null;
        }));
        Object game = type("common.status.ClajType").getMethod("of", String.class).invoke(null, "Mindustry");
        Object protocol = type("common.status.ClajVersion").getMethod("of", String.class).invoke(null, version);
        Class<?> provider = type("api.ClajProvider"), client = type("api.ClajProxy");
        Object callbacks = Proxy.newProxyInstance(loader, new Class<?>[]{provider}, (p, method, args) -> {
            switch(method.getName()){
                case "getType": return game;
                case "getVersion": return protocol;
                case "getConnectionListener": return this;
                case "postCallback": ((Runnable)args[0]).run(); break;
                case "handleProxyError": ((Throwable)args[1]).printStackTrace(); break;
            }
            return null;
        });
        proxy = (Client)client.getConstructor(provider).newInstance(callbacks);
        client.getField("forceTcp").setBoolean(proxy, true);
        Cons<Object> created = link -> System.out.println("CRYSTAL_CLAJ " + link);
        Cons<Object> closed = reason -> {
            if(!closing) System.out.println("CRYSTAL_CLAJ_END " + reason);
        };
        Cons<Throwable> failed = error -> {
            error.printStackTrace();
            System.out.println("CRYSTAL_CLAJ_END connection failed");
        };
        client.getMethod("createRoom", String.class, int.class, Cons.class, Cons.class, Cons.class)
            .invoke(proxy, uri.getHost(), uri.getPort(), created, closed, failed);
    }

    public void connected(Connection c){
        if(!events.offer(() -> {
            if(c.isConnected() && connections.add(c)) room.connected(c);
        })) c.close(DcReason.closed);
    }

    public void received(Connection c, Object packet){
        if(!events.offer(() -> {
            if(connections.contains(c)) room.received(c, packet);
        })) c.close(DcReason.closed);
    }

    void update(){
        for(int i = 0; i < 256; i++){
            Runnable event = events.poll();
            if(event == null) break;
            event.run();
        }
        connections.removeIf(c -> {
            if(c.isConnected()) room.pump(c);
            if(c.isConnected()) return false;
            room.disconnected(c, DcReason.closed);
            return true;
        });
    }

    public void close() throws IOException{
        closing = true;
        if(proxy != null) proxy.stop();
        for(Connection c : connections) room.disconnected(c, DcReason.closed);
        loader.close();
    }
}
