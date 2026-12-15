package crystalengine;

import arc.*;
import arc.files.*;
import arc.util.*;
import mindustry.ctype.*;
import mindustry.io.*;
import mindustry.ui.dialogs.*;
import mindustry.ui.FileChooser;
import arc.scene.ui.layout.Table;
import java.io.*;
import java.util.*;
import static mindustry.Vars.*;

/** The host is a normal client, so moving it never unloads a world. */
public final class RoomHost{
    public interface MobileLauncher{
        void start(Fi root, int port, String secret, Runnable ready, java.util.function.Consumer<String> finished);
        void stop();
    }
    public static MobileLauncher mobile;
    private static boolean hosting;
    private static volatile Process child;
    private static String ticket, endpoint;
    static int roomPort;

    public static boolean running(){
        return hosting || child != null;
    }

    public static String login(String address, String original){
        if(ticket == null || !address.endsWith("/" + endpoint) || (!hosting && (child == null || !child.isAlive()))) return original;
        String value = ticket;
        ticket = null;
        return value;
    }

    private static Fi root(){
        var slot = control.saves.getCurrent();
        String key = slot == null ? "custom-" + Integer.toHexString(state.map.name().hashCode()) : slot.file.nameWithoutExtension();
        if(slot != null){
            String alias = Core.settings.getString("crystal-room-root-" + slot.file.name(), "");
            if(alias.matches("custom-[0-9a-f]+")) key = alias;
        }
        Fi root = dataDirectory.child("rooms").child(key);
        root.mkdirs();
        return root;
    }

    public static void start(HostDialog host, int listenPort) throws IOException{
        if(!Core.app.isDesktop() && mobile == null) throw new IOException("当前平台不支持开房，Android 房主需要 Android 13 或更高版本。");
        if(net.active() || running()) throw new IOException("当前已联机或上一个房间仍在保存中。");
        try{
            Fi root = root();
            var catalog = new RoomCatalog(root, true);
            Map<String, Fi> imports = new TreeMap<>();
            if(catalog.files.isEmpty()){
                catalog.entry = "当前地图";
                catalog.disabled.remove(catalog.entry);
                imports.put(catalog.entry, null);
            }
            var claj = mods.getMod("claj");
            String relay = mobile == null && claj != null && claj.enabled() ? Core.settings.getString("crystal-room-relay", "") : "";
            open(host, root, catalog, imports, null, relay, listenPort);
        }catch(Exception error){ ui.showException(error); }
    }

    public static void configure(HostDialog host){
        Fi root = root();
        var catalog = new RoomCatalog(root, true);
        Map<String, Fi> imports = new TreeMap<>();
        String current = "当前地图";
        if(catalog.files.isEmpty()){
            imports.put(current, null);
            catalog.entry = current;
        }
        BaseDialog dialog = new BaseDialog("房间配置");
        dialog.addCloseButton();
        Table body = mobile == null ? dialog.cont : new Table();
        if(mobile != null) dialog.cont.pane(body).grow();
        body.add("勾选同时运行的存档，点击「设为入口」选择出生地图。进度直接保存到房主的本地存档。").wrap().width(530f).row();
        Table list = new Table();
        Set<String> reserved = OS.isWindows ? new TreeSet<>(String.CASE_INSENSITIVE_ORDER) : new TreeSet<>();
        reserved.addAll(catalog.files.keySet());
        reserved.addAll(imports.keySet());
        Runnable refresh = () -> {
            list.clearChildren();
            Set<String> names = new TreeSet<>(catalog.files.keySet());
            names.addAll(imports.keySet());
            for(String name : names){
                list.check(name.replace("[", "[["), !catalog.disabled.contains(name), on -> {
                    if(on) catalog.disabled.remove(name);
                    else catalog.disabled.add(name);
                    if(!on && name.equals(catalog.entry)){
                        catalog.entry = names.stream().filter(n -> !catalog.disabled.contains(n)).findFirst().orElse(null);
                    }
                    if(on && catalog.entry == null) catalog.entry = name;
                }).left().pad(6f);
                list.button("设为入口", () -> catalog.entry = name).width(155f).height(48f)
                    .disabled(b -> catalog.disabled.contains(name))
                    .update(b -> b.setText(name.equals(catalog.entry) ? "[accent]入口" : "设为入口"));
                list.row();
            }
        };
        refresh.run();
        body.pane(list).size(550f, 245f).row();
        java.util.function.BiConsumer<String, Fi> add = (label, file) -> {
            if(file != null && ((mobile == null && !RoomCatalog.valid(file)) || !SaveIO.isSaveValid(file))){ ui.showInfo("无效存档 " + file.name()); return; }
            String base = label.replaceAll("[^\\p{L}\\p{N} _,-]", "_").trim();
            if(base.isEmpty()) base = "存档";
            String name = base;
            for(int i = 2; reserved.contains(name) ||
                root.child(name + ".msav").exists() || root.child("data").child(name).exists(); i++) name = base + "-" + i;
            reserved.add(name);
            imports.put(name, file);
            catalog.disabled.remove(name);
            if(catalog.entry == null) catalog.entry = name;
            refresh.run();
        };
        body.table(t -> {
            t.button("当前地图", () -> add.accept(current, null)).size(150f, 52f);
            t.button("选择存档", () -> {
                BaseDialog saves = new BaseDialog("选择存档");
                saves.addCloseButton();
                saves.cont.pane(items -> {
                    for(var saved : control.saves.getSaveSlots()){
                        String name = saved.getName() + " (" + saved.file.nameWithoutExtension() + ")";
                        items.button(name, () -> {
                            add.accept(name, saved.file);
                            saves.hide();
                        }).width(460f).height(54f).row();
                    }
                });
                saves.show();
            }).size(185f, 52f);
            t.button("导入 msav", () -> FileChooser.open("msav").submitMulti(files -> {
                for(Fi f : files) add.accept(f.nameWithoutExtension(), f);
            })).size(185f, 52f);
        }).row();
        if(mobile == null) body.button("打开房间目录", () -> Core.app.openFolder(root.absolutePath())).size(300f, 52f).row();
        var claj = mods.getMod("claj");
        var relay = new arc.scene.ui.TextField(Core.settings.getString("crystal-room-relay", ""));
        if(mobile == null && claj != null && claj.enabled()){
            relay.setMessageText("可选 CLaJ 中继地址 host:port，留空可在暂停菜单创建");
            body.add(relay).size(530f, 48f).row();
        }
        dialog.buttons.button("保存配置", () -> open(host, root, catalog, imports, dialog, relay.getText().trim(), 0)).size(210f, 58f);
        dialog.show();
    }

