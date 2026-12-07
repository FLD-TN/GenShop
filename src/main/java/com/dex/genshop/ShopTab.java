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
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code shop:<category>}: everything of a shop.yml category, bought in place. {@code shop:a+b} shows several
 * categories one after the other (Pika: "Turrets & Utility", "Combat & Tools").
 */
final class ShopTab implements MenuTab {

    private record Line(ShopConfig.Category category, ShopService.Offer offer) {
    }

    private final GenShopPlugin plugin;
    private final ShopConfig.Category category;
    private final List<ShopConfig.Category> categories;

    ShopTab(GenShopPlugin plugin, List<ShopConfig.Category> categories) {
        this.plugin = plugin;
        this.categories = List.copyOf(categories);
        this.category = categories.get(0);
    }

    private Cfg gui() {
        return plugin.gui();
    }

    @Override
    public String id() {
        StringBuilder sb = new StringBuilder("shop:");
        for (int i = 0; i < categories.size(); i++) {
            if (i > 0) sb.append('+');
            sb.append(categories.get(i).id());
        }
        return sb.toString();
    }

    @Override
    public ItemStack icon(Player viewer) {
        List<String> lore = new ArrayList<>(category.description());
        double off = category.discount(plugin.week().week());
        if (off > 0) {
            lore.add("");
            lore.add(Text.fill(gui().str("shop.tab-discount", "&#7CFC9AGiảm %percent%% tuần này"),
                    "percent", Numbers.format(off)));
        }
        lore.add("");
        lore.add(gui().str("shop.tab-open", "&8[&#7CFC9AChuột trái để mở&8]"));
        return Icons.of(category.icon(), category.name(), lore);
    }

    @Override
    public String title(Player viewer) {
        return Text.plain(category.name());
    }

    private List<Line> offers() {
        List<Line> out = new ArrayList<>();
        for (ShopConfig.Category c : categories) {
            for (ShopService.Offer o : plugin.shopService().offers(c)) if (o != null) out.add(new Line(c, o));
        }
        return out;
    }

    /** {@code shop-layouts.<tab key>} of menu.yml, {@code null} = the whole content area in order. */
    private Cfg layout() {
        return plugin.menuCfg().section("shop-layouts." + MenuFrame.key(id()));
    }

