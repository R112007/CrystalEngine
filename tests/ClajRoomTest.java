import com.xpdustry.claj.api.*;
import com.xpdustry.claj.common.*;
import com.xpdustry.claj.common.status.*;
import com.xpdustry.claj.common.packets.ConnectionPayloadPacket;
import mindustry.Vars;
import mindustry.core.Version;
import mindustry.net.Net;
import java.nio.ByteBuffer;
import java.util.concurrent.*;

public class ClajRoomTest implements ClajProvider{
    public void postCallback(Runnable task){ task.run(); }
    public ClajType getType(){ return ClajType.of("Mindustry"); }
    public ClajVersion getVersion(){ return ClajVersion.of("2.4.5"); }
    public ConnectionPayloadPacket.Serializer getPacketWrapperSerializer(){ throw new UnsupportedOperationException(); }
    public void connectClient(String host, int port, Runnable ready, ByteBuffer packet){ throw new UnsupportedOperationException(); }

    public static void main(String[] args) throws Exception{
        Vars.net = new Net(null);
        Version.build = Integer.parseInt(args[2]);
        ClajPackets.init();
        var link = ClajLink.fromString(args[0]);
        var pinger = new ClajPinger(new ClajRoomTest());
        var request = new CompletableFuture<ByteBuffer>();
        try{
            pinger.joinRoom(link.host, link.port, link.roomId, request::complete,
                reason -> request.completeExceptionally(new Exception(reason.toString())), request::completeExceptionally);
            RoomTest.port = Integer.parseInt(args[1]);
            try(var direct = new RoomTest("direct")){
                String entry = direct.load();
                RoomTest.port = link.port;
                try(var guest = new RoomTest("relay", request.get(8, TimeUnit.SECONDS))){
                    RoomTest.check(entry.equals(guest.load()));
                    guest.move("canyon");
                    RoomTest.check("Canyon".equals(guest.load()));
                    int x = guest.snapshots, y = direct.snapshots;
                    Thread.sleep(1200);
                    RoomTest.check(guest.snapshots > x && direct.snapshots > y && direct.resets == 0);
                    System.out.println("CLAJ_TRAVEL_OK");
                }
            }
        }finally{ pinger.stop(); }
    }
}
