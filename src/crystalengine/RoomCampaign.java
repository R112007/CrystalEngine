package crystalengine;

import mindustry.type.*;
import mindustry.world.blocks.storage.CoreBlock;
import static mindustry.Vars.*;

/** Same current-base launch rules on the client and the simulation thread. */
public final class RoomCampaign{
    public static String key(Sector s){ return s.planet.name + "/" + s.id; }

    public static CoreBlock core(){
        return (CoreBlock)state.rules.defaultTeam.cores().max(b -> b.block.size).block;
    }

    public static boolean shielded(Sector to, java.util.function.Predicate<Sector> captured){
        return to.preset != null && !captured.test(to) && to.preset.shieldSectors.contains(s -> !captured.test(s));
    }

    public static boolean canLaunch(Sector to, java.util.function.Predicate<Sector> captured){
        Sector from = state.getSector();
        if(from == null || from == to || from.planet != to.planet || to.planet.generator == null ||
            state.gameOver || state.rules.waves || state.rules.attackMode || state.rules.defaultTeam.core() == null) return false;
        if(to.preset != null){
            if(shielded(to, captured)) return false;
            if(to.preset.requireUnlock) return to.preset.unlockedHost() || to.preset.techNode == null;
        }
        return to.planet.allowLaunchToNumbered && from.isNear(to) &&
            (!(to.planet.generator instanceof mindustry.maps.planet.SerpuloPlanetGenerator) || core().size >= 4);
    }
}