    private static void open(HostDialog host, Fi root, RoomCatalog catalog, Map<String, Fi> imports, BaseDialog dialog, String relay, int listenPort){
        if(player.name.trim().isEmpty()){ ui.showInfo("@noname"); return; }
        if(hosting || child != null){ ui.showInfo("上一个房间仍在运行或保存中。"); return; }
        if(catalog.entry == null){ ui.showInfo("请至少选择一个存档。"); return; }
        try{
            StringBuilder paths = new StringBuilder();
            mods.eachEnabled(mod -> {
                if(!mod.meta.hidden) paths.append(mod.file.absolutePath()).append('\n');
            });
            for(var item : imports.entrySet()){
                if(catalog.disabled.contains(item.getKey())) continue;
                Fi dest = root.child(item.getKey() + ".msav");
                if(dest.exists()) throw new IOException("文件已存在 " + dest.name());
                Fi source = item.getValue();
                if(source == null){
                    if(control.saves.getCurrent() == null){
                        if(state.isCampaign()) control.saves.saveSector(state.getSector());
                        else control.saves.addSave(state.map.name());
                        Core.settings.put("crystal-room-root-" + control.saves.getCurrent().file.name(), root.name());
                    }
                    source = control.saves.getCurrent().file;
                }else if(!control.saves.getSaveSlots().contains(s -> s.file.equals(item.getValue()))){
                    source.copyTo(dest);
                    continue;
                }
                RoomSaves.link(root, item.getKey()).writeString(source.name());
            }
            root.child("selection.txt").writeString(catalog.entry + "\n" + String.join("\n", catalog.disabled));
            if(dialog != null){
                Core.settings.put("crystal-room-relay", relay);
                dialog.hide();
                return;
            }
            root.child("content-mods.txt").writeString(paths.toString());
            var saves = new RoomSaves(root);
            saves.prepare(() -> {
                try{ startPrepared(host, root, relay, saves, listenPort); }
                catch(Exception e){ ui.showException(e); }
            });
        }catch(Exception e){ ui.showException(e); }
    }

    private static void startPrepared(HostDialog host, Fi root, String relay, RoomSaves saves, int listenPort) throws Exception{
        StringBuilder unlocked = new StringBuilder();
        for(ContentType type : ContentType.all){
            for(Content item : content.getBy(type)){
                if(item instanceof UnlockableContent u && u.unlocked() && !u.alwaysUnlocked)
                    unlocked.append(type.name()).append('\t').append(u.name).append('\n');
            }
        }
        root.child("unlocked.txt").writeString(unlocked.toString());
        StringBuilder captured = new StringBuilder();
        for(var planet : content.planets()){
            for(var sector : planet.sectors){
                if(sector.info.wasCaptured || sector.isCaptured())
                    captured.append("capture\t").append(planet.name).append('\t').append(sector.id).append('\n');
            }
        }
        root.child("captured.txt").writeString(captured.toString());
        StringBuilder paid = new StringBuilder();
        for(var planet : content.planets()) for(var node : mindustry.content.TechTree.all){
            if(node.rootNode == null || node.rootNode != planet.techTree || node.content.unlocked()) continue;
            for(var stack : node.finishedRequirements){
                if(stack.amount > 0) paid.append("paid\t").append(planet.name).append('/').append(node.content.name)
                    .append('/').append(stack.item.name).append('\t').append(stack.amount).append('\n');
            }
        }
        root.child("host-progress.txt").writeString(paid.toString());
        launch(root, listenPort, relay, saves);
        host.hide();
    }

