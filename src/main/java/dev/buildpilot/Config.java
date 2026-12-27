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