    /** {@code slots}: slots filled in order, page after page. */
    private List<Integer> slots(Cfg l) {
        List<Integer> out = new ArrayList<>();
        if (l == null) return out;
        for (String s : l.list("slots")) {
            try {
                out.add(Integer.parseInt(s.trim()));
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        return out;
    }

    /** {@code pages}: one map slot -> offer id per page. */
    private List<java.util.Map<Integer, String>> fixedPages(Cfg l) {
        List<java.util.Map<Integer, String>> out = new ArrayList<>();
        if (l == null) return out;
        for (String p : l.keys("pages")) {
            Cfg page = l.section("pages." + p);
            if (page == null) continue;
            java.util.Map<Integer, String> m = new java.util.TreeMap<>();
            for (String slot : page.keys()) {
                try {
                    m.put(Integer.parseInt(slot.trim()), page.str(slot, ""));
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
            out.add(m);
        }
        return out;
    }

    @Override
    public int pages(Player viewer) {
        int n = offers().size();
        Cfg l = layout();
        List<java.util.Map<Integer, String>> fixed = fixedPages(l);
        if (!fixed.isEmpty()) return fixed.size();
        List<Integer> slots = slots(l);
        int per = slots.isEmpty() ? CONTENT : slots.size();
        return Math.max(1, (n + per - 1) / per);
    }

    @Override
    public void render(Player viewer, int page, Pane pane) {
        List<Line> all = offers();
        int week = plugin.week().week();
        Cfg layout = layout();
        List<java.util.Map<Integer, String>> fixed = fixedPages(layout);
        if (!fixed.isEmpty()) {
            if (page >= fixed.size()) return;
            for (java.util.Map.Entry<Integer, String> e : fixed.get(page).entrySet()) {
                for (Line l : all) {
                    if (!l.offer().id().equals(e.getValue())) continue;
                    pane.slot(e.getKey(), item(l.category(), l.offer(), week),
                            click -> buy(viewer, l.category(), l.offer(), click, pane));
                    break;
                }
            }
            return;
        }
        List<Integer> slots = slots(layout);
        int per = slots.isEmpty() ? CONTENT : slots.size();
        for (int i = 0; i < per; i++) {
            int index = page * per + i;
            if (index >= all.size()) break;
            Line l = all.get(index);
            ItemStack icon = item(l.category(), l.offer(), week);
            Gui.Handler h = click -> buy(viewer, l.category(), l.offer(), click, pane);
            if (slots.isEmpty()) pane.content(i, icon, h);
            else pane.slot(slots.get(i), icon, h);
        }
    }

    /** Bullet colour: the entry's accent, else the tier colour of the item. */
    private String accent(ShopConfig.Category category, ShopService.Offer o) {
        return accent(plugin, category, o);
    }

    /** The name the shop shows: the configured one, else the item name in its tier colour (Pika). */
    static String shownName(GenShopPlugin plugin, ShopConfig.Category category, ShopService.Offer o) {
        return o.name() != null ? o.name() : accent(plugin, category, o) + com.dex.gencore.util.Tiers.pretty(o.icon());
    }

    /**
     * The shop lore of an item without price, week and click lines (Item Library shows the same item the shop sells):
     * label, then the entry lines with {@code %color%} filled, then the amount.
     */
    static List<String> infoLore(GenShopPlugin plugin, ShopConfig.Category category, ShopService.Offer o) {
        Cfg gui = plugin.gui();
        String color = accent(plugin, category, o);
        List<String> lore = new ArrayList<>();
        if (!o.label().equalsIgnoreCase("none")) {
            lore.add(Text.fill(gui.str("shop.label-line", "&7%label%"), "label", o.label()));
            lore.add("");
        }
        String header = gui.str("shop.info-header", "");
        if (!header.isBlank()) lore.add(header);
        for (String line : o.info()) {
            if (!line.trim().equals("{cost}")) lore.add(Text.fill(line, "color", color));
        }
        if (o.amount() > 1) lore.add(Text.fill(gui.str("shop.amount-line", "&7&l◦&7 Số lượng: &fx%amount%"),
                "amount", o.amount(), "color", color));
        while (!lore.isEmpty() && lore.get(lore.size() - 1).isBlank()) lore.remove(lore.size() - 1);
        return lore;
    }

    static String accent(GenShopPlugin plugin, ShopConfig.Category category, ShopService.Offer o) {
        Cfg gui = plugin.gui();
        for (ShopConfig.Entry e : category.entries()) {
            if (e.id().equals(o.id()) && !e.accent().isBlank()) return e.accent();
        }
        // Pika: grey bullets on protection blocks
        if (category.type() == ShopConfig.CategoryType.PROTECTION) {
            String a = gui.str("shop.protection-accent", "");
            if (!a.isBlank()) return a;
        }
        // generators / turrets: the bullet colour of their item lore (GenCore), so shop and item look the same
        if (category.type() == ShopConfig.CategoryType.GENERATORS || category.type() == ShopConfig.CategoryType.TURRETS) {
            return com.dex.gencore.item.GenItems.accent(o.name());
        }
        if (com.dex.gencore.util.Tiers.of(o.icon()) == null && o.name() != null
                && o.name().matches("(?i)^&#[0-9a-f]{6}.*")) {
            return o.name().substring(0, 8); // turrets, generators...: the colour of their name
        }
        return com.dex.gencore.util.Tiers.color(gui, o.icon());
    }

    private ItemStack item(ShopConfig.Category category, ShopService.Offer o, int week) {
        return item(category, o, week, 0);
    }

    /** {@code qty > 0}: the quantity menu look (no click lines, a "Total Price" line). */
    private ItemStack item(ShopConfig.Category category, ShopService.Offer o, int week, int qty) {
        String color = accent(category, o);
        double price = plugin.shopService().price(category, o);
        boolean discounted = price < o.basePrice() - 1e-9;
        boolean locked = o.unlockWeek() > week;
        List<String> lore = new ArrayList<>();
        // label "none": no label line (Pika tipped arrows)
        if (!o.label().equalsIgnoreCase("none")) {
            lore.add(Text.fill(gui().str("shop.label-line", "&7%label%"), "label", o.label()));
            lore.add("");
        }
        String header = gui().str("shop.info-header", "");
        if (!header.isBlank()) lore.add(header);
        String priceLine = discounted
                ? Text.fill(gui().str("shop.price-discount", "&7&l◦&7 Giá: &c&m%base%&r &a%price%"),
                "base", Numbers.money(o.basePrice()), "price", Numbers.money(price), "color", color)
                : Text.fill(gui().str("shop.price", "&7&l◦&7 Giá: &a%price%"), "price", Numbers.money(price), "color", color);
        // a "{cost}" line in the entry lore places the price there (lines after it come after the price)
        boolean placed = false;
        for (String line : o.info()) {
            if (line.trim().equals("{cost}")) {
                lore.add(priceLine);
                placed = true;
            } else {
                lore.add(Text.fill(line, "color", color));
            }
        }
        if (o.amount() > 1) lore.add(Text.fill(gui().str("shop.amount-line", "&7&l◦&7 Số lượng: &fx%amount%"),
                "amount", o.amount(), "color", color));
        if (!placed) lore.add(priceLine);
        if (o.unlockWeek() > 1) {
            List<String> req = gui().list("shop.week-lines");
            if (req.isEmpty()) req = List.of(gui().str("shop.week-line", "&7&l◦&7 Mở từ: &dTuần %week%"));
            lore.addAll(Text.fill(req, "week", o.unlockWeek(), "color", color));
        }
        lore.add("");
        if (qty > 0) {
            lore.add(Text.fill(gui().str("shop.quantity.total-line", "&eTổng giá: %total%"),
                    "total", Numbers.money(price * qty), "color", color));
        } else if (locked) {
            lore.add(Text.fill(gui().str("shop.locked", "&#FF6B6B✘ Chưa mở &7(mở từ tuần %week%)"),
                    "week", o.unlockWeek()));
        } else {
            lore.add(gui().str("shop.click-buy", "&8[&#7CFC9AChuột trái để mua&8]"));
            // owner 29/11/2026: not on the tabs with the quantity menu (Block thủ...): a click opens it anyway
            if (o.maxStack() > 1 && !quantityMenu(category, o)) lore.add(Text.fill(gui().str("shop.click-buy-stack",
                    "&8[&#7FDBFFShift + chuột trái để mua %stack%&8]"), "stack", o.maxStack() * o.amount()));
        }
        // no name in the config: the item name in its tier colour (Pika)
        String name = o.name() != null ? o.name()
                : color + com.dex.gencore.util.Tiers.pretty(o.icon());
        ItemStack base = o.make().apply(1).clone();
        base.setAmount(Math.min(base.getMaxStackSize(), Math.max(1, qty > 0 ? qty : o.amount())));
        return Icons.withLore(base, name, lore);
    }

    /** Tabs with the Pika quantity menu (menu.yml quantity-tabs). */
    private boolean quantityTab() {
        List<String> tabs = plugin.menuCfg().list("quantity-tabs");
        if (tabs.isEmpty()) tabs = List.of("shop-generators", "shop-utility-turrets", "shop-protection");
        return tabs.contains(MenuFrame.key(id()));
    }

    /**
     * The quantity menu opens for this offer: its tab is in menu.yml quantity-tabs, or the shop.yml entry has
     * {@code quantity: true} (owner 06/12/2026: steak, wind charge, fireworks, arrows in /tools).
     */
    private boolean quantityMenu(ShopConfig.Category category, ShopService.Offer o) {
        if (quantityTab()) return true;
        if (category == null) return false;
        for (ShopConfig.Entry e : category.entries()) {
            if (e.id().equals(o.id())) return e.quantity();
        }
        return false;
    }

    private void buy(Player p, ShopConfig.Category category, ShopService.Offer o, ClickType click, Pane pane) {
        if (click != ClickType.LEFT && click != ClickType.SHIFT_LEFT) return;
        if (quantityMenu(category, o)) {
            new QuantityMenu(p, category, o, 1).open();
            return;
        }
        int n = click == ClickType.SHIFT_LEFT ? o.maxStack() : 1;
        double total = plugin.shopService().price(category, o) * Math.max(1, Math.min(n, o.maxStack()));
        String shown = o.name() != null ? o.name()
                : accent(category, o) + com.dex.gencore.util.Tiers.pretty(o.icon());
        pane.confirm("buy", shown, Numbers.money(total), () -> doBuy(p, category, o, click, pane));
    }

    private void doBuy(Player p, ShopConfig.Category category, ShopService.Offer o, ClickType click, Pane pane) {
        int times = click == ClickType.SHIFT_LEFT ? o.maxStack() : 1;
        ShopService.Result r = plugin.shopService().buy(p, category, o, times);
        double price = plugin.shopService().price(category, o) * Math.max(1, Math.min(times, o.maxStack()));
        String name = o.name() == null ? Text.plain(o.make().apply(1).getType().name()) : o.name();
        switch (r) {
            case OK -> {
                plugin.messages().send(p, "shop-bought", "item", name,
                        "amount", Math.max(1, Math.min(times, o.maxStack())) * o.amount(), "price", Numbers.money(price));
                plugin.sounds().success(p);
                pane.redraw();
            }
            case LOCKED -> {
                plugin.messages().send(p, "shop-locked", "week", o.unlockWeek());
                plugin.sounds().error(p);
            }
            case NO_MONEY -> {
                plugin.messages().send(p, "not-enough-money", "price", Numbers.money(price),
                        "balance", Numbers.money(plugin.money().balance(p)));
                plugin.sounds().error(p);
            }
            case NO_ROOM -> {
                plugin.messages().send(p, "inventory-full");
                plugin.sounds().error(p);
            }
        }
    }

    /**
     * Pika "Buying: <item>": 13 = the item (amount = quantity), 9 Set to 1 / 10 -10 / 11 -1 (red, shown when they
     * can lower it), 15 +1 / 16 +10 / 17 Set to 64 (lime, shown when they can raise it), 30 Cancel, 32 Confirm.
     * Confirm buys and stays; Cancel goes back to the shop tab.
     */
    private final class QuantityMenu extends Gui {
        private static final int MAX = 64;
        private final ShopConfig.Category cat;
        private final ShopService.Offer offer;
        private int qty;

        QuantityMenu(Player viewer, ShopConfig.Category cat, ShopService.Offer offer, int qty) {
            super(viewer);
            this.cat = cat;
            this.offer = offer;
            this.qty = Math.max(1, Math.min(MAX, qty));
        }

        @Override
        protected int rows() {
            return com.dex.gencore.gui.Layout.menu(gui(), "shop.quantity").rows(4);
        }

        @Override
        protected String title() {
            String name = offer.name() != null ? offer.name() : com.dex.gencore.util.Tiers.pretty(offer.icon());
            return Text.fill(gui().str("shop.quantity.title", "Mua: %item%"), "item", Text.plain(name));
        }

        private ItemStack pane(String key, Material m, int amount) {
            ItemStack it = Icons.of(m, gui().str("shop.quantity." + key, key), List.of());
            it.setAmount(Math.max(1, Math.min(64, amount)));
            return it;
        }

        private void change(int to) {
            qty = Math.max(1, Math.min(MAX, to));
            plugin.sounds().click(viewer);
            refresh();
        }

        @Override
        protected void draw() {
            int week = plugin.week().week();
            var l = com.dex.gencore.gui.Layout.menu(gui(), "shop.quantity");
            set(l.slot('I'), item(cat, offer, week, qty), null);
            if (qty > 1) set(l.slot('A'), pane("set-1", Material.RED_STAINED_GLASS_PANE, 1), click -> change(1));
            if (qty > 10) set(l.slot('B'), pane("minus-10", Material.RED_STAINED_GLASS_PANE, 10), click -> change(qty - 10));
            if (qty > 1) set(l.slot('C'), pane("minus-1", Material.RED_STAINED_GLASS_PANE, 1), click -> change(qty - 1));
            if (qty < MAX) set(l.slot('D'), pane("plus-1", Material.LIME_STAINED_GLASS_PANE, 1), click -> change(qty + 1));
            if (qty + 10 <= MAX) set(l.slot('E'), pane("plus-10", Material.LIME_STAINED_GLASS_PANE, 10), click -> change(qty + 10));
            if (qty < MAX) set(l.slot('F'), pane("set-64", Material.LIME_STAINED_GLASS_PANE, 64), click -> change(MAX));
            double total = plugin.shopService().price(cat, offer) * qty;
            set(l.slot('N'), Icons.of(gui(), "shop.quantity.cancel", Material.RED_CONCRETE), click -> {
                plugin.sounds().click(viewer);
                plugin.menus().openTab(viewer, id());
            });
            set(l.slot('Y'), Icons.of(gui(), "shop.quantity.confirm", Material.LIME_CONCRETE,
                    "total", Numbers.money(total)), click -> confirm());
        }

        private void confirm() {
            ShopService.Result r = plugin.shopService().buyMany(viewer, cat, offer, qty);
            double price = plugin.shopService().price(cat, offer) * qty;
            String name = offer.name() == null ? com.dex.gencore.util.Tiers.pretty(offer.icon()) : offer.name();
            switch (r) {
                case OK -> {
                    plugin.messages().send(viewer, "shop-bought-qty", "item", name, "amount", qty * offer.amount(),
                            "price", Numbers.money(price));
                    plugin.sounds().success(viewer);
                    // bought: back to the shop tab it came from
                    plugin.menus().openTab(viewer, id());
                }
                case LOCKED -> {
                    plugin.messages().send(viewer, "shop-locked", "week", offer.unlockWeek());
                    plugin.sounds().error(viewer);
                }
                case NO_MONEY -> {
                    plugin.messages().send(viewer, "shop-cannot-afford", "price", Numbers.money(price),
                            "balance", Numbers.money(plugin.money().balance(viewer)));
                    plugin.sounds().error(viewer);
                }
                case NO_ROOM -> {
                    plugin.messages().send(viewer, "inventory-full");
                    plugin.sounds().error(viewer);
                }
            }
        }
    }
}
