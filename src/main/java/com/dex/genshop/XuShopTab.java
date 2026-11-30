package com.dex.genshop;

import com.dex.gencore.GenCorePlugin;
import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.menu.MenuTab;
import com.dex.gencore.menu.MenuFrame;
import com.dex.gencore.config.Cfg;
import com.dex.gencore.gui.Gui;
import com.dex.gencore.gui.Icons;
import com.dex.gencore.util.Numbers;
import com.dex.gencore.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code xushop:<category>} ({@code xushop.yml}): ranks, classes and items paid with Xu (PlayerPoints). An entry
 * the player already has ({@code owned-permission}) shows "Đã sở hữu". Buying needs two clicks within 5 seconds.
 */
public final class XuShopTab implements MenuTab {

    private final GenShopPlugin plugin;
    private final String category;

    public XuShopTab(GenShopPlugin plugin, String category) {
        this.plugin = plugin;
        this.category = category;
    }

    private Cfg cat() {
        return plugin.xuCfg().section("categories." + category);
    }

    private Cfg gui() {
        return plugin.gui();
    }

    @Override
    public String id() {
        return "xushop:" + category;
    }

    @Override
    public ItemStack icon(Player viewer) {
        Cfg c = cat();
        if (c == null) return Icons.of(Material.BARRIER, category, List.of());
        List<String> lore = new ArrayList<>(c.list("description"));
        lore.add("");
        lore.add(gui().str("shop.tab-open", "&8[&#7CFC9AChuột trái để mở&8]"));
        return Icons.of(Icons.material(c.str("icon", "EMERALD"), Material.EMERALD), c.str("name", category), lore);
    }

    @Override
    public String title(Player viewer) {
        Cfg c = cat();
        return c == null ? category : Text.plain(c.str("name", category));
    }

    @Override
    public void render(Player viewer, int page, Pane pane) {
        Cfg c = cat();
        if (c == null) return;
        int i = 0;
        for (String id : c.keys("entries")) {
            if (i >= CONTENT) break;
            Cfg e = c.section("entries." + id);
            if (e == null) continue;
            // 'slot' = a slot of the 54-slot menu (Pika rank layout), else the next content slot
            Gui.Handler handler = click -> {
                if (click == ClickType.RIGHT && !e.list("preview-kits").isEmpty()) {
                    new ContentsMenu(viewer, id, e).open();
                    return;
                }
                if (click == ClickType.LEFT) {
                    if (owned(viewer, e)) {
                        plugin.messages().send(viewer, "xushop-owned");
                        return;
                    }
                    if (seasonLocked(viewer, e)) return;
                    if (locked(viewer, e)) {
                        sendLocked(viewer, e);
                        return;
                    }
                    pane.confirm("buy", e.str("name", id), "&e" + Numbers.grouped(price(e)) + " Xu",
                            () -> buy(viewer, id, e, pane));
                }
            };
            if (e.has("slot")) pane.slot(e.integer("slot", 0), item(viewer, e), handler);
            else pane.content(i++, item(viewer, e), handler);
        }
        double xu = plugin.offline().gold(viewer);
        if (c.has("info.name")) pane.slot(c.integer("info.slot", 49), Icons.of(c, "info", Material.NETHER_STAR), null);
        if (c.has("help.name")) pane.slot(c.integer("help.slot", 50), Icons.of(c, "help", Material.BOOK), null);
        int balanceSlot = c.integer("balance-slot", 48);
        if (balanceSlot >= 0) pane.slot(balanceSlot, Icons.of(gui(), "xushop.balance", Material.SUNFLOWER,
                "xu", xu < 0 ? "?" : Numbers.grouped((long) xu)), null);
    }

    private boolean owned(Player p, Cfg e) {
        String perm = e.str("owned-permission", "");
        if (perm.isBlank()) return false;
        // a season rank (rank voucher) is not owned for good: the ranks count from the one before the voucher
        Boolean forGood = plugin.rankVouchers() == null ? null : plugin.rankVouchers().ownedForGood(p, perm);
        return forGood != null ? forGood : p.hasPermission(perm);
    }

