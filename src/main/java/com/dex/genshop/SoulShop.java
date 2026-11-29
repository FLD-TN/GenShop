package com.dex.genshop;

import com.dex.gencore.GenCorePlugin;
import com.dex.gencore.feature.ItemSpec;
import com.dex.gencore.feature.Paging;
import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.menu.MenuTab;
import com.dex.gencore.menu.MenuFrame;
import com.dex.gencore.config.Cfg;
import com.dex.gencore.gui.Icons;
import com.dex.gencore.menu.MenuTab;
import com.dex.gencore.profile.Stats;
import com.dex.gencore.season.WeekClock;
import com.dex.gencore.util.Numbers;
import com.dex.gencore.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Soul Shop ({@code soulshop.yml}): souls (earned in GenCore by killing mobs) are spent here. The shop shows {@code rotation.size} items of the pool, the same for everyone, changing every day at
 * midnight ({@code timezone}). Souls belong to the season (player data).
 */
public final class SoulShop {

    private final GenShopPlugin plugin;

    public SoulShop(GenShopPlugin plugin) {
        this.plugin = plugin;
    }

    private Cfg cfg() {
        return plugin.soulCfg();
    }

    /** Souls are GenCore's (earned by killing mobs there). */
    public long souls(UUID p) {
        return GenMenuApi.souls(p);
    }

    public void add(UUID p, long amount) {
        GenMenuApi.addSouls(p, amount);
    }

    // ------------------------------------------------------------------ rotation

    private ZoneId zone() {
        try {
            return ZoneId.of(cfg().str("timezone", "Asia/Ho_Chi_Minh"));
        } catch (Exception ex) {
            return ZoneId.systemDefault();
        }
    }

    /** Ids of the pool; golden apples are not sold any more (owner 25/11/2026: old soulshop.yml entries skipped). */
    private List<String> ids() {
        List<String> out = new ArrayList<>();
        for (String id : cfg().keys("items")) {
            String m = cfg().str("items." + id + ".item.material", "").toUpperCase(java.util.Locale.ROOT);
            if (m.equals("GOLDEN_APPLE") || m.equals("ENCHANTED_GOLDEN_APPLE")) continue;
            out.add(id);
        }
        return out;
    }

    /** Today's items (ids of the pool). */
    public List<String> today() {
        List<String> pool = new ArrayList<>(ids());
        int size = Math.max(1, cfg().integer("rotation.size", 6));
        if (pool.size() <= size) return pool;
        long day = LocalDate.now(zone()).toEpochDay();
        Random r = new Random(day * 31L + cfg().integer("rotation.seed", 7));
        List<String> out = new ArrayList<>();
        while (out.size() < size && !pool.isEmpty()) out.add(pool.remove(r.nextInt(pool.size())));
        return out;
    }

    public long untilRefresh() {
        ZonedDateTime now = ZonedDateTime.now(zone());
        ZonedDateTime next = now.toLocalDate().plusDays(1).atStartOfDay(zone());
        return next.toInstant().toEpochMilli() - Instant.now().toEpochMilli();
    }

    // ------------------------------------------------------------------ the tab

    // ------------------------------------------------------------------ stock (per player, per day)

    private long day() {
        return LocalDate.now(zone()).toEpochDay();
    }

