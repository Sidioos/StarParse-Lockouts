package com.ixale.starparse.domain.ops;

import com.ixale.starparse.domain.NpcType;
import com.ixale.starparse.domain.Raid;
import com.ixale.starparse.domain.RaidBoss;
import com.ixale.starparse.domain.RaidBossName;

/**
 * Children of Nul, added in game update 8.0.
 *
 * Most boss entity GUIDs are shared between Story and Veteran 8-player
 * difficulties and are registered as SM 8m confident IDs (Veteran 8m then
 * resolves through the combat instance mode). Kenox Oro uses a separate
 * Veteran/HM entity GUID in the current live logs.
 */
public class ChildrenOfNul extends Raid {

	private static final long KENOX_ORO = 4922389003501568L,
			KENOX_ORO_HM = 5093586399920128L,
			FORCE_EXPERIMENT_V0R = 4932512241418240L,
			FORCE_EXPERIMENT_V0R_HM = 5093594989854720L,
			DARK_CHILD_OF_NUL = 4946333446176768L,
			LIGHT_CHILD_OF_NUL = 4946329151209472L,
			VUNSILLA_AKOSSA = 4946380690817024L,
			VUNSILLA_AKOSSA_HM = 5093642234494976L,
			CALIBRATION_PROTECTION_DROID_1 = 4946402165653504L,
			CALIBRATION_PROTECTION_DROID_2 = 4946410755588096L;

	public ChildrenOfNul() {
		super("Children of Nul");

		RaidBoss.add(this, RaidBossName.KenoxOro,
				new long[]{KENOX_ORO}, // SM 8m
				null, // SM 16m
				new long[]{KENOX_ORO_HM}, // HM 8m
				null); // HM 16m

		RaidBoss.add(this, RaidBossName.ForceExperimentV0R,
				new long[]{FORCE_EXPERIMENT_V0R}, // SM 8m
				null,
				new long[]{FORCE_EXPERIMENT_V0R_HM}, // HM 8m
				null);

		RaidBoss.add(this, RaidBossName.EngineAntechamber,
				new long[]{DARK_CHILD_OF_NUL, LIGHT_CHILD_OF_NUL}, // SM 8m / HM 8m
				null,
				null,
				null,
				null);

		RaidBoss.add(this, RaidBossName.VunsillaAkossa,
				new long[]{VUNSILLA_AKOSSA}, // SM 8m
				null,
				new long[]{VUNSILLA_AKOSSA_HM}, // HM 8m
				null);

		npcs.put(KENOX_ORO, new Npc(NpcType.boss_raid));
		npcs.put(KENOX_ORO_HM, new Npc(NpcType.boss_raid));
		npcs.put(FORCE_EXPERIMENT_V0R, new Npc(NpcType.boss_raid));
		npcs.put(FORCE_EXPERIMENT_V0R_HM, new Npc(NpcType.boss_raid));
		npcs.put(DARK_CHILD_OF_NUL, new Npc(NpcType.boss_raid));
		npcs.put(LIGHT_CHILD_OF_NUL, new Npc(NpcType.boss_raid));
		npcs.put(VUNSILLA_AKOSSA, new Npc(NpcType.boss_raid));
		npcs.put(VUNSILLA_AKOSSA_HM, new Npc(NpcType.boss_raid));
		// Calibration Protection Droids appear during the Vunsilla Akossa encounter.
		npcs.put(CALIBRATION_PROTECTION_DROID_1, new Npc(NpcType.boss_1));
		npcs.put(CALIBRATION_PROTECTION_DROID_2, new Npc(NpcType.boss_1));
	}
}
