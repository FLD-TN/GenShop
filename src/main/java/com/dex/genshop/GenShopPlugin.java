package com.dex.genshop;

import com.dex.gencore.GenCorePlugin;
import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.config.Cfg;
import com.dex.gencore.config.Messages;
import com.dex.gencore.gui.Icons;
import com.dex.gencore.util.Text;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * GenShop: the money shop (generators, protection blocks, tools, potions...), the Goldshop (Xu: ranks, classes,
 * passes, items, cosmetics) and the Soul Shop, as tabs of GenCore's main menu. Tab ids come from GenCore's menu.yml
 * ({@code shop:<categories>}, {@code xushop:<category>}, {@code cosmetic-shop}, {@code soul-shop}). Used to be part
 * of GenCore; its files are taken over on the first start.
 */
public final class GenShopPlugin extends JavaPlugin {

    private volatile Cfg gui;
    private volatile Messages messages;
    private volatile ShopConfig shop;
    private volatile Cfg xuCfg;
    private volatile Cfg soulCfg;
    private ShopService shopService;
    private SoulShop soulShop;
    private RankVouchers rankVouchers;
    private final List<String> registered = new ArrayList<>();

    @Override
    public void onEnable() {
        importFromGenCore();
        shopService = new ShopService(this);
        soulShop = new SoulShop(this);
        load();
        GenMenuApi.setGeneratorPrice(g -> shopService.generatorPrice(g));
        // the shop's potions in the Item Library (Consumables)
        GenMenuApi.libraryItems("consumables", p -> potions());
        registerTabs();
        rankVouchers = new RankVouchers(this);
        // rank names for GenEnchant / GenCore messages: exactly as the /ranks menu shows them
        GenMenuApi.setRankNames(rankVouchers::displayName);
        getServer().getPluginManager().registerEvents(rankVouchers, this);
        var rm = getCommand("rankmua");
        if (rm != null) rm.setExecutor((s, c, l, a) -> rankVouchers.rankmua(s, a));
        var cmd = getCommand("genshop-admin");
        if (cmd != null) {
            cmd.setExecutor((s, c, l, a) -> {
                if (!s.hasPermission("genshop.admin")) return true;
                if (a.length >= 4 && a[0].equalsIgnoreCase("give")) {
                    give(s, a);
                    return true;
                }
                if (a.length >= 1 && a[0].equalsIgnoreCase("rankvoucher")) {
                    rankVoucherCmd(s, a);
                    return true;
                }
                if (a.length >= 2 && a[0].equalsIgnoreCase("seasonranks")) {
                    seasonRanksCmd(s, a);
                    return true;
                }
                if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
                    load();
                    registerTabs();
                    s.sendMessage(Text.color("&#7CFC9A✔ Đã tải lại shop.yml, xushop.yml, soulshop.yml, gui.yml, messages.yml"));
                } else {
                    s.sendMessage(Text.color("&#FFD166/genshopadmin reload &7| &e/genshopadmin give <người> <nhóm shop> <id món> [số]"));
                    s.sendMessage(Text.color("&e/genshopadmin rankvoucher <người> <rank> <season|permanent> [số] &7- phiếu rank"));
                    s.sendMessage(Text.color("&e/genshopadmin seasonranks <list|reset|remove <người>> &7- rank theo mùa"));
                }
                return true;
            });
            cmd.setTabCompleter((s, c, l, a) -> s.hasPermission("genshop.admin") ? complete(a) : List.of());
        }
    }

    /** Tab suggestions of /genshopadmin (owner 12/12/2026: admins should not have to guess the arguments). */
    private List<String> complete(String[] a) {
        List<String> out = new ArrayList<>();
        String sub = a[0].toLowerCase(java.util.Locale.ROOT);
        if (a.length == 1) {
            out.addAll(List.of("reload", "give", "rankvoucher", "seasonranks"));
        } else if (sub.equals("give")) {
            if (a.length == 2) {
                out.addAll(onlineNames());
            } else if (a.length == 3) {
                for (var cat : shop.categories()) out.add(cat.id());
            } else if (a.length == 4) {
                var cat = shop.category(a[2]);
                if (cat != null) for (var o : shopService.offers(cat)) out.add(o.id());
            } else if (a.length == 5) {
                out.addAll(List.of("1", "16", "64"));
            }
        } else if (sub.equals("rankvoucher")) {
            if (a.length == 2) out.addAll(onlineNames());
            else if (a.length == 3) out.addAll(rankVouchers.ladder());
            else if (a.length == 4) out.addAll(List.of("season", "permanent"));
            else if (a.length == 5) out.addAll(List.of("1", "5", "10"));
        } else if (sub.equals("seasonranks")) {
            if (a.length == 2) out.addAll(List.of("list", "reset", "remove"));
            else if (a.length == 3 && a[1].equalsIgnoreCase("reset")) out.add("confirm");
            else if (a.length == 3 && a[1].equalsIgnoreCase("remove")) out.addAll(onlineNames());
        }
        String last = a[a.length - 1].toLowerCase(java.util.Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(java.util.Locale.ROOT).startsWith(last));
        return out;
    }

    private static List<String> onlineNames() {
        List<String> out = new ArrayList<>();
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) out.add(p.getName());
        return out;
    }

    @Override
    public void onDisable() {
        try {
            GenMenuApi.setRankNames(null);
        } catch (Throwable ignored) {
            // GenCore gone first
        }
        if (rankVouchers != null) rankVouchers.close();
        try {
            for (String id : registered) GenMenuApi.unregisterTab(id);
            GenMenuApi.setGeneratorPrice(null);
            GenMenuApi.libraryItems("consumables", null);
        } catch (RuntimeException ignored) {
            // GenCore already gone
        }
    }

    private void load() {
        ShopConfig.discounts = GenMenuApi.discounts();
        shop = ShopConfig.from(Cfg.load(this, "shop.yml"), getLogger());
        Retire.run(this, "xushop.yml", List.of("categories.classes.entries.boss", "categories.classes.entries.generatorplus"));
        xuCfg = Cfg.load(this, "xushop.yml");
        soulCfg = Cfg.load(this, "soulshop.yml");
        gui = Cfg.load(this, "gui.yml");
        messages = new Messages(Cfg.load(this, "messages.yml"));
    }

    /** One tab per shop id GenCore's menu.yml lists, in the group that lists it. */
    /** Souls in use in GenCore; an older GenCore without the switch = on. */
    private static boolean soulsEnabled() {
        try {
            return GenMenuApi.soulsEnabled();
        } catch (LinkageError oldCore) {
            return true;
        }
    }

    private void registerTabs() {
        for (String id : registered) GenMenuApi.unregisterTab(id);
        registered.clear();
        for (Map.Entry<String, List<String>> e : GenMenuApi.menuTabIds().entrySet()) {
            for (String id : e.getValue()) {
                com.dex.gencore.menu.MenuTab tab = null;
                if (id.startsWith("shop:")) {
                    List<ShopConfig.Category> cats = new ArrayList<>();
                    for (String c : id.substring(5).split("\\+")) {
                        var cat = shop.category(c.trim());
                        if (cat != null) cats.add(cat);
                    }
                    if (!cats.isEmpty()) tab = new ShopTab(this, cats);
                } else if (id.startsWith("xushop:")) {
                    if (xuCfg.section("categories." + id.substring(7)) != null) tab = new XuShopTab(this, id.substring(7));
                } else if (id.equals("cosmetic-shop")) {
                    tab = new CosmeticShopTab(this);
                } else if (id.equals("soul-shop")) {
                    // owner 02/12/2026: souls off in GenCore (souls.yml enabled: false) = no Soul Shop
                    if (soulsEnabled()) tab = soulShop.tab();
                }
                if (tab == null || registered.contains(tab.id())) continue;
                GenMenuApi.registerTab(e.getKey(), tab);
                registered.add(tab.id());
            }
        }
    }

    /**
     * {@code give <player> <shop.yml category> <entry id> [amount]} (owner 29/11/2026, envoy prizes): the same item a
     * purchase gives (potions keep their shop name and effects). A full bag drops the rest at the player's feet.
     */
    private void give(org.bukkit.command.CommandSender s, String[] a) {
        Player p = org.bukkit.Bukkit.getPlayerExact(a[1]);
        if (p == null) {
            s.sendMessage(Text.color("&#FF6B6B✘ Không tìm thấy người chơi: &f" + a[1]));
            return;
        }
        var cat = shop.category(a[2]);
        if (cat == null) {
            s.sendMessage(Text.color("&#FF6B6B✘ Không có nhóm shop: &f" + a[2]));
            return;
        }
        int n = 1;
        if (a.length > 4) {
            try {
                n = Math.max(1, Math.min(2304, Integer.parseInt(a[4])));
            } catch (NumberFormatException ex) {
                s.sendMessage(Text.color("&#FF6B6B✘ Số lượng không hợp lệ: &f" + a[4]));
                return;
            }
        }
        for (var o : shopService.offers(cat)) {
            if (!o.id().equalsIgnoreCase(a[3])) continue;
            for (int i = 0; i < n; i++) {
                ItemStack it = GenMenuApi.gear(o.make().apply(1), "envoy", p.getUniqueId());
                for (ItemStack left : p.getInventory().addItem(it).values()) {
                    p.getWorld().dropItemNaturally(p.getLocation(), left);
                }
            }
            s.sendMessage(Text.color("&#7CFC9A✔ Đã phát &f" + n + "x " + o.id() + " &7(" + cat.id() + ") &#7CFC9Acho &f" + p.getName()));
            return;
        }
        s.sendMessage(Text.color("&#FF6B6B✘ Nhóm &f" + cat.id() + " &#FF6B6Bkhông có món: &f" + a[3]));
    }

    public RankVouchers rankVouchers() {
        return rankVouchers;
    }

    /** /genshopadmin rankvoucher <player> <rank> <season|permanent> [amount] */
    private void rankVoucherCmd(org.bukkit.command.CommandSender s, String[] a) {
        if (a.length < 4) {
            s.sendMessage(Text.color("&#FF6B6B✘ /genshopadmin rankvoucher <người> <" + String.join("|", rankVouchers.ladder())
                    + "> <season|permanent> [số]"));
            return;
        }
        Player p = org.bukkit.Bukkit.getPlayerExact(a[1]);
        String rank = a[2].toLowerCase(java.util.Locale.ROOT);
        String kind = a[3].toLowerCase(java.util.Locale.ROOT);
        if (p == null) {
            s.sendMessage(Text.color("&#FF6B6B✘ Không tìm thấy người chơi: &f" + a[1]));
            return;
        }
        if (!rankVouchers.ladder().contains(rank) || !(kind.equals("season") || kind.equals("permanent"))) {
            s.sendMessage(Text.color("&#FF6B6B✘ Rank: " + String.join(", ", rankVouchers.ladder()) + " | loại: season, permanent"));
            return;
        }
        int n = 1;
        if (a.length > 4) {
            try {
                n = Math.max(1, Math.min(64, Integer.parseInt(a[4])));
            } catch (NumberFormatException ex) {
                s.sendMessage(Text.color("&#FF6B6B✘ Số lượng không hợp lệ: &f" + a[4]));
                return;
            }
        }
        ItemStack it = rankVouchers.create(rank, kind.equals("season"), n);
        for (ItemStack left : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        s.sendMessage(Text.color("&#7CFC9A✔ Đã phát &f" + n + "x &#7CFC9Aphiếu rank &f" + rank + " (" + kind + ") &#7CFC9Acho &f" + p.getName()));
    }

    /** /genshopadmin seasonranks <list|reset|remove <player>> */
    private void seasonRanksCmd(org.bukkit.command.CommandSender s, String[] a) {
        switch (a[1].toLowerCase(java.util.Locale.ROOT)) {
            case "list" -> {
                List<String> l = rankVouchers.list();
                s.sendMessage(Text.color("&#FFD166Rank theo mùa: &f" + l.size()));
                for (String line : l) s.sendMessage(Text.color("&7- &f" + line));
            }
            case "reset" -> {
                if (a.length < 3 || !a[2].equalsIgnoreCase("confirm")) {
                    s.sendMessage(Text.color("&#FFD166(!) Gỡ rank theo mùa của MỌI người (hết mùa). Gõ &e/genshopadmin seasonranks reset confirm"));
                    return;
                }
                int n = rankVouchers.resetAll(s);
                s.sendMessage(Text.color("&#7CFC9A✔ Đã gỡ rank theo mùa của &f" + n + " &#7CFC9Angười"));
            }
            case "remove" -> {
                if (a.length < 3) {
                    s.sendMessage(Text.color("&#FF6B6B✘ /genshopadmin seasonranks remove <người>"));
                    return;
                }
                org.bukkit.OfflinePlayer op = org.bukkit.Bukkit.getOfflinePlayerIfCached(a[2]);
                if (op == null || !rankVouchers.remove(op.getUniqueId())) {
                    s.sendMessage(Text.color("&#FF6B6B✘ &f" + a[2] + " &#FF6B6Bkhông có rank theo mùa"));
                    return;
                }
                s.sendMessage(Text.color("&#7CFC9A✔ Đã gỡ rank theo mùa của &f" + a[2]));
            }
            default -> s.sendMessage(Text.color("&#FF6B6B✘ /genshopadmin seasonranks <list|reset|remove <người>>"));
        }
    }

    private List<ItemStack> potions() {
        List<ItemStack> out = new ArrayList<>();
        var cat = shop.category(gui.str("library-potion-category", "potions"));
        if (cat == null) return out;
        for (var o : shopService.offers(cat)) {
            // the same name and lore as in the shop (Combat Menu > Potions), %color% filled
            out.add(Icons.withLore(o.make().apply(1), ShopTab.shownName(this, cat, o), ShopTab.infoLore(this, cat, o)));
        }
        return out;
    }

    /**
     * First start next to a GenCore that still had the shops: shop.yml, xushop.yml, soulshop.yml of its folder and
     * the shop texts of its gui.yml / messages.yml become GenShop's files.
     */
    private void importFromGenCore() {
        File core = new File(getDataFolder().getParentFile(), "GenCore");
        if (!core.isDirectory()) return;
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) return;
        for (String f : List.of("shop.yml", "xushop.yml", "soulshop.yml")) {
            File from = new File(core, f);
            File to = new File(getDataFolder(), f);
            if (from.isFile() && !to.exists()) {
                try {
                    Files.copy(from.toPath(), to.toPath());
                } catch (IOException ex) {
                    getLogger().warning("Cannot copy GenCore/" + f + ": " + ex.getMessage());
                }
            }
        }
        copySections(new File(core, "gui.yml"), "gui.yml", List.of("shop", "xushop", "cosmetic-shop", "soul-shop"));
        copySections(new File(core, "messages.yml"), "messages.yml", List.of("cosmetic-shop-bought",
                "cosmetic-shop-owned", "shop-bought", "shop-bought-qty", "shop-cannot-afford", "souls-bought",
                "souls-not-enough", "souls-sold-out", "xushop-bought", "xushop-owned", "shop-locked", "inventory-full",
                "not-enough-money", "offline-no-gold-plugin", "offline-not-enough-gold", "cooldown"));
    }

    private void copySections(File from, String name, List<String> paths) {
        File to = new File(getDataFolder(), name);
        if (!from.isFile() || to.exists()) return;
        YamlConfiguration old = YamlConfiguration.loadConfiguration(from);
        boolean any = false;
        for (String p : paths) any |= old.contains(p);
        if (!any) return;
        saveResource(name, false);
        YamlConfiguration mine = YamlConfiguration.loadConfiguration(to);
        for (String p : paths) {
            if (!old.contains(p)) continue;
            Object v = old.get(p);
            mine.set(p, null);
            if (v instanceof ConfigurationSection s) {
                for (String k : s.getKeys(true)) if (!s.isConfigurationSection(k)) mine.set(p + "." + k, s.get(k));
            } else {
                mine.set(p, v);
            }
        }
        try {
            mine.save(to);
            getLogger().info("Took " + paths + " of GenCore/" + name);
        } catch (IOException ex) {
            getLogger().warning("Cannot write " + name + ": " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ GenShop's own

    public Cfg gui() {
        return gui;
    }

    public Messages messages() {
        return messages;
    }

    public ShopConfig shop() {
        return shop;
    }

    public ShopService shopService() {
        return shopService;
    }

    public Cfg xuCfg() {
        return xuCfg;
    }

    public Cfg soulCfg() {
        return soulCfg;
    }

    public SoulShop soulShop() {
        return soulShop;
    }

    // ------------------------------------------------------------------ GenCore's services

    private static GenCorePlugin core() {
        return GenCorePlugin.instance();
    }

    public com.dex.gencore.util.Sounds sounds() {
        return core().sounds();
    }

    public com.dex.gencore.season.WeekClock week() {
        return core().week();
    }

    public com.dex.gencore.menu.MenuRegistry menus() {
        return core().menus();
    }

    public com.dex.gencore.gen.OfflineIncome offline() {
        return core().offline();
    }

    public com.dex.gencore.world.PlayerData playerData() {
        return core().playerData();
    }

    public com.dex.gencore.hook.Money money() {
        return core().money();
    }

    public com.dex.gencore.item.GenItems items() {
        return core().items();
    }

    public com.dex.gencore.config.Types types() {
        return core().types();
    }

    public com.dex.gencore.profile.Stats stats() {
        return core().stats();
    }

    public com.dex.gencore.config.Settings settings() {
        return core().settings();
    }

    public com.dex.gencore.config.MoreSettings more() {
        return core().more();
    }

    public Cfg menuCfg() {
        return core().menuCfg();
    }

    public boolean denyInCombat(Player p) {
        return core().denyInCombat(p);
    }
}
