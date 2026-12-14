package crystalengine;

import arc.*;
import arc.files.*;
import arc.util.*;
import mindustry.ctype.*;
import mindustry.io.*;
import mindustry.ui.dialogs.*;
import java.io.*;
import java.util.*;
import static mindustry.Vars.*;

/** Desktop host is a normal client, so moving it never unloads a world. */
public final class RoomHost{
    private static volatile Process child;
    private static String ticket, endpoint;

    public static String login(String address, String original){
        if(ticket == null || !address.endsWith("/" + endpoint) || child == null || !child.isAlive()) return original;
        String value = ticket;
        ticket = null;
        return value;
    }

    public static void show(HostDialog host){
        var slot = control.saves.getCurrent();
        String key = slot == null ? "custom-" + Integer.toHexString(state.map.name().hashCode()) : slot.file.nameWithoutExtension();
        Fi root = dataDirectory.child("rooms").child(key);
        root.mkdirs();
        Fi progress = root.child("data/main/world.msav");
        boolean resume = progress.exists() || SaveIO.backupFileFor(progress).exists();
        BaseDialog dialog = new BaseDialog("多地图联机");
        dialog.addCloseButton();
        dialog.cont.add(resume ? "继续此房间的独立存档，原单人存档保持不变。" :
            "以当前地图为 main 创建独立房间，进度保存在房间目录。").wrap().width(480f).row();
        dialog.cont.add("内置空间站 station。首次开房前可放入 station.msav 自定义空间站。\n将其他地图或存档放入目录，例如 underground.msav。\n文件名使用小写英文、数字、短横线或下划线。\n进入后在聊天栏输入 /world 查看地图。").wrap().width(480f).pad(12f).row();
        dialog.cont.button("打开房间目录", () -> Core.app.openFolder(root.absolutePath())).size(300f, 56f).row();
        dialog.cont.button(resume ? "继续房间" : "创建房间", () -> {
            if(player.name.trim().isEmpty()){ ui.showInfo("@noname"); return; }
            if(child != null && child.isAlive()){ ui.showInfo("上一个房间仍在运行或保存中。"); return; }
            try{
                if(!resume){
                    Fi main = root.child("main.msav");
                    if(main.exists()) main.copyTo(root.child("previous-main.bak"));
                    SaveIO.save(main);
                    StringBuilder unlocked = new StringBuilder();
                    for(ContentType type : ContentType.all){
                        for(Content item : content.getBy(type)){
                            if(item instanceof UnlockableContent u && u.unlocked()) unlocked.append(u.name).append('\n');
                        }
                    }
                    root.child("unlocked.txt").writeString(unlocked.toString());
                }
                StringBuilder paths = new StringBuilder();
                mods.eachEnabled(mod -> {
                    if(!mod.meta.hidden) paths.append(mod.file.absolutePath()).append('\n');
                });
                root.child("content-mods.txt").writeString(paths.toString());
                launch(root, Core.settings.getInt("port", port));
                dialog.hide();
                host.hide();
            }catch(Exception e){ ui.showException(e); }
        }).size(300f, 56f).padTop(8f);
        dialog.show();
    }

    private static void launch(Fi root, int listenPort) throws Exception{
        File java = new File(System.getProperty("java.home"), OS.isWindows ? "bin/java.exe" : "bin/java");
        StringJoiner cp = new StringJoiner(File.pathSeparator);
        for(String path : System.getProperty("java.class.path").split(File.pathSeparator)){
            cp.add(new File(path).getAbsolutePath());
        }
        if(new File("bundles/bundle.properties").isFile()) cp.add(new File(".").getAbsolutePath());
        var builder = new ProcessBuilder(java.getAbsolutePath(), "-cp", cp.toString(),
            "crystalengine.RoomServer", root.absolutePath(), String.valueOf(listenPort));
        builder.directory(root.file()).redirectErrorStream(true);
        String secret = UUID.randomUUID().toString();
        builder.environment().put("CRYSTAL_OWNER", secret);
        Process process = builder.start();
        child = process;
        ui.loadfrag.show("@hosting");
        ui.loadfrag.setButton(() -> {
            if(child == process){
                child = null;
                process.destroy();
                ui.loadfrag.hide();
            }
        });
        Threads.daemon("Room monitor", () -> {
            boolean started = false;
            try(var reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                var log = new PrintWriter(root.child("room.log").file(), "UTF-8")){
                String line;
                while((line = reader.readLine()) != null){
                    log.println(line);
                    log.flush();
                    if(!started && line.startsWith("CRYSTAL_READY ")){
                        started = true;
                        Core.app.post(() -> {
                            if(child != process) return;
                            endpoint = "127.0.0.1:" + listenPort;
                            ticket = secret;
                            ui.loadfrag.hide();
                            ui.join.connect("127.0.0.1", listenPort);
                        });
                    }
                }
                if(process.waitFor() != 0 || !started) throw new IOException("See " + root.child("room.log").absolutePath());
            }catch(Exception e){
                if(process.isAlive()) process.destroy();
                Core.app.post(() -> {
                    if(child == process){
                        ticket = null;
                        ui.loadfrag.hide();
                        ui.showException(e);
                    }
                });
            }
        });
    }
}
