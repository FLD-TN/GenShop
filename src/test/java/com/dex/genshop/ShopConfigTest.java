package com.dex.genshop;

import com.dex.gencore.config.Cfg;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopConfigTest {

    private static final Logger LOG = Logger.getLogger("test");

    private static Cfg bundled(String name) {
        return Cfg.load(new File("does-not-exist-" + name), ShopConfigTest.class.getClassLoader().getResourceAsStream(name), LOG);
    }

    @Test
    void weeklyDiscount() {
        ShopConfig shop = ShopConfig.from(bundled("shop.yml"), LOG);
        ShopConfig.Category gens = shop.category("generators");
        assertNotNull(gens);
        // B71: no discount by default, base price everywhere
        ShopConfig.discounts = false;
        assertEquals(0, gens.discount(4));
        assertEquals(110_000_000_000d, gens.price(110_000_000_000d, 4), 1);
        // the weekly table still works when discounts are switched on
        java.util.TreeMap<Integer, Double> table = new java.util.TreeMap<>(java.util.Map.of(1, 0d, 2, 10d, 4, 30d));
        ShopConfig.Category weekly = new ShopConfig.Category(gens.id(), gens.type(), gens.name(), gens.icon(), gens.description(),
                table, gens.entries());
        ShopConfig.discounts = true;
        try {
            assertEquals(0, weekly.discount(1));
            assertEquals(10, weekly.discount(2));
            assertEquals(30, weekly.discount(9), "after the last key the last rate stays");
            assertEquals(77_000_000_000d, weekly.price(110_000_000_000d, 4), 1);
        } finally {
            ShopConfig.discounts = false;
        }
        ShopConfig.Category utility = shop.category("utility");
        assertTrue(utility.entries().stream().anyMatch(e -> e.kind() == ShopConfig.Kind.CORE));
        assertTrue(shop.category("combat").entries().stream().anyMatch(e -> e.material() == Material.IRON_SWORD));
    }
}
