package io.github.sefiraat.slimetinker.items.workstations.smeltery;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class SavedTankTest {
    @Test
    void restoresExactHistoricalKeysAmountsAndOrder() {
        var data = new LinkedHashMap<String, String>();
        data.put("tnk-metal:STEEL", "125");
        data.put("tnk-metal:UNKNOWN_LEGACY_METAL", "13");
        data.put("id", "SMELTERY_CONTROLLER");
        var saved = TinkersSmelteryCache.decode("375", data);
        assertEquals(375, saved.lava());
        assertEquals(Map.of("STEEL", 125, "UNKNOWN_LEGACY_METAL", 13), saved.metals());
        assertEquals(List.of("STEEL", "UNKNOWN_LEGACY_METAL"), List.copyOf(saved.metals().keySet()));
    }

    @Test
    void malformedTankIsNotSilentlyReset() {
        assertThrows(NumberFormatException.class, () -> TinkersSmelteryCache.decode("bad", Map.of()));
        assertThrows(NumberFormatException.class, () -> TinkersSmelteryCache.decode("0", Map.of("tnk-metal:STEEL", "bad")));
        assertEquals(0, TinkersSmelteryCache.decode(null, Map.of()).lava());
    }
}
