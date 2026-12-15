package crystalengine;

import arc.Core;
import arc.files.Fi;
import arc.util.*;
import java.io.*;
import arc.struct.ArrayMap;
import java.nio.file.Files;
import java.security.MessageDigest;
import arc.util.serialization.Jval;
import static mindustry.Vars.*;

/** Runs during asynchronous mod discovery. Only the upstream release is installed. */
public final class DefaultClaj{
    private static final String handled = "crystal-default-claj-handled";
    private static final String digest = "1802cbd4578d771df25b3379090ac2a79a2ea572a42ee1e7bc1f472dd1fc822a";

    public static Fi install(boolean present){
        if(headless || ios || skipModCode || mods.skipModLoading() || Core.settings.getBool(handled)) return null;
        Fi target = modDirectory.child("claj-client.jar");
        if(present || target.exists() || !Core.settings.getBool("mod-claj-enabled", true)){
            Core.settings.put(handled, true);
            return null;
        }

        try{
            byte[] bytes = Core.files.internal("claj/claj-client.jar").readBytes();
            if(!digest.equalsIgnoreCase(Strings.bytesToHex(MessageDigest.getInstance("SHA-256").digest(bytes)))){
                throw new IOException("Invalid bundled CLaJ release");
            }
            modDirectory.mkdirs();
            var temp = Files.createTempFile(modDirectory.parent().file().toPath(), "claj-", ".tmp");
            try{
                Files.write(temp, bytes);
                Files.move(temp, target.file().toPath());
            }finally{
                Files.deleteIfExists(temp);
            }
            Core.settings.put(handled, true);
            Log.info("Installed bundled CLaJ 2.4.5.");
        }catch(Exception e){
            Log.warn("CLaJ installation skipped: @", e);
            return null;
        }

        // Keep an offline list available when the public directory cannot be fetched.
        if(!Core.settings.has("claj-custom-servers")){
            try{
                var servers = new ArrayMap<String, String>();
                for(var entry : Jval.read(Core.files.internal("claj/public-servers.hjson").readString()).asObject()){
                    servers.put(entry.key, entry.value.asString());
                }
                Core.settings.putJson("claj-custom-servers", String.class, servers);
            }catch(Exception e){
                Log.warn("Cannot initialize CLaJ server list: @", e);
            }
        }
        return target;
    }
}
