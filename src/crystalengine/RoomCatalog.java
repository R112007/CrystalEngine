package crystalengine;

import arc.files.Fi;
import java.io.*;
import java.util.*;
import java.util.zip.InflaterInputStream;

/** Folder names retain the original save stem, including old room progress. */
public final class RoomCatalog{
    public final Map<String, Fi> files = new TreeMap<>();
    public final Set<String> disabled = new HashSet<>();
    public String entry;

    public RoomCatalog(Fi root){
        this(root, false);
    }

    public RoomCatalog(Fi root, boolean local){
        for(Fi f : root.list()){
            String lower = f.name().toLowerCase(Locale.ROOT);
            if(!lower.endsWith(".msav") || lower.endsWith(".msav-backup.msav") ||
                lower.startsWith(".") || lower.startsWith("~") || f.isDirectory()) continue;
            if(!valid(f)){
                System.err.println("Skipping invalid MSAV " + f.name());
                continue;
            }
            String id = f.nameWithoutExtension();
            if(id.isBlank() || id.contains("\n") || id.contains("\r")) continue;
            if(files.putIfAbsent(id, f) != null) throw new IllegalArgumentException("Duplicate save " + id);
        }
        // Earlier builds could create progress without any corresponding seed.
        for(Fi dir : root.child("data").list()){
            if(dir.isDirectory() && (valid(dir.child("world.msav")) || valid(dir.child("world.msav-backup.msav")))){
                files.putIfAbsent(dir.name(), root.child(dir.name() + ".msav"));
            }
        }
        if(local){
            Fi saves = root.parent().parent().child("saves");
            for(Fi link : root.child("links").list()){
                if(!link.name().endsWith(".txt") || link.isDirectory()) continue;
                String name = link.readString().split("\\R", 2)[0];
                if(!name.endsWith(".msav") || name.contains("/") || name.contains("\\") || name.contains(":")) continue;
                Fi slot = saves.child(name);
                String id = link.nameWithoutExtension();
                if(valid(slot)) files.put(id, slot);
                else files.remove(id);
            }
        }
        Fi config = root.child("selection.txt");
        if(config.exists()){
            String[] lines = config.readString().replaceFirst("^\\uFEFF", "").split("\\R");
            if(lines.length > 0){
                entry = lines[0];
                disabled.addAll(Arrays.asList(lines).subList(1, lines.length));
            }
        }
        if(entry == null && files.containsKey("main")) entry = "main";
        if(entry == null || !files.containsKey(entry) || disabled.contains(entry)){
            entry = files.keySet().stream().filter(id -> !disabled.contains(id)).findFirst().orElse(null);
        }
    }

    // Before Vars.init only the compressed header can be checked safely.
    public static boolean valid(Fi file){
        if(!file.exists() || file.isDirectory()) return false;
        try(var in = new DataInputStream(new InflaterInputStream(file.read()))){
            return in.readInt() == 0x4d534156 && in.readInt() > 0 && in.readInt() > 0;
        }catch(Exception ignored){ return false; }
    }
}
