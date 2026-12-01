package com.dex.genshop;

import com.dex.gencore.GenCorePlugin;
import com.dex.gencore.api.GenMenuApi;
import com.dex.gencore.menu.MenuTab;
import com.dex.gencore.menu.MenuFrame;
import com.dex.gencore.config.Types;
import com.dex.gencore.util.Numbers;
import com.dex.gencore.util.Text;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/** Prices of the week and buying. Main thread. */
public final class ShopService {

    /**
     * Something for sale in a category tab. {@code make} builds {@code n} of it; {@code info} are extra lore lines
     * (income, durability...). {@code maxStack} 1 = bought one at a time.
     */
    public record Offer(String id, String name, String label, Material icon, int amount, double basePrice,
                        int unlockWeek, int maxStack, IntFunction<ItemStack> make, List<String> info) {
    }

    public enum Result { OK, LOCKED, NO_MONEY, NO_ROOM, COMBAT }

    private final GenShopPlugin plugin;

    public ShopService(GenShopPlugin plugin) {
        this.plugin = plugin;
    }

    private ShopConfig.Category first(ShopConfig.CategoryType type) {
        for (ShopConfig.Category c : plugin.shop().categories()) if (c.type() == type) return c;
        return null;
    }

    private double price(ShopConfig.CategoryType type, double base) {
        ShopConfig.Category c = first(type);
        return c == null ? base : c.price(base, plugin.week().week());
    }

    public double generatorPrice(Types.Generator g) {
        return price(ShopConfig.CategoryType.GENERATORS, g.price());
    }

    public double price(ShopConfig.Category c, Offer o) {
        return c.price(o.basePrice(), plugin.week().week());
    }

    private String gui(String path, String fallback) {
        return plugin.gui().str(path, fallback);
    }

    /** What a category tab shows, in order. */
    public List<Offer> offers(ShopConfig.Category c) {
        List<Offer> out = new ArrayList<>();
        switch (c.type()) {
            case GENERATORS -> {
                for (Types.Generator g : plugin.types().generators()) {
                    out.add(new Offer(g.id(), g.name(), gui("shop.label-generator", "Generators"), g.block(), 1,
                            g.price(), g.unlockWeek(), 1, n -> plugin.items().generator(g, g.durability()),
                            generatorInfo(g)));
                }
            }
            case PICKAXES -> {
                for (Types.Pickaxe p : plugin.types().pickaxes()) {
                    List<String> info = Text.fill(plugin.gui().list(p.maxTier() == Integer.MAX_VALUE
                                    ? "shop.pickaxe-info-all" : "shop.pickaxe-info"),
                            "durability", Numbers.grouped(p.durability()), "max", Text.plain(p.maxLabel()));
                    out.add(new Offer(p.id(), p.name(), gui("shop.label-tool", "Công cụ"), p.material(), 1,
                            p.price(), 1, 1, n -> plugin.items().pickaxe(p), info));
                }
            }
            case PROTECTION -> {
                for (Types.Protection p : plugin.types().protections()) {
                    out.add(new Offer(p.id(), p.name(), gui("shop.label-protection", "Block thủ"), p.material(), 1,
                            p.price(), 1, 64, n -> plugin.items().protection(p, n), protectionInfo(p)));
                }
            }
            case TURRETS -> {
                for (com.dex.gencore.config.Extras.Turret t : plugin.items().extras().turrets()) {
                    if (!t.forSale()) continue; // turrets.yml for-sale: false (Flamethrower)
                    // {stats} = the stat lines of the turret item itself (GenCore items.yml turret.stats)
                    List<String> info = expand(Text.fill(plugin.gui().list("shop.turret-info"),
                            "health", Numbers.grouped(t.health()), "delay", Numbers.format(t.delayTicks() / 20.0),
                            "targets", t.targets(), "range", Numbers.format(t.range()),
                            "damage", Numbers.format(t.damage()),
                            "enemies", gui(t.targets() == 1 ? "shop.enemy" : "shop.enemies", "kẻ địch")),
                            "{stats}", plugin.items().turretStats(t, t.health()));
                    out.add(new Offer(t.id(), t.name(), gui("shop.label-turret", "Turret"), t.material(), 1,
                            t.price(), t.unlockWeek(), 1, n -> plugin.items().turret(t), info));
                }
            }
            case ITEMS -> {
                for (ShopConfig.Entry e : c.entries()) {
                    Offer o = offer(e);
                    if (o != null) out.add(o);
                }
            }
        }
        return out;
    }

