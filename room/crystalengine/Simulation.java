package crystalengine;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.func.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.mod.*;
import mindustry.net.*;
import mindustry.net.Packets.*;
import mindustry.ui.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static mindustry.Vars.*;

/** All simulation and packet decoding runs on this world's application thread. */
public final class Simulation implements WorldNode, Net.NetProvider, ApplicationListener{
    private final Map<Link, Peer> peers = new ConcurrentHashMap<>();
    private final ArcNetProvider.PacketSerializer codec = new ArcNetProvider.PacketSerializer();
    private final ThreadLocal<ByteBuffer> scratch = ThreadLocal.withInitial(() -> ByteBuffer.allocate(65536));
    private final CompletableFuture<Void> ready = new CompletableFuture<>(), stopped = new CompletableFuture<>();
    private volatile byte[] listing;
    private Fi directory, source, save;
    private String id, destinations;
    private int port;
    private long lastSave, lastListing;

    public CompletableFuture<Void> start(Path root, String id, String destinations, int port){
        this.id = id;
        this.destinations = destinations;
        this.port = port;
        directory = new Fi(root.resolve("data").resolve(id).toFile());
        source = new Fi(root.resolve(id + ".msav").toFile());
        save = directory.child("world.msav");
        platform = new Platform(){
            public arc.struct.Seq<Fi> getWorkshopContent(Class<? extends mindustry.type.Publishable> type){
                var files = new arc.struct.Seq<Fi>();
                Fi list = source.sibling("content-mods.txt");
                if(type == Mods.LoadedMod.class && System.getenv("CRYSTAL_OWNER") != null && list.exists()){
                    for(String path : list.readString().split("\\R")) if(!path.isEmpty()) files.add(new Fi(path));
                }
                return files;
            }
        };
        net = new Net(this);
        new HeadlessApplication(this, error -> {
            error.printStackTrace();
            ready.completeExceptionally(error);
            stopped.completeExceptionally(error);
            for(Link link : peers.keySet()) link.closed = true;
        });
        return ready;
    }

    public void init(){
        Core.settings.setDataDirectory(directory);
        loadLocales = false;
        headless = true;
        Vars.loadSettings();
        Core.settings.put("port", port);
        Fi unlocks = source.sibling("unlocked.txt");
        if(id.equals("main") && !save.exists() && !SaveIO.backupFileFor(save).exists() && unlocks.exists()){
            for(String name : unlocks.readString().split("\\R")) Core.settings.put(name + "-unlocked", true);
        }
        Vars.init();
        UI.loadColors();
        Fonts.loadContentIconsHeadless();
        content.createBaseContent();
        mods.loadScripts();
        content.createModContent();
        content.init();
        mods.loadModPatches();
        if(mods.hasContentErrors()) throw new IllegalStateException("Mod errors in " + id);
        bases.load();
        // Logic restores sector inventory from settings, which are empty on first import.
        Events.on(SaveLoadEvent.class, event -> {
            if(!event.isMap && state.isCampaign()) state.getSector().info.prepare(state.getSector());
        });
        logic = new Logic();
        netServer = new NetServer(){
            @Override
            public void sendWorldAndAssets(Player player){
                if(player.con instanceof Peer peer && peer.link.owner) player.admin = true;
                super.sendWorldAndAssets(player);
            }
        };
        Time.setDeltaProvider(() -> Math.min(Core.graphics.getDeltaTime() * 60f, maxDeltaServer));
        mods.eachClass(Mod::init);
        netServer.init();
        String[] ids = destinations.split(", ");
        String[][] buttons = new String[ids.length + 1][1];
        for(int i = 0; i < ids.length; i++){
            buttons[i][0] = (ids[i].equals(id) ? "[accent]● " : "") + ids[i];
        }
        buttons[ids.length][0] = "取消";
        int menu = Menus.registerMenu((p, option) -> {
            if(p.con instanceof Peer peer && peer.menuOpen){
                peer.menuOpen = false;
                if(option >= 0 && option < ids.length && !id.equals(ids[option])) peer.link.destination = ids[option];
            }
        });
        netServer.clientCommands.<Player>register("world", "[id]", "List or change maps.", (args, p) -> {
            if(!(p.con instanceof Peer peer) || !peer.hasConnected) return;
            if(args.length == 0){
                peer.menuOpen = true;
                Call.menu(peer, menu, "选择地图", "当前地图 [accent]" + id, buttons);
            }else if(!id.equals(args[0])){
                peer.link.destination = args[0];
            }
        });
        Events.on(PlayerJoin.class, e -> e.player.sendMessage("[accent]/world[]  " + id + " | " + destinations));
        Events.fire(new ServerLoadEvent());
        try{
            Fi file = save.exists() || SaveIO.backupFileFor(save).exists() ? save : source;
            if(id.equals("station") && file == source && !file.exists()){
                Station.generate();
            }else if(SaveIO.getMeta(file).isMap()){
                var map = MapIO.createMap(file, true);
                logic.reset();
                world.loadMap(map);
                if(state.map != map) throw new IllegalArgumentException("Invalid map " + file);
                state.rules = map.applyRules(Gamemode.survival);
                logic.play();
            }else{
                SaveIO.load(file);
                state.set(GameState.State.playing);
            }
            if(state.rules.defaultTeam.core() == null) throw new IllegalArgumentException("Missing player core in " + file);
            net.host(port);
            lastSave = Time.millis();
        }catch(Exception ex){
            throw new IllegalStateException(id, ex);
        }
    }

