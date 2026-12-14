package crystalengine;

import arc.Core;
import arc.files.Fi;
import arc.util.Log;
import arc.util.Threads;
import mindustry.core.GameState;
import mindustry.ui.FileChooser;

import java.io.*;
import java.util.*;
import java.util.zip.*;

import static mindustry.Vars.*;

/** Imports a user-selected Mindustry data export without reading another app's private files. */
public final class VanillaImport{
    private static final List<String> folders = Arrays.asList("maps", "saves", "mods", "schematics", "assetCache");
    private static final String settingsFile = "settings.bin";

    public static void show(){
        if(!state.isMenu()){
            ui.showInfo("请先返回主菜单，再导入数据。");
            return;
        }
        ui.showConfirm("导入 Mindustry 数据",
            "先在原版的「设置 → 数据 → 导出数据」保存 ZIP，再选择该文件。\n\n" +
            "将备份并替换 CrystalEngine 的设置、战役、存档、地图、模组、蓝图和资源缓存。多地图房间会保留。\n" +
            "备份位于数据目录的 import-backups 下。导入后游戏会退出，请重新打开。\n\n" +
            "[scarlet]模组可以执行代码，请只导入可信的备份。[]",
            () -> FileChooser.open("zip").submit(input -> {
                Fi base = Core.settings.getDataDirectory();
                ui.loadfrag.show("正在校验并导入数据…");
                Threads.daemon(() -> {
                    try{
                        Fi stage = prepare(input, base);
                        Core.app.post(() -> {
                            try{
                                Core.settings.manualSave();
                                install(stage, base);
                                Core.settings.clear();
                                Core.settings.load();
                                control.saves.resetSave();
                                state = new GameState();
                                Core.app.exit();
                            }catch(Exception error){
                                failed(error);
                            }
                        });
                    }catch(Exception error){
                        Core.app.post(() -> failed(error));
                    }
                });
            }));
    }

    private static void failed(Exception error){
        ui.loadfrag.hide();
        Log.err(error);
        ui.showException(error);
    }

    static Fi prepare(Fi input, Fi base) throws IOException{
        Fi stage = base.child("import-" + UUID.randomUUID());
        if(!stage.file().mkdir()) throw new IOException("无法创建导入目录");
        boolean ready = false;
        try{
            // Android document URIs may only provide a stream. ZipFile also verifies the central directory.
            Fi archive = stage.child("source.zip");
            byte[] buffer = new byte[65536];
            long remaining = Math.max(0, base.file().getUsableSpace() - (32L << 20));
            try(var in = input.read(); var out = archive.write(false)){
                for(int n; (n = in.read(buffer)) != -1;){
                    if((remaining -= n) < 0) throw new IOException("存储空间不足");
                    out.write(buffer, 0, n);
                }
            }
            try(var zip = new ZipFile(archive.file())){
                Set<String> paths = new HashSet<>();

                var entries = zip.entries();
                while(entries.hasMoreElements()){
                    var entry = entries.nextElement();
                    String path = entry.getName();
                    String[] parts = path.split("/", -1);
                    boolean settings = path.equals(settingsFile);
                    if(!settings && !folders.contains(parts[0])) throw new IOException("不支持的数据路径 " + path);
                    if(entry.isDirectory()) continue;
                    if(entry.getSize() < 0 || (remaining -= entry.getSize()) < 0) throw new IOException("解压空间不足");
                    if(parts.length > 64 || paths.size() >= 100000) throw new IOException("压缩包目录过深或文件过多");
                    if(!settings && parts.length < 2) throw new IOException("无效目录 " + path);
                    for(String part : parts){
                        if(part.isEmpty() || part.equals(".") || part.equals("..") || part.contains("\\") || part.contains(":")){
                            throw new IOException("无效路径 " + path);
                        }
                    }
                    Fi dest = stage.child(path);
                    if(!paths.add(path) || dest.exists()) throw new IOException("重复文件 " + path);
                    CRC32 crc = new CRC32();
                    long size = 0;
                    try(var in = zip.getInputStream(entry); var out = dest.write(false)){
                        for(int n; (n = in.read(buffer)) != -1;){
                            size += n;
                            if(size > entry.getSize()) throw new IOException("文件长度异常 " + path);
                            crc.update(buffer, 0, n);
                            out.write(buffer, 0, n);
                        }
                    }
                    if(size != entry.getSize() || crc.getValue() != entry.getCrc()) throw new IOException("文件校验失败 " + path);
                }
            }
            if(!stage.child(settingsFile).exists()) throw new IOException("请选择原版导出的数据 ZIP，缺少 settings.bin");
            archive.delete();
            validateSettings(stage.child(settingsFile));
            ready = true;
            return stage;
        }finally{
            if(!ready) stage.deleteDirectory();
        }
    }

    // Arc Settings allocates binary values directly from the stored length. Check the wire
    // format first without allocating those arrays, including for compressed settings.
    private static void validateSettings(Fi file) throws IOException{
        try(var raw = new BufferedInputStream(file.read())){
            raw.mark(2);
            int header = raw.read() * 256 + raw.read();
            raw.reset();
            boolean compressed = header == 0x7801 || header == 0x785e || header == 0x789c || header == 0x78da;
            try(var in = new DataInputStream(compressed ? new InflaterInputStream(raw) : raw)){
                int count = in.readInt();
                if(count <= 0 || count > 100000) throw new IOException("设置项数量异常");
                long remaining = 32L << 20;
                byte[] buffer = new byte[8192];
                for(int i = 0; i < count; i++){
                    remaining -= in.readUTF().length() * 2L;
                    switch(in.readByte()){
                        case 0 -> in.readBoolean();
                        case 1, 3 -> in.readInt();
                        case 2 -> in.readLong();
                        case 4 -> remaining -= in.readUTF().length() * 2L;
                        case 5 -> {
                            int length = in.readInt();
                            if(length < 0 || (remaining -= length) < 0) throw new IOException("设置数据长度异常");
                            while(length > 0){
                                int n = Math.min(length, buffer.length);
                                in.readFully(buffer, 0, n);
                                length -= n;
                            }
                        }
                        default -> throw new IOException("无效设置类型");
                    }
                    if(remaining < 0) throw new IOException("设置文件过大");
                }
                if(in.read() != -1) throw new IOException("设置文件包含多余数据");
            }
        }
    }

    // Swap whole directories on the game thread. A failed rename rolls back in reverse order.
    static void install(Fi stage, Fi base) throws IOException{
        Fi backup = base.child("import-backups").child(stage.name());
        List<String> names = new ArrayList<>(folders);
        names.add("previews");
        names.add(settingsFile);
        Deque<Fi[]> undo = new ArrayDeque<>();
        try{
            backup.mkdirs();
            for(String name : names){
                move(base.child(name), backup.child(name), undo);
                move(stage.child(name), base.child(name), undo);
            }
        }catch(Exception failure){
            for(Fi[] pair : undo){
                if(!pair[0].file().renameTo(pair[1].file())){
                    failure.addSuppressed(new IOException("恢复失败，请检查 " + backup.absolutePath()));
                }
            }
            throw failure;
        }finally{
            stage.deleteDirectory();
        }
    }

    private static void move(Fi from, Fi to, Deque<Fi[]> undo) throws IOException{
        if(!from.exists()) return;
        if(to.exists() || !from.file().renameTo(to.file())) throw new IOException("无法移动 " + from.name());
        undo.push(new Fi[]{to, from});
    }
}
