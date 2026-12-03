package com.openrealm.pvputility;

import com.openrealm.pvputility.command.PvpUtilityCommand;
import com.openrealm.pvputility.compat.packet.EquipmentHideService;
import com.openrealm.pvputility.compat.packet.FakePlayerService;
import com.openrealm.pvputility.item.CustomItemFactory;
import com.openrealm.pvputility.item.ItemNbtService;
import com.openrealm.pvputility.module.EchoPearlModule;
import com.openrealm.pvputility.module.MemoryEchoModule;
import com.openrealm.pvputility.module.ModuleManager;
import com.openrealm.pvputility.module.PainContractModule;
import com.openrealm.pvputility.module.ParasiteBladeModule;
import com.openrealm.pvputility.module.SilentCloakModule;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * Main entry point for {@code PVPUtility-Server-OpenRealm}.
 * <p>
 * Cross-version modular PVP utility plugin targeting Spigot / Paper 1.8.8 (1.8.9), 1.20.1, and 26.3.
 */
public class PVPUtilityPlugin extends JavaPlugin implements Listener {

    private FileConfiguration utf8Config;
    private ItemNbtService itemNbtService;
    private CustomItemFactory customItemFactory;
    private FakePlayerService fakePlayerService;
    private EquipmentHideService equipmentHideService;
    private ModuleManager moduleManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();

        if (!verifyPacketEvents()) {
            getLogger().severe("================================================================");
            getLogger().severe("PacketEvents is required (depend: [packetevents]) and not loaded!");
            getLogger().severe("Please install PacketEvents 2.x into plugins/ and restart.");
            getLogger().severe("Disabling PVPUtility-Server-OpenRealm...");
            getLogger().severe("================================================================");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        this.itemNbtService = new ItemNbtService(this);
        if (!itemNbtService.initialize()) {
            getLogger().warning("Neither Item-NBT-API nor PDC could be initialized on this server build!");
        }
        applyNbtConfig();

        this.customItemFactory = new CustomItemFactory(itemNbtService, getLogger());
        this.fakePlayerService = new FakePlayerService(this);
        this.equipmentHideService = new EquipmentHideService(this);
        this.equipmentHideService.registerPacketListener();

        this.moduleManager = new ModuleManager(this);
        registerDefaultModules();
        this.moduleManager.enableAll();

        Bukkit.getPluginManager().registerEvents(this, this);

        PvpUtilityCommand commandHandler = new PvpUtilityCommand(this);
        PluginCommand cmd = getCommand("pvputil");
        if (cmd != null) {
            cmd.setExecutor(commandHandler);
            cmd.setTabCompleter(commandHandler);
        }

        getLogger().info("PVPUtility-Server-OpenRealm v" + getDescription().getVersion()
                + " enabled with " + moduleManager.getAllModules().size()
                + " utility modules (NBT prefix: " + itemNbtService.getPrefix() + ").");
    }

    @Override
    public void onDisable() {
        if (moduleManager != null) {
            moduleManager.disableAll();
        }
        if (fakePlayerService != null) {
            fakePlayerService.cleanupAll();
        }
        if (equipmentHideService != null) {
            equipmentHideService.shutdown();
        }
    }

    /**
     * Always returns the UTF-8 loaded configuration.
     * Fixes Spigot 1.8.8 on Windows where Bukkit's default {@code YamlConfiguration.loadConfiguration(File)}
     * reads using the system charset (GBK) instead of UTF-8, corrupting Chinese text and § codes.
     */
    @Override
    public FileConfiguration getConfig() {
        if (utf8Config == null) {
            reloadConfig();
        }
        return utf8Config;
    }

    @Override
    public void reloadConfig() {
        File configFile = new File(getDataFolder(), "config.yml");
        YamlConfiguration loaded = new YamlConfiguration();
        if (configFile.exists()) {
            try (InputStreamReader reader = new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8)) {
                loaded.load(reader);
            } catch (Exception e) {
                getLogger().severe("Failed to load config.yml in UTF-8: " + e.getMessage());
            }
        }
        try (InputStream defStream = getResource("config.yml")) {
            if (defStream != null) {
                try (InputStreamReader defReader = new InputStreamReader(defStream, StandardCharsets.UTF_8)) {
                    YamlConfiguration defConfig = YamlConfiguration.loadConfiguration(defReader);
                    loaded.setDefaults(defConfig);
                }
            }
        } catch (IOException e) {
            getLogger().warning("Failed to load default config.yml in UTF-8: " + e.getMessage());
        }
        this.utf8Config = loaded;
    }

    @Override
    public void saveConfig() {
        if (utf8Config == null) {
            return;
        }
        File configFile = new File(getDataFolder(), "config.yml");
        File parent = configFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(configFile), StandardCharsets.UTF_8)) {
            writer.write(utf8Config.saveToString());
        } catch (IOException e) {
            getLogger().severe("Could not save config.yml in UTF-8: " + e.getMessage());
        }
    }

    /**
     * Registers all built-in modular PVP utility items.
     * Add future utility modules here or call {@code getModuleManager().registerModule(...)}.
     */
    private void registerDefaultModules() {
        moduleManager.registerModule(new EchoPearlModule(this));
        moduleManager.registerModule(new PainContractModule(this));
        moduleManager.registerModule(new ParasiteBladeModule(this));
        moduleManager.registerModule(new SilentCloakModule(this));
        moduleManager.registerModule(new MemoryEchoModule(this));
    }

    public void reloadPluginConfig() {
        reloadConfig();
        applyNbtConfig();
        if (moduleManager != null) {
            moduleManager.reloadAll();
        }
    }

    private void applyNbtConfig() {
        itemNbtService.reloadConfig(
                getConfig().getString("nbt.key", "id"),
                getConfig().getString("nbt.prefix", "Outility"),
                getConfig().getStringList("nbt.fallback-read-keys"));
    }

    private boolean verifyPacketEvents() {
        Plugin pe = Bukkit.getPluginManager().getPlugin("packetevents");
        if (pe == null || !pe.isEnabled()) {
            return false;
        }
        try {
            Class.forName("com.github.retrooper.packetevents.PacketEvents");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (moduleManager != null) {
            moduleManager.cleanupPlayer(event.getPlayer());
        }
    }

    public ItemNbtService getItemNbtService() {
        return itemNbtService;
    }

    public CustomItemFactory getCustomItemFactory() {
        return customItemFactory;
    }

    public FakePlayerService getFakePlayerService() {
        return fakePlayerService;
    }

    public EquipmentHideService getEquipmentHideService() {
        return equipmentHideService;
    }

    public ModuleManager getModuleManager() {
        return moduleManager;
    }
}
