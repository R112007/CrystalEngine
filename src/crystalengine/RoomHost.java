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
        var catalog = new RoomCatalog(root);
        Map<String, Fi> imports = new TreeMap<>();
        String current = "当前地图";
        if(catalog.files.isEmpty()){
            imports.put(current, null);
            catalog.entry = current;
        }
        BaseDialog dialog = new BaseDialog("多地图联机");
        dialog.addCloseButton();
        dialog.cont.add("勾选同时运行的存档，点击「设为入口」选择出生地图。进入后输入 /world 切换。原存档保持不变。").wrap().width(530f).row();
        Table list = new Table();
        Set<String> reserved = new TreeSet<>(OS.isWindows ? String.CASE_INSENSITIVE_ORDER : Comparator.<String>naturalOrder());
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
        dialog.cont.pane(list).size(550f, 245f).row();
        java.util.function.BiConsumer<String, Fi> add = (label, file) -> {
            if(file != null && (!RoomCatalog.valid(file) || !SaveIO.isSaveValid(file))){ ui.showInfo("无效存档 " + file.name()); return; }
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
        dialog.cont.table(t -> {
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
        dialog.cont.button("打开房间目录", () -> Core.app.openFolder(root.absolutePath())).size(300f, 52f).row();
        dialog.cont.button("启动房间", () -> {
            if(player.name.trim().isEmpty()){ ui.showInfo("@noname"); return; }
            if(child != null && child.isAlive()){ ui.showInfo("上一个房间仍在运行或保存中。"); return; }
            if(catalog.entry == null){ ui.showInfo("请至少选择一个存档。"); return; }
            try{
                for(var item : imports.entrySet()){
                    if(catalog.disabled.contains(item.getKey())) continue;
                    Fi dest = root.child(item.getKey() + ".msav");
                    if(dest.exists()) throw new IOException("文件已存在 " + dest.name());
                    if(item.getValue() == null) SaveIO.save(dest);
                    else item.getValue().copyTo(dest);
                }
                root.child("selection.txt").writeString(catalog.entry + "\n" + String.join("\n", catalog.disabled));
                StringBuilder unlocked = new StringBuilder();
                for(ContentType type : ContentType.all){
                    for(Content item : content.getBy(type)){
                        if(item instanceof UnlockableContent u && u.unlocked()) unlocked.append(u.name).append('\n');
                    }
                }
                root.child("unlocked.txt").writeString(unlocked.toString());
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
        var builder = new ProcessBuilder(java.getAbsolutePath(), "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-cp", cp.toString(),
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
            try(var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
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