    /** Season rank on: the rank shop is locked (owner 29/11/2026), the message says how to take it off. */
    private boolean seasonLocked(Player p, Cfg e) {
        var rv = plugin.rankVouchers();
        if (rv == null || !rv.seasonActive(p.getUniqueId()) || !e.str("owned-permission", "").startsWith("group.")) return false;
        plugin.messages().send(p, "xushop-rank-season-locked", "rank", e.str("name", ""));
        plugin.sounds().error(p);
        return true;
    }

    /** The entry needs another entry first ({@code requires}: ranks are bought one after another). */
    private boolean locked(Player p, Cfg e) {
        String req = e.str("requires", "");
        if (req.isBlank()) return false;
        Cfg c = cat();
        Cfg r = c == null ? null : c.section("entries." + req);
        return r != null && !owned(p, r);
    }

    private void sendLocked(Player p, Cfg e) {
        Cfg c = cat();
        String req = e.str("requires", "");
        Cfg r = c == null ? null : c.section("entries." + req);
        plugin.messages().send(p, "xushop-rank-locked", "rank", r == null ? req : r.str("name", req));
        plugin.sounds().error(p);
    }

    private long price(Cfg e) {
        double base = e.num("price", 0);
        double off = Math.max(0, Math.min(100, off(e)));
        return Math.round(base * (100 - off) / 100.0);
    }

    /** {@code discount} of the entry, 0 while discounts are off (config.yml discounts.enabled). */
    private static double off(Cfg e) {
        return ShopConfig.discounts ? e.num("discount", 0) : 0;
    }

    private ItemStack item(Player p, Cfg e) {
        if (e.bool("full-lore", false)) return fullItem(p, e);
        List<String> lore = new ArrayList<>(e.list("lore"));
        lore.add("");
        long price = price(e);
        long base = Math.round(e.num("price", 0));
        if (price < base) {
            lore.add(Text.fill(gui().str("xushop.price-discount", "&7&l◦&7 Giá: &m&#FF8A8A%base% Xu&r &e%price% Xu &7(-%off%%)"),
                    "base", Numbers.grouped(base), "price", Numbers.grouped(price),
                    "off", Numbers.format(off(e))));
        } else {
            lore.add(Text.fill(gui().str("xushop.price", "&7&l◦&7 Giá: &e%price% Xu"), "price", Numbers.grouped(price)));
        }
        lore.add("");
        lore.add(owned(p, e) ? gui().str("xushop.owned", "&#7CFC9A✔ Đã sở hữu")
                : gui().str("xushop.click-buy", "&8[&#7CFC9AChuột trái 2 lần để mua&8]"));
        return amount(Icons.of(Icons.material(e.str("material", "PAPER"), Material.PAPER), e.str("name", "?"), lore), e);
    }