    public void update(){
        asyncCore.begin();
        logic.update();
        netServer.update();
        asyncCore.end();
        if(Time.timeSinceMillis(lastListing) >= 1000){
            ByteBuffer data = NetworkIO.writeServerData();
            listing = Arrays.copyOf(data.array(), data.position());
            lastListing = Time.millis();
            ready.complete(null);
        }
        if(Time.timeSinceMillis(lastSave) >= 60000){
            lastSave = Time.millis();
            try{ persist(); }catch(Exception e){ Log.err(e); }
        }
    }

    private void persist(){
        SaveIO.save(save);
        Core.settings.forceSave();
        System.out.println("Saved " + id + " tick=" + state.tick);
    }

    public byte[] discovery(){ return listing; }

    public CompletableFuture<Void> stop(){
        Core.app.post(() -> {
            try{
                for(Link link : peers.keySet()) remove(link);
                persist();
                stopped.complete(null);
            }catch(Throwable t){
                stopped.completeExceptionally(t);
            }finally{
                Core.app.exit();
            }
        });
        return stopped;
    }

    public void join(Link link, byte[] handshake, boolean transfer){
        if(stopped.isDone()){ link.closed = true; return; }
        Core.app.post(() -> {
            Peer peer = new Peer(link);
            peers.put(link, peer);
            try{
                Connect c = new Connect();
                c.addressTCP = link.address;
                net.handleServerReceived(peer, c);
                if(transfer) Call.worldDataBegin(peer);
                Packet packet = (Packet)codec.read(ByteBuffer.wrap(handshake));
                if(!(packet instanceof ConnectPacket login)) throw new IllegalArgumentException("Expected ConnectPacket");
                String secret = System.getenv("CRYSTAL_OWNER");
                link.owner = secret != null && link.address.equals("127.0.0.1") && secret.equals(login.usid);
                net.handleServerReceived(peer, packet);
                if(peer.player == null || peer.kicked) link.closed = true;
                else link.accepted = true;
            }catch(Exception e){
                Log.err(e);
                peer.close();
            }
        });
    }

    public void receive(Link link, byte[] data){
        Core.app.post(() -> {
            Peer peer = peers.get(link);
            if(peer == null || link.closed || link.destination != null) return;
            try{
                Packet packet = (Packet)codec.read(ByteBuffer.wrap(data));
                if(packet instanceof ConnectPacket) peer.close();
                else net.handleServerReceived(peer, packet);
            }catch(Exception e){
                Log.err(e);
                peer.close();
            }
        });
    }

    public void message(Link link, String text){
        Core.app.post(() -> {
            Peer peer = peers.get(link);
            if(peer != null && peer.player != null) peer.player.sendMessage(text);
        });
    }

    public void leave(Link link){ Core.app.post(() -> remove(link)); }

    private void remove(Link link){
        Peer peer = peers.remove(link);
        if(peer == null) return;
        link.closed = true;
        Disconnect packet = new Disconnect();
        packet.reason = "left world";
        net.handleServerReceived(peer, packet);
    }

    private final class Peer extends NetConnection{
        final Link link;
        boolean menuOpen;
        Peer(Link link){ super(link.address); this.link = link; }
        public boolean isConnected(){ return !link.closed; }
        public void close(){ link.closed = true; }
        public void send(Object packet, boolean reliable){
            if(link.closed || (!hasConnected && !reliable)) return;
            ByteBuffer buffer = scratch.get();
            codec.write(buffer.clear(), packet);
            if(link.queued.addAndGet(buffer.position()) > 32 * 1024 * 1024){
                close();
                return;
            }
            link.output.offer(new Frame(Arrays.copyOf(buffer.array(), buffer.position()), reliable));
        }
    }

    // The public socket belongs to RoomServer. No world binds a second port.
    public Iterable<Peer> getConnections(){ return peers.values(); }
    public void hostServer(int port){}
    public void closeServer(){ for(Peer peer : peers.values()) peer.close(); }
    public void dispose(){}
    public void disconnectClient(){}
    public void connectClient(String ip, int port, Runnable success){ throw new UnsupportedOperationException(); }
    public void sendClient(Object packet, boolean reliable){ throw new UnsupportedOperationException(); }
    public void discoverServers(Cons<Host> callback, Runnable done){ done.run(); }
    public void pingHost(String ip, int port, Cons<Host> valid, Cons<Exception> failed){ failed.get(new UnsupportedOperationException()); }
}
