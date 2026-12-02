#!/usr/bin/env python3
"""Release-specific preservation check for 2.0.7; update deliberately for future work."""
from pathlib import Path
import hashlib
import copy
import subprocess
import xml.etree.ElementTree as ET

BASE = '051a008d56bce6c1db40d93c7d5c3f3038421509'
PATH = 'src/main/java/io/github/sefiraat/slimetinker/utils/ItemUtils.java'
HELPER = 'src/main/java/io/github/sefiraat/slimetinker/utils/TinkerItemPresentation.java'
CASTS = 'src/main/java/io/github/sefiraat/slimetinker/items/Casts.java'

def old(path):
    return subprocess.check_output(['git', 'show', f'{BASE}:{path}'])

def blob(data):
    return hashlib.sha1(b'blob ' + str(len(data)).encode() + b'\0' + data).hexdigest()

source = old(PATH)
assert blob(source) == '707cd6e386bdbfdbf283936674deb755906b3e84'
expected = source.decode().replace('import net.md_5.bungee.api.ChatColor;\n', '')
expected = expected.replace('public final class ItemUtils {', 'public final class ItemUtils {\n\n    // Retained legacy output protocol of public String formatting helpers.\n    private static final String LEGACY_WHITE = "\\u00a7f";')
expected = expected.replace('ChatColor.WHITE', 'LEGACY_WHITE').replace('im.setLore(lore);', 'im.lore(TinkerItemPresentation.lore(lore));').replace('im.setDisplayName(name);', 'im.displayName(TinkerItemPresentation.line(name));')
assert Path(PATH).read_bytes() == expected.encode(), 'Non-presentation ItemUtils change'
assert blob(Path(HELPER).read_bytes()) == '845eefcda71d9ce846f3fea0b806a8a829788bfa'
# Pin the exact cast-lore-only replacement independently of the historic
# ItemUtils migration. Allow no item IDs, numbers, punctuation or text drift.
cast_source = old(CASTS)
assert blob(cast_source) == '0461b8eff2f69c778f2c66587dfcb3bb5f2b65a1'
assert cast_source.count(b'ChatColor.WHITE') == 32
cast_expected = cast_source.decode().replace('import org.bukkit.ChatColor;\n', '')
cast_expected = cast_expected.replace('public final class Casts {\n', 'public final class Casts {\n\n'
    '    // Preserve the exact historical section-sign white code in saved cast lore.\n'
    '    // Bukkit ChatColor.WHITE.toString() yielded these same two characters.\n'
    '    static final String LEGACY_WHITE = "\\u00a7f";\n')
cast_expected = cast_expected.replace('ChatColor.WHITE', 'LEGACY_WHITE')
cast_expected = cast_expected.replace('Bukkit LEGACY_WHITE.toString()', 'Bukkit ChatColor.WHITE.toString()')
assert Path(CASTS).read_bytes() == cast_expected.encode(), 'Non-cast-lore change'
# Permit only the reviewed startup INFO notice; retain the exact historic
# source boundary for every other byte of this class and the item checks above.
MAIN = 'src/main/java/io/github/sefiraat/slimetinker/SlimeTinker.java'
main_source = old(MAIN)
assert blob(main_source) == '7360bd89277e268eeaced8c56dd93077ddd5d806'
main_anchor = ('        getLogger().info(" Original by Sefiraat - IE2/Gugu fork ");\n'
               '        getLogger().info("########################################");\n')
assert main_source.decode().count(main_anchor) == 1
main_expected = main_source.decode().replace(main_anchor, main_anchor +
    '        getLogger().info("✦ 🛠 Loading SlimeTinker IE2... ✦ | Maintained by wickidcow");\n')
