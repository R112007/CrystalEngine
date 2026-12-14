package crystalengine;

import mindustry.gen.Player;
import java.util.function.BiPredicate;

/** Server mods call these methods on the simulation thread. */
public final class RoomTravel{
    private static String[] ids = {};
    private static BiPredicate<Player, String> request = (p, id) -> false;

    static void install(String[] worlds, BiPredicate<Player, String> handler){
        ids = worlds.clone();
        request = handler;
    }

    static void refresh(String[] worlds){ ids = worlds.clone(); }

    public static String[] destinations(){ return ids.clone(); }

    /** True means the request was queued. Destination login can still fail. */
    public static boolean move(Player player, String id){
        return player != null && id != null && request.test(player, id);
    }
}
