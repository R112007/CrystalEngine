package crystalengine;

import arc.Settings;
import arc.files.Fi;
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class VanillaImportTest{
    static byte[] settings(boolean compressed, boolean broken) throws IOException{
        var bytes = new ByteArrayOutputStream();
        try(var out = new DataOutputStream(compressed ? new DeflaterOutputStream(bytes) : bytes)){
            out.writeInt(1);
            out.writeUTF("name");
            out.writeByte(broken ? 5 : 4);
            if(broken) out.writeInt(Integer.MAX_VALUE);
            else out.writeUTF("ImportTest");
        }
        return bytes.toByteArray();
    }

    static void archive(Fi file, byte[] config, String path, byte[] map) throws IOException{
        try(var zip = new ZipOutputStream(file.write(false))){
            if(config != null){
                zip.putNextEntry(new ZipEntry("settings.bin"));
                zip.write(config);
            }
            zip.putNextEntry(new ZipEntry("maps/"));
            zip.putNextEntry(new ZipEntry(path));
            zip.write(map);
        }
    }

    static void check(boolean ok){
        if(!ok) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception{
        Fi root = new Fi(args[0]), base = root.child("data"), zip = root.child("migration.zip");
        byte[] map = new Fi(args[1]).readBytes();
        base.child("rooms/test/selection.txt").writeString("main");
        base.child("saves/old.msav").writeBytes(map);
        base.child("settings.bin").writeString("old");
        String path = "maps/迁移测试.msav";
        for(int i = 0; i < 4; i++){
            archive(zip, i == 0 ? null : i == 1 ? new byte[2] : settings(true, i == 2),
                i == 3 ? "maps/../../settings.bin" : path, map);
            try{
                VanillaImport.prepare(zip, base);
                throw new AssertionError("accepted invalid zip " + i);
            }catch(IOException expected){}
            check(base.child("settings.bin").readString().equals("old") && base.list().length == 3);
        }
        archive(zip, settings(false, false), path, map);
        Fi stage = VanillaImport.prepare(zip, base);
        Fi collision = base.child("import-backups").child(stage.name()).child("settings.bin");
        collision.writeString("collision");
        try{
            VanillaImport.install(stage, base);
            throw new AssertionError("expected rollback");
        }catch(IOException expected){}
        check(base.child("saves/old.msav").exists() && !base.child(path).exists());
        archive(zip, settings(true, false), path, map);
        stage = VanillaImport.prepare(new Fi("stream"){
            public InputStream read(){ return zip.read(); }
        }, base);
        Fi backup = base.child("import-backups").child(stage.name());
        VanillaImport.install(stage, base);
        Settings imported = new Settings();
        imported.loadValues(base.child("settings.bin"));
        check(imported.getString("name").equals("ImportTest"));
        check(Arrays.equals(map, base.child(path).readBytes()));
        check(backup.child("settings.bin").readString().equals("old"));
        check(backup.child("saves/old.msav").exists() && !base.child("saves/old.msav").exists());
        check(base.child("rooms/test/selection.txt").readString().equals("main"));
        System.out.println("Import, validation, backup and rollback passed");
    }
}
