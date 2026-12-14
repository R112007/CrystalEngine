package crystalengine;

import arc.Core;
import arc.files.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.game.*;
import mindustry.game.Saves.*;
import mindustry.io.*;
import mindustry.type.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static mindustry.Vars.*;

/** Only the host process can access single-player slots. The server works on snapshots. */
final class RoomSaves{
    final Fi root;
    final List<Binding> bindings = new ArrayList<>();
    final Set<Fi> targets = new HashSet<>();
    final Fi backup;
    final RoomCatalog catalog;

    RoomSaves(Fi root){
        this.root = root;
        catalog = new RoomCatalog(root);
        backup = root.child("backups").child(Long.toString(Time.millis()));
    }

    static Fi link(Fi root, String id){
        return root.child("links").child(id + ".txt");
    }

    static void remember(Fi root, String id, Fi source){
        var current = control.saves.getCurrent();
        if(source == null && current != null) source = current.file;
        String value = source == null ? "@current" : "@external";
        for(var slot : control.saves.getSaveSlots()){
            if(slot.file.equals(source)) value = slot.file.name();
        }
        link(root, id).writeString(value);
    }

    static String stamp(Fi file){
        return file.exists() ? file.lastModified() + "-" + file.length() : "";
    }

    static void replace(Fi source, Fi dest) throws IOException{
        dest.parent().mkdirs();
        Fi temp = dest.sibling(dest.name() + ".backup.tmp");
        source.copyTo(temp);
        SaveIO.getMeta(SaveIO.getStream(temp));
        Files.move(temp.file().toPath(), dest.file().toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    final class Binding{
        final String id;
        final Fi dir, world, info, link, target;
        final Sector sector;
        final SaveSlot slot;
        final boolean conflict;
        boolean useRoom;
        String before;

        Binding(String id, Fi seed) throws IOException{
            this.id = id;
            dir = root.child("data").child(id);
            world = dir.child("world.msav");
            info = dir.child("sector.json");
            link = link(root, id);
            Fi old = SaveIO.backupFileFor(world);
            if(!RoomCatalog.valid(world) && RoomCatalog.valid(old)) replace(old, world);
            Fi input = world.exists() ? world : seed;
            var meta = SaveIO.getMeta(SaveIO.getStream(input));
            sector = meta.rules.sector;
            String[] fields = link.exists() ? link.readString().split("\n", -1) : new String[]{""};
            String name = fields[0];
            SaveSlot selected = control.saves.getSaveSlots().find(s -> s.file.name().equals(name));
            if(name.equals("@current") || (name.isEmpty() && id.equals("当前地图"))){
                selected = control.saves.getCurrent();
                if(selected == null && sector == null && state.getSector() == null){
                    selected = control.saves.addSave(state.map.name());
                    Core.settings.put("crystal-room-root-" + selected.file.name(), root.name());
                }
            }
            if(sector != null && selected == null) selected = sector.save;
            // Old "选择存档" labels included the slot number in parentheses, sanitized to underscores.
            if(selected == null && sector == null && name.isEmpty()){
                selected = control.saves.getSaveSlots().find(s -> !s.isSector() &&
                    id.equals((s.getName() + " (" + s.file.nameWithoutExtension() + ")").replaceAll("[^\\p{L}\\p{N} _,-]", "_").trim()));
            }
            if(selected == null && sector == null && !name.startsWith("@") && !name.isEmpty()){
                throw new IOException("找不到关联的单人存档 " + name);
            }
            if(selected != null && (selected.getSector() != sector || (sector == null &&
                !Objects.equals(selected.meta.tags.get("mapname"), meta.tags.get("mapname"))))){
                throw new IOException("关联存档与地图不匹配 " + id);
            }
            slot = selected;
            if(slot != null){
                target = slot.file;
            }else if(sector != null){
                target = control.saves.getSectorFile(sector);
            }else if(seed.exists() && !SaveIO.getMeta(SaveIO.getStream(seed)).isMap()){
                // Imported saves get a local slot. Never write back to a file picker path.
                int index = 0;
                Fi free;
                do{ free = SaveIO.fileFor(index++); }while(free.exists() || targets.contains(free));
                target = free;
            }else{
                target = null;
            }
            if(target != null && !targets.add(target)) throw new IOException("多个地图对应同一单人存档，请只勾选一个 " + target.name());
            if(slot == null && target != null && target.exists()) throw new IOException("无法识别已有存档 " + target.name());
            conflict = slot != null && (world.exists() ? fields.length < 2 || !fields[1].equals(stamp(world)) :
                name.equals("@external") || name.isEmpty());
        }

        void prepare() throws IOException{
            if(slot != null && slot == control.saves.getCurrent()) slot.save();
            if(conflict){
                Fi folder = backup.child(id);
                target.copyTo(folder.child("single.msav"));
                (world.exists() ? world : catalog.files.get(id)).copyTo(folder.child("room.msav"));
                if(info.exists()) info.copyTo(folder.child("room.json"));
                if(sector != null) folder.child("single.json").writeString(JsonIO.write(sector.info));
            }
            if(slot != null && !useRoom){
                replace(target, world);
                if(sector != null) info.writeString(JsonIO.write(sector.info));
            }
            if(target != null) before = stamp(target);
        }

        void finish() throws IOException{
            if(target == null) return;
            if(!before.equals(stamp(target))) throw new IOException("单人存档已变化，已保留房间进度 " + id);
            SaveMeta meta = SaveIO.getMeta(SaveIO.getStream(world));
            if(meta.rules.sector != sector) throw new IOException("区块不匹配 " + id);
            SectorInfo saved = sector == null ? null : JsonIO.read(SectorInfo.class, info.readString());
            if(target.exists()) target.copyTo(SaveIO.backupFileFor(target));
            replace(world, target);
            SaveSlot updated = slot;
            if(updated == null){
                updated = control.saves.new SaveSlot(target);
                updated.setName(sector == null ? id : target.nameWithoutExtension());
                control.saves.getSaveSlots().add(updated);
            }
            updated.meta = meta;
            if(sector != null){
                sector.save = updated;
                saved.wasCaptured |= sector.info.wasCaptured;
                sector.info = saved;
                sector.saveInfo();
            }
        }
    }

    void prepare(Runnable start){
        try{
            for(var e : catalog.files.entrySet()){
                if(!catalog.disabled.contains(e.getKey())) bindings.add(new Binding(e.getKey(), e.getValue()));
            }
            next(0, null, start);
        }catch(Exception e){ ui.showException(e); }
    }

    private void next(int index, Boolean useRoom, Runnable start){
        try{
            for(int i = index; i < bindings.size(); i++){
                Binding b = bindings.get(i);
                if(b.conflict && useRoom == null){
                    int pos = i;
                    ui.showCustomConfirm("选择进度", b.id + " 有两份进度。两份都会备份，关房后单人存档将接续所选进度。",
                        "使用单人", "使用房间", () -> next(pos, false, start), () -> next(pos, true, start));
                    return;
                }
                b.useRoom = Boolean.TRUE.equals(useRoom);
                useRoom = null;
            }
            for(var b : bindings) b.prepare();
            stageBases();
            start.run();
        }catch(Exception e){ ui.showException(e); }
    }

    // Snapshot other single-player bases without starting an extra simulation for each.
    final Map<String, String> original = new HashMap<>();

    void stageBases() throws IOException{
        Set<Sector> occupied = new HashSet<>();
        StringBuilder list = new StringBuilder();
        for(var entry : catalog.files.entrySet()){
            if(!catalog.disabled.contains(entry.getKey())) continue;
            Fi file = root.child("data").child(entry.getKey()).child("world.msav");
            if(!file.exists()) file = entry.getValue();
            Sector sector = SaveIO.getMeta(file).rules.sector;
            if(sector != null){
                occupied.add(sector);
                list.append(RoomCampaign.key(sector)).append('\n');
            }
        }
        for(var b : bindings) occupied.add(b.sector);
        for(var planet : content.planets()){
            if(!bindings.stream().anyMatch(b -> b.sector != null && b.sector.planet == planet)) continue;
            for(var sector : planet.sectors){
                if(occupied.contains(sector) || sector.save == null) continue;
                String key = RoomCampaign.key(sector);
                String id = "sector-" + planet.id + "-" + sector.id;
                if(!sector.hasBase() || catalog.files.containsKey(id)){
                    list.append(key).append('\n');
                    continue;
                }
                Fi dir = root.child("standby").child(id);
                replace(sector.save.file, dir.child("world.msav"));
                dir.child("sector.json").writeString(JsonIO.write(sector.info));
                original.put(key, stamp(sector.save.file));
                list.append(key).append('\t').append(id).append('\n');
            }
        }
        root.child("standby.txt").writeString(list.toString());
    }

    void finish(){
        try{
            for(var entry : new RoomCatalog(root).files.entrySet()){
                String id = entry.getKey();
                if(catalog.files.containsKey(id) || !id.startsWith("sector-")) continue;
                Binding b = new Binding(id, entry.getValue());
                if(b.sector == null) continue;
                b.before = original.getOrDefault(RoomCampaign.key(b.sector), "");
                bindings.add(b);
            }
            for(var b : bindings) b.finish();
            mergeCampaign();
            Core.settings.forceSave();
            for(var b : bindings){
                if(b.target != null) b.link.writeString(b.target.name() + "\n" + stamp(b.world));
            }
        }catch(Exception e){ ui.showException(e); }
    }

    void mergeCampaign(){
        Fi file = root.child("data/campaign.txt");
        if(!file.exists()) return;
        Map<String, Integer> paid = new HashMap<>();
        for(String line : file.readString().split("\\R")){
            String[] p = line.split("\t", 3);
            if(p.length != 3) continue;
            if(p[0].equals("paid")) paid.put(p[1], Strings.parseInt(p[2], 0));
            if(p[0].equals("capture")){
                var planet = content.planet(p[1]);
                int id = Strings.parseInt(p[2], -1);
                if(planet != null && id >= 0 && id < planet.sectors.size){
                    var sector = planet.sectors.get(id);
                    if(!sector.info.wasCaptured){
                        sector.info.wasCaptured = true;
                        sector.saveInfo();
                    }
                }
            }
            if(p[0].equals("unlock")){
                try{
                    Content item = content.getByName(ContentType.valueOf(p[1]), p[2]);
                    if(item instanceof UnlockableContent u) u.quietUnlock();
                }catch(IllegalArgumentException ignored){}
            }
        }
        for(var planet : content.planets()) for(var node : TechTree.all){
            if(node.rootNode != planet.techTree || node.rootNode == null) continue;
            for(var stack : node.finishedRequirements){
                String key = planet.name + "/" + node.content.name + "/" + stack.item.name;
                if(node.content.unlocked()) stack.amount = 0;
                else stack.amount = Math.max(stack.amount, paid.getOrDefault(key, 0));
            }
            node.save();
        }
    }
}