    private static void launch(Fi root, int listenPort, String relay, RoomSaves saves) throws Exception{
        roomPort = listenPort;
        if(mobile != null){
            String key = UUID.randomUUID().toString();
            mobile.start(root, listenPort, key, () -> {
                if(!hosting) return;
                endpoint = "127.0.0.1:" + listenPort;
                ticket = key;
                ui.loadfrag.hide();
                control.saves.resetSave();
                ui.join.connect("127.0.0.1", listenPort);
            }, error -> {
                hosting = false;
                ticket = null;
                if(error == null) saves.finish();
                if(error != null){
                    ui.loadfrag.hide();
                    ui.showInfo(error);
                }
            });
            hosting = true;
            ui.loadfrag.show("@hosting");
            ui.loadfrag.setButton(() -> {
                mobile.stop();
                hosting = false;
                ui.loadfrag.hide();
            });
            return;
        }
        File java = new File(System.getProperty("java.home"), OS.isWindows ? "bin/java.exe" : "bin/java");
        StringJoiner cp = new StringJoiner(File.pathSeparator);
        // Packr can start the JVM with a relative classpath. The child runs in the room directory.
        File bundled = new File(System.getProperty("java.home"), "desktop.jar");
        if(bundled.isFile()) cp.add(bundled.getCanonicalPath());
        var source = Class.forName("crystalengine.RoomServer", false, RoomHost.class.getClassLoader()).getProtectionDomain().getCodeSource();
        if(source != null) cp.add(new File(source.getLocation().toURI()).getCanonicalPath());
        for(String path : System.getProperty("java.class.path", "").split(File.pathSeparator)){
            if(!path.isEmpty()) cp.add(new File(path).getAbsolutePath());
        }
        if(new File("bundles/bundle.properties").isFile()) cp.add(new File(".").getAbsolutePath());
        var builder = new ProcessBuilder(java.getAbsolutePath(), "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-cp", cp.toString(),
            "crystalengine.RoomServer", root.absolutePath(), String.valueOf(listenPort));
        builder.directory(root.file()).redirectErrorStream(true);
        String secret = UUID.randomUUID().toString();
        builder.environment().put("CRYSTAL_OWNER", secret);
        builder.environment().remove("CRYSTAL_CLAJ");
        if(!relay.isEmpty()){
            var claj = mods.getMod("claj");
            builder.environment().put("CRYSTAL_CLAJ", relay);
            builder.environment().put("CRYSTAL_CLAJ_JAR", claj.file.absolutePath());
            builder.environment().put("CRYSTAL_CLAJ_VERSION", claj.meta.version);
        }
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
            try(var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
                var log = new PrintWriter(root.child("room.log").file(), "UTF-8")){
                String line;
                while((line = reader.readLine()) != null){
                    if(line.startsWith("CRYSTAL_CLAJ claj://")){
                        String link = line.substring("CRYSTAL_CLAJ ".length());
                        Core.app.post(() -> {
                            if(child == process && process.isAlive())
                                ui.showConfirm("CLaJ", link + "\n复制邀请链接？", () -> Core.app.setClipboardText(link));
                        });
                        continue;
                    }
                    if(line.startsWith("CRYSTAL_CLAJ_END ")){
                        Core.app.post(() -> {
                            if(child == process && process.isAlive()) ui.showInfo("CLaJ 中继连接已关闭，仍可直连。");
                        });
                    }
                    log.println(line);
                    log.flush();
                    if(!started && line.startsWith("CRYSTAL_READY ")){
                        started = true;
                        Core.app.post(() -> {
                            if(child != process) return;
                            endpoint = "127.0.0.1:" + listenPort;
                            ticket = secret;
                            ui.loadfrag.hide();
                            control.saves.resetSave();
                            ui.join.connect("127.0.0.1", listenPort);
                        });
                    }
                }
                if(process.waitFor() != 0 || !started) throw new IOException("See " + root.child("room.log").absolutePath());
                Core.app.post(() -> {
                    if(child == process){
                        child = null;
                        ticket = null;
                        saves.finish();
                    }
                });
            }catch(Exception e){
                if(process.isAlive()) process.destroy();
                Core.app.post(() -> {
                    if(child == process){
                        child = null;
                        ticket = null;
                        ui.loadfrag.hide();
                        ui.showException(e);
                    }
                });
            }
        });
    }
}
