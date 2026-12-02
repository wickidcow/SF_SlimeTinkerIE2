package io.github.wickidcow.validation;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable two-player native monitor proof. Invoke only for an explicitly selected candidate core. */
public final class DoctorMonitorProbe {

    private DoctorMonitorProbe() {}

    public static CompletableFuture<Void> exercise(JavaPlugin probe, Player first, Player second) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        AtomicReference<Object> activeMonitor = new AtomicReference<>();
        try {
            Class<?> core = Class.forName("io.github.thebusybiscuit.slimefun4.implementation.Slimefun");
            Object doctor = core.getMethod("getItemDoctorService").invoke(null);
            Object monitor = doctor.getClass().getMethod("getLiveIdentityMonitor").invoke(doctor);
            require(!Boolean.TRUE.equals(value(snapshot(monitor), "running")), "monitor must be disabled before proof");
            if (first == second) throw new IllegalStateException("two different online players are required");

            CompletableFuture<Stock> firstStock = owner(probe, first, () -> prime(probe, first, second, true));
            CompletableFuture<Stock> secondStock = owner(probe, second, () -> prime(probe, second, first, false));
            firstStock.thenCombine(secondStock, Stocks::new).whenComplete((stocks, primeFailure) -> {
                if (primeFailure != null) {
                    result.completeExceptionally(primeFailure);
                    return;
                }
                try {
                    Bukkit.getGlobalRegionScheduler().run(probe, ignored -> {
                        try {
                            requireBothOnline(first, second);
                            require(Boolean.TRUE.equals(monitor.getClass().getMethod("start", int.class)
                                    .invoke(monitor, 4)), "monitor did not start");
                            activeMonitor.set(monitor);
                            AtomicInteger polls = new AtomicInteger();
                            Bukkit.getGlobalRegionScheduler().runAtFixedRate(probe, task -> {
                                try {
                                    requireBothOnline(first, second);
                                    Object report = snapshot(monitor);
                                    require(Boolean.TRUE.equals(value(report, "running")), "monitor stopped unexpectedly");
                                    require(number(report, "schedulingFailures") == 0, "monitor scheduling failure");
                                    require(number(report, "unavailablePlayers") == 0, "monitor player unavailable");
                                    require(number(report, "playersOutsideCapacity") == 0, "monitor capacity omitted a player");
                                    if (number(report, "completedPlayerPasses") < 2) {
                                        require(polls.incrementAndGet() <= 120, "monitor player passes timed out");
                                        return;
                                    }
                                    Map<?, ?> observations = (Map<?, ?>) value(report, "observations");
                                    probe.getLogger().info("DOCTOR_MONITOR_OBSERVATIONS " + report);
                                    require(observed(observations, "MATCH") >= 1, "missing real registered matches");
                                    require(observed(observations, "PRESENTATION_ONLY_CANDIDATE") >= 1,
                                            "missing real historical style observations");
                                    require(observed(observations, "OTHER_DIFFERENCE") >= 1,
                                            "typed PDC differences incorrectly matched");
                                    task.cancel();
                                    monitor.getClass().getMethod("stop").invoke(monitor);
                                    require(!Boolean.TRUE.equals(value(snapshot(monitor), "running")), "monitor did not stop");
                                    CompletableFuture<Void> verifyFirst = owner(probe, first, () -> {
                                        verifyAndRestore(first, stocks.first());
                                        return null;
                                    });
                                    CompletableFuture<Void> verifySecond = owner(probe, second, () -> {
                                        verifyAndRestore(second, stocks.second());
                                        return null;
                                    });
                                    CompletableFuture.allOf(verifyFirst, verifySecond).whenComplete((unused, failed) -> {
                                        if (failed == null) {
                                            probe.getLogger().info("DOCTOR_MONITOR_VERIFIED two_real_players=true "
                                                    + "registered_match=true style_candidate=true typed_pdc_distinct=true "
                                                    + "all_inventory_native_bytes_preserved=true stopped=true");
                                            result.complete(null);
                                        } else {
                                            result.completeExceptionally(failed);
                                        }
                                    });
                                } catch (Throwable failure) {
                                    task.cancel();
                                    result.completeExceptionally(failure);
                                }
                            }, 1L, 10L);
                        } catch (Throwable failure) {
                            result.completeExceptionally(failure);
                        }
                    });
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
        }
        result.whenComplete((unused, failed) -> {
            if (failed != null) {
                probe.getLogger().log(java.util.logging.Level.SEVERE, "DOCTOR_MONITOR_FAILED", failed);
            }
            Object monitor = activeMonitor.get();
            if (monitor != null) {
                try {
                    monitor.getClass().getMethod("stop").invoke(monitor);
                } catch (ReflectiveOperationException cleanupFailure) {
                    probe.getLogger().warning("Doctor monitor cleanup failed: " + cleanupFailure.getClass().getSimpleName());
                }
            }
        });
        return result;
    }

    private static Stock prime(JavaPlugin probe, Player player, Player other, boolean presentationPlayer) throws Exception {
        require(Bukkit.isOwnedByCurrentRegion(player), "player inventory owner mismatch");
        if (Bukkit.getName().equals("Folia")) {
            require(!Bukkit.isOwnedByCurrentRegion(other), "players do not occupy separate Folia regions");
        }
        Class<?> itemClass = Class.forName("io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem");
        Object registered = itemClass.getMethod("getById", String.class).invoke(null, "COPPER_INGOT");
        require(registered != null, "COPPER_INGOT is not registered");
        ItemStack template = (ItemStack) itemClass.getMethod("getItem").invoke(registered);
        byte[] templateBytes = template.serializeAsBytes();
        byte[][] before = bytes(player);
        require(before.length >= 36, "native player storage layout is unavailable");
        ItemStack[] originals = new ItemStack[36];
        for (int slot = 0; slot < originals.length; slot++) {
            ItemStack original = player.getInventory().getItem(slot);
            originals[slot] = original == null || original.getType().isAir() ? null : original.clone();
            byte[] preserved = originals[slot] == null ? null : originals[slot].serializeAsBytes();
            require(Arrays.equals(before[slot], preserved), "native fixture clone changed original slot " + slot);
        }
        ItemStack matching = ItemStack.deserializeBytes(templateBytes);
        matching.setAmount(12);
        ItemStack styled = ItemStack.deserializeBytes(templateBytes);
        styled.setAmount(19);
        styled.editMeta(meta -> {
            var name = meta.displayName();
            require(name != null, "registered item lacks display name");
            meta.displayName(name.decoration(TextDecoration.BOLD,
                    name.decoration(TextDecoration.BOLD) != TextDecoration.State.TRUE));
        });
        require(!matching.isSimilar(styled), "native style fixture must actually differ");
        ItemStack stateful = ItemStack.deserializeBytes(templateBytes);
        stateful.setAmount(7);
        stateful.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey(probe, "doctor-monitor-proof"), PersistentDataType.LONG, 77L));
        Class<?> scanner = Class.forName("io.github.thebusybiscuit.slimefun4.core.services.stability.HistoricalItemIdentityScanner");
        Method inspect = scanner.getDeclaredMethod("inspect", ItemStack.class, ItemStack.class);
        inspect.setAccessible(true);
        String matchResult = inspect.invoke(null, matching, template).toString();
        String styleResult = inspect.invoke(null, styled, template).toString();
        String stateResult = inspect.invoke(null, stateful, template).toString();
        probe.getLogger().info("DOCTOR_MONITOR_NATIVE_FIXTURES match=" + matchResult
                + " style=" + styleResult + " typed=" + stateResult);
        require(matchResult.equals("MATCH"), "native registered fixture: " + matchResult);
        require(styleResult.equals("PRESENTATION_ONLY_CANDIDATE"), "native style fixture: " + styleResult);
        require(stateResult.equals("OTHER_DIFFERENCE"), "native typed PDC fixture: " + stateResult);
        // Only disposable fixture players: isolate the observed 36-slot surface
        // so each required classification proves visitation to a different player.
        for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, null);
        if (presentationPlayer) {
            player.getInventory().setItem(0, matching);
            player.getInventory().setItem(1, styled);
        } else {
            player.getInventory().setItem(2, stateful);
        }
        require(Arrays.equals(templateBytes, template.serializeAsBytes()), "native probe changed registry template");
        return new Stock(before, bytes(player), originals);
    }

    private static void verifyAndRestore(Player player, Stock stock) {
        require(Bukkit.isOwnedByCurrentRegion(player), "player verification owner mismatch");
        byte[][] after = bytes(player);
        require(Arrays.deepEquals(stock.primed(), after), "monitor changed native player inventory bytes");
        // Restore only the fixture storage surface after the complete inventory matched.
        for (int slot = 0; slot < 36; slot++) {
            player.getInventory().setItem(slot, stock.originals()[slot]);
        }
        byte[][] restored = bytes(player);
        for (int slot = 0; slot < restored.length; slot++) {
            require(Arrays.equals(stock.before()[slot], restored[slot]),
                    "probe restore mismatch at slot " + slot + " originalBytes="
                            + (stock.before()[slot] == null ? 0 : stock.before()[slot].length)
                            + " restoredBytes=" + (restored[slot] == null ? 0 : restored[slot].length));
        }
    }

    private static void requireBothOnline(Player first, Player second) {
        // Called exclusively from the global scheduler; no region-owned player field is read.
        var online = Bukkit.getOnlinePlayers();
        require(online.size() == 2 && online.contains(first) && online.contains(second),
                "both original fixture players must remain the only online players");
    }

    private static byte[][] bytes(Player player) {
        var inventory = player.getInventory();
        byte[][] slots = new byte[inventory.getSize()][];
        for (int slot = 0; slot < slots.length; slot++) {
            ItemStack item = inventory.getItem(slot);
            slots[slot] = item == null || item.getType().isAir() ? null : item.serializeAsBytes();
        }
        return slots;
    }

    private static Object snapshot(Object monitor) throws Exception {
        return monitor.getClass().getMethod("snapshot").invoke(monitor);
    }

    private static Object value(Object target, String accessor) throws Exception {
        Method method = target.getClass().getMethod(accessor);
        return method.invoke(target);
    }

    private static long number(Object report, String accessor) throws Exception {
        return ((Number) value(report, accessor)).longValue();
    }

    private static long observed(Map<?, ?> observations, String expected) {
        return observations.entrySet().stream().filter(entry -> entry.getKey().toString().equals(expected))
                .mapToLong(entry -> ((Number) entry.getValue()).longValue()).sum();
    }

    private static <T> CompletableFuture<T> owner(JavaPlugin probe, Player player, Checked<T> action) {
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            var task = player.getScheduler().run(probe, ignored -> {
                try {
                    result.complete(action.get());
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            }, () -> result.completeExceptionally(new IllegalStateException("native probe player retired")));
            if (task == null) {
                result.completeExceptionally(new IllegalStateException("native probe owner scheduling rejected"));
            }
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
        }
        return result;
    }

    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }

    private record Stock(byte[][] before, byte[][] primed, ItemStack[] originals) {}
    private record Stocks(Stock first, Stock second) {}
    @FunctionalInterface private interface Checked<T> { T get() throws Exception; }
}
