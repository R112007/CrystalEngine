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
            sim.start(Path.of("."), "fixture", Path.of("basin.msav"), java.util.Map.of("fixture", sim), 17689).get(30, TimeUnit.SECONDS);
            var done = new CompletableFuture<Void>();
            Core.app.post(() -> {
                try{
                    logic.reset();
                    if(args[0].equals("create")){
                        boolean partial = args.length > 1 && args[1].equals("partial");
                        world.loadSector(SectorPresets.groundZero.sector);
                        logic.play();
                        state.wave = 7;
                        state.rules.defaultTeam.core().items.set(Items.copper, partial ? 7 : 321);
                        SaveIO.save(new Fi("campaign7.msav"));
                        logic.reset();
                        world.loadSector(SectorPresets.frozenForest.sector);
                        logic.play();
                        state.wave = 4;
                        state.rules.defaultTeam.core().items.set(Items.copper, partial ? 500 : 75);
                        SaveIO.save(new Fi("追加.msav"));
                        for(String id : new String[]{"campaign7", "追加"}){
                            var settings = new arc.Settings();
                            settings.setDataDirectory(new Fi("data/" + id));
                            settings.load();
                            settings.put("copper-unlocked", true);
                            settings.put((id.equals("campaign7") ? "meltdown" : "spectre") + "-unlocked", true);
                            settings.forceSave();
                        }
                        Files.writeString(Path.of("captured.txt"), "capture\tserpulo\t20\n");
                    }else{
                        SaveIO.load(new Fi("data/campaign7/world.msav"));
                        if(!state.isCampaign() || state.wave != 7 || state.rules.defaultTeam.core().items.get(Items.copper) != (args[1].equals("1") ? 321 : 317)){
                            throw new AssertionError("Campaign inventory or wave changed");
                        }
                        System.out.println("CAMPAIGN_OK tick=" + state.tick);
                        logic.reset();
                        SaveIO.load(new Fi("data/追加/world.msav"));
                        if(!state.isCampaign() || state.wave != 4 || state.rules.defaultTeam.core().items.get(Items.copper) != 75)
                            throw new AssertionError("Second sector changed");
                        for(String id : new String[]{"campaign7", "追加"}){
                            var settings = new arc.Settings();
                            settings.setDataDirectory(new Fi("data/" + id));
                            settings.load();
                            if(!settings.getBool("foreshadow-unlocked") || settings.getBool("conveyor-unlocked") != args[1].equals("2") || !settings.getBool("meltdown-unlocked") || !settings.getBool("spectre-unlocked") ||
                                !settings.has("serpulo-s-20-info")) throw new AssertionError("Progress missing in " + id);
                        }
                        var progress = new crystalengine.WorldNode.Progress(Path.of("."));
                        String key = "serpulo/conveyor/copper";
                        if(progress.paid(key) != 0) throw new AssertionError("Unexpected partial progress");
                        if(args[1].equals("1")){
                            // Resume the next session with 2 of the 5 copper already contributed.
                            progress.setPaid(key, 2);
                            progress.flush();
                            if(new crystalengine.WorldNode.Progress(Path.of(".")).paid(key) != 2)
                                throw new AssertionError("Lost partial research");
                        }
                        System.out.println("CAMPAIGN_MERGE_OK");
                        logic.reset();
                        SaveIO.load(new Fi("data/峡谷 测试/world.msav"));
                        int count = state.rules.defaultTeam.core().items.get(Items.copper);
                        Path baseline = Path.of("baseline.txt");
                        if(args[1].equals("1")) Files.writeString(baseline, "" + count);
                        else if(count != Integer.parseInt(Files.readString(baseline)) + 1) throw new AssertionError("Delivery failed");
                        System.out.println("CARGO_OK copper=" + count);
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
