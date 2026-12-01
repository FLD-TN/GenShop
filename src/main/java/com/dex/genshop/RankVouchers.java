package com.dex.genshop;

import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.config.Cfg;
import com.dex.gencore.gui.Icons;
import com.dex.gencore.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Rank vouchers (owner 29/11/2026, Pika Rank Vouchers in crates), the ranks of xushop.yml {@code categories.ranks}.
 * <ul>
 * <li>Permanent: the rank for good, as if bought (its {@code commands} run); only with the rank just below owned
 * already (no skipping, the shop's {@code requires}).</li>
 * <li>Season: the rank until the season reset (no timer: {@code /genadmin season end}, or
 * {@code /genshopadmin seasonranks reset}), only its group + rank colours. While it is on, the rank shop is locked
 * (it would be a free step to the next rank); {@code /rankmua go} takes it back off, the player is back to the rank
 * he had before. Kept in season-ranks.yml (uuid -> rank, base rank, name).</li>
 * </ul>
 * The voucher is used by right click, twice within 5 seconds.
 */
public final class RankVouchers implements Listener {

    private static final long CONFIRM_MS = 5000L;

    private final GenShopPlugin plugin;
    private final NamespacedKey key;
    private final File file;
    private YamlConfiguration data;
    private final Map<UUID, Long> confirmUse = new HashMap<>();
    private final Map<UUID, Long> confirmRemove = new HashMap<>();
    private final Runnable seasonEnd = () -> resetAll(null);

    public RankVouchers(GenShopPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "rank-voucher");
        this.file = new File(plugin.getDataFolder(), "season-ranks.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        GenMenuApi.onSeasonEnd(seasonEnd);
    }

    public void close() {
        try {
            GenMenuApi.removeSeasonEndHook(seasonEnd);
        } catch (RuntimeException ignored) {
            // GenCore gone
        }
    }

    // ------------------------------------------------------------------ ranks of the shop

    private Cfg ranks() {
        return plugin.xuCfg().section("categories." + plugin.xuCfg().str("rank-vouchers.category", "ranks"));
    }

    /** Rank ids low to high (the order of xushop.yml). */
    public List<String> ladder() {
        Cfg c = ranks();
        List<String> out = new ArrayList<>();
        if (c == null) return out;
        for (String id : c.keys("entries")) {
            Cfg e = c.section("entries." + id);
            if (e != null && e.str("owned-permission", "").startsWith("group.")) out.add(id);
        }
        return out;
    }

    private Cfg entry(String id) {
        Cfg c = ranks();
        return c == null ? null : c.section("entries." + id);
    }

    /** Display name for other plugins (GenMenuApi.rankName): the rank menu's prefix, null when not a rank of it. */
    public String displayName(String id) {
        return entry(id) == null ? null : prefix(id);
    }

    /** The rank's prefix: its shop name without the trailing " &fRank". */
    private String prefix(String id) {
        Cfg e = entry(id);
        String n = e == null ? id : e.str("name", id);
        return n.replaceAll("\\s*&f\\s*Rank\\s*$", "");
    }

    /** First colour of the prefix as &#RRGGBB (the colour of the word "Phiếu Rank"). */
    private String color(String id) {
        var m = java.util.regex.Pattern.compile("&x((?:&[0-9a-fA-F]){6})").matcher(prefix(id));
        return m.find() ? "&#" + m.group(1).replace("&", "") : "&f";
    }

    /** Highest rank the player has by permission (-1 = none). */
    private int permIndex(Player p) {
        List<String> l = ladder();
        int best = -1;
        for (int i = 0; i < l.size(); i++) {
            Cfg e = entry(l.get(i));
            if (e != null && p.hasPermission(e.str("owned-permission", ""))) best = i;
        }
        return best;
    }

    // ------------------------------------------------------------------ season ranks (season-ranks.yml)

    public boolean seasonActive(UUID u) {
        return data.isSet(u + ".rank");
    }

    public String seasonRank(UUID u) {
        return data.getString(u + ".rank");
    }

    /**
     * For the rank shop while a season rank is on: whether a rank (by its owned-permission) is owned for good, from
     * the rank the player had before the voucher; {@code null} = no season rank (normal permission check).
     */
    public Boolean ownedForGood(Player p, String ownedPermission) {
        if (!seasonActive(p.getUniqueId()) || !ownedPermission.startsWith("group.")) return null;
        int idx = ladder().indexOf(ownedPermission.substring(6));
        if (idx < 0) return null;
        return idx <= data.getInt(p.getUniqueId() + ".base", -1);
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Cannot save season-ranks.yml: " + ex.getMessage());
        }
    }

    private void lp(String who, String args) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + who + " " + args);
    }

    /** The season rank's group and rank colours. */
    private void grantSeason(String who, String rank, boolean on) {
        lp(who, "parent " + (on ? "add " : "remove ") + rank);
        for (String ch : List.of("chat", "name")) {
            String perm = "gencolor.color." + ch + ".rank_" + rank;
            lp(who, on ? "permission set " + perm + " true" : "permission unset " + perm);
        }
    }

    /** Takes a season rank back off (player, admin or reset); false when the player has none. */
    public boolean remove(UUID u) {
        String rank = seasonRank(u);
        if (rank == null) return false;
        grantSeason(u.toString(), rank, false);
        data.set(u.toString(), null);
        save();
        Player p = Bukkit.getPlayer(u);
        if (p != null) Bukkit.getScheduler().runTaskLater(plugin, () -> refreshColors(p), 20L);
        return true;
    }

    /** Season reset: every season rank goes (online or not). */
    public int resetAll(CommandSender by) {
        int n = 0;
        for (String k : List.copyOf(data.getKeys(false))) {
            try {
                if (remove(UUID.fromString(k))) n++;
            } catch (IllegalArgumentException ignored) {
                data.set(k, null);
            }
        }
        save();
        plugin.getLogger().info("Season ranks reset: " + n + " removed");
        return n;
    }

    public List<String> list() {
        List<String> out = new ArrayList<>();
        for (String k : data.getKeys(false)) out.add(data.getString(k + ".name", k) + " - " + data.getString(k + ".rank", "?"));
        return out;
    }

    private void refreshColors(Player p) {
        if (!p.isOnline()) return;
        // GenColor drops a colour the player lost; it reads permissions on its own refresh
        var gc = Bukkit.getPluginManager().getPlugin("GenColor");
        if (gc == null) return;
        try {
            Object colors = gc.getClass().getMethod("colors").invoke(gc);
            colors.getClass().getMethod("refresh", Player.class).invoke(colors, p);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // GenColor without that API
        }
    }

    // ------------------------------------------------------------------ voucher item

    public ItemStack create(String rank, boolean season, int amount) {
        Cfg g = plugin.gui();
        String base = "rank-voucher." + (season ? "season" : "permanent");
        List<String> l = ladder();
        int idx = l.indexOf(rank);
        String prev = idx > 0 ? prefix(l.get(idx - 1)) : g.str("rank-voucher.member", "&7Member");
        Object[] ph = {"rank", prefix(rank), "color", color(rank), "prev", prev};
        List<String> lore = new ArrayList<>(Text.fill(g.list(base + ".lore"), ph));
        if (!season && idx > 0) lore.addAll(Text.fill(g.list("rank-voucher.permanent.requires-lines"), ph));
        lore.addAll(Text.fill(g.list("rank-voucher.click-lines"), ph));
        Material mat = Icons.material(g.str(base + ".material", season ? "PAPER" : "NAME_TAG"), Material.PAPER);
        ItemStack it = Icons.of(mat, Text.fill(g.str(base + ".name", season
                ? "%color%&lPhiếu Rank %rank% &7(Theo mùa)" : "%color%&lPhiếu Rank %rank%"), ph), lore);
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, (season ? "season:" : "permanent:") + rank);
        meta.setEnchantmentGlintOverride(true);
        meta.setMaxStackSize(64);
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, Math.min(64, amount)));
        return it;
    }

    private String read(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        String tag = read(event.getItem());
        if (tag == null) return;
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setCancelled(true);
        Player p = event.getPlayer();
        if (event.getHand() == EquipmentSlot.OFF_HAND && read(p.getInventory().getItemInMainHand()) != null) return;
        String[] parts = tag.split(":", 2);
        if (parts.length < 2 || entry(parts[1]) == null) {
            plugin.messages().send(p, "rank-voucher-invalid");
            return;
        }
        boolean season = parts[0].equals("season");
        String rank = parts[1];
        String why = season ? whySeasonNot(p, rank) : whyPermanentNot(p, rank);
        if (why != null) {
            plugin.sounds().error(p);
            return;
        }
        long now = System.currentTimeMillis();
        Long until = confirmUse.get(p.getUniqueId());
        if (until == null || until < now) {
            confirmUse.put(p.getUniqueId(), now + CONFIRM_MS);
            plugin.messages().send(p, season ? "rank-voucher-confirm-season" : "rank-voucher-confirm", "rank", prefix(rank));
            return;
        }
        confirmUse.remove(p.getUniqueId());
        ItemStack held = event.getItem();
        held.setAmount(held.getAmount() - 1);
        if (season) useSeason(p, rank);
        else usePermanent(p, rank);
        plugin.sounds().success(p);
    }

    /** Message sent and the reason, null = can use it. */
    private String whySeasonNot(Player p, String rank) {
        UUID u = p.getUniqueId();
        if (seasonActive(u)) {
            plugin.messages().send(p, "rank-voucher-season-has", "rank", prefix(seasonRank(u)));
            return "has";
        }
        if (permIndex(p) >= ladder().indexOf(rank)) {
            plugin.messages().send(p, "rank-voucher-already", "rank", prefix(rank));
            return "owned";
        }
        return null;
    }

    private String whyPermanentNot(Player p, String rank) {
        UUID u = p.getUniqueId();
        if (seasonActive(u)) {
            plugin.messages().send(p, "rank-voucher-season-first", "rank", prefix(seasonRank(u)));
            return "season";
        }
        List<String> l = ladder();
        int idx = l.indexOf(rank);
        int have = permIndex(p);
        if (have >= idx) {
            plugin.messages().send(p, "rank-voucher-already", "rank", prefix(rank));
            return "owned";
        }
        if (idx > 0 && have < idx - 1) {
            plugin.messages().send(p, "rank-voucher-needs", "rank", prefix(rank), "prev", prefix(l.get(idx - 1)));
            return "needs";
        }
        return null;
    }

    private void useSeason(Player p, String rank) {
        UUID u = p.getUniqueId();
        data.set(u + ".rank", rank);
        data.set(u + ".base", permIndex(p));
        data.set(u + ".name", p.getName());
        data.set(u + ".at", System.currentTimeMillis());
        save();
        grantSeason(p.getName(), rank, true);
        plugin.messages().send(p, "rank-voucher-season-done", "rank", prefix(rank));
        Bukkit.getScheduler().runTaskLater(plugin, () -> refreshColors(p), 20L);
    }

    private void usePermanent(Player p, String rank) {
        Cfg e = entry(rank);
        for (String c : e.list("commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Text.fill(c, "player", p.getName()));
        plugin.messages().send(p, "rank-voucher-done", "rank", prefix(rank));
        if (e.bool("announce", false)) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                plugin.messages().send(o, "rank-voucher-broadcast", "player", p.getName(), "rank", prefix(rank));
            }
        }
    }

    // ------------------------------------------------------------------ /rankmua

    public boolean rankmua(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Only players");
            return true;
        }
        UUID u = p.getUniqueId();
        if (!seasonActive(u)) {
            plugin.messages().send(p, "rankmua-none");
            return true;
        }
        String rank = seasonRank(u);
        List<String> l = ladder();
        int base = data.getInt(u + ".base", -1);
        String back = base >= 0 && base < l.size() ? prefix(l.get(base)) : plugin.gui().str("rank-voucher.member", "&7Member");
        if (a.length == 0 || !a[0].equalsIgnoreCase("go")) {
            plugin.messages().send(p, "rankmua-info", "rank", prefix(rank), "back", back);
            return true;
        }
        long now = System.currentTimeMillis();
        Long until = confirmRemove.get(u);
        if (until == null || until < now) {
            confirmRemove.put(u, now + 10_000L);
            plugin.messages().send(p, "rankmua-confirm", "rank", prefix(rank), "back", back);
            return true;
        }
        confirmRemove.remove(u);
        remove(u);
        plugin.messages().send(p, "rankmua-removed", "rank", prefix(rank), "back", back);
        plugin.sounds().success(p);
        return true;
    }

    public List<String> rankIds() {
        return ladder();
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
