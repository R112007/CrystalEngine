package crystalengine;

import arc.struct.StringMap;
import mindustry.content.Items;
import mindustry.maps.Map;
import mindustry.world.*;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** An orbital construction map for rooms without a custom station seed. */
final class Station{
    static void generate(){
        logic.reset();
        state.map = new Map(StringMap.of("name", "Orbital Station", "width", "145", "height", "145"));
        state.rules.waves = state.rules.waveTimer = false;
        world.loadGenerator(145, 145, tiles -> {
            for(int y = -72; y <= 72; y++){
                for(int x = -72; x <= 72; x++){
                    int a = Math.abs(x), b = Math.abs(y);
                    int r = x*x + y*y;
                    boolean ring = r >= 37*37 && r <= 48*48;
                    boolean bridge = Math.min(a, b) <= 4 && Math.max(a, b) <= 55;
                    boolean hub = Math.max(a, b) <= 20 && a + b <= 31;
                    boolean dock = Math.max(a, b) >= 45 && Math.max(a, b) <= 61 && Math.min(a, b) <= 11;
                    Block floor = space, ore = air;
                    if(hub || ring || dock || bridge){
                        floor = (a % 8 == 0 || b % 8 == 0) ? metalFloor2 : metalFloor;
                        if(ring && (r < 39*39 || r > 46*46)) floor = darkPanel3;
                        if(bridge && Math.min(a,b) == 4) floor = metalFloor5;
                        if(r <= 36) floor = darkPanel4;
                        if(dock && Math.abs(Math.max(a,b)-54) <= 4 && Math.min(a,b) <= 5){
                            ore = a > b ? (x > 0 ? oreCopper : oreLead) : (y > 0 ? oreCoal : oreTitanium);
                        }
                    }
                    tiles.set(x+72, y+72, new Tile(x+72, y+72, floor, ore, air));
                }
            }
            var team = state.rules.defaultTeam;
            tiles.get(72,72).setBlock(coreShard, team);
            for(int dx : new int[]{-1,1}){
                for(int dy : new int[]{-1,1}){
                    int x = 72 + dx*12, y = 72 + dy*12;
                    tiles.get(x,y).setBlock(battery, team);
                    for(int i = 1; i <= 4; i++) tiles.get(x - dx*i,y).setBlock(solarPanel, team);
                }
            }
        });
        logic.play();
        var items = state.rules.defaultTeam.core().items;
        items.set(Items.copper, 800);
        items.set(Items.lead, 600);
        items.set(Items.graphite, 150);
        items.set(Items.silicon, 100);
    }
}
