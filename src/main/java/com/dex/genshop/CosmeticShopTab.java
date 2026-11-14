package com.dex.genshop;

import com.dex.gencore.GenCorePlugin;
import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.menu.MenuTab;
import com.dex.gencore.menu.MenuFrame;
import com.dex.gencore.api.ShopEntry;
import com.dex.gencore.config.Cfg;
import com.dex.gencore.gui.Icons;
import com.dex.gencore.util.Numbers;
import com.dex.gencore.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Goldshop &gt; Cosmetics (Pika "Cosmetics | Tags"): categories on row 0 (gui.yml cosmetic-shop.categories, the
 * selected one lit on row 1), 15 items per page on 21-25, 30-34, 39-43, arrows 29 / 35. Items come from other
 * plugins ({@link com.dex.gencore.api.GenMenuApi#registerShopCategory}). Owned items cannot be bought again.
 */
public final class CosmeticShopTab implements MenuTab {

    /** cosmetic-shop.layout (content 5 x 7): M bar under the categories, O items, < > pages. */
    private com.dex.gencore.gui.Layout layout() {
        return com.dex.gencore.gui.Layout.tab(gui(), "cosmetic-shop");
    }

    private int perPage() {
        return Math.max(1, layout().count('O'));
    }


    private final GenShopPlugin plugin;
    private final Map<UUID, String> category = new HashMap<>();
    private final Map<UUID, Integer> pages = new HashMap<>();

    public CosmeticShopTab(GenShopPlugin plugin) {
        this.plugin = plugin;
    }


    /** The plugin's item for a category, {@code null} when it gave none. */
    private static ItemStack pluginIcon(String c, Player p) {
        Function<Player, ItemStack> f = GenMenuApi.shopCategoryIcon(c);
        if (f == null) return null;
        try {
            return f.apply(p);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** Category button: the plugin's item (material, head, dye, name) with gui.yml's lore. */
    private ItemStack categoryIcon(Cfg cats, String c, Player p) {
        ItemStack fromCfg = Icons.of(cats, c, Material.PAPER);
        ItemStack own = pluginIcon(c, p);
        if (own == null) return fromCfg;
        ItemStack copy = own.clone();
        org.bukkit.inventory.meta.ItemMeta meta = copy.getItemMeta();
        if (meta == null) return fromCfg;
        meta.lore(fromCfg.getItemMeta() == null ? null : fromCfg.getItemMeta().lore());
        copy.setItemMeta(meta);
        return copy;
    }

    /** Category name in the title: the plugin item's name without colours, else gui.yml's title. */
    private String categoryTitle(String c, Player p) {
        ItemStack own = pluginIcon(c, p);
        if (own != null && own.getItemMeta() != null && own.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(own.getItemMeta().displayName());
        }
        return gui().str("cosmetic-shop.categories." + c + ".title", c);
    }

    private Cfg gui() {
        return plugin.gui();
    }

    @Override
    public String id() {
        return "cosmetic-shop";
    }

    @Override
    public ItemStack icon(Player viewer) {
        return Icons.of(gui(), "cosmetic-shop.tab", Material.NAME_TAG);
    }

    private List<String> categories() {
        List<String> out = new ArrayList<>();
        for (String c : gui().keys("cosmetic-shop.categories")) if (GenMenuApi.shopCategory(c) != null) out.add(c);
        return out;
    }

    private String current(Player p) {
        List<String> cats = categories();
        String c = category.get(p.getUniqueId());
        return c != null && cats.contains(c) ? c : cats.isEmpty() ? null : cats.get(0);
    }

    private List<ShopEntry> entries(Player p) {
        String c = current(p);
        if (c == null) return List.of();
        try {
            List<ShopEntry> all = new ArrayList<>();
            // price <= 0 = shown as "Currently not for sale"
            all.addAll(GenMenuApi.shopCategory(c).apply(p));
            return all;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    @Override
    public String title(Player viewer) {
        String c = current(viewer);
        int pc = Math.max(1, (entries(viewer).size() + perPage() - 1) / perPage());
        int page = Math.min(pages.getOrDefault(viewer.getUniqueId(), 0), pc - 1) + 1;
        return Text.fill(gui().str("cosmetic-shop.title", "Cosmetics | %category% (%page%/%pages%)"),
                "category", c == null ? "" : categoryTitle(c, viewer),
                "page", page, "pages", pc);
    }

    @Override
    public boolean framePaging(Player viewer) {
        return false;
    }

    @Override
    public void left(Player viewer) {
        pages.remove(viewer.getUniqueId());
        category.remove(viewer.getUniqueId());
    }

    @Override
    public void render(Player viewer, int ignored, Pane pane) {
        UUID u = viewer.getUniqueId();
        String cur = current(viewer);
        Cfg cats = gui().section("cosmetic-shop.categories");
        var l = layout();
        int[] slots = l.all('O');
        for (int s : l.all('M')) pane.content(s, Icons.filler(Material.GRAY_STAINED_GLASS_PANE), null);
        if (cats != null) {
            for (String c : categories()) {
                int slot = cats.integer(c + ".slot", 2);
                if (c.equals(cur)) pane.slot(slot + 9, Icons.filler(Material.LIME_STAINED_GLASS_PANE), null);
                pane.slot(slot, categoryIcon(cats, c, viewer), click -> {
                    category.put(u, c);
                    pages.put(u, 0);
                    pane.redraw();
                });
            }
        }
        List<ShopEntry> all = entries(viewer);
        int pc = Math.max(1, (all.size() + slots.length - 1) / Math.max(1, slots.length));
        int page = Math.max(0, Math.min(pages.getOrDefault(u, 0), pc - 1));
        double off = ShopConfig.discounts
                ? Math.max(0, Math.min(99, gui().num("cosmetic-shop.discount", 0))) : 0;
        for (int i = 0; i < slots.length; i++) {
            int index = page * slots.length + i;
            if (index >= all.size()) break;
            ShopEntry e = all.get(index);
            boolean owned = e.owned().test(viewer);
            long base = off > 0 ? Math.round(e.price() * 100.0 / (100 - off) / 5.0) * 5 : e.price();
            Object[] ph = {"price", Numbers.grouped(e.price()), "base", Numbers.grouped(base), "off", Numbers.format(off)};
            List<String> lore = new ArrayList<>(e.lore());
            boolean forSale = e.price() > 0;
            if (forSale) {
                lore.addAll(Text.fill(gui().list(base > e.price() ? "cosmetic-shop.price-discount-lines"
                        : "cosmetic-shop.price-lines"), ph));
            }
            lore.addAll(gui().list(owned ? "cosmetic-shop.owned-lines" : forSale ? "cosmetic-shop.click-lines"
                    : "cosmetic-shop.not-for-sale-lines"));
            ItemStack shown = Icons.of(e.icon(), e.name(), lore);
            if (e.item() != null) {
                ItemStack copy = e.item().clone();
                org.bukkit.inventory.meta.ItemMeta meta = copy.getItemMeta();
                org.bukkit.inventory.meta.ItemMeta built = shown.getItemMeta();
                if (meta != null && built != null) {
                    meta.displayName(built.displayName());
                    meta.lore(built.lore());
                    copy.setItemMeta(meta);
                    shown = copy;
                }
            }
            pane.content(slots[i], shown, click -> {
                if (click != ClickType.LEFT || !forSale) return;
                if (e.owned().test(viewer)) {
                    plugin.messages().send(viewer, "cosmetic-shop-owned");
                    plugin.sounds().error(viewer);
                    return;
                }
                pane.confirm("buy", e.name(), "&e" + Numbers.grouped(e.price()) + " Xu", () -> {
                    // checked again: it may have been bought meanwhile
                    if (e.owned().test(viewer)) return;
                    if (!com.dex.gencore.api.GenMenuApi.takeXu(viewer, e.price())) return;
                    e.give().accept(viewer);
                    plugin.messages().send(viewer, "cosmetic-shop-bought", "item", e.name(),
                            "price", Numbers.grouped(e.price()));
                    plugin.sounds().success(viewer);
                });
            });
        }
        if (page > 0) pane.content(l.slot('<'), Icons.of(gui(), "cosmetic-shop.prev", Material.ARROW), click -> {
            pages.put(u, page - 1);
            pane.redraw();
        });
        if (page + 1 < pc) pane.content(l.slot('>'), Icons.of(gui(), "cosmetic-shop.next", Material.ARROW), click -> {
            pages.put(u, page + 1);
            pane.redraw();
        });
        double xu = plugin.offline().gold(viewer);
        pane.slot(49, Icons.of(gui(), "xushop.balance", Material.SUNFLOWER,
                "xu", xu < 0 ? "?" : Numbers.grouped((long) xu)), null);
        pane.slot(50, Icons.of(gui(), "cosmetic-shop.info", Material.BOOK), null);
    }
}