    /** How many of an item the player bought today. */
    private int boughtToday(UUID p, String id) {
        String v = plugin.playerData().get(p, "soul-bought." + id);
        if (v == null) return 0;
        String[] dc = v.split(":");
        try {
            return Long.parseLong(dc[0]) == day() ? Integer.parseInt(dc[1]) : 0;
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    /** Items left for the player today, {@code -1} = no limit. */
    private int left(UUID p, String id) {
        int stock = cfg().integer("items." + id + ".stock", -1);
        return stock < 0 ? -1 : Math.max(0, stock - boughtToday(p, id));
    }

    // ------------------------------------------------------------------ the tab

    public MenuTab tab() {
        return new MenuTab() {
            @Override
            public String id() {
                return "soul-shop";
            }

            @Override
            public ItemStack icon(Player viewer) {
                return Icons.of(plugin.gui(), "soul-shop.tab", Material.NETHER_STAR,
                        "souls", Numbers.grouped(souls(viewer.getUniqueId())));
            }

            @Override
            public String title(Player viewer) {
                return plugin.gui().str("soul-shop.title", "Soul Shop");
            }

            @Override
            public void render(Player viewer, int page, Pane pane) {
                UUID u = viewer.getUniqueId();
                List<String> ids = today();
                // Pika: 13, 14, 15 and 31, 32, 33 (soulshop.yml rotation.slots)
                List<String> slots = cfg().list("rotation.slots");
                for (int i = 0; i < ids.size() && i < slots.size(); i++) {
                    String id = ids.get(i);
                    int slot;
                    try {
                        slot = Integer.parseInt(slots.get(i).trim());
                    } catch (NumberFormatException ex) {
                        continue;
                    }
                    pane.slot(slot, item(u, id, true), click -> {
                        // owner 29/11/2026: right click a Gói quà = what is inside
                        if (click == ClickType.RIGHT && !previewKits(id).isEmpty()) {
                            new Contents(viewer, id, null).open();
                            return;
                        }
                        if (click != ClickType.LEFT) return;
                        Cfg e = cfg().section("items." + id);
                        pane.confirm("buy", e == null ? id : e.str("name", id),
                                "&#FF6E8A" + Numbers.grouped(e == null ? 0 : e.longValue("price", 0)) + " Soul",
                                () -> buy(viewer, id, pane));
                    });
                }
                pane.slot(cfg().integer("menu.info-slot", 49), Icons.of(plugin.gui(), "soul-shop.info", Material.BOOK,
                        "souls", Numbers.grouped(souls(u)), "refresh", WeekClock.duration(untilRefresh()),
                        "size", cfg().integer("rotation.size", 6)), null);
                pane.slot(cfg().integer("menu.view-all-slot", 51), Icons.of(plugin.gui(), "soul-shop.view-all",
                        Material.BEACON, "count", ids().size()), click -> new AllItems(viewer, 0).open());
            }
        };
    }

    private ItemStack item(UUID viewer, String id, boolean buyable) {
        Cfg e = cfg().section("items." + id);
        ItemStack base = ItemSpec.make(e == null ? null : e.section("item"));
        if (base == null) base = new ItemStack(ItemSpec.material(e == null ? null : e.str("material", "PAPER"), Material.PAPER));
        List<String> lore = new ArrayList<>(e == null ? List.of() : e.list("description"));
        int left = left(viewer, id);
        lore.addAll(Text.fill(plugin.gui().list("soul-shop.item-lore"),
                "price", Numbers.grouped(e == null ? 0 : e.longValue("price", 0))));
        if (left >= 0) lore.add(Text.fill(plugin.gui().str("soul-shop.stock-line", "&#FFAA00&l◦&#FFAA00 &fCòn lại: &6%left%"),
                "left", left));
        if (buyable) {
            lore.add("");
            lore.add(plugin.gui().str(left == 0 ? "soul-shop.sold-out" : "soul-shop.click-buy",
                    left == 0 ? "&#FF6B6B✘ Hôm nay đã bán hết" : "&8[&#7CFC9AChuột trái để mua&8]"));
        }
        if (!previewKits(id).isEmpty()) {
            if (!buyable) lore.add("");
            lore.add(plugin.gui().str("soul-shop.click-preview", "&8[&#7FDBFFChuột phải để xem trước&8]"));
        }
        return Icons.withLore(base, e == null ? id : e.str("name", null), lore);
    }

    /**
     * Kits shown by right click: {@code preview-kits} of the item, else the kits its commands give
     * ({@code genkits give %player% <kit>}), so the Gói quà entries need no extra line.
     */
    private List<String> previewKits(String id) {
        Cfg e = cfg().section("items." + id);
        if (e == null) return List.of();
        List<String> kits = new ArrayList<>(e.list("preview-kits"));
        if (!kits.isEmpty()) return kits;
        for (String c : e.list("commands")) {
            String[] w = c.trim().split("\\s+");
            if (w.length >= 4 && w[0].equalsIgnoreCase("genkits") && w[1].equalsIgnoreCase("give")) kits.add(w[3]);
        }
        return kits;
    }

    /** The items of a Gói quà (read only); the arrow goes back to the shop or to the page of All Items. */
    private final class Contents extends com.dex.gencore.gui.Gui {
        private final String id;
        private final Integer backPage;

        Contents(Player viewer, String id, Integer backPage) {
            super(viewer);
            this.id = id;
            this.backPage = backPage;
        }

        private com.dex.gencore.gui.Layout l() {
            // same frame as the Shop Xu preview (gui.yml xushop.rank.contents)
            return com.dex.gencore.gui.Layout.menu(plugin.gui(), "xushop.rank.contents");
        }

        @Override
        protected int rows() {
            return l().rows(6);
        }

        @Override
        protected String title() {
            Cfg e = cfg().section("items." + id);
            return Text.fill(plugin.gui().str("soul-shop.contents-title", "Xem trước %name%"), "name",
                    Text.plain(e == null ? id : e.str("name", id)));
        }

        @Override
        protected void draw() {
            var l = l();
            int[] cells = l.all('O');
            int slot = 0;
            for (String kit : previewKits(id)) {
                var k = com.dex.gencore.api.GenMenuApi.kitPreview(kit);
                if (k == null) continue;
                if (slot % 9 != 0) slot = (slot / 9 + 1) * 9;
                if (slot >= cells.length) break;
                set(cells[slot++], Icons.of(k.icon(), k.name(), plugin.gui().list("xushop.rank.kit-header-lore")), null);
                for (ItemStack it : k.items()) {
                    if (slot >= cells.length) break;
                    set(cells[slot++], it, null);
                }
            }
            set(l.slot('B'), Icons.of(plugin.gui(), "xushop.rank.back", Material.ARROW), click -> {
                if (backPage != null) new AllItems(viewer, backPage).open();
                else plugin.menus().openTab(viewer, "soul-shop");
            });
        }
    }

    private void buy(Player p, String id, MenuTab.Pane pane) {
        if (plugin.denyInCombat(p)) return;
        Cfg e = cfg().section("items." + id);
        if (e == null || !today().contains(id)) return;
        long price = Math.max(0, e.longValue("price", 0));
        UUID u = p.getUniqueId();
        if (left(u, id) == 0) {
            plugin.messages().send(p, "souls-sold-out");
            plugin.sounds().error(p);
            return;
        }
        if (souls(u) < price) {
            plugin.messages().send(p, "souls-not-enough", "price", Numbers.grouped(price),
                    "souls", Numbers.grouped(souls(u)));
            plugin.sounds().error(p);
            return;
        }
        ItemStack give = ItemSpec.make(e.section("item"));
        if (give != null && p.getInventory().firstEmpty() < 0) {
            plugin.messages().send(p, "inventory-full");
            plugin.sounds().error(p);
            return;
        }
        add(u, -price);
        plugin.playerData().set(u, "soul-bought." + id, day() + ":" + (boughtToday(u, id) + 1));
        if (give != null) p.getInventory().addItem(give);
        for (String c : e.list("commands")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Text.fill(c, "player", p.getName()));
        }
        plugin.messages().send(p, "souls-bought", "item", e.str("name", id), "price", Numbers.grouped(price));
        plugin.sounds().success(p);
        pane.redraw();
    }

    /** Pika "Tất cả vật phẩm": every item the shop can show (read only), 28 per page; the bed goes back. */
    private final class AllItems extends com.dex.gencore.gui.Gui {
        /** soul-shop.all.layout: O items, < > pages, B back. */
        private com.dex.gencore.gui.Layout l() {
            return com.dex.gencore.gui.Layout.menu(plugin.gui(), "soul-shop.all");
        }
        private int page;

        AllItems(Player viewer, int page) {
            super(viewer);
            this.page = page;
        }

        @Override
        protected int rows() {
            return l().rows(6);
        }

        @Override
        protected String title() {
            return plugin.gui().str("soul-shop.all-title", "Tất cả vật phẩm");
        }

        @Override
        protected void draw() {
            List<String> ids = ids();
            var l = l();
            int[] cells = l.all('O');
            int per = Math.max(1, cells.length);
            int i = 0;
            for (String id : Paging.page(ids, page, per)) {
                if (i >= cells.length) break;
                final int at = page;
                set(cells[i++], item(viewer.getUniqueId(), id, false),
                        previewKits(id).isEmpty() ? null : click -> {
                            if (click == ClickType.RIGHT) new Contents(viewer, id, at).open();
                        });
            }
            if (page > 0) set(l.slot('<'), Icons.of(plugin.gui(), "menu.prev", Material.ARROW), click -> {
                page--;
                refresh();
            });
            if ((page + 1) * per < ids.size()) set(l.slot('>'), Icons.of(plugin.gui(), "menu.next", Material.ARROW), click -> {
                page++;
                refresh();
            });
            set(l.slot('B'), Icons.of(plugin.gui(), "soul-shop.all-back", Material.RED_BED),
                    click -> plugin.menus().openTab(viewer, "soul-shop"));
        }
    }
}
