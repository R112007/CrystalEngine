import arc.*;
import arc.files.Fi;
import arc.scene.ui.TextButton;
import arc.util.*;
import mindustry.desktop.DesktopLauncher;
import mindustry.content.*;
import mindustry.game.EventType.*;
import mindustry.game.Gamemode;
import static mindustry.Vars.*;

/** Drives the actual SDL desktop application. Each client has its own data directory. */
public class DesktopRoomTest{
    static int step;
    static long since;
    static double tick;
    static boolean owner;
    static int port;
    static boolean launch = new Fi("launch.txt").exists();
    static boolean standby = launch && new Fi("launch.txt").readString().trim().equals("standby");
    static boolean campaign = launch || new Fi("campaign7.msav").exists();
    static Fi sync = new Fi("sync");

    static void mark(String name){
        System.out.println("SDL_TEST " + name + " " + state.map.name() + " " + state.tick);
        sync.child(name).writeString(state.map.name() + " " + state.tick);
        ScreenUtils.saveScreenshot(sync.child(name + ".png"));
    }

    static void start(){
        player.name = owner ? "Host" : "Guest";
        Core.settings.put("name", player.name);
        Core.settings.put("port", port);
        if(owner){
            var map = maps.all().find(m -> m.file.name().equals("caldera.msav"));
            logic.reset();
            world.loadMap(map);
            state.rules = map.applyRules(Gamemode.survival);
            logic.play();
            String key = "custom-" + Integer.toHexString(state.map.name().hashCode());
            if(campaign){
                logic.reset();
                if(standby){
                    world.loadSector(SectorPresets.frozenForest.sector);
                    logic.play();
                    state.wave = 12;
                    state.getSector().info.name = "Northern base";
                    state.getSector().info.contentIcon = Items.copper;
                    state.rules.waves = true;
                    state.rules.defaultTeam.core().items.set(Items.copper, 789);
                    control.saves.saveSector(state.getSector());
                    logic.reset();
                }
                world.loadSector(SectorPresets.groundZero.sector);
                logic.play();
                state.wave = 3;
                if(!launch) state.rules.defaultTeam.core().items.set(Items.copper, 7);
                if(launch){
                    state.rules.waves = state.rules.attackMode = false;
                    state.getSector().info.wasCaptured = true;
                    Blocks.junction.unlock();
                    Blocks.router.unlock();
                    SectorPresets.groundZero.unlock();
                    for(var stack : Loadouts.basicShard.requirements()) state.rules.defaultTeam.core().items.set(stack.item, 3000);
                }
                control.saves.saveSector(state.getSector());
                key = control.saves.getCurrent().file.nameWithoutExtension();
            }
            Fi room = dataDirectory.child("rooms/" + key);
            room.mkdirs();
            if(campaign && !launch){
                new Fi("campaign7.msav").copyTo(room.child("a.msav"));
                new Fi("campaign7.msav").copyTo(room.child("data/a/world.msav"));
                new Fi("追加.msav").copyTo(room.child("b.msav"));
                Items.copper.unlock();
                Blocks.router.techNode.finishedRequirements[0].amount = 1;
                Blocks.router.techNode.save();
            }else if(!launch) new Fi("caldera.msav").copyTo(room.child("入口.MSAV"));
            if(!launch) new Fi("canyon.msav").copyTo(room.child("峡谷 测试.msav"));
            Core.settings.put("hostinfo", true);
            ui.host.show();
            // Simulate native launchers with an unusable java.class.path.
            System.setProperty("java.class.path", "missing.jar");
            if(ui.host.find(e -> e instanceof TextButton b && "多地图联机".contentEquals(b.getText())) != null) throw new AssertionError("Duplicate hosting button");
            click(Core.bundle.get("host"));

        }
        Events.run(Trigger.update, DesktopRoomTest::update);
    }

    static void click(String label){
        Core.scene.getDialog().find(e -> e instanceof TextButton b && label.contentEquals(b.getText())).fireClick();
    }

