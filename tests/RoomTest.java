import arc.net.*;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.core.Version;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.net.Packets.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public class RoomTest implements NetListener, AutoCloseable{
    static int port;
    static boolean managed;
    final boolean owner;
    final Client client = new Client(16384, 25000, new ArcNetProvider.PacketSerializer());
    final BlockingQueue<String> loads = new LinkedBlockingQueue<>();
    final BlockingQueue<MenuCallPacket> menus = new LinkedBlockingQueue<>();
    volatile int snapshots, resets;
    ByteArrayOutputStream bytes;
    int remaining;

    RoomTest(String name) throws Exception{
        owner = managed && name.equals("first");
        client.addListener(this);
        client.start();
        client.connect(5000, "127.0.0.1", port, port);
        ConnectPacket hello = new ConnectPacket();
        hello.name = name;
        hello.locale = "zh_CN";
        hello.versionType = "official";
        hello.mods = new Seq<>();
        hello.uuid = hello.usid = Base64.getEncoder().encodeToString(Arrays.copyOf(name.getBytes(), 8));
        if(owner) hello.usid = "test-local-ticket";
        hello.color = -1;
        client.sendTCP(hello);
    }

    public void received(Connection c, Object packet){
        if(packet instanceof MenuCallPacket menu){ menu.handled(); menus.add(menu); }
        if(packet instanceof WorldDataBeginCallPacket) resets++;
        if(packet instanceof EntitySnapshotCallPacket) snapshots++;
        if(packet instanceof StreamBegin start && start.type == Net.packetIdWorldStream){
            bytes = new ByteArrayOutputStream();
            remaining = start.total;
        }
        if(packet instanceof StreamChunk chunk && bytes != null){
            bytes.writeBytes(chunk.data);
            remaining -= chunk.data.length;
            if(remaining == 0){
                try(var in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(bytes.toByteArray())))){
                    in.readInt();
                    check(in.readInt() == 0);
                    in.readUTF();
                    in.readUTF();
                    Map<String,String> tags = new HashMap<>();
                    for(int i = in.readShort(); i > 0; i--) tags.put(in.readUTF(), in.readUTF());
                    in.readInt();
                    in.readFloat();
                    System.out.println("World " + tags.get("name") + " tick=" + in.readDouble());
                    in.readLong();
                    in.readLong();
                    in.readInt();
                    in.readShort();
                    check(in.readBoolean() == owner);
                    in.transferTo(OutputStream.nullOutputStream());
                    c.sendTCP(new ConnectConfirmCallPacket());
                    loads.add(tags.get("name"));
                    bytes = null;
                }catch(IOException e){ throw new UncheckedIOException(e); }
            }
        }
    }

    String load() throws Exception{
        String name = loads.poll(8, TimeUnit.SECONDS);
        check(name != null);
        return name;
    }

    void move(String id) throws Exception{
        Thread.sleep(800);
        var chat = new SendChatMessageCallPacket();
        chat.message = id.isEmpty() ? "/world" : "/world " + id;
        client.sendTCP(chat);
    }

    public void close() throws Exception{ client.stop(); client.getUpdateThread().join(2000); client.dispose(); }
    static void check(boolean ok){ if(!ok) throw new AssertionError(); }

    public static void main(String[] args) throws Exception{
        port = Integer.parseInt(args[0]);
        managed = args[2].equals("2");
        Vars.net = new Net(null);
        Version.build = Integer.parseInt(args[1]);
        try(var a = new RoomTest("first"); var b = new RoomTest("second")){
            String main = a.load();
            check(main.equals(b.load()));
            a.move("missing");
            a.move("");
            var menu = a.menus.poll(5, TimeUnit.SECONDS);
            check(menu != null && menu.options[1][0].equals("station"));
            var choice = new MenuChooseCallPacket();
            choice.menuId = menu.menuId;
            choice.option = 1;
            a.client.sendTCP(choice);
            String station = a.load();
            check(station.equals("Orbital Station") && !main.equals(station));
            int x = a.snapshots, y = b.snapshots;
            Thread.sleep(900);
            check(a.snapshots > x && b.snapshots > y && b.resets == 0 && b.loads.isEmpty());
            try(var c = new RoomTest("third")){
                check(main.equals(c.load()));
                c.move("underground");
                check(c.load().equals("Ancient Caldera"));
                int ax = a.snapshots, bx = b.snapshots, cx = c.snapshots;
                Thread.sleep(950);
                check(a.snapshots > ax && b.snapshots > bx && c.snapshots > cx);
                check(a.resets == 1 && b.resets == 0 && c.resets == 1);
                System.out.println("THREE_WORLDS_OK");
            }
            b.move("station");
            check(station.equals(b.load()));
            a.move("main");
            check(main.equals(a.load()) && a.resets == 2 && b.resets == 1);
            b.move("underground");
            String third = b.load();
            check(!main.equals(third) && !station.equals(third) && a.resets == 2);
        }
        Thread.sleep(500);
        if(!managed) try(var a = new RoomTest("first")){ a.load(); }
        System.out.println("ROOM_TEST_OK");
    }
}
