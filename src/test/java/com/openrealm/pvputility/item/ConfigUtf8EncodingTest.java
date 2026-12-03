package com.openrealm.pvputility.item;

import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ConfigUtf8EncodingTest {

    @Test
    void bundledConfigLoadsCleanUtf8ChineseAndColorCodes() throws Exception {
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(stream, "config.yml resource must exist on classpath");
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                YamlConfiguration cfg = YamlConfiguration.loadConfiguration(reader);

                String echoName = ChatColor.translateAlternateColorCodes('&',
                        cfg.getString("modules.echo_pearl.item.display-name"));
                String cloakName = ChatColor.translateAlternateColorCodes('&',
                        cfg.getString("modules.silent_cloak.item.display-name"));
                String prefix = ChatColor.translateAlternateColorCodes('&',
                        cfg.getString("general.message-prefix"));

                assertEquals("§5回响珍珠", echoName);
                assertEquals("§b静默斗篷", cloakName);
                assertEquals("§8[§bOutility§8] §r", prefix);
                assertFalse(echoName.contains("搂"));
            }
        }
    }
}
