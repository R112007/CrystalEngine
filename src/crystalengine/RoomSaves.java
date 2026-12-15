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

/** Host and simulations use the same files in saves/. */
final class RoomSaves{
    final Fi root;
    final List<Binding> bindings = new ArrayList<>();
    final Set<Fi> targets = new HashSet<>();
    final RoomCatalog catalog;

    RoomSaves(Fi root){
        this.root = root;
        catalog = new RoomCatalog(root, true);
    }

    static Fi link(Fi root, String id){
        return root.child("links").child(id + ".txt");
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
        final Fi input;

        Binding(String id, Fi seed) throws IOException{
            this.id = id;
            dir = root.child("data").child(id);
            world = dir.child("world.msav");
            info = dir.child("sector.json");
            link = link(root, id);
            Fi old = SaveIO.backupFileFor(world);
            input = seed.parent().equals(saveDirectory) ? seed :
                RoomCatalog.valid(world) ? world : RoomCatalog.valid(old) ? old : seed;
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
                throw new IOException("找不到关联的本地存档 " + name);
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
            }else{
                // Imported saves get a local slot. Never write back to a file picker path.
                int index = 0;
                Fi free;
                do{ free = SaveIO.fileFor(index++); }while(free.exists() || targets.contains(free));
                target = free;
            }
            if(!targets.add(target)) throw new IOException("多个地图对应同一本地存档 " + target.name());
            if(slot == null && target.exists() && !target.equals(input)) throw new IOException("无法识别已有存档 " + target.name());
        }

        void prepare() throws IOException{
            if(slot != null && slot == control.saves.getCurrent()) slot.save();
            if(!target.exists()) replace(input, target);
            link.writeString(target.name());
            if(sector != null && slot != null) info.writeString(JsonIO.write(sector.info));
        }

        void finish() throws IOException{
            SaveMeta meta = SaveIO.getMeta(SaveIO.getStream(target));
            if(meta.rules.sector != sector) throw new IOException("区块不匹配 " + id);
            SectorInfo saved = sector == null ? null : JsonIO.read(SectorInfo.class, info.readString());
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
            for(var b : bindings) b.prepare();
            stageBases();
            start.run();
        }catch(Exception e){ ui.showException(e); }
    }

    void stageBases() throws IOException{
        Set<Sector> occupied = new HashSet<>();
        StringBuilder list = new StringBuilder();
        for(var entry : catalog.files.entrySet()){
            if(!catalog.disabled.contains(entry.getKey())) continue;
            Fi file = root.child("data").child(entry.getKey()).child("world.msav");
            if(entry.getValue().parent().equals(saveDirectory) || !file.exists()) file = entry.getValue();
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
                root.child("standby").child(id).child("slot.txt").writeString(sector.save.file.name());
                root.child("standby").child(id).child("time.txt").writeString(Long.toString(sector.save.meta.timePlayed));
                root.child("data").child(id).child("sector.json").writeString(JsonIO.write(sector.info));
                list.append(key).append('\t').append(id).append('\n');
            }
        }
        root.child("standby.txt").writeString(list.toString());
    }

    void finish(){
        try{
            for(var entry : new RoomCatalog(root, true).files.entrySet()){
                String id = entry.getKey();
                if(catalog.files.containsKey(id) || !id.startsWith("sector-")) continue;
                Binding b = new Binding(id, entry.getValue());
                if(b.sector == null) continue;
                bindings.add(b);
            }
            for(var b : bindings) b.finish();
            mergeCampaign();
            Core.settings.forceSave();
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
