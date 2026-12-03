package com.openrealm.pvputility.util;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;

/**
 * Utility for loading and saving YAML configuration files with UTF-8 encoding.
 * <p>
 * Fixes Spigot 1.8.8 on Windows where {@code YamlConfiguration.loadConfiguration(File)}
 * reads using the system charset (GBK) instead of UTF-8, corrupting Chinese text and color codes.
 */
public final class Utf8ConfigLoader {

    private Utf8ConfigLoader() {
    }

    /**
     * Loads a YAML configuration file with UTF-8 encoding and applies defaults from a resource stream.
     *
     * @param file          the configuration file to load
     * @param defaultStream optional default configuration resource stream (may be null)
     * @param logger        logger for error reporting
     * @return the loaded configuration with defaults applied
     */
    public static FileConfiguration load(File file, InputStream defaultStream, Logger logger) {
        YamlConfiguration config = new YamlConfiguration();

        if (file.exists()) {
            try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
                config.load(reader);
            } catch (Exception e) {
                if (logger != null) {
                    logger.severe("Failed to load config file '" + file.getName() + "' in UTF-8: " + e.getMessage());
                }
            }
        }

        if (defaultStream != null) {
            try (InputStreamReader defReader = new InputStreamReader(defaultStream, StandardCharsets.UTF_8)) {
                YamlConfiguration defConfig = YamlConfiguration.loadConfiguration(defReader);
                config.setDefaults(defConfig);
            } catch (IOException e) {
                if (logger != null) {
                    logger.warning("Failed to load default config in UTF-8: " + e.getMessage());
                }
            }
        }

        return config;
    }

    /**
     * Saves a YAML configuration to a file with UTF-8 encoding.
     *
     * @param config the configuration to save
     * @param file   the target file
     * @param logger logger for error reporting
     */
    public static void save(FileConfiguration config, File file, Logger logger) {
        if (config == null) {
            return;
        }

        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(config.saveToString());
        } catch (IOException e) {
            if (logger != null) {
                logger.severe("Could not save config file '" + file.getName() + "' in UTF-8: " + e.getMessage());
            }
        }
    }
}
