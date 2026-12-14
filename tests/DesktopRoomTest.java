import arc.*;
import arc.files.Fi;
import arc.scene.ui.TextButton;
import arc.util.*;
import mindustry.desktop.DesktopLauncher;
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
            new Fi("caldera.msav").copyTo(room.child("入口.MSAV"));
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
