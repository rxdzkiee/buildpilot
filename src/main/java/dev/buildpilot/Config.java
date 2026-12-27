package dev.buildpilot;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.Files;
import java.nio.file.Path;

public class Config {
    public boolean build = true;
    public boolean breaking = true;
    public int minFood = 8;
    public int minHealth = 10;
    public int toolReserve = 5;
    /** Mine through obstacles when there is no open route. */
    public boolean clearPath = true;
    /** Automatically defend against nearby hostile mobs. */
    public boolean autoCombat = true;
    /** Eat normal food when the food bar reaches minFood. */
    public boolean autoEat = true;
    /** Eat golden apples when health reaches minHealth. */
    public boolean autoGap = true;
    /** Equip the best available armor from the inventory. */
    public boolean autoArmor = true;
    /** Keep a shield in the offhand when health is not critical. */
    public boolean autoShield = true;
    /** Prefer a totem in the offhand when health is low. */
    public boolean autoTotem = true;
    /** Restock selected supplies when a chest-style container is opened. */
    public boolean autoRestock = true;
    /** Pull only schematic block types that are still missing near the player. */
    public boolean autoRestockBlocks = true;
    /** Restock common utility items such as arrows, torches, pearls, and ladders. */
    public boolean autoRestockUtilities = true;
    /** Prefer clearing nearby schematic obstructions before placing nearby blocks. */
    public boolean excavateFirst = true;
    /** Warn about nearby caves only when both player and schematic are underground. */
    public boolean caveWarnings = true;
    /** In Creative, use the vanilla Creative inventory UI to load tools and nearby schematic blocks. */
    public boolean creativeAutoLoadout = true;
    /** Ask for a survival supply-chest pass before the first build start in each world session. */
    public boolean startupChestSetup = true;

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("buildpilot.json");

    static Config load() {
        try {
            if (Files.exists(FILE)) {
                Config c = new Gson().fromJson(Files.readString(FILE), Config.class);
                if (c != null) return c;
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
