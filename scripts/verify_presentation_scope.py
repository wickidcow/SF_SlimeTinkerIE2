#!/usr/bin/env python3
"""Release-specific preservation check for 2.0.7; update deliberately for future work."""
from pathlib import Path
import hashlib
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
assert Path(MAIN).read_bytes() == main_expected.encode(), 'Non-branding SlimeTinker change'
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
assert Path(TRAIL).read_bytes() == trail_expected.encode(), 'Unexpected TrailTick change'
assert blob(Path(TRAIL_HELPER).read_bytes()) == 'be4526126a9b0b281d943313d8a6fbc8e6f2ad21'
changed = subprocess.check_output(['git', 'diff', '--name-only', BASE, 'HEAD', '--', 'src/main']).decode().splitlines()
assert set(changed) == {PATH, HELPER, CASTS, MAIN, TRAIL, TRAIL_HELPER}, ('Unexpected production/resource changes', changed)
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
    assert len(matching) == 1 and ET.tostring(node) == ET.tostring(matching[0]), ('Changed dependency', group, artifact)
print('Only pinned item presentation, cast lore, startup notice and disconnected trail cleanup changed; identities, resources, dependencies and credits retained.')