# Phase 1 runtime changes are exact-blob pinned below; historical item checks remain unchanged.
# Narrow runtime correction: remove disconnected trail participants through the
# active iterator, without changing particle effects or player data.
TRAIL = 'src/main/java/io/github/sefiraat/slimetinker/runnables/TrailTick.java'
TRAIL_HELPER = 'src/main/java/io/github/sefiraat/slimetinker/runnables/TrailPlayerCleanup.java'
trail_source = old(TRAIL)
assert blob(trail_source) == '9b05db9c425fd2b17564db7a4e18fc8923521fd3'
trail_before = "        for (UUID uuid : PLAYERS) {\n            Player player = Bukkit.getPlayer(uuid);\n\n            if (player == null) {\n                PLAYERS.remove(uuid);\n                continue;\n            }\n"
trail_after = "        TrailPlayerCleanup.visit(PLAYERS, Bukkit::getPlayer, player -> {\n"
trail_end = "            }\n        }\n    }\n\n    public static void addPlayer"
trail_end_new = "            }\n        });\n    }\n\n    public static void addPlayer"
assert trail_source.decode().count(trail_before) == 1
assert trail_source.decode().count(trail_end) == 1
trail_expected = trail_source.decode().replace(trail_before, trail_after).replace(trail_end, trail_end_new)
# Phase 1 uses an exact pinned player-owner trail implementation below.
assert blob(Path(TRAIL_HELPER).read_bytes()) == 'be4526126a9b0b281d943313d8a6fbc8e6f2ad21'
changed = subprocess.check_output(['git', 'diff', '--name-only', BASE, 'HEAD', '--', 'src/main']).decode().splitlines()
runtime_pins = {
    "src/main/java/io/github/sefiraat/slimetinker/runnables/RunnableManager.java": "55cf5b6e79f2a82e9aff1c8c81465d2ec7e87478",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/EffectTick.java": "fc5fc5a51456d1078d0507a6629eda01365922fe",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/TrailTick.java": "92f262333caaf29d4fa5b3cabf6f63982678a8ef",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/ArmourRemove.java": "842e61e385b5178e03ffc3e1b0fde0de89573685",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/FirstTick.java": "208258d7b03b3f0b2c30582a7bd62fe68a6e69be",
    "src/main/java/io/github/sefiraat/slimetinker/managers/MemoryManager.java": "b5f4e440db65bd2d999c4e7b2188d4174c3549d0",
    "src/main/java/io/github/sefiraat/slimetinker/utils/BlockUtils.java": "e969972bb40ad2c61e8d692e6b2d23ffea6db68c",
    "src/main/java/io/github/sefiraat/slimetinker/SlimeTinker.java": "7b497895c609b5489e44fe7dced1eb4a6c5b9ff7",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/PendingPlayerTicks.java": "9359a70a9daa1ca9b7c4c8315a7e86cf35a967a2"
}
# Phase 2a: exact reviewed location/entity delayed cleanup and call sites.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/RemoveMagmaBlock.java": "b9aa2ebe181a6b255aba294693f64e77a42a48c6",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/RemoveWolf.java": "d3210181b3d0dca3cbe88249a163ae81c912a1f5",
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "00471f6133158b206eed3925435e5ff0559c4c7d",
    "src/main/java/io/github/sefiraat/slimetinker/events/PlayerDamagedEvents.java": "8d01015f3821dd149257019c61e3d8a339d31a9d"
})
# Phase 2b: route displaced visual effects to their location owner.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "d55f22ea16a258d616d69db6f17a876ebb438c59",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/TrailTick.java": "380116caabdb6f2f80835d17f12160ddf6095ee2",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedParticles.java": "3c3bea454d1be9736ed1fd8f07db62f071385aff"
})
# Phase 2c: independent entity effects run on the target owner.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "b6d80687a8c53cc9fdb72b77f4f9cbc2a2ce7345",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedTargets.java": "ccba041b2f51692274e80b828076ecb142774b96"
})
# Phase 2d: redstone cleanup checks the player owner and restores each block owner.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "672e046022e2b2f728bfc90744c3e1a8e782aba2",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/RemovePoweredState.java": "a39d4426f913a96b0994abe08c5efdeed8d02375"
})
# Phase 2e: item attraction uses owned asynchronous teleports.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "dc2765df968f9dd79cfcb414ad23c4df57c52e20",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedItemPulls.java": "39bbcbd1dab38aa7243a72c03a181b15299338a0"
})
# Phase 2f: pacification and mob glow are target-owned.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "90aac3243548569ccd2ca0952f61a0900a545df5"
})
# Phase 2g: bounded owner-scheduled nearby discovery and item pull continuation.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "c0667a636fb4f8ce3b83522084a4315cb5284ea2",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedTargets.java": "9dade2b01e34b7800b9a1d15c15ed56000e4e863",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedItemPulls.java": "88bd054c8b42e6ff0bfd763d9d6fac4d9b3c3fd6"
})
# Phase 2h: villager and gravity attraction use owned discovery and asynchronous movement.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "15d5450dce5809fa9f9f8eccb1a921d788517d42",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedTargets.java": "2d811ae23e00a7d3e4c5fc51a2cce735f46c46ee",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedItemPulls.java": "f97e519382f66fb2eeb84979497c37d7006b8c02"
})
# Phase 2i: Magic trait uses region-owned effects and destination checks.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "551265c96d1933d5422a5af704edcd5927df4430",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedItemPulls.java": "1f6f846a03df93424320ff1a4b348c15a2ad284e",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedParticles.java": "261e9741e123473e9e18dfcbf2665feab7aa6a96"
})
# Phase 2j: protected block reads and initial mutations require co-ownership and permission.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "fe1abc3dfa1865595d3184192ebdd70c9d76482c",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedBlocks.java": "9ab778319531a69ea12ea96b500ae17ceba4800c"
})
# Phase 2k: temporary redstone state leases preserve original and overlapping power.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "3914c49db50c2942f5cd67124d07ebd8dc0395b0",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/RemovePoweredState.java": "f2803e947bdc081d8a220612783858a556c2afc8",
    "src/main/java/io/github/sefiraat/slimetinker/utils/TemporaryPower.java": "c80a843f6e8bdc8d19e3254782baffec1ae08faa"
})
# Phase 2l: owner-scheduled combat pulses and source-dependent co-owned queries.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/KingsmanSpam.java": "1924261ef2e5eec7fa5c5a99a251a8a55b036298",
    "src/main/java/io/github/sefiraat/slimetinker/events/InteractionEvents.java": "60d09b59fae694694b6423abc164ad78389d739c",
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "8b823097c5011829bb8c47edf5fd5183ce6f559a",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedParticles.java": "5bf2131477e7d8b75e6b3d0a852885f172593c25",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedTargets.java": "33c53ddee933312bfe114c62defeca83b6f6be83"
})
# Phase 2m: smeltery hydration and protected multiblock lifecycle.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/smeltery/TinkersSmeltery.java": "50ce76b6de893a79e53c37b492525469f3155462",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/smeltery/TinkersSmelteryCache.java": "c8eacf1d6ebbe396c10b2b8a42350310e627f8d8",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/smeltery/TinkersSmelteryMulti.java": "127edf20b5fad4b77dbcbb46e525e373cc5c0733"
})
# Phase 2n: protected target effects and region-owned ability dispatch.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/EntityDamageEvents.java": "68b90d8b81e869232fb00d056aff676bb0eddf1c",
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "62ee3f6e6044af105325466bb9dec52758412412",
    "src/main/java/io/github/sefiraat/slimetinker/events/InteractionEvents.java": "56b03e297d91f7ce0223e667be93b569525a29d4",
    "src/main/java/io/github/sefiraat/slimetinker/events/PlayerDamagedEvents.java": "edca52fb1e4ba1e47b90c4f7a92670d045b160bb",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedTargets.java": "90cdf8924bc9b5200c67efa37b6b46e2e4252df6",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedBlocks.java": "dd39e08a0cda0a7950980c339c59a034d5f54c42",
    "src/main/java/io/github/sefiraat/slimetinker/utils/EntityUtils.java": "2563ac89a25602a0b75079b394e4ea8fc46080e8",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedParticles.java": "de4dc34473fdb388b425e5f7f7900936c4139ef3"
})
# Phase 2o: direct player abilities use owner-scheduled asynchronous teleportation.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/events/InteractionEvents.java": "2e70e9887dfe84da81b7ad1da163793e5254b401",
    "src/main/java/io/github/sefiraat/slimetinker/events/PlayerDamagedEvents.java": "36d1a873624e981bff5f8f61e3c88358520e6385",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedItemPulls.java": "9d1f55e5856b6fa735c4083d0c91e60531208ace"
})
# Phase 2p: listener ownership and transient drop transaction isolation.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/listeners/EntityDamagedListener.java": "5af794759c9acaa685e667e1a33cfc17499e432f",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/PlayerDamagedListener.java": "024f074094fddc5dd8eb20620861a1af8033679a",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/EntityKilledListener.java": "08d2f4863cb984f7faf728d551c885b5697d7662",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/BlockBreakListener.java": "7f40f37842a30d6208458bf209da9c94fedf24ce",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/PlayerInteractListener.java": "ec7b8b74bfd27e75e6f4935837bb9086c8a344ac"
})
# Phase 2q: use native death retention instead of an in-memory respawn escrow.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/listeners/EntityKilledListener.java": "a697ba9d9352de9a35fba9cb4620634b8ed69e9d"
})
# Workstation isolation and output conservation.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/armourtable/ArmourTable.java": "495cb0a84fdcdb47a761383a11bdce6e053a0fb3",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/tooltable/ToolTable.java": "3f398da40063351f6463cbc95ccc1ab6899a66a7",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/repairbench/RepairBench.java": "2c5fe7e6cd5e614c7b82191af8964c40fc38aa2f",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/swappingstation/SwappingStation.java": "76f3c4c19c5fdb1dbecd7af5b041dd7ddba4c8fb",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/modificationstation/ModificationStation.java": "3a0ddafe11b8a340bb3e8c4aff9bd6a3a24becae",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/workbench/Workbench.java": "5b04da16532c93e94dd3064090f7c177f52a7560",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedMenus.java": "b1d1c0f6a998a641e7f3ac4d1ba1fad8212eff7a",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/smeltery/TinkersSmeltery.java": "f3c33af6c59cf2a28fdef240c16b1d73eedd39d2",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/smeltery/TinkersSmelteryCache.java": "d65039a2a56378b72d631acd9a6c48a875e4c35b"
})
# Region-safe block targeting and protected placement.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedBlocks.java": "4971c51138b152885c7b84ede3076f77bc894d94",
    "src/main/java/io/github/sefiraat/slimetinker/utils/BlockUtils.java": "157816fa454ea7d9688625367e8bb9fa8536b325",
    "src/main/java/io/github/sefiraat/slimetinker/events/InteractionEvents.java": "b0db4e11a6cdc7a5d8063bffd03e380f9862dd37"
})
# Reviewed gameplay, cancellation, and durable temporary-state recovery.
runtime_pins.update({
    "src/main/java/io/github/sefiraat/slimetinker/SlimeTinker.java": "41082b812c7048d87058eed6475a579a8a26dc37",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedBlocks.java": "787a25ec2095de53cdd8d41e9e68cd796cf64837",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedEntitySwaps.java": "561d09035a6fad4f89b3011cc6d47496255e41a5",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedItemPulls.java": "cb075981ee0eb142fa690bfbd788c12f30435a21",
    "src/main/java/io/github/sefiraat/slimetinker/events/EntityDamageEvents.java": "48f96439b306b4d7565b1af9141f37543321afe2",
    "src/main/java/io/github/sefiraat/slimetinker/events/PlayerDamagedEvents.java": "a4e17c8e968f8bbb1b57555b556ebe6c174093b7",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/EntityDamagedListener.java": "dba5cb9d1128aa122d979a6d6d46e975a8dccc7d",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/PlayerDamagedListener.java": "cb40398444623854fa3b9afe04d6ace827f9ca48",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/PlayerInteractListener.java": "01021b2d9565c84cdde72b18cfd8045b7907d282",
    "src/main/java/io/github/sefiraat/slimetinker/items/workstations/modificationstation/ModificationStation.java": "3be7df106bbadf81e1a33db9a00e245434b1032c",
    "src/main/java/io/github/sefiraat/slimetinker/utils/OwnedTeleports.java": "df0e35e923ae0cc1bcb9af71f13cb00be8de2f68",
    "src/main/java/io/github/sefiraat/slimetinker/utils/TemporaryRecovery.java": "cfc2a4f9d4ee79af994446c6a42b17e02810e291",
    "src/main/java/io/github/sefiraat/slimetinker/utils/TemporaryPower.java": "c042c5aa530c8407049bb1d459ea259d0c741573",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/RemovePoweredState.java": "0d6dfaf1e7d2ebee7ebaa0ec4a1d3c3cfb5e97bf",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/RemoveMagmaBlock.java": "4c96b1d6931248b38a0c6057f727f60028d4e70e",
    "src/main/java/io/github/sefiraat/slimetinker/runnables/event/RemoveWolf.java": "fb57d20bfb0b408c96dfe11651b5d9513c08a218",
    "src/main/java/io/github/sefiraat/slimetinker/events/TickEvents.java": "646216ba446f1013d240f26338f9ae9defbf69b8",
    "src/main/java/io/github/sefiraat/slimetinker/listeners/EntityKilledListener.java": "fd5e90a9b8f5662e517b52a8fa77c2cf93d0bb29",
})
for path, expected in runtime_pins.items():
    assert blob(Path(path).read_bytes()) == expected, ('Unreviewed runtime change', path)