    /** Lines of the shop with {@code token} replaced by {@code block} (the item's own lines from GenCore). */
    static List<String> expand(List<String> lines, String token, List<String> block) {
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            if (line.trim().equals(token)) out.addAll(block);
            else out.add(line);
        }
        return out;
    }

    private List<String> generatorInfo(Types.Generator g) {
        return expand(Text.fill(plugin.gui().list("shop.generator-info"),
                "income", Numbers.money(g.income()), "durability", g.durability(),
                "drop_value", Numbers.money(plugin.items().dropValue(g))),
                "{stats}", plugin.items().generatorStats(g, g.durability()));
    }

    private List<String> protectionInfo(Types.Protection p) {
        List<String> info = expand(Text.fill(plugin.gui().list(p.showHits()
                        ? "shop.protection-info" : "shop.protection-info-no-durability"), "hits", p.hits()),
                "{stats}", plugin.items().protectionStats(p));
        if (p.accessible()) {
            // a hand-written shop.protection-access stays, else the item's own lines (GenCore items.yml)
            List<String> own = plugin.gui().list("shop.protection-access");
            info.addAll(own.isEmpty() ? plugin.items().protectionAccess(p) : own);
        }
        return info;
    }

    private Offer offer(ShopConfig.Entry e) {
        return switch (e.kind()) {
            case CORE -> new Offer(e.id(), plugin.items().coreName(), gui("shop.label-utility", "Tiện ích"),
                    plugin.settings().coreMaterial(), 1, plugin.settings().corePrice(0), e.unlockWeek(), 1,
                    n -> plugin.items().core(), expand(Text.fill(plugin.gui().list("shop.core-info"),
                    "multiplier", Numbers.format(plugin.settings().coreMultiplier())), "{info}", plugin.items().coreInfo()));
            case BEACON_PERSONAL -> new Offer(e.id(), plugin.items().personalBeaconName(),
                    gui("shop.label-utility", "Tiện ích"), plugin.settings().personalBeaconMaterial(), 1,
                    plugin.settings().personalBeaconPrice(), e.unlockWeek(), 1, n -> plugin.items().personalBeacon(),
                    expand(plugin.gui().list("shop.beacon-personal-info"), "{info}", plugin.items().personalBeaconInfo()));
            // team respawn beacon removed (18/11): an old shop.yml entry shows nothing
            case BEACON_CLAN -> null;
            case GENERATOR -> {
                Types.Generator g = plugin.types().generator(e.id());
                yield g == null ? null : new Offer(g.id(), g.name(), gui("shop.label-generator", "Generators"), g.block(),
                        1, e.price() > 0 ? e.price() : g.price(), g.unlockWeek(), 1,
                        n -> plugin.items().generator(g, g.durability()), generatorInfo(g));
            }
            case PICKAXE -> {
                Types.Pickaxe p = plugin.types().pickaxe(e.id());
                yield p == null ? null : new Offer(p.id(), p.name(), gui("shop.label-tool", "Công cụ"), p.material(), 1,
                        e.price() > 0 ? e.price() : p.price(), e.unlockWeek(), 1, n -> plugin.items().pickaxe(p),
                        List.of());
            }
            case PROTECTION -> {
                Types.Protection p = plugin.types().protection(e.id());
                yield p == null ? null : new Offer(p.id(), p.name(), gui("shop.label-protection", "Block thủ"),
                        p.material(), 1, e.price() > 0 ? e.price() : p.price(), e.unlockWeek(), 64,
                        n -> plugin.items().protection(p, n), protectionInfo(p));
            }
            // removed (sell with /sell all and /sell auto of the ranks); old shop.yml entries show nothing
            case SELL_WAND -> null;
            case OFFLINE_TOKEN -> new Offer(e.id(), null, gui("shop.label-item", "Vật phẩm"), Material.CLOCK, 1,
                    e.price(), e.unlockWeek(), 1, n -> plugin.items().offlineToken(1), List.of());
            // golden apples are not sold any more (owner 25/11/2026): an old shop.yml entry shows nothing
            case ITEM -> e.material() == Material.GOLDEN_APPLE || e.material() == Material.ENCHANTED_GOLDEN_APPLE ? null
                    : new Offer(e.id(), e.name().isEmpty() ? null : e.name(),
                    e.label().isBlank() ? gui("shop.label-item", "Vật phẩm") : e.label(), e.material(), e.amount(), e.price(), e.unlockWeek(),
                    Math.max(1, e.material().getMaxStackSize() / Math.max(1, e.amount())),
                    n -> vanilla(e, n), e.lore());
        };
    }

    /** A plain vanilla item of the shop ({@code n} times the entry amount). */
    private ItemStack vanilla(ShopConfig.Entry e, int n) {
        ItemStack item = new ItemStack(e.material(), Math.max(1, e.amount() * n));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            // Pika: bought gear looks vanilla; only potions / tipped arrows keep the shop name
            String mat = e.material().name();
            boolean named = mat.endsWith("POTION") || mat.equals("TIPPED_ARROW");
            if (named && !e.name().isEmpty()) meta.displayName(Text.color(e.name()));
            for (Map.Entry<String, Integer> en : e.enchants().entrySet()) {
                Enchantment ench = ShopConfig.enchantment(en.getKey());
                if (ench != null) meta.addEnchant(ench, en.getValue(), true);
            }
            if (meta instanceof org.bukkit.inventory.meta.PotionMeta pm) {
                if (!e.potion().isBlank()) {
                    org.bukkit.potion.PotionType type = com.dex.gencore.feature.ItemSpec.potion(e.potion());
                    if (type != null) pm.setBasePotionType(type);
                }
                // effects: "STRENGTH:1:30" = effect, level, seconds (Pika potions last 15-60 s)
                for (String fx : e.effects()) {
                    String[] p = fx.split(":");
                    try {
                        org.bukkit.potion.PotionEffectType t = org.bukkit.Registry.EFFECT.get(
                                org.bukkit.NamespacedKey.minecraft(p[0].trim().toLowerCase(java.util.Locale.ROOT)));
                        if (t == null) continue;
                        int level = p.length > 1 ? Integer.parseInt(p[1].trim()) : 1;
                        int seconds = p.length > 2 ? Integer.parseInt(p[2].trim()) : 30;
                        pm.addCustomEffect(new org.bukkit.potion.PotionEffect(t, seconds * 20, Math.max(0, level - 1)), true);
                    } catch (RuntimeException ignored) {
                        // bad effect line
                    }
                }
                if (!e.color().isBlank()) {
                    try {
                        pm.setColor(org.bukkit.Color.fromRGB(Integer.parseInt(e.color().replace("#", ""), 16)));
                    } catch (NumberFormatException ignored) {
                        // bad colour
                    }
                }
            }
            if (meta instanceof org.bukkit.inventory.meta.FireworkMeta fm && e.fireworkPower() > 0) {
                fm.setPower(Math.min(127, e.fireworkPower()));
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    /**
     * GenTutorial (owner 01/12/2026): how many block thủ / generators were just bought
     * ("item-buy:PROTECTION:<n>", "item-buy:GENERATOR:<n>").
     */
    private void tutorialProtection(Player p, List<ItemStack> items) {
        Map<com.dex.gencore.item.GenItems.Kind, Integer> n = new java.util.EnumMap<>(com.dex.gencore.item.GenItems.Kind.class);
        for (ItemStack it : items) {
            com.dex.gencore.item.GenItems.Kind k = plugin.items().kind(it);
            if (k == com.dex.gencore.item.GenItems.Kind.PROTECTION || k == com.dex.gencore.item.GenItems.Kind.GENERATOR) {
                n.merge(k, it.getAmount(), Integer::sum);
            }
        }
        n.forEach((k, c) -> GenMenuApi.tutorialEvent(p, "item-buy:" + k.name() + ":" + c));
    }

    /** Buys {@code times} of an offer (1, or a stack worth). */
    public Result buy(Player p, ShopConfig.Category c, Offer o, int times) {
        if (plugin.denyInCombat(p)) return Result.COMBAT;
        if (o.unlockWeek() > plugin.week().week()) return Result.LOCKED;
        int n = Math.max(1, Math.min(times, o.maxStack()));
        double cost = price(c, o) * n;
        List<ItemStack> items = new ArrayList<>();
        if (o.maxStack() > 1) {
            items.add(o.make().apply(n));
        } else {
            for (int i = 0; i < n; i++) items.add(o.make().apply(1));
        }
        if (!fits(p, items)) return Result.NO_ROOM;
        // GenTutorial: the first sword / pickaxe / leather armour of the tutorial is free (one, once)
        if (n == 1 && plugin.money().balance(p) >= 0 && GenMenuApi.tutorialFree(p, "shop:" + items.get(0).getType().name())) cost = 0;
        if (!plugin.money().take(p, cost)) return Result.NO_MONEY;
        // gear goes through GenItems: one look, origin tag "shop"
        for (ItemStack it : items) p.getInventory().addItem(GenMenuApi.gear(it, "shop", p.getUniqueId()));
        GenMenuApi.tutorialEvent(p, "shop-buy:" + items.get(0).getType().name());
        tutorialProtection(p, items);
        return Result.OK;
    }

    /** Buys {@code qty} of an offer at once (quantity menu): stacks of up to maxStack, or one by one. */
    public Result buyMany(Player p, ShopConfig.Category c, Offer o, int qty) {
        if (plugin.denyInCombat(p)) return Result.COMBAT;
        if (o.unlockWeek() > plugin.week().week()) return Result.LOCKED;
        int n = Math.max(1, qty);
        double cost = price(c, o) * n;
        List<ItemStack> items = new ArrayList<>();
        if (o.maxStack() > 1) {
            for (int left = n; left > 0; left -= o.maxStack()) items.add(o.make().apply(Math.min(left, o.maxStack())));
        } else {
            for (int i = 0; i < n; i++) items.add(o.make().apply(1));
        }
        if (!fits(p, items)) return Result.NO_ROOM;
        // GenTutorial: the first sword / pickaxe / leather armour of the tutorial is free (one, once)
        if (n == 1 && plugin.money().balance(p) >= 0 && GenMenuApi.tutorialFree(p, "shop:" + items.get(0).getType().name())) cost = 0;
        if (!plugin.money().take(p, cost)) return Result.NO_MONEY;
        // gear goes through GenItems: one look, origin tag "shop"
        for (ItemStack it : items) p.getInventory().addItem(GenMenuApi.gear(it, "shop", p.getUniqueId()));
        GenMenuApi.tutorialEvent(p, "shop-buy:" + items.get(0).getType().name());
        tutorialProtection(p, items);
        return Result.OK;
    }

    /** Whether every item fits in the storage slots. */
    static boolean fits(Player p, List<ItemStack> items) {
        ItemStack[] copy = p.getInventory().getStorageContents().clone();
        for (int i = 0; i < copy.length; i++) if (copy[i] != null) copy[i] = copy[i].clone();
        for (ItemStack it : items) {
            int left = it.getAmount();
            int max = it.getMaxStackSize();
            for (int i = 0; i < copy.length && left > 0; i++) {
                if (copy[i] != null && copy[i].isSimilar(it) && copy[i].getAmount() < max) {
                    int add = Math.min(left, max - copy[i].getAmount());
                    copy[i].setAmount(copy[i].getAmount() + add);
                    left -= add;
                }
            }
            for (int i = 0; i < copy.length && left > 0; i++) {
                if (copy[i] == null || copy[i].getType().isAir()) {
                    int add = Math.min(left, max);
                    ItemStack placed = it.clone();
                    placed.setAmount(add);
                    copy[i] = placed;
                    left -= add;
                }
            }
            if (left > 0) return false;
        }
        return true;
    }
}
