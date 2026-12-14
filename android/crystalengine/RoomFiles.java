package crystalengine;

import android.content.Context;
import arc.backend.android.AndroidFiles;
import arc.files.Fi;
import dalvik.system.DexClassLoader;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.ZipFile;
import mindustry.android.AndroidRhinoContext;
import mindustry.core.Platform;

/** Constructed inside each world's class loader. */
public final class RoomFiles extends AndroidFiles implements Platform{
    public RoomFiles(Object context){
        this((Context)context);
    }

    private RoomFiles(Context context){
        super(context.getAssets(), context.getFilesDir().getAbsolutePath());
        cache = context.getCacheDir().getAbsolutePath();
        code = new File(context.getCodeCacheDir(), "room-mods");
    }

    private final String cache;
    private final File code;

    public String getCachePath(){ return cache; }

    public rhino.Context getScriptContext(){
        return AndroidRhinoContext.enter(new File(cache));
    }

    public ClassLoader loadJar(Fi jar, ClassLoader parent) throws Exception{
        try(var zip = new ZipFile(jar.file())){
            if(zip.getEntry("classes.dex") == null) throw new IOException("模组缺少 classes.dex " + jar.name());
        }
        // External storage cannot reliably enforce read-only DEX. Keep the original archive untouched.
        // RoomServer starts worlds serially. Share the read-only archive, never the loader.
        String key = UUID.nameUUIDFromBytes(jar.absolutePath().getBytes(StandardCharsets.UTF_8)).toString();
        File copy = new File(code, key + ".jar");
        if(!copy.exists()){
            code.mkdirs();
            File temp = File.createTempFile("mod-", ".tmp", code);
            try(var out = new FileOutputStream(temp); var in = jar.read()){
                if(!temp.setReadOnly()) throw new IOException("Cannot protect " + temp);
                byte[] buffer = new byte[65536];
                for(int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
            }
            if(!temp.renameTo(copy)) throw new IOException("Cannot cache " + jar.name());
        }
        return new DexClassLoader(copy.getPath(), code.getPath(), null, parent){
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException{
                Class<?> type = findLoadedClass(name);
                if(type == null){
                    try{ type = findClass(name); }
                    catch(ClassNotFoundException | NoClassDefFoundError missing){ return parent.loadClass(name); }
                }
                if(resolve) resolveClass(type);
                return type;
            }
        };
    }
}
