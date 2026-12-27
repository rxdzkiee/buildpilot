package dev.buildpilot;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class Config {
    public boolean build = true;
    public boolean breaking = true;
    public int minFood = 8;
    public int minHealth = 10;
    public int toolReserve = 5;
    /** Fastest head turn in degrees per second. */
    public int turnSpeed = 300;
    /** Place simple blocks by clicking a face; off leaves all placing to BuildPrint's printer. */
    public boolean handPlace = true;
    /** Allow temporary pillars, bridges and stairs. */
    public boolean scaffold = true;
    public int maxTemp = 32;
    public List<String> tempBlocks = new ArrayList<>(List.of("minecraft:dirt", "minecraft:cobblestone",
            "minecraft:cobbled_deepslate", "minecraft:netherrack"));

    /** Fight off hostile mobs while running. */
    public boolean defense = true;
    public boolean shield = true;
    public boolean totem = true;
    /** At or below this health a totem replaces the shield. */
    public int totemHealth = 8;
    public boolean ranged = true;
    /** A trident without Loyalty does not come back, so this is off unless chosen. */
    public boolean throwTrident = false;
    /** Allow taking weapons, shields and totems from outside the hotbar. */
    public boolean inventorySwitch = true;
    public boolean chase = true;
    public int detectRange = 10;

    public boolean autoEat = true;
    /** Eat food at or below this hunger level. */
    public int eatAt = 14;
    public boolean gapples = true;
    /** Eat a golden apple at or below this health, counting absorption. */
    public int gapHealth = 10;
    public boolean enchantedGapples = false;
    public boolean foodFromInventory = true;

    /** Smaller per-tick budgets for slow computers. */
    public boolean lowEnd = true;
    /** Small, varied pauses between actions. */
    public boolean natural = true;

    public boolean swim = true;
    public boolean doors = true;
    public int searchWide = 20;
    public int searchHigh = 8;
    /** Off by default: opening a wall beside water can flood the build. */
    public boolean breakNearWater = false;
    /** Off by default: breaking a container spills what is in it. */
    public boolean breakContainers = false;
    public boolean flee = true;
    public int fleeHealth = 6;
    public boolean spears = true;
    public boolean restock = true;
    /** Fetch and wear armor, and fetch fireworks and helpful potions. */
    public boolean armor = true;
    public boolean fireworks = true;
    public boolean potions = true;
    public List<String> chests = new ArrayList<>();
    /** Temporary blocks still standing in the world. */
    public List<String> leftovers = new ArrayList<>();

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("buildpilot.json");

    static Config load() {
        try {
            if (Files.exists(FILE)) {
                Config c = new Gson().fromJson(Files.readString(FILE), Config.class);
                if (c != null) {
                    c.detectRange = Math.clamp(c.detectRange, 4, 16);
                    c.totemHealth = Math.clamp(c.totemHealth, 0, 20);
                    c.eatAt = Math.clamp(c.eatAt, 1, 19);
                    c.gapHealth = Math.clamp(c.gapHealth, 1, 20);
                    c.searchWide = Math.clamp(c.searchWide, 8, 32);
                    c.searchHigh = Math.clamp(c.searchHigh, 4, 16);
                    c.fleeHealth = Math.clamp(c.fleeHealth, 0, 20);
                    return c;
                }
            }
        } catch (Exception e) {
            System.err.println("[BuildPilot] Could not read config: " + e);
        }
        return new Config();
    }

    void save() {
        try {
            Files.writeString(FILE, new Gson().toJson(this));
        } catch (Exception e) {
            System.err.println("[BuildPilot] Could not save config: " + e);
        }
    }
}