    static void launchUpdate(){
        boolean initiator = owner == new Fi("launch.txt").readString().trim().equals("host");
        var target = SectorPresets.frozenForest.sector;
        if(step < 2){
            if(netClient.roomSectors.isEmpty()) return;
            if(netClient.roomSectors.size != (standby ? 2 : 1)) throw new AssertionError("Expected one map");
            mark(owner ? "host-ready" : "guest-ready");
            since = Time.millis();
            step = 2;
        }else if(step == 2 && sync.child("guest-ready").exists()){
            if(target.preset.unlockedHost()) throw new AssertionError("Expected locked destination");
            // Simulate a mobile client opening the map before its room list arrives.
            if(!owner && !standby){
                netClient.multiWorld = false;
                netClient.roomSectors.clear();
                mobile = true;
            }
            ui.paused.show();
            if(!ui.paused.isShown()) throw new AssertionError("Pause menu blocked");
            click(Core.bundle.get("planetmap"));
            if(!ui.planet.isShown()) throw new AssertionError("Planet blocked");
            if(!owner && !standby) mobile = false;
            ui.planet.selectSector(SectorPresets.crateredBattleground.sector);
            if(ui.planet.selected != null) throw new AssertionError("Distant sector visible");
            ui.planet.selectSector(target);
            if(ui.planet.selected != target) throw new AssertionError("Missing next sector");
            mark(owner ? "host-view" : "guest-view");
            since = Time.millis();
            step = 3;
        }else if(step == 3 && sync.child("host-view").exists() && sync.child("guest-view").exists()){
            if(standby){
                if(netClient.roomSectors.get(target, -1) != -2) throw new AssertionError("Expected standby base");
                var remote = mindustry.core.RoomClient.view(target);
                var live = mindustry.core.RoomClient.view(state.getSector()).info;
                if(live.wave != 3 || live.items.get(Items.copper) != 3000 || !remote.name().equals("Northern base") || Core.scene.getDialog() != ui.planet){
                    if(Time.timeSinceMillis(since) > 8000) throw new AssertionError("Missing sector statistics or planet dialog");
                    return;
                }
                if(remote.info.contentIcon != Items.copper || !remote.isAttacked() || remote.info.wave != 12 ||
                    remote.items().get(Items.copper) != 789 || remote.info == target.info ||
                    (!owner && target.info.name != null)) throw new AssertionError("Incorrect sector view");
                click(Core.bundle.get("stats"));
                step = 30;
                since = Time.millis();
                return;
            }
            if(owner) mindustry.gen.Call.serverPacketReliable("crystal-research", target.preset.name);
            step = 10;
        }else if(step == 30 && Time.timeSinceMillis(since) > 700){
            mark(owner ? "host-stats" : "guest-stats");
            Core.scene.getDialog().hide();
            step = 31;
        }else if(step == 31 && Core.scene.getDialog() == ui.planet){
            if(initiator){
                mark("planet");
                click(Core.bundle.get("sectors.go"));
                mark("existing");
            }
            step = initiator ? 8 : 4;
            return;
        }else if(step == 10 && target.preset.unlockedHost() && Time.timeSinceMillis(since) > 900){
            if(!ui.planet.isShown()) throw new AssertionError("No planet");
            if(initiator){
                mark("planet");
                click(Core.bundle.get("sectors.launch"));
            }
            step = 4;
            since = Time.millis();
        }else if(step == 4 && initiator && Time.timeSinceMillis(since) > 800){
            mark("loadout");
            click(Core.bundle.get("launch.text"));
            step = 8;
        }else if(step == 4 && !initiator && netClient.roomSectors.get(target, -1) >= 0 && sync.child("launched").exists()){
            if(state.getSector() != SectorPresets.groundZero.sector) throw new AssertionError("Moved both players");
            if(standby ? state.rules.defaultTeam.core().items.get(Items.copper) != 3000 : state.rules.defaultTeam.core().items.get(Items.copper) >= 3000) throw new AssertionError("No charge");
            arc.struct.Seq<String> messages = Reflect.get(ui.chatfrag, "messages");
            if(messages.contains(m -> m.contains("has disconnected."))) throw new AssertionError("False disconnect on transfer");
            mark("stayed");
            click(Core.bundle.get("sectors.go"));
            step = 8;
        }else if(step == 8 && state.getSector() == target && netClient.roomSectors.size == 2){
            if(owner){
                var first = SectorPresets.groundZero.sector;
                Fi room = dataDirectory.child("rooms/" + first.save.file.nameWithoutExtension());
                String id = "sector-" + target.planet.id + "-" + target.id;
                if(!control.saves.getSectorFile(target).exists() || room.child("data/" + id + "/world.msav").exists())
                    throw new AssertionError("Expected only the host's local sector save");
            }
            if(standby && state.wave != 12) throw new AssertionError("Wave lost");
            if(state.rules.defaultTeam.core().items.get(Items.copper) != (standby ? 789 : 2000)) throw new AssertionError("Cargo lost");
            mark(initiator ? "launched" : "followed");
            step = 9;
        }else if(step == 9 && sync.child("followed").exists()){
            step = 5;
        }else if(Time.timeSinceMillis(since) > 30000) throw new AssertionError("Launch timeout " + step);
    }

