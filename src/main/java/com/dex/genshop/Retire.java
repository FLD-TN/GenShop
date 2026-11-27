package com.dex.genshop;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sections the jar no longer ships (owner 27/11/2026: Gói Boss and Gói GeneratorPlus gone) are taken out of the
 * server's file once, with a backup (&lt;file&gt;.bak-retire). Done paths go to retired.txt, so a section the owner
 * adds again later is left alone.
 */
final class Retire {

    private Retire() {
    }

    static void run(JavaPlugin plugin, String file, List<String> paths) {
        File f = new File(plugin.getDataFolder(), file);
        if (!f.isFile()) return;
        File log = new File(plugin.getDataFolder(), "retired.txt");
        Set<String> done = new HashSet<>();
        try {
            if (log.isFile()) done.addAll(Files.readAllLines(log.toPath()));
        } catch (IOException ignored) {
            // read again next start
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        List<String> now = new ArrayList<>();
        List<String> gone = new ArrayList<>();
        for (String p : paths) {
            String key = file + ":" + p;
            if (done.contains(key)) continue;
            now.add(key);
            if (y.contains(p)) {
                y.set(p, null);
                gone.add(p);
            }
        }
        if (now.isEmpty()) return;
        try {
            if (!gone.isEmpty()) {
                Files.copy(f.toPath(), new File(plugin.getDataFolder(), file + ".bak-retire").toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
                y.save(f);
                plugin.getLogger().info("[" + file + "] removed " + gone + " (backup: " + file + ".bak-retire)");
            }
            Files.write(log.toPath(), now, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            plugin.getLogger().warning("Cannot update " + file + ": " + ex.getMessage());
        }
    }
}
