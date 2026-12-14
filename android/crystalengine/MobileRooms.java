package crystalengine;

import android.content.*;
import android.os.*;
import arc.Core;
import arc.files.Fi;
import java.util.function.Consumer;

/** Binding ties the lifetime of the private service to the host process. */
public final class MobileRooms implements RoomHost.MobileLauncher{
    private final Context context;
    private ServiceConnection connection;

    public MobileRooms(Context context){ this.context = context; }

    public void start(Fi root, int port, String secret, Runnable ready, Consumer<String> finished){
        Intent intent = new Intent(context, RoomService.class)
            .putExtra("root", root.absolutePath()).putExtra("port", port).putExtra("secret", secret);
        ServiceConnection binding = new ServiceConnection(){
            public void onServiceConnected(ComponentName name, IBinder binder){}
            public void onServiceDisconnected(ComponentName name){
                Core.app.post(() -> finish(this, finished, "房间进程已退出"));
            }
        };
        intent.putExtra("result", new ResultReceiver(new Handler(Looper.getMainLooper())){
            protected void onReceiveResult(int code, Bundle data){
                Core.app.post(() -> {
                    if(connection != binding) return;
                    if(code == 1) ready.run();
                    else finish(binding, finished, data == null ? null : data.getString("error"));
                });
            }
        });
        if(!context.bindService(intent, binding, Context.BIND_AUTO_CREATE)) throw new IllegalStateException("无法启动房间服务");
        connection = binding;
    }

    private void finish(ServiceConnection binding, Consumer<String> finished, String error){
        if(connection != binding) return;
        stop();
        finished.accept(error);
    }

    public void stop(){
        if(connection != null) context.unbindService(connection);
        connection = null;
    }
}