    static void campaignUpdate(){
        int paid = netClient.roomPaid.get("serpulo/junction/copper", 0);
        int copper = state.rules.defaultTeam.core().items.get(Items.copper);
        if(step < 2){
            if(netClient.roomSectors.isEmpty()) return;
            mark(owner ? "host-ready" : "guest-ready");
            step = 2;
        }else if(step == 2 && sync.child("guest-ready").exists() && (owner || Blocks.conveyor.unlockedHost())){
            ui.research.show();
            if(!ui.research.isShown()) throw new AssertionError("Research blocked");
            since = Time.millis();
            step = 3;
        }else if(step == 3 && Time.timeSinceMillis(since) > 600){
            var block = owner ? Blocks.conveyor : Blocks.junction;
            var button = ui.research.find(e -> e.userObject == block.techNode);
            if(button == null || !button.visible) throw new AssertionError("Missing node " + block);
            if(netClient.roomOwner != owner) throw new AssertionError("Wrong research permission");
            if(owner){
                button.fireClick();
            }else{
                if(!((arc.scene.ui.Button)button).isDisabled()) throw new AssertionError("Guest can research");
                mindustry.gen.Call.serverPacketReliable("crystal-research", "junction");
            }
            since = Time.millis();
            step = 4;
        }else if(step == 4 && Blocks.conveyor.unlockedHost() && Time.timeSinceMillis(since) > 1200){
            if(Blocks.junction.unlockedHost() || copper != 2 || paid != 0)
                throw new AssertionError("Unexpected research or charge");
            ui.research.hide();
            if(!owner){
                ui.planet.show();
                ui.planet.selectSector(SectorPresets.frozenForest.sector);
            }
            since = Time.millis();
            step = 8;
        }else if(!owner && step == 8 && Time.timeSinceMillis(since) > 900){
            mark("planet");
            click(Core.bundle.get("sectors.go"));
            step = 9;
        }else if(!owner && step == 9 && state.getSector() == SectorPresets.frozenForest.sector){
            if(!Blocks.conveyor.unlockedHost() || Blocks.junction.unlockedHost()) throw new AssertionError("Lost research after transfer");
            mark("guest-moved");
            since = Time.millis();
            step = 10;
        }else if(owner && step == 8 && sync.child("guest-moved").exists()){
            if(Blocks.junction.unlockedHost() || copper != 2 || paid != 0)
                throw new AssertionError("Guest research accepted");
            if(state.getSector() != SectorPresets.groundZero.sector) throw new AssertionError("Host moved");
            mark("host-stayed");
            mindustry.core.RoomClient.research(Blocks.junction.techNode);
            since = Time.millis();
            step = 10;
        }else if(step == 10 && paid == 2 && (!owner || copper == 0)){
            if(Blocks.junction.unlockedHost()) throw new AssertionError("Premature unlock");
            if(owner){
                mindustry.gen.Call.serverPacketReliable("crystal-room", "map 1");
                since = Time.millis();
                step = 11;
            }else{
                mark("partial");
                step = 12;
            }
        }else if(owner && step == 11 && state.getSector() == SectorPresets.frozenForest.sector &&
            netClient.roomOwner && paid == 2 && sync.child("partial").exists()){
            mindustry.core.RoomClient.research(Blocks.junction.techNode);
            step = 12;
        }else if(step == 12 && Blocks.junction.unlockedHost() && paid == 0 &&
            copper == 500 - Blocks.junction.techNode.requirements[0].amount + 2){
            if(owner) mark("completed");
            step = 5;
        }else if(step >= 3 && Time.timeSinceMillis(since) > 15000){
            throw new AssertionError("Campaign timeout " + step + " paid=" + paid + " copper=" + copper + " unlocked=" + Blocks.junction.unlockedHost());
        }
    }

