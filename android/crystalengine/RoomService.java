package crystalengine;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import dalvik.system.PathClassLoader;
import java.nio.file.Paths;

public final class RoomService extends Service{
    private RoomServer room;

    private ClassLoader loader(){
        return new PathClassLoader(getApplicationInfo().sourceDir, getClassLoader().getParent()){
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException{
                if(name.equals(WorldNode.class.getName()) || name.startsWith(WorldNode.class.getName() + "$")){
                    return WorldNode.class.getClassLoader().loadClass(name);
                }
                return super.loadClass(name, resolve);
            }
        };
    }

    public IBinder onBind(Intent intent){
        ResultReceiver callback = intent.getParcelableExtra("result", ResultReceiver.class);
        room = new RoomServer(intent.getStringExtra("secret"), getApplicationContext(), this::loader);
        new Thread(() -> {
            try{
                room.run(Paths.get(intent.getStringExtra("root")), intent.getIntExtra("port", 6567),
                    () -> callback.send(1, null));
                callback.send(0, null);
            }catch(Throwable error){
                android.util.Log.e("CrystalRoom", "Room failed", error);
                Bundle data = new Bundle();
                data.putString("error", error.toString());
                callback.send(-1, data);
            }finally{
                // Dispose all world threads, even if a world failed during initialization.
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, "Room selector").start();
        return new Binder();
    }

    public void onDestroy(){
        if(room != null) room.shutdown();
        super.onDestroy();
    }
}