PLUGIN = 'src/main/resources/plugin.yml'
assert set(changed) == {PATH, HELPER, CASTS, TRAIL_HELPER, PLUGIN} | set(runtime_pins), ('Unexpected production/resource changes', changed)
assert Path(PLUGIN).read_bytes() == old(PLUGIN).rstrip(b'\n') + b'\nfolia-supported: true\n', 'Only reviewed native Folia admission may change the historical descriptor'
ns = {'m': 'http://maven.apache.org/POM/4.0.0'}
before, after = ET.fromstring(old('pom.xml')), ET.parse('pom.xml').getroot()
for name in ('groupId', 'artifactId', 'licenses', 'developers', 'scm', 'distributionManagement', 'profiles'):
    assert ET.tostring(before.find(f'm:{name}', ns)) == ET.tostring(after.find(f'm:{name}', ns)), f'Changed Maven identity/credits: {name}'
for node in before.findall('m:dependencies/m:dependency', ns):
    group = node.findtext('m:groupId', namespaces=ns)
    artifact = node.findtext('m:artifactId', namespaces=ns)
    if (group, artifact) in {('io.papermc.paper', 'paper-api'), ('com.github.SlimefunGuguProject', 'Slimefun4')}:
        continue
    matching = [d for d in after.findall('m:dependencies/m:dependency', ns) if d.findtext('m:groupId', namespaces=ns) == group and d.findtext('m:artifactId', namespaces=ns) == artifact]
    if (group, artifact) == ('org.bstats', 'bstats-bukkit'):
        # Reviewed Folia runtime fix: 3.0.0 schedules through BukkitScheduler;
        # 3.2.1 detects Folia and supplies no main-thread scheduler callback.
        assert node.findtext('m:version', namespaces=ns) == '3.0.0'
        assert len(matching) == 1 and matching[0].findtext('m:version', namespaces=ns) == '3.2.1'
        normalized = copy.deepcopy(matching[0])
        normalized.find('m:version', ns).text = '3.0.0'
        assert ET.tostring(node) == ET.tostring(normalized), 'Changed non-version bStats declaration'
        continue
    assert len(matching) == 1 and ET.tostring(node) == ET.tostring(matching[0]), ('Changed dependency', group, artifact)
print('Pinned historical item presentation and reviewed scheduler phases 1, 2a, 2b, 2c, 2d, 2e, 2f, 2g, 2h, 2i, 2j, 2k, 2l, 2m, 2n, 2o, 2p and 2q; identities, resources, dependencies and credits retained.')
