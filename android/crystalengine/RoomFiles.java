package crystalengine;

import android.content.Context;
import arc.backend.android.AndroidFiles;

/** Constructed inside each world's class loader. */
public final class RoomFiles extends AndroidFiles{
    public RoomFiles(Object context){
        this((Context)context);
    }

    private RoomFiles(Context context){
        super(context.getAssets(), context.getFilesDir().getAbsolutePath());
        cache = context.getCacheDir().getAbsolutePath();
    }

    private final String cache;
    public String getCachePath(){ return cache; }
}
