package io.github.sefiraat.slimetinker.utils;

import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NearbyChunkWindowTest {
    @Test
    void includesNeighborChunksAndNegativeCoordinates() {
        assertEquals(new OwnedTargets.ChunkWindow(-3, -2, 2, 1),
            OwnedTargets.ChunkWindow.covering(new BoundingBox(-16.1, 0, -0.1, 16.1, 1, 0.1)));
    }

    @Test
    void coversBothSidesOfExactChunkEdge() {
        assertEquals(new OwnedTargets.ChunkWindow(-1, -1, 2, 2),
            OwnedTargets.ChunkWindow.covering(new BoundingBox(15.5, 0, 15.5, 16.0, 1, 16.0)));
    }
}