    static final boolean relay = new Fi("relay.txt").exists();

    static boolean relayStarted;

    static void relayRoom(boolean create){
        try{
            var loader = mods.getMod("claj").loader;
            if(create){
                ui.paused.show();
                var button = (TextButton)ui.paused.cont.find(e -> e instanceof TextButton b && Core.bundle.get("claj.manage.name").contentEquals(b.getText()));
                if(button != null) button.act(0f);
                if(button == null || button.isDisabled()) throw new AssertionError("CLaJ management disabled");
                ui.paused.hide();
                var type = loader.loadClass("com.xpdustry.claj.api.Claj");
                var cons = arc.func.Cons.class;
                type.getMethod("createRoom", String.class, int.class, cons, cons, cons).invoke(type.getMethod("get").invoke(null),
                    "127.0.0.1", Integer.parseInt(new Fi("relay.txt").readString().trim()),
                    (arc.func.Cons<Object>)link -> sync.child("link").writeString(link.toString()),
                    (arc.func.Cons<Object>)reason -> Log.info("CLaJ closed @", reason),
                    (arc.func.Cons<Throwable>)error -> { throw new AssertionError(error); });
            }else{
                var join = loader.loadClass("com.xpdustry.claj.client.ClajUi").getField("join").get(null);
                var type = loader.loadClass("com.xpdustry.claj.api.ClajLink");
                join.getClass().getMethod("joinRoom", type).invoke(join, type.getMethod("fromString", String.class).invoke(null, sync.child("link").readString()));
            }
        }catch(Exception e){ throw new AssertionError(e); }
    }