    private void buy(Player p, String id, Cfg e, Pane pane) {
        if (plugin.denyInCombat(p)) return;
        if (owned(p, e)) {
            plugin.messages().send(p, "xushop-owned");
            return;
        }
        if (seasonLocked(p, e)) return;
        if (locked(p, e)) {
            sendLocked(p, e);
            return;
        }

        long price = price(e);
        double xu = plugin.offline().gold(p);
        if (xu < 0) {
            plugin.messages().send(p, "offline-no-gold-plugin");
            return;
        }
        if (xu < price) {
            plugin.messages().send(p, "offline-not-enough-gold", "cost", Numbers.grouped(price),
                    "gold", Numbers.grouped((long) xu));
            plugin.sounds().error(p);
            return;
        }
        // owner 01/12/2026: Xu taken through the PlayerPoints API (GenCore), nothing given unless they really were;
        // the old console command could fail or lag and still hand the items out
        if (price > 0 && !com.dex.gencore.api.GenMenuApi.takeXu(p, price)) return;
        for (String c : e.list("commands")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Text.fill(c, "player", p.getName()));
        }
        plugin.messages().send(p, "xushop-bought", "item", e.str("name", id), "price", Numbers.grouped(price));
        if (e.bool("announce", false)) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                plugin.messages().send(o, "xushop-rank-broadcast", "player", p.getName(), "item", e.str("name", id));
            }
        }
        plugin.sounds().success(p);
        pane.redraw();
    }

    /**
     * Pika rank look: the whole lore is written in xushop.yml with {@code %price%} (after discount), {@code %base%},
     * {@code %off%}; a discount shows {@code price-discount-lines}, else {@code price-lines}; then the owned / click
     * lines of the entry.
     */
    /** gui.yml section with the price / click / owned lines of this category ({@code lines} in xushop.yml). */
    private String linesPath() {
        Cfg c = cat();
        return c == null ? "xushop.rank" : c.str("lines", "xushop.rank");
    }

    /** {@code amount} of the entry on the icon (owner 30/11/2026: key packs show x3, x5...). */
    private static ItemStack amount(ItemStack it, Cfg e) {
        int n = e.integer("amount", 1);
        if (n > 1) {
            if (it.getMaxStackSize() < n) {
                var meta = it.getItemMeta();
                meta.setMaxStackSize(Math.min(99, n));
                it.setItemMeta(meta);
            }
            it.setAmount(Math.min(99, n));
        }
        return it;
    }

    private ItemStack fullItem(Player p, Cfg e) {
        long price = price(e);
        long base = Math.round(e.num("price", 0));
        Object[] ph = {"price", Numbers.grouped(price), "base", Numbers.grouped(base),
                "off", Numbers.format(off(e)), "player", p.getName()};
        List<String> lore = new ArrayList<>();
        for (String line : e.list("lore")) {
            if (line.trim().equals("%price-lines%")) {
                lore.addAll(Text.fill(gui().list(price < base ? linesPath() + ".price-discount-lines"
                        : linesPath() + ".price-lines"), ph));
            } else {
                lore.add(Text.fill(line, ph));
            }
        }
        String lp = linesPath();
        String state = owned(p, e) ? ".owned-lines" : locked(p, e) ? ".locked-lines" : ".click-lines";
        List<String> tail = gui().list(lp + state);
        if (tail.isEmpty() && state.equals(".locked-lines")) tail = gui().list(lp + ".click-lines");
        lore.addAll(Text.fill(tail, ph));
        // a preview by right click (Gói quà: what the gói gives, owner 29/11/2026) when the lines do not say it yet
        if (!e.list("preview-kits").isEmpty() && tail.stream().noneMatch(l -> l.contains("Chuột phải"))) {
            lore.add(gui().str("xushop.click-preview", "&8[&#7FDBFFChuột phải để xem trước&8]"));
        }
        return amount(Icons.of(Icons.material(e.str("material", "PAPER"), Material.PAPER), e.str("name", "?"), lore), e);
    }

    /** Right click on a rank: the items of its kits ({@code preview-kits}), read only; the arrow goes back. */
    private final class ContentsMenu extends Gui {
        private final String id;
        private final Cfg entry;

        ContentsMenu(Player viewer, String id, Cfg entry) {
            super(viewer);
            this.id = id;
            this.entry = entry;
        }

        @Override
        protected int rows() {
            return com.dex.gencore.gui.Layout.menu(gui(), "xushop.rank.contents").rows(6);
        }

        @Override
        protected String title() {
            return Text.fill(gui().str("xushop.rank.contents-title", "Quyền lợi %name%"), "name",
                    Text.plain(entry.str("name", id)));
        }

        @Override
        protected void draw() {
            var l = com.dex.gencore.gui.Layout.menu(gui(), "xushop.rank.contents");
            int[] cells = l.all('O');
            int slot = 0;
            for (String kit : entry.list("preview-kits")) {
                var k = com.dex.gencore.api.GenMenuApi.kitPreview(kit);
                if (k == null) continue;
                if (slot % 9 != 0) slot = (slot / 9 + 1) * 9;
                if (slot >= cells.length) break;
                set(cells[slot++], Icons.of(k.icon(), k.name(), gui().list("xushop.rank.kit-header-lore")), null);
                for (ItemStack it : k.items()) {
                    if (slot >= cells.length) break;
                    set(cells[slot++], it, null);
                }
            }
            set(l.slot('B'), Icons.of(gui(), "xushop.rank.back", Material.ARROW),
                    click -> plugin.menus().openTab(viewer, "xushop:" + category));
        }
    }
}
