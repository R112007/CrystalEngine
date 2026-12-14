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
    static boolean campaign = new Fi("campaign7.msav").exists();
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
            Fi room = dataDirectory.child("rooms/custom-" + Integer.toHexString(state.map.name().hashCode()));
            room.mkdirs();
            if(campaign){
                new Fi("campaign7.msav").copyTo(room.child("a.msav"));
                new Fi("追加.msav").copyTo(room.child("b.msav"));
                Items.copper.unlock();
            }else new Fi("caldera.msav").copyTo(room.child("入口.MSAV"));
            new Fi("canyon.msav").copyTo(room.child("峡谷 测试.msav"));
            Core.settings.put("hostinfo", true);
            ui.host.show();
            // Simulate native launchers with an unusable java.class.path.
            System.setProperty("java.class.path", "missing.jar");
            click("多地图联机");
        }
        Events.run(Trigger.update, DesktopRoomTest::update);
    }

    static void click(String label){
        Core.scene.getDialog().find(e -> e instanceof TextButton b && label.contentEquals(b.getText())).fireClick();
    }

    static void campaignUpdate(){
        int paid = netClient.roomPaid.get("serpulo/junction/copper", 0);
        int copper = state.rules.defaultTeam.core().items.get(Items.copper);
        if(step < 2){
            if(Core.scene.getDialog() == null || Core.scene.getDialog().find(e -> e instanceof TextButton b && "2. b".contentEquals(b.getText())) == null) return;
            click("取消");
            mark(owner ? "host-ready" : "guest-ready");
            step = 2;
        }else if(step == 2 && sync.child("guest-ready").exists() && (owner || Blocks.conveyor.unlockedHost())){
            ui.research.show();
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
            click("前往地图");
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
            mindustry.gen.Call.serverPacketReliable("crystal-research", "junction");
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
            mindustry.gen.Call.serverPacketReliable("crystal-research", "junction");
            step = 12;
        }else if(step == 12 && Blocks.junction.unlockedHost() && paid == 0 &&
            copper == 500 - Blocks.junction.techNode.requirements[0].amount + 2){
            if(owner) mark("completed");
            step = 5;
        }else if(step >= 3 && Time.timeSinceMillis(since) > 15000){
            throw new AssertionError("Campaign timeout " + step + " paid=" + paid + " copper=" + copper + " unlocked=" + Blocks.junction.unlockedHost());
        }
    }

    static void update(){
        if(!owner && step == 0 && sync.child("host-ready").exists()){
            ui.join.connect("127.0.0.1", port);
            step = 1;
        }
        if(step == 5 && (!owner || sync.child("guest-done").exists())){
            step = 6;
            netClient.disconnectQuietly();
            if(!owner) sync.child("guest-done").writeString("done");
            Time.runTask(60f, () -> Core.app.exit());
            return;
        }
        if(!net.client() || !state.isGame() || netClient.isConnecting() || !player.isAdded()) return;
        if(player.admin != owner) throw new AssertionError("Wrong admin status");
        if(campaign){
            campaignUpdate();
            return;
        }
        String map = state.map.name();
        if(step < 2 && map.equals("Ancient Caldera")){
            if(Core.scene.root.find(e -> e instanceof TextButton b && "2. 峡谷 测试".contentEquals(b.getText())) == null) return;
            mark(owner ? "host-ready" : "guest-ready");
            if(owner) click("取消");
            tick = state.tick;
            since = Time.millis();
            step = 2;
        }else if(owner && step == 2 && sync.child("guest-ready").exists() && Time.timeSinceMillis(since) > 1500){
            ui.paused.show();
            click("切换地图");
            step = 7;
        }else if(owner && step == 7 && Core.scene.root.find(e -> e instanceof TextButton b && "2. 峡谷 测试".contentEquals(b.getText())) != null){
            click("2. 峡谷 测试");
            step = 3;
        }else if(owner && step == 3 && map.equals("Canyon")){
            since = Time.millis();
            step = 4;
        }else if(owner && step == 4 && map.equals("Canyon") && Time.timeSinceMillis(since) > 1500){
            mark("host-moved");
            step = 5;
        }else if(!owner && step == 2 && sync.child("host-moved").exists() && map.equals("Ancient Caldera") && state.tick > tick + 30){
            mark("guest-stayed");
            click("2. 峡谷 测试");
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
