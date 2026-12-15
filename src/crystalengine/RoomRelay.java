package crystalengine;

import arc.*;
import arc.net.*;
import arc.scene.ui.*;
import arc.util.*;
import arc.util.io.*;
import mindustry.net.ArcNetProvider.PacketSerializer;
import java.lang.reflect.*;
import java.nio.*;
import java.util.concurrent.*;
import static mindustry.Vars.*;

/** CLaJ runs in the graphical host, while the maps run in the room process. */
public final class RoomRelay{
    private static final class Session{
        final int port = RoomHost.roomPort;
    }

    private static volatile Session session;
    private static Field serializer;
    private static Object original;
    private static Dialog manage;
    private static boolean installed;

    public static void ownerJoined(){
        if(!RoomHost.running() || session != null || !netClient.roomOwner) return;
        session = new Session();
        Events.fire(new mindustry.game.EventType.HostEvent());
        var mod = mods.getMod("claj");
        if(mod == null || !mod.enabled() || mod.loader == null) return;
        try{
            var loader = mod.loader;
            var payload = loader.loadClass("com.xpdustry.claj.common.packets.ConnectionPayloadPacket");
            var object = payload.getField("object");
            serializer = payload.getField("serializer");
            original = serializer.get(null);
            var delegate = original;
            manage = (Dialog)loader.loadClass("com.xpdustry.claj.client.ClajUi").getField("create").get(null);
            // The normal CLaJ decoder discards inbound packets on a client. Keep them opaque
            // until the destination simulation can decode them against its own entity registry.
            serializer.set(null, Proxy.newProxyInstance(loader, new Class<?>[]{serializer.getType()}, (p, method, args) -> {
                if(method.getName().equals("read") && session != null){
                    object.set(args[0], copy(((ByteBufferInput)args[1]).buffer));
                    return null;
                }
                return method.invoke(delegate, args);
            }));
            if(!installed){
                installed = true;
                ui.paused.shown(() -> enable(ui.paused));
                var crystal = mods.getMod("crystal");
                if(crystal != null && crystal.enabled() && crystal.loader != null){
                    Object cui = crystal.loader.loadClass("crystal.CVars").getField("cui").get(null);
                    Dialog pause = (Dialog)cui.getClass().getField("cpaused").get(cui);
                    pause.shown(() -> enable(pause));
                }
            }
        }catch(ReflectiveOperationException | RuntimeException | LinkageError e){
            Log.warn("CLaJ integration unavailable: @", e);
        }
    }

    private static void enable(Dialog pause){
        if(session == null || manage == null || !netClient.roomOwner) return;
        String label = Core.bundle.get("claj.manage.name");
        TextButton existing = pause.cont.find(e -> e instanceof TextButton b && label.contentEquals(b.getText()));
        if(existing != null){
            existing.setDisabled(() -> !netClient.roomOwner);
        }else{
            pause.cont.row();
            pause.cont.button(label, mindustry.gen.Icon.planet, manage::show).colspan(2).growX().height(54f);
        }
    }

    public static void leave(){
        session = null;
        if(manage != null){
            try{ manage.getClass().getMethod("closeRoom").invoke(manage); }
            catch(ReflectiveOperationException e){ Log.warn("CLaJ close failed: @", e); }
        }
        manage = null;
        if(serializer != null){
            try{ serializer.set(null, original); }catch(IllegalAccessException e){ Log.err(e); }
            serializer = null;
            original = null;
        }
    }

    private static ByteBuffer copy(ByteBuffer source){
        return ByteBuffer.allocate(source.remaining()).put(source).flip();
    }

    public static boolean accept(Connection remote){
        Session current = session;
        if(current == null || !remote.getClass().getName().equals("com.xpdustry.claj.api.net.VirtualConnection")) return false;
        var bridge = new RoomRelay();
        remote.setArbitraryData(bridge);
        Threads.daemon("CLaJ room link", () -> bridge.run(remote, current));
        return true;
    }

    private final ArrayBlockingQueue<ByteBuffer> pending = new ArrayBlockingQueue<>(128);

    public static boolean receive(Connection remote, Object packet){
        if(!(remote.getArbitraryData() instanceof RoomRelay bridge)) return false;
        if(packet instanceof ByteBuffer data && !bridge.pending.offer(data)) remote.close(DcReason.closed);
        return true;
    }

    private void run(Connection remote, Session current){
        Client local = new Client(65536, 65536, new PacketSerializer(){
            @Override public Object read(ByteBuffer data){
                if(!data.hasRemaining() || data.get(data.position()) == -2) return super.read(data);
                return copy(data);
            }
        });
        local.addListener(new NetListener(){
            public void received(Connection con, Object packet){
                if(packet instanceof ByteBuffer data) remote.sendTCP(data);
            }
        });
        try{
            local.start();
            local.connect(5000, "127.0.0.1", current.port, current.port);
            while(session == current && remote.isConnected() && local.isConnected()){
                ByteBuffer data = pending.poll(100, TimeUnit.MILLISECONDS);
                if(data != null) local.sendTCP(data);
            }
        }catch(Exception e){
            if(session == current) Log.err(e);
        }finally{
            local.stop();
            if(remote.isConnected()) remote.close(DcReason.closed);
            try{ local.getUpdateThread().join(1000); }
            catch(InterruptedException e){ Thread.currentThread().interrupt(); }
            try{ local.dispose(); }catch(java.io.IOException e){ Log.err(e); }
        }
    }
}
