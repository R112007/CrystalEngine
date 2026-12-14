import arc.Core;
import arc.files.Fi;
import crystalengine.Simulation;
import mindustry.content.*;
import mindustry.io.SaveIO;
import java.nio.file.*;
import java.util.concurrent.*;
import static mindustry.Vars.*;

public class CampaignFixture{
    public static void main(String[] args){
        try{
            var sim = new Simulation();
            sim.start(Path.of("."), "station", "station", 17689).get(30, TimeUnit.SECONDS);
            var done = new CompletableFuture<Void>();
            Core.app.post(() -> {
                try{
                    logic.reset();
                    if(args[0].equals("create")){
                        world.loadSector(SectorPresets.groundZero.sector);
                        logic.play();
                        state.wave = 7;
                        state.rules.defaultTeam.core().items.set(Items.copper, 321);
                        SaveIO.save(new Fi("main.msav"));
                    }else{
                        SaveIO.load(new Fi("data/main/world.msav"));
                        if(!state.isCampaign() || state.wave != 7 || state.rules.defaultTeam.core().items.get(Items.copper) != 321){
                            throw new AssertionError("Campaign inventory or wave changed");
                        }
                        System.out.println("CAMPAIGN_OK tick=" + state.tick);
                    }
                    done.complete(null);
                }catch(Throwable e){ done.completeExceptionally(e); }
            });
            done.get(30, TimeUnit.SECONDS);
            System.exit(0);
        }catch(Throwable e){
            e.printStackTrace();
            System.exit(1);
        }
    }
}
