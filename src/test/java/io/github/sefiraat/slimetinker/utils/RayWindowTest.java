package io.github.sefiraat.slimetinker.utils;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.util.BlockIterator;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RayWindowTest {
    @Test
    void roundedBukkitTraversalIsCoveredBeyondGeometricEndpoint() {
        List<int[]> reads = new ArrayList<>();
        World[] world = new World[1];
        world[0] = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {World.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getBlockAt")) {
                    int x = (Integer) args[0], y = (Integer) args[1], z = (Integer) args[2];
                    return block(world[0], reads, x, y, z);
                }
                throw new UnsupportedOperationException(method.getName());
            });
        Location start = new Location(world[0], 11.95, 64, 12.99);
        Vector direction = new Vector(0.8, 0, 0.6);
        Location end = start.clone().add(direction.clone().multiply(5));
        BlockIterator iterator = new BlockIterator(world[0], start.toVector(), direction, 0, 5);
        while (iterator.hasNext()) iterator.next();

        assertEquals(0, end.getBlockZ() >> 4);
        assertTrue(reads.stream().anyMatch(p -> p[2] >> 4 == 1),
            "The real Bukkit iterator must reproduce the endpoint-only guard failure");
        OwnedBlocks.RayWindow window = OwnedBlocks.RayWindow.covering(start, end);
        for (int[] point : reads) {
            int chunkX = point[0] >> 4, chunkZ = point[2] >> 4;
            assertTrue(chunkX >= window.minX() && chunkX <= window.maxX()
                && chunkZ >= window.minZ() && chunkZ <= window.maxZ(),
                "Bukkit read outside preflight at " + point[0] + "," + point[2]);
        }
    }

    private static Block block(World world, List<int[]> reads, int x, int y, int z) {
        reads.add(new int[] {x, y, z});
        return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[] {Block.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getX" -> x;
                case "getY" -> y;
                case "getZ" -> z;
                case "getWorld" -> world;
                case "getRelative" -> {
                    BlockFace face = (BlockFace) args[0];
                    int distance = args.length == 1 ? 1 : (Integer) args[1];
                    yield block(world, reads, x + face.getModX() * distance,
                        y + face.getModY() * distance, z + face.getModZ() * distance);
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