    static void update(){
        if(!owner && step == 0 && sync.child("host-ready").exists()){
            if(relay){
                if(!sync.child("link").exists()) return;
                relayRoom(false);
            }else ui.join.connect("127.0.0.1", port);
            step = 1;
        }
        if(step == 5 && (!owner || sync.child("guest-done").exists())){
            step = 6;
            netClient.disconnectQuietly();
            if(!owner) sync.child("guest-done").writeString("done");
            if(!campaign) Time.runTask(60f, () -> Core.app.exit());
            since = Time.millis();
            return;
        }
        if(campaign && step == 6){
            if(Time.timeSinceMillis(since) > 15000) throw new AssertionError("Save sync timeout");
            if(net.active() || crystalengine.RoomHost.running()) return;
            var first = SectorPresets.groundZero.sector;
            var second = SectorPresets.frozenForest.sector;
            if(launch && owner){
                if(first.save == null || second.save == null) return;
                if(standby && !dataDirectory.child("rooms/" + first.save.file.nameWithoutExtension() +
                    "/links/sector-" + second.planet.id + "-" + second.id + ".txt").exists()) return;
                if(standby && second.save.meta.wave != 12) throw new AssertionError("Saved wave lost");
                logic.reset();
                first.save.load();
                if(standby ? state.rules.defaultTeam.core().items.get(Items.copper) != 3000 : state.rules.defaultTeam.core().items.get(Items.copper) >= 3000) throw new AssertionError("Charge lost");
                mark("solo-restored");
                state.set(mindustry.core.GameState.State.playing);
                ui.host.show();
                ui.host.runHost();
                step = 20;
                since = Time.millis();
                return;
            }
            if(owner){
                if(first.save == null || second.save == null || !Blocks.junction.unlocked()) return;
                if(!Blocks.conveyor.unlocked() || Blocks.router.techNode.finishedRequirements[0].amount != 1)
                    throw new AssertionError("Missing technology progress");
                step = 7;
                logic.reset();
                first.save.load();
                if(state.wave != 3 || state.rules.defaultTeam.core().items.get(Items.copper) != 0)
                    throw new AssertionError("Wrong first solo inventory or wave");
                logic.reset();
                second.save.load();
                if(state.wave != 4 || state.rules.defaultTeam.core().items.get(Items.copper) != 502 - Blocks.junction.techNode.requirements[0].amount)
                    throw new AssertionError("Wrong second solo inventory or wave");
                mark("solo-restored");
                logic.reset();
                first.save.load();
                state.set(mindustry.core.GameState.State.playing);
                state.wave = 9;
                state.rules.defaultTeam.core().items.set(Items.copper, 123);
                Blocks.router.techNode.finishedRequirements[0].amount = 3;
                SectorPresets.frozenForest.sector.info.wasCaptured = true;
                ui.host.show();
                click(Core.bundle.get("host"));
                step = 20;
                since = Time.millis();
                return;
            }else{
                if(first.save != null || second.save != null || SectorPresets.frozenForest.unlocked() || Blocks.junction.unlocked() || Blocks.conveyor.unlocked())
                    throw new AssertionError("Guest progress changed");
                mark("guest-isolated");
                step = 7;
            }
            Core.app.exit();
            return;
        }
        if(!net.client() || !state.isGame() || netClient.isConnecting() || !player.isAdded()) return;
        if(campaign && step >= 20 && step < 30){
            if(launch && step == 20 && netClient.roomOwner && netClient.roomSectors.containsKey(SectorPresets.frozenForest.sector)){
                mark("room-resumed");
                step = 21;
                netClient.disconnectQuietly();
                Time.runTask(180f, Core.app::exit);
            }
            if(step == 20 && netClient.roomOwner && netClient.roomPaid.get("serpulo/router/copper", 0) == 3 &&
                netClient.roomCaptured.contains("serpulo/" + SectorPresets.frozenForest.sector.id)){
                if(state.wave != 9 || state.rules.defaultTeam.core().items.get(Items.copper) != 123 ||
                    !Blocks.junction.unlockedHost()) throw new AssertionError("Room ignored solo changes");
                mark("room-resumed");
                step = 21;
                netClient.disconnectQuietly();
                Time.runTask(180f, Core.app::exit);
            }
            if(Time.timeSinceMillis(since) > 15000) throw new AssertionError("Reopen timeout");
            return;
        }
        if(player.admin != owner) throw new AssertionError("Wrong admin status");
        if(owner && relay && !relayStarted && netClient.multiWorld && netClient.roomOwner){
            relayStarted = true;
            relayRoom(true);
        }
        if(campaign){
            if(launch) launchUpdate();
            else campaignUpdate();
            return;
        }
        String map = state.map.name();
        if(step < 2 && map.equals("Ancient Caldera")){
            if(!netClient.multiWorld) return;
            mark(owner ? "host-ready" : "guest-ready");
            tick = state.tick;
            since = Time.millis();
            step = 2;
        }else if(owner && step == 2 && sync.child("guest-ready").exists() && Time.timeSinceMillis(since) > 1500){
            ui.paused.show();
            if(ui.paused.find(e -> e instanceof TextButton b && "切换地图".contentEquals(b.getText())) != null) throw new AssertionError("Unexpected switch button");
            ui.paused.hide();
            mindustry.gen.Call.serverPacketReliable("crystal-room", "map 1");
            step = 3;
        }else if(owner && step == 3 && map.equals("Canyon")){
            since = Time.millis();
            step = 4;
        }else if(owner && step == 4 && map.equals("Canyon") && Time.timeSinceMillis(since) > 1500){
            mark("host-moved");
            step = 5;
        }else if(!owner && step == 2 && sync.child("host-moved").exists() && map.equals("Ancient Caldera") && state.tick > tick + 30){
            mark("guest-stayed");
            mindustry.gen.Call.serverPacketReliable("crystal-room", "map 1");
            step = 3;
        }else if(!owner && step == 3 && map.equals("Canyon")){
            since = Time.millis();
            step = 4;
        }else if(!owner && step == 4 && Time.timeSinceMillis(since) > 1500 && map.equals("Canyon")){
            mark("guest-moved");
            step = 5;
        }
    }

    public static void main(String[] args){
        owner = args[0].equals("host");
        port = Integer.parseInt(args[1]);
        Events.on(ClientLoadEvent.class, e -> Time.runTask(90f, DesktopRoomTest::start));
        DesktopLauncher.main(new String[]{"-maximized","false","-width","900","-height","700"});
    }
}
