package crystalengine;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.func.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.ctype.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.mod.*;
import mindustry.type.ItemSeq;
import mindustry.type.Sector;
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
    private boolean local;
    private String id, idle;
    private Map<String, WorldNode> worlds;
    private boolean syncing, opening;
    private String[] ids;
    private Launch launch;

    public void launching(Launch request){ launch = request; }

    public void refreshMaps(){
        Core.app.post(() -> {
            ids = progress.mapOrder.toArray(new String[0]);
            RoomTravel.refresh(ids);
            for(Peer peer : peers.values()) if(peer.hasConnected) sendMaps(peer);
        });
    }

    private void sendMaps(Peer peer){
        StringBuilder locations = new StringBuilder(peer.link.owner ? "2-owner" : "2");
        for(String name : ids) locations.append('\n').append(worlds.get(name).sectorKey());
        if(progress != null){
            for(String key : progress.standby.keySet()) locations.append("\n+").append(key);
            for(String key : progress.blocked) locations.append("\n-").append(key);
        }
        Call.clientPacketReliable(peer, "crystal-room", locations.toString());
    }

    private volatile String snapshot;
    private long played, started;

    public String sectorSnapshot(){ return snapshot; }

    private long playTime(){
        return played + (started == 0 ? 0 : Time.timeSinceMillis(started));
    }

    // Only the simulation thread reads live game objects. Other worlds consume the serialized copy.
    private void updateSnapshot(){
        if(!state.isCampaign()) return;
        var info = JsonIO.copy(state.getSector().info, new SectorInfo());
        var core = state.rules.defaultTeam.core();
        info.items = new ItemSeq();
        if(core != null) info.items.add(core.items);
        info.hasCore = core != null;
        info.wave = state.wave;
        info.waves = state.rules.waves;
        info.attack = state.rules.attackMode;
        snapshot = sectorKey + "\n" + playTime() + "\n" + JsonIO.write(info);
    }

    private void sendSnapshot(Peer peer, String data){
        if(data == null) return;
        for(int pos = 0; pos < data.length();){
            int end = Math.min(pos + 8000, data.length());
            if(Character.isHighSurrogate(data.charAt(end - 1)) && end < data.length()) end--;
            Call.clientPacketReliable(peer, "crystal-sector", (end == data.length() ? "=" : "+") + data.substring(pos, end));
            pos = end;
        }
    }

    private void sendSectors(Peer peer){
        if(Time.timeSinceMillis(peer.lastSectors) < 500) return;
        peer.lastSectors = Time.millis();
        for(String name : ids) sendSnapshot(peer, worlds.get(name).sectorSnapshot());
        if(local && progress != null) progress.standby.forEach((key, map) -> {
            Fi info = directory.sibling(map).child("sector.json");
            Fi time = source.sibling("standby").child(map).child("time.txt");
            if(info.exists()) sendSnapshot(peer, key + "\n" + (time.exists() ? time.readString() : "0") + "\n" + info.readString());
        });
        Call.clientPacketReliable(peer, "crystal-sector", "done");
    }

    private String[][] menuButtons(){
        String[][] buttons = new String[ids.length + 1][1];
        for(int i = 0; i < ids.length; i++){
            buttons[i][0] = (ids[i].equals(id) ? "[accent]● " : "") + (i+1) + ". " + ids[i].replace("[", "[[");
        }
        buttons[ids.length][0] = "取消";
        return buttons;
    }

    private void loadWorld(Fi file) throws Exception{
        var meta = SaveIO.getMeta(file);
        played = meta.timePlayed;
        if(context != null && meta.mods != null){
            for(String spec : meta.mods){
                var mod = mods.getMod(spec.split(":", 2)[0]);
                if(mod == null || !mod.enabled()){
                    throw new IllegalStateException("缺少存档模组 " + spec);
                }
            }
        }
        Fi info = local || launch == null ? directory.child("sector.json") : file.parent().child("sector.json");
        if(meta.rules.sector != null && info.exists()){
            meta.rules.sector.info = JsonIO.read(mindustry.game.SectorInfo.class, info.readString());
        }
        if(meta.isMap()){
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
    }

    private Progress progress;
    private volatile String sectorKey = "";

    public String sectorKey(){ return sectorKey; }
    private String secret;
    private Object context;

    public void configure(Progress progress, String owner, Object context){
        this.progress = progress;
        this.secret = owner;
        this.context = context;
    }
    private long lastIdle;
    private int port;
    private long lastSave, lastListing;

    public CompletableFuture<Void> start(Path root, String id, Path input, Map<String, WorldNode> worlds, int port){
        this.id = id;
        this.worlds = worlds;
        var policies = new java.util.Properties();
        Path config = root.resolve("idle.properties");
        if(java.nio.file.Files.exists(config)){
            try(var reader = java.nio.file.Files.newBufferedReader(config)){
                policies.load(reader);
            }catch(java.io.IOException e){ throw new java.io.UncheckedIOException(e); }
        }
        idle = policies.getProperty(id, policies.getProperty("*", "active"));
        this.port = port;
        directory = new Fi(root.resolve("data").resolve(id).toFile());
        source = new Fi(input.toFile());
        save = directory.child("world.msav");
        Fi folder = new Fi(root.toFile());
        local = secret != null && folder.child("host-progress.txt").exists();
        if(local){
            Fi saves = folder.parent().parent().child("saves");
            if(launch == null || launch.schematic == null){
                Fi ref = launch == null ? folder.child("links").child(id + ".txt") : folder.child("standby").child(id).child("slot.txt");
                String name = ref.readString().split("\\R", 2)[0];
                if(!name.endsWith(".msav") || name.contains("/") || name.contains("\\") || name.contains(":"))
                    throw new IllegalArgumentException("Invalid slot " + id);
                save = saves.child(name);
            }else{
                save = saves.child("sector-" + launch.key.replace('/', '-') + ".msav");
                if(!save.parent().equals(saves) || save.exists() || SaveIO.backupFileFor(save).exists())
                    throw new IllegalArgumentException("Sector slot already exists or invalid");
            }
        }
        var required = new arc.struct.Seq<Fi>();
        Fi list = source.sibling("content-mods.txt");
        if(secret != null && list.exists()){
            for(String path : list.readString().split("\\R")) if(!path.isEmpty()) required.add(new Fi(path));
        }
        platform = new Platform(){
            public ClassLoader loadJar(Fi jar, ClassLoader parent) throws Exception{
                return context == null ? Platform.super.loadJar(jar, parent) : ((Platform)Core.files).loadJar(jar, parent);
            }

            public rhino.Context getScriptContext(){
                return context == null ? Platform.super.getScriptContext() : ((Platform)Core.files).getScriptContext();
            }

            public arc.struct.Seq<Fi> getWorkshopContent(Class<? extends mindustry.type.Publishable> type){
                return type == Mods.LoadedMod.class ? required.copy() : new arc.struct.Seq<>();
            }
        };
        net = new Net(this);
        new HeadlessApplication(this, error -> {
            error.printStackTrace();
            ready.completeExceptionally(error);
            stopped.completeExceptionally(error);
            for(Link link : peers.keySet()) link.closed = true;
        }){
            public boolean isAndroid(){ return context != null; }
            public boolean isMobile(){ return false; }
        };
        return ready;
    }

    public void init(){
        if(context != null){
            try{
                Core.files = (arc.Files)Class.forName("crystalengine.RoomFiles").getConstructor(Object.class).newInstance(context);
            }catch(Exception e){ throw new IllegalStateException(e); }
        }
        Core.settings.setDataDirectory(directory);
        loadLocales = false;
        headless = true;
        Vars.loadSettings();
        Core.settings.put("port", port);
        Fi unlocks = source.sibling("unlocked.txt");
        if(!save.exists() && !SaveIO.backupFileFor(save).exists() && unlocks.exists()){
            for(String name : unlocks.readString().split("\\R")){
                if(!name.isEmpty() && !name.contains("\t")) Core.settings.put(name + "-unlocked", true);
            }
        }
        Vars.init();
        for(Fi file : platform.getWorkshopContent(Mods.LoadedMod.class)){
            if(!mods.list().contains(mod -> mod.enabled() && mod.file.equals(file))){
                throw new IllegalStateException("地图 " + id + " 加载模组失败 " + file.name());
            }
        }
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
            if(!event.isMap && launch == null && state.isCampaign() && !directory.child("sector.json").exists()){
                state.getSector().info.prepare(state.getSector());
            }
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
        ids = (progress == null ? worlds.keySet() : progress.mapOrder).toArray(new String[0]);
        RoomTravel.install(ids, (player, target) -> {
            if(!(player.con instanceof Peer peer) || !peer.hasConnected || peer.link.closed ||
               peer.link.destination != null || id.equals(target) || !worlds.containsKey(target)) return false;
            peer.link.destination = target;
            return true;
        });
        int menu = Menus.registerMenu((p, option) -> {
            if(p.con instanceof Peer peer && peer.menuOpen){
                peer.menuOpen = false;
                if(option >= 0 && option < peer.menuSize && !id.equals(ids[option])) RoomTravel.move(p, ids[option]);
            }
        });
        Cons<Peer> showMaps = peer -> {
            if(!peer.hasConnected || peer.link.closed || peer.link.destination != null) return;
            peer.menuSize = ids.length;
            peer.menuOpen = true;
            Call.menu(peer, menu, "选择地图", "当前地图 [accent]" + id.replace("[", "[[") + "[]\n输入 /world 可再次打开", menuButtons());
        };
        netServer.addPacketHandler("crystal-launch", this::openSector);
        netServer.addPacketHandler("crystal-room", (p, request) -> {
            if(!(p.con instanceof Peer peer) || !peer.hasConnected || request == null) return;
            if("sync".equals(request)){
                sendMaps(peer);
            }else if("sectors".equals(request)){
                sendSectors(peer);
            }else if("menu".equals(request)){
                showMaps.get(peer);
            }else if(request.startsWith("map ")){
                int index = Strings.parseInt(request.substring(4), -1);
                if(index >= 0 && index < ids.length) RoomTravel.move(p, ids[index]);
            }
        });
        netServer.clientCommands.<Player>register("world", "[id...]", "List or change maps.", (args, p) -> {
            if(!(p.con instanceof Peer peer) || !peer.hasConnected) return;
            if(args.length == 0){
                showMaps.get(peer);
            }else if(!id.equals(args[0])){
                String target = args[0];
                int n = Strings.parseInt(target.startsWith("#") ? target.substring(1) : target, -1);
                if((target.startsWith("#") || !worlds.containsKey(target)) && n > 0 && n <= ids.length) target = ids[n-1];
                if(!RoomTravel.move(p, target)) p.sendMessage("[scarlet]无法切换地图，请输入 /world");
            }
        });
        netServer.clientCommands.<Player>register("g", "<message...>", "Room chat.", (args, p) -> {
            String message = netServer.admins.filterMessage(p, args[0]);
            if(message == null) return;
            String line = "[accent][[" + id.replace("[", "[[") + "][] " + netServer.chatFormatter.format(p, message);
            worlds.values().forEach(w -> w.broadcast(line));
        });
        Cons2<Player, String> research = (p, name) -> {
            if(!(p.con instanceof Peer peer) || !peer.link.owner || !peer.hasConnected || peer.link.destination != null || !state.isCampaign() || progress == null){
                Call.infoToast(p.con, "[scarlet]仅战役房主可以研究。", 3f);
                return;
            }
            var root = state.getSector().planet.techTree;
            var node = mindustry.content.TechTree.all.find(n -> root != null && n.rootNode == root && n.content.name.equals(name));
            var core = state.rules.defaultTeam.core();
            if(node == null || core == null || p.team() != state.rules.defaultTeam){
                Call.infoToast(p.con, "[scarlet]请检查科技内部名称、当前星球和队伍。", 3f);
                return;
            }
            if(node.content.unlocked() || node.parent == null || !node.parent.content.unlocked() ||
                node.objectives.contains(o -> !objectiveMet(o))){
                Call.infoToast(p.con, "[scarlet]已研究或未满足前置条件。", 3f);
                return;
            }
            String prefix = state.getSector().planet.name + "/" + node.content.name + "/";
            String key = "unlock\t" + node.content.getContentType().name() + "\t" + node.content.name;
            synchronized(progress){
                if(progress.contains(key)) return;
                boolean complete = true, spent = false;
                for(var req : node.requirements){
                    String itemKey = prefix + req.item.name;
                    int paid = progress.paid(itemKey);
                    int used = Math.max(0, Math.min(req.amount - paid, core.items.get(req.item)));
                    if(used > 0){
                        core.items.remove(req.item, used);
                        paid += used;
                        progress.setPaid(itemKey, paid);
                        spent = true;
                    }
                    if(paid < req.amount) complete = false;
                }
                if(!complete){
                    Call.infoToast(p.con, spent ? "已投入材料，研究进度已保留" : "本图核心没有可投入的材料", 3f);
                    return;
                }
                for(var req : node.requirements) progress.setPaid(prefix + req.item.name, 0);
                node.content.unlock();
            }
            p.sendMessage("[green]已研究 " + node.content.name);
        };
        netServer.addPacketHandler("crystal-research", research);
        netServer.clientCommands.<Player>register("research", "<name...>", "Research using this sector's core.",
            (args, p) -> research.get(p, args[0]));
        netServer.clientCommands.<Player>register("ship", "<number> <item> <amount>", "Transfer core inventory.", (args, p) -> {
            int n = Strings.parseInt(args[0], -1), amount = Strings.parseInt(args[2], -1);
            var item = content.item(args[1]);
            var core = state.rules.defaultTeam.core();
            if(!p.admin || p.team() != state.rules.defaultTeam || core == null || item == null ||
                amount <= 0 || n <= 0 || n > ids.length || ids[n-1].equals(id) || core.items.get(item) < amount){
                p.sendMessage("[scarlet]请检查管理员权限、目标地图编号、物资名称和库存。");
                return;
            }
            core.items.remove(item, amount);
            worlds.get(ids[n-1]).deliver(item.name, amount).thenAccept(ok -> Core.app.post(() -> {
                if(!ok){
                    var current = state.rules.defaultTeam.core();
                    (current == null ? core : current).items.add(item, amount);
                }
                if(p.isAdded()) p.sendMessage(ok ? "[green]运送成功" : "[scarlet]目标无法接收，已退回物资。");
            }));
        });
        netServer.clientCommands.<Player>register("roomadmin", "<grant|revoke> <name...>", "Change room admin.", (args, p) -> {
            if(!(p.con instanceof Peer host) || !host.link.owner) return;
            boolean grant = args[0].equals("grant");
            if(!grant && !args[0].equals("revoke")) return;
            var targets = Groups.player.copy().select(other -> other != p && other.plainName().equals(args[1]));
            if(targets.size != 1){ p.sendMessage("请指定本图唯一在线玩家名。"); return; }
            var target = targets.first();
            worlds.values().forEach(w -> w.admin(target.uuid(), target.usid(), grant));
        });
        Events.on(PlayerJoin.class, e -> {
            if(!(e.player.con instanceof Peer peer)) return;
            // Preserve the menu order, including empty entries for non-campaign maps.
            sendMaps(peer);
            if(state.isCampaign() && progress != null){
                StringJoiner captures = new StringJoiner("\n");
                for(var planet : content.planets()) for(var sector : planet.sectors){
                    if(sector.info.wasCaptured || sector.isCaptured()) captures.add(planet.name + "/" + sector.id);
                }
                Call.clientPacketReliable(peer, "crystal-captured", captures.toString());
                progress.sendPaid((key, amount) -> Call.clientPacketReliable(peer, "crystal-paid", key + "\t" + amount));
            }
            peer.transfer = false;
        });
        Events.fire(new ServerLoadEvent());
        try{
            Fi file = save.exists() || SaveIO.backupFileFor(save).exists() ? save : source;
            if(file == save && !RoomCatalog.valid(file) && RoomCatalog.valid(SaveIO.backupFileFor(file))){
                file = SaveIO.backupFileFor(file);
            }
            if(launch != null && launch.schematic != null){
                generateSector();
            }else{
                if(launch != null && !local) file = source.sibling("standby").child(id).child("world.msav");
                loadWorld(file);
            }
            if(state.rules.defaultTeam.core() == null) throw new IllegalArgumentException("Missing player core in " + file);
            if(state.isCampaign()) sectorKey = state.getSector().planet.name + "/" + state.getSector().id;
            started = Time.millis();
            if(launch != null && !launch.key.equals(sectorKey)) throw new IllegalArgumentException("Sector mismatch");
            net.host(port);
            if(progress != null && state.isCampaign()){
                if((file == source || source.sibling("host-progress.txt").exists()) && unlocks.exists()){
                    for(String line : unlocks.readString().split("\\R")){
                        if(line.contains("\t")) progress.add("unlock\t" + line);
                    }
                }
                for(var item : state.rules.researched){
                    if(item != null && item.techNode != null)
                        progress.add("unlock\t" + item.getContentType().name() + "\t" + item.name);
                }
                for(ContentType type : ContentType.all){
                    for(Content item : content.getBy(type)){
                        if(item instanceof UnlockableContent u && u.techNode != null && u.unlocked() && !u.alwaysUnlocked){
                            progress.add("unlock\t" + type.name() + "\t" + u.name);
                        }
                    }
                }
                for(var planet : content.planets()){
                    for(var sector : planet.sectors){
                        if(sector.info.wasCaptured || sector.isCaptured()) progress.add("capture\t" + planet.name + "\t" + sector.id);
                    }
                }
                Events.on(UnlockEvent.class, e -> {
                    if(!syncing && e.content.techNode != null)
                        progress.add("unlock\t" + e.content.getContentType().name() + "\t" + e.content.name);
                });
                Events.on(SectorCaptureEvent.class, e ->
                    progress.add("capture\t" + e.sector.planet.name + "\t" + e.sector.id));
                progress.subscribe(this);
            }
            Events.on(PlayerBanEvent.class, e -> shareBan(e.uuid, false, true));
            Events.on(PlayerUnbanEvent.class, e -> shareBan(e.uuid, false, false));
            Events.on(PlayerIpBanEvent.class, e -> shareBan(e.ip, true, true));
            Events.on(PlayerIpUnbanEvent.class, e -> shareBan(e.ip, true, false));
            lastSave = Time.millis();
        }catch(Exception ex){
            throw new IllegalStateException("地图 " + id + " " + ex.getMessage(), ex);
        }
    }

    private Schematic loadout(String name){
        var all = arc.struct.Seq.with(mindustry.content.Loadouts.basicShard, mindustry.content.Loadouts.basicFoundation,
            mindustry.content.Loadouts.basicNucleus, mindustry.content.Loadouts.basicBastion);
        return all.find(s -> s.findCore().name.equals(name));
    }

    private void generateSector(){
        int slash = launch.key.lastIndexOf('/');
        var planet = content.planet(launch.key.substring(0, slash));
        Sector to = planet.sectors.get(Integer.parseInt(launch.key.substring(slash + 1)));
        var schematic = loadout(launch.schematic);
        logic.reset();
        universe.updateLoadout(schematic.findCore(), schematic);
        universe.updateLaunchResources(JsonIO.read(ItemSeq.class, launch.cargo));
        world.loadSector(to);
        state.rules.sector = to;
        to.info.origin = to.info.destination = planet.sectors.get(launch.origin);
        to.info.attempts++;
        Events.fire(new RulesLoadEvent(state.rules));
        logic.play();
        Events.fire(new SectorLaunchEvent(to));
        Events.fire(Trigger.newGame);
        state.set(GameState.State.playing);
    }

    private void openSector(Player player, String request){
        if(!(player.con instanceof Peer peer) || !peer.hasConnected || peer.link.closed || peer.link.destination != null ||
            progress == null || progress.open == null || !state.isCampaign() || player.team() != state.rules.defaultTeam ||
            request == null || request.length() > 8192) return;
        if(opening){
            Call.infoToast(peer, "正在加载区块，请稍候", 3f);
            return;
        }
        try{
            Sector from = state.getSector();
            String[] args = request.split(" ");
            int slash = args[0].lastIndexOf('/');
            if(slash < 1) return;
            var planet = content.planet(args[0].substring(0, slash));
            int index = Strings.parseInt(args[0].substring(slash + 1), -1);
            if(planet == null || index < 0 || index >= planet.sectors.size) return;
            Sector to = planet.sectors.get(index);
            String key = RoomCampaign.key(to);
            for(var entry : worlds.entrySet()) if(entry.getValue().sectorKey().equals(key)){
                RoomTravel.move(player, entry.getKey());
                return;
            }
            boolean existing = progress.standby.containsKey(key);
            if(existing != (args.length == 1) || progress.blocked.contains(key) || (!existing && !RoomCampaign.canLaunch(to, s -> s.info.wasCaptured || s.isCaptured())))
                throw new IllegalArgumentException();
            ItemSeq cost = new ItemSeq(), cargo = new ItemSeq();
            var core = state.rules.defaultTeam.core();
            if(!existing){
                Schematic scheme = loadout(args[1]);
                if(scheme == null || scheme.findCore().size > RoomCampaign.core().size ||
                    !to.allowLaunchSchematics() && scheme.findCore() != from.planet.defaultCore ||
                    scheme.tiles.contains(t -> !t.block.supportsEnv(from.planet.defaultEnv) || !t.block.isOnPlanet(from.planet)))
                    throw new IllegalArgumentException();
                int limit = (int)(from.planet.launchCapacityMultiplier * scheme.findCore().itemCapacity);
                if(!to.allowLaunchLoadout()){
                    if(to.preset != null) for(var stack : to.preset.generator.map.rules().loadout){
                        if(stack.item.isOnPlanet(from.planet)) cargo.add(stack);
                    }
                }else for(int i = 2; i < args.length; i += 2){
                    var item = content.item(args[i]);
                    int count = Strings.parseInt(args[i+1], -1);
                    if(item == null || count <= 0 || count > limit || cargo.has(item) || !item.isOnPlanet(from.planet))
                        throw new IllegalArgumentException();
                    cargo.add(item, count);
                }
                cost.add(scheme.requirements());
                cost.add(cargo);
                if(!core.items.has(cost)) throw new IllegalArgumentException();
            }
            Launch task = new Launch(key, from.id, existing ? null : args[1], JsonIO.write(cargo));
            var result = progress.open.apply(task);
            opening = true;
            if(!existing) core.items.remove(cost);
            Call.infoToast(peer, "正在加载区块…", 3f);
            result.whenComplete((target, error) -> Core.app.post(() -> {
                opening = false;
                if(error != null){
                    if(!existing) core.items.add(cost);
                    Log.err(error);
                    if(!peer.link.closed) Call.infoToast(peer, "区块加载失败，已退回材料", 4f);
                }else{
                    autosave();
                    if(player.con == peer) RoomTravel.move(player, target);
                }
            }));
        }catch(RuntimeException invalid){
            Call.infoToast(peer, "无法发射，请检查区块、核心和材料", 4f);
        }
    }

    private boolean objectiveMet(Objectives.Objective objective){
        if(objective instanceof Objectives.SectorComplete o) return o.preset.sector.info.wasCaptured || o.preset.sector.isCaptured();
        if(objective instanceof Objectives.OnSector o) return o.preset.sector == state.getSector() || o.preset.sector.info.wasCaptured;
        if(objective instanceof Objectives.OnPlanet o) return o.planet == state.getSector().planet || o.planet.sectors.contains(s -> s.info.wasCaptured);
        return objective.complete();
    }

    public void update(){
        if(peers.isEmpty() && ready.isDone() && !idle.equals("active")){
            if(idle.equals("sleep") || (idle.equals("slow") && Time.timeSinceMillis(lastIdle) < 100)){
                if(Time.timeSinceMillis(lastSave) >= 60000) autosave();
                return;
            }
            lastIdle = Time.millis();
        }
        asyncCore.begin();
        logic.update();
        netServer.update();
        asyncCore.end();
        if(Time.timeSinceMillis(lastListing) >= 1000){
            ByteBuffer data = NetworkIO.writeServerData();
            listing = Arrays.copyOf(data.array(), data.position());
            lastListing = Time.millis();
            updateSnapshot();
            if(launch != null && !ready.isDone()) persist();
            ready.complete(null);
        }
        if(Time.timeSinceMillis(lastSave) >= 60000) autosave();
    }

    private void autosave(){
        lastSave = Time.millis();
        try{ persist(); }catch(Exception e){ Log.err(e); }
    }

    public CompletableFuture<Void> barrier(){
        var done = new CompletableFuture<Void>();
        if(stopped.isDone()) done.complete(null);
        else Core.app.post(() -> done.complete(null));
        return done;
    }

    public void researchProgress(String key, int amount){
        Core.app.post(() -> {
            for(Peer peer : peers.values()){
                if(peer.hasConnected) Call.clientPacketReliable(peer, "crystal-paid", key + "\t" + amount);
            }
        });
    }

    public void unlock(String type, String name){
        Core.app.post(() -> {
            if(!state.isCampaign()) return;
            syncing = true;
            try{
                Content item = content.getByName(ContentType.valueOf(type), name);
                if(item instanceof UnlockableContent u && u.techNode != null) u.unlock();
            }catch(IllegalArgumentException ignored){
                // A newer engine may have recorded a content type unknown to this version.
            }finally{ syncing = false; }
        });
    }

    public void capture(String planet, int sector){
        Core.app.post(() -> {
            var target = content.planet(planet);
            if(target == null || !state.isCampaign() || sector < 0 || sector >= target.sectors.size) return;
            var captured = target.sectors.get(sector);
            for(Peer peer : peers.values()){
                if(peer.hasConnected) Call.clientPacketReliable(peer, "crystal-captured", planet + "/" + sector);
            }
            if(captured.info.wasCaptured) return;
            captured.info.wasCaptured = true;
            captured.saveInfo();
        });
    }

    private void shareBan(String value, boolean ip, boolean banned){
        if(!syncing) for(var w : worlds.values()) if(w != this) w.ban(value, ip, banned);
    }

    public void ban(String value, boolean ip, boolean banned){
        if(!ready.isDone()) return;
        Core.app.post(() -> {
            syncing = true;
            try{
                var admins = netServer.admins;
                if(ip){
                    if(banned) admins.banPlayerIP(value);
                    else admins.unbanPlayerIP(value);
                }else{
                    if(banned) admins.banPlayerID(value);
                    else admins.unbanPlayerID(value);
                }
                if(banned) Groups.player.each(p -> value.equals(ip ? p.ip() : p.uuid()), p -> p.con.kick(KickReason.banned));
            }finally{ syncing = false; }
        });
    }

    public void admin(String uuid, String usid, boolean grant){
        Core.app.post(() -> {
            if(grant) netServer.admins.adminPlayer(uuid, usid);
            else netServer.admins.unAdminPlayer(uuid);
            Groups.player.each(p -> uuid.equals(p.uuid()), p -> p.admin = grant && usid.equals(p.usid()));
        });
    }

    public CompletableFuture<Boolean> deliver(String name, int amount){
        if(stopped.isDone()) return CompletableFuture.completedFuture(false);
        var result = new CompletableFuture<Boolean>();
        Core.app.post(() -> {
            var core = state.rules.defaultTeam.core();
            var item = content.item(name);
            boolean fits = core != null && item != null && amount > 0 &&
                amount <= core.storageCapacity - core.items.get(item);
            if(fits) core.items.add(item, amount);
            result.complete(fits);
        });
        return result;
    }

    public void broadcast(String text){
        Core.app.post(() -> Call.sendMessage(text));
    }

    private void persist(){
        SaveOptions options = new SaveOptions();
        options.extraTags = arc.struct.StringMap.of("roomPlaytime", playTime());
        SaveIO.save(save, options);
        if(local && launch != null) source.sibling("links").child(id + ".txt").writeString(save.name());
        if(state.isCampaign() && source.sibling("host-progress.txt").exists()){
            directory.child("sector.json").writeString(JsonIO.write(state.getSector().info));
        }
        netServer.admins.forceSave();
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
            peer.transfer = transfer;
            peers.put(link, peer);
            try{
                Connect c = new Connect();
                c.addressTCP = link.address;
                net.handleServerReceived(peer, c);
                if(transfer) Call.worldDataBegin(peer);
                Packet packet = (Packet)codec.read(ByteBuffer.wrap(handshake));
                if(!(packet instanceof ConnectPacket login)) throw new IllegalArgumentException("Expected ConnectPacket");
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
        long lastSectors;
        final Link link;
        int menuSize;
        boolean menuOpen, transfer;
        Peer(Link link){ super(link.address); this.link = link; }
        public boolean isWorldTransfer(){ return transfer || link.transferred; }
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
