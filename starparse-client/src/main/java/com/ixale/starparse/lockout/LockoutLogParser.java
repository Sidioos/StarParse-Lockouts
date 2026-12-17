package com.ixale.starparse.lockout;

import com.ixale.starparse.lockout.LockoutCatalog.Boss;
import com.ixale.starparse.lockout.LockoutCatalog.KillGroup;
import com.ixale.starparse.lockout.LockoutCatalog.Operation;
import com.ixale.starparse.lockout.LockoutCatalog.Trigger;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight scanner for SWTOR combat logs that extracts operation boss kills.
 * It does not run the full combat parser: only the lines that can change pull
 * state, boss deaths or encounter victory triggers are inspected.
 */
public final class LockoutLogParser {

	private static final Charset LOG_CHARSET = Charset.forName("WINDOWS-1252");

	private static final Pattern FILE_DATE = Pattern.compile("^combat_(\\d{4})-(\\d{2})-(\\d{2})_(\\d{2})_(\\d{2})_(\\d{2})_(\\d{6})\\.txt$");
	private static final Pattern PLAYER_NAME = Pattern.compile("^\\[[^\\]]+\\] \\[@([^#|]+)#");
	private static final Pattern TIME = Pattern.compile("^\\[(\\d\\d):(\\d\\d):(\\d\\d)\\.(\\d{3})\\]");
	private static final Pattern AREA = Pattern.compile("AreaEntered \\{\\d+\\}:\\s*(.*?)\\s*\\{(\\d+)\\}(?:\\s+(\\d+) Player ([^{]+?))?(?:\\s+\\{\\d+\\})?\\]");
	private static final Pattern SERVER_ID = Pattern.compile("\\(([A-Za-z]{2}\\d+)\\)\\s*(?:<[^>]*>)?\\s*$");
	private static final Pattern PLAYER_GUID = Pattern.compile("^\\[[^\\]]+\\] \\[@[^#|]+#(\\d+)");

	private static final String ENTER_COMBAT = "EnterCombat {836045448945489}";
	private static final String EXIT_COMBAT = "ExitCombat {836045448945490}";
	private static final Map<String, String> HE1_RECHARGE_GROUPS = Map.ofEntries(
			Map.entry("Channel Hatred", "SW"),
			Map.entry("Introspection", "JK"),
			Map.entry("Seethe", "SI"),
			Map.entry("Meditation", "JC"),
			Map.entry("Recuperate", "AGENT"),
			Map.entry("Recharge and Reload", "TROOPER"));

	private static final Map<String, List<String>> HE1_GROUP_STYLES = Map.ofEntries(
			Map.entry("SW", List.of("Marauder", "Juggernaut")),
			Map.entry("JK", List.of("Sentinel", "Guardian")),
			Map.entry("SI", List.of("Assassin", "Sorcerer")),
			Map.entry("JC", List.of("Shadow", "Sage")),
			Map.entry("BH", List.of("Mercenary", "Powertech")),
			Map.entry("TR", List.of("Commando", "Vanguard")),
			Map.entry("IA", List.of("Operative", "Sniper")),
			Map.entry("SM", List.of("Scoundrel", "Gunslinger")),
			Map.entry("AGENT", List.of("Operative", "Sniper", "Scoundrel", "Gunslinger")),
			Map.entry("TROOPER", List.of("Mercenary", "Powertech", "Commando", "Vanguard")));

	private static final Map<String, String> HE1_BUFF_GROUPS = Map.ofEntries(
			Map.entry("Unnatural Might", "SW"),
			Map.entry("Force Might", "JK"),
			Map.entry("Mark of Power", "SI"),
			Map.entry("Force Valor", "JC"),
			Map.entry("Hunter's Boon", "BH"),
			Map.entry("Fortification", "TR"),
			Map.entry("Coordination", "IA"),
			Map.entry("Lucky Shots", "SM"));

	private static final Map<String, String> HE1_GROUP_FALLBACK = Map.ofEntries(
			Map.entry("SW", "Sith Warrior"),
			Map.entry("JK", "Jedi Knight"),
			Map.entry("SI", "Sith Inquisitor"),
			Map.entry("JC", "Jedi Consular"),
			Map.entry("BH", "Bounty Hunter"),
			Map.entry("TR", "Trooper"),
			Map.entry("IA", "Imperial Agent"),
			Map.entry("SM", "Smuggler"));

	private static final Map<String, List<String>> HE1_STYLE_SIGNATURES = Map.ofEntries(
			Map.entry("Marauder", List.of("Berserk", "Predation", "Bloodthirst", "Force Camouflage", "Shii-Cho Form", "Annihilate", "Furious Strike", "Raging Burst")),
			Map.entry("Juggernaut", List.of("Enrage", "Endure Pain", "Intercede", "Saber Reflect", "Threatening Scream", "Soresu Form", "Shien Form", "Crushing Blow", "Backhand")),
			Map.entry("Sentinel", List.of("Zen", "Transcendence", "Inspiration", "Guarded by the Force", "Valorous Call", "Rebuke", "Force Melt", "Merciless Slash")),
			Map.entry("Guardian", List.of("Combat Focus", "Enure", "Challenging Call", "Guardian Leap", "Focused Defense", "Warding Call", "Guardian Slash", "Warding Strike")),
			Map.entry("Assassin", List.of("Lightning Charge", "Dark Charge", "Surging Charge", "Force Shroud", "Maul", "Assassinate")),
			Map.entry("Sorcerer", List.of("Polarity Shift", "Static Barrier", "Force Storm", "Innervate", "Dark Infusion", "Revivification", "Force Leech", "Demolish", "Volt Rush", "Unlimited Power", "Unnatural Preservation")),
			Map.entry("Shadow", List.of("Shadow Strike", "Force Breach", "Clairvoyant Strike", "Spinning Strike")),
			Map.entry("Sage", List.of("Force Armor", "Telekinetic Wave", "Disturbance", "Mind Crush", "Weaken Mind", "Benevolence", "Forcequake", "Deliverance", "Healing Trance", "Salvation", "Force Empowerment", "Telekinetic Blitz", "Force Mend")),
			Map.entry("Operative", List.of("Tactical Advantage", "Backstab", "Shiv", "Corrosive Dart", "Corrosive Grenade", "Cull", "Surgical Probe", "Kolto Injection", "Toxic Blast")),
			Map.entry("Sniper", List.of("Ambush", "Series of Shots", "Followthrough", "Target Acquired", "Entrench", "Covered Escape", "Hololocate", "Laze Target", "Penetrating Blasts", "Weakening Blast")),
			Map.entry("Scoundrel", List.of("Upper Hand", "Back Blast", "Blaster Whip", "Sucker Punch", "Emergency Medpac", "Underworld Medicine", "Kolto Cloud", "Sanguinary Shot", "Dirty Blast")),
			Map.entry("Gunslinger", List.of("Charged Burst", "Speed Shot", "XS Freighter Flyby", "Illegal Mods", "Hunker Down", "Quickdraw")),
			Map.entry("Mercenary", List.of("Power Shot", "Unload", "Tracer Missile", "Missile Blast", "Heatseeker Missile", "Rapid Scan", "Healing Scan")),
			Map.entry("Powertech", List.of("Rocket Punch", "Flame Burst", "Firestorm", "Jet Charge", "Heat Blast", "Oil Slick", "Shoulder Cannon", "Explosive Fuel")),
			Map.entry("Commando", List.of("Grav Round", "Full Auto", "Demolition Round", "Mortar Volley", "Medical Probe", "Advanced Medical Probe")),
			Map.entry("Vanguard", List.of("Stockstrike", "Ion Pulse", "Pulse Cannon", "Storm", "Riot Gas")));

	private static final Set<String> HE1_TRACKED_ABILITIES = new HashSet<>();
	static {
		HE1_TRACKED_ABILITIES.addAll(HE1_RECHARGE_GROUPS.keySet());
		HE1_TRACKED_ABILITIES.addAll(HE1_BUFF_GROUPS.keySet());
		for (final List<String> list : HE1_STYLE_SIGNATURES.values()) {
			HE1_TRACKED_ABILITIES.addAll(list);
		}
	}

	private static final String DEATH = "Death {836045448945493}";
	private static final String REVIVED = "Revived {836045448945494}";
	private static final String ABILITY_ACTIVATE = "AbilityActivate {836045448945479}";
	private static final String REMOVE_EFFECT = "RemoveEffect {836045448945478}";
	private static final String TARGET_SET = "TargetSet {836045448953668}";

	public static final class Kill {
		public final String character;
		public final long areaId;
		public final int bossIndex;
		public final String bossName;
		public final String tier;
		public final int size;
		public final long timestampUtcMs;

		public Kill(final String character, final long areaId, final int bossIndex, final String bossName, final String tier, final int size, final long timestampUtcMs) {
			this.character = character;
			this.areaId = areaId;
			this.bossIndex = bossIndex;
			this.bossName = bossName;
			this.tier = tier;
			this.size = size;
			this.timestampUtcMs = timestampUtcMs;
		}
	}

	public static final class ParseResult {
		public final Map<String, Long> lastSeen;
		public final List<Kill> kills;
		public final Map<String, List<String>> combatStyles;
		public final Map<String, String> characterGuids;
		public final String serverId;

		ParseResult(final Map<String, Long> lastSeen, final List<Kill> kills, final Map<String, List<String>> combatStyles,
				final Map<String, String> characterGuids, final String serverId) {
			this.lastSeen = lastSeen;
			this.kills = kills;
			this.combatStyles = combatStyles;
			this.characterGuids = characterGuids;
			this.serverId = serverId;
		}
	}

	private static final class KillRef {
		final Boss boss;
		final int groupIndex;

		KillRef(final Boss boss, final int groupIndex) {
			this.boss = boss;
			this.groupIndex = groupIndex;
		}
	}

	private static final class TriggerRef {
		final Boss boss;
		final Trigger trigger;

		TriggerRef(final Boss boss, final Trigger trigger) {
			this.boss = boss;
			this.trigger = trigger;
		}
	}

	private static final class AreaRuntime {
		final Operation operation;
		final List<TriggerRef> targetSetRefs = new ArrayList<>();
		final List<TriggerRef> abilityRefs = new ArrayList<>();
		final List<TriggerRef> removeEffectRefs = new ArrayList<>();
		final List<TriggerRef> npcAppearsRefs = new ArrayList<>();
		final List<TriggerRef> hpBelowRefs = new ArrayList<>();
		final List<String> abilityTokens = new ArrayList<>();
		final List<String> npcTokens = new ArrayList<>();
		final List<String> hpTokens = new ArrayList<>();

		AreaRuntime(final Operation operation) {
			this.operation = operation;
			for (final Boss b : operation.bosses) {
				for (final Trigger t : b.triggers) {
					final TriggerRef ref = new TriggerRef(b, t);
					switch (t.type) {
						case TARGET_SET:
							targetSetRefs.add(ref);
							break;
						case ABILITY_CAST:
						case ABILITY:
							abilityRefs.add(ref);
							for (final Long id : t.ids) {
								abilityTokens.add("{" + id + "}");
							}
							break;
						case EFFECT_REMOVED:
							removeEffectRefs.add(ref);
							break;
						case NPC_APPEARS:
							npcAppearsRefs.add(ref);
							for (final Long id : t.ids) {
								npcTokens.add("{" + id + "}");
								npcTokens.add("{" + id + ":");
							}
							break;
						case BOSS_HP_BELOW:
							hpBelowRefs.add(ref);
							for (final Long id : t.ids) {
								hpTokens.add("{" + id + "}");
								hpTokens.add("{" + id + ":");
							}
							break;
						default:
							break;
					}
				}
			}
		}

		boolean hasTargetSet() { return !targetSetRefs.isEmpty(); }
		boolean hasAbility() { return !abilityRefs.isEmpty(); }
		boolean hasRemoveEffect() { return !removeEffectRefs.isEmpty(); }
		boolean hasNpcAppears() { return !npcAppearsRefs.isEmpty(); }
		boolean hasHpBelow() { return !hpBelowRefs.isEmpty(); }
		boolean containsToken(final List<String> tokens, final String line) {
			for (final String tok : tokens) {
				if (line.contains(tok)) return true;
			}
			return false;
		}
	}

	private final LockoutCatalog catalog;
	private String activeCharacter;
	private final Map<Long, KillRef> killIndex = new HashMap<>();
	private final Map<Long, List<TriggerRef>> deathTriggerIndex = new HashMap<>();
	private final Map<Long, AreaRuntime> areaRuntime = new HashMap<>();

	public LockoutLogParser(final LockoutCatalog catalog) {
		this.catalog = catalog;
		for (final Operation op : catalog.getOperations()) {
			for (final Boss b : op.bosses) {
				for (int gi = 0; gi < b.killGroups.size(); gi++) {
					for (final Long id : b.killGroups.get(gi).ids) {
						killIndex.putIfAbsent(id, new KillRef(b, gi));
					}
				}
				for (final Trigger t : b.triggers) {
					if (t.type == Trigger.Type.ENTITY_DEATH) {
						final TriggerRef ref = new TriggerRef(b, t);
						for (final Long id : t.ids) {
							deathTriggerIndex.computeIfAbsent(id, k -> new ArrayList<>()).add(ref);
						}
					}
				}
			}
		}
	}

	private AreaRuntime getRuntime(final Operation op) {
		return areaRuntime.computeIfAbsent(op.areaId, id -> new AreaRuntime(op));
	}

	public ParseResult parse(final File file) {
		LocalDate fileDate = null;
		final Matcher fm = FILE_DATE.matcher(file.getName());
		if (fm.matches()) {
			try {
				fileDate = LocalDate.of(Integer.parseInt(fm.group(1)), Integer.parseInt(fm.group(2)), Integer.parseInt(fm.group(3)));
			} catch (Exception ignored) {
			}
		}
		if (fileDate == null) {
			fileDate = Instant.ofEpochMilli(file.lastModified()).atZone(ZoneId.systemDefault()).toLocalDate();
		}
		final ZoneId zone = ZoneId.systemDefault();
		int dayOffset = 0;
		long prevClock = -1;
		String character = null;
		String serverId = "";
		this.activeCharacter = null;
		final Map<String, Long> lastSeen = new LinkedHashMap<>();
		final List<Kill> kills = new ArrayList<>();
		final Map<String, Set<String>> styleSets = new LinkedHashMap<>();
		final Map<String, Set<String>> he1Abilities = new LinkedHashMap<>();
		final Map<String, String> characterGuids = new LinkedHashMap<>();

		boolean inCombat = false;
		long currentAreaId = 0;
		String currentTier = null;
		int currentSize = 8;
		AreaRuntime currentRuntime = null;

		final Map<String, Set<Long>> deadKillTargets = new HashMap<>();
		final Set<String> killedThisPull = new HashSet<>();

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), LOG_CHARSET), 1 << 20)) {
			String line;
			int lineNo = 0;
			while ((line = reader.readLine()) != null) {
				lineNo++;
				if (lineNo == 1) {
					final Matcher pm = PLAYER_NAME.matcher(line);
					if (pm.find()) {
						character = pm.group(1);
						this.activeCharacter = character;
						final Matcher gm = PLAYER_GUID.matcher(line);
						if (gm.find()) {
							characterGuids.put(character, gm.group(1));
						}
					}
					final Matcher sm = SERVER_ID.matcher(line);
					if (sm.find()) {
						serverId = sm.group(1).toLowerCase();
					}
				}
				// timestamp (only parsed for lines that can matter)
				final boolean isArea = line.contains("AreaEntered");
				if (isArea && serverId.isEmpty()) {
					final Matcher sm = SERVER_ID.matcher(line);
					if (sm.find()) {
						serverId = sm.group(1).toLowerCase();
					}
				}
				if ("he1".equals(serverId) && character != null && line.contains("] [=] [")
						&& isSelfPlayerSource(line, character)) {
					final String rawAbility = getBracket(line, 3);
					if (rawAbility != null) {
						final int brace = rawAbility.indexOf('{');
						final String ability = (brace >= 0 ? rawAbility.substring(0, brace) : rawAbility).trim();
						if (HE1_TRACKED_ABILITIES.contains(ability)) {
							he1Abilities.computeIfAbsent(character, k -> new HashSet<>()).add(ability);
						}
					}
				}
				final boolean isEnterExit = line.contains(ENTER_COMBAT) || line.contains(EXIT_COMBAT);
				final boolean isRevive = line.contains(REVIVED);
				final boolean isDeath = line.contains(DEATH);
				final boolean isTargetSet = currentRuntime != null && currentRuntime.hasTargetSet() && line.contains(TARGET_SET);
				final boolean isRemove = currentRuntime != null && currentRuntime.hasRemoveEffect() && line.contains(REMOVE_EFFECT);
				final boolean isAbilityEvent = line.contains(ABILITY_ACTIVATE) && currentRuntime != null && currentRuntime.hasAbility();
				final boolean isAbilityToken = !isAbilityEvent && currentRuntime != null && currentRuntime.hasAbility()
						&& line.indexOf('{') >= 0 && currentRuntime.containsToken(currentRuntime.abilityTokens, line);
				final boolean isAbility = isAbilityEvent || isAbilityToken;
				final boolean isNpc = currentRuntime != null && currentRuntime.hasNpcAppears()
						&& currentRuntime.containsToken(currentRuntime.npcTokens, line);
				final boolean isHp = currentRuntime != null && currentRuntime.hasHpBelow()
						&& currentRuntime.containsToken(currentRuntime.hpTokens, line);
				final boolean isDiscipline = line.contains("DisciplineChanged");
				if (!(isArea || isEnterExit || isRevive || isDeath || isTargetSet || isAbility || isRemove || isNpc || isHp || isDiscipline)) {
					continue;
				}

				final Matcher tm = TIME.matcher(line);
				if (!tm.find()) {
					continue;
				}
				final int hh = Integer.parseInt(tm.group(1));
				final int mm = Integer.parseInt(tm.group(2));
				final int ss = Integer.parseInt(tm.group(3));
				final int ms = Integer.parseInt(tm.group(4));
				final long clock = ((hh * 60L + mm) * 60L + ss) * 1000L + ms;
				if (prevClock >= 0 && clock < prevClock - 12L * 3600_000L) {
					dayOffset++;
				}
				prevClock = clock;
				final LocalDateTime ldt = fileDate.plusDays(dayOffset).atTime(LocalTime.of(hh, mm, ss, ms * 1_000_000));
				final long tsUtc = ldt.atZone(zone).toInstant().toEpochMilli();
				if (character != null) {
					lastSeen.merge(character, tsUtc, Math::max);
				}

				if (isArea) {
					final Matcher pm = PLAYER_NAME.matcher(line);
					if (pm.find()) {
						final String newCharacter = pm.group(1);
						if (!newCharacter.isEmpty() && !newCharacter.equals(character)) {
							character = newCharacter;
							this.activeCharacter = newCharacter;
							final Matcher gm = PLAYER_GUID.matcher(line);
							if (gm.find()) {
								characterGuids.put(newCharacter, gm.group(1));
							}
							lastSeen.putIfAbsent(newCharacter, tsUtc);
							inCombat = false;
							deadKillTargets.clear();
							killedThisPull.clear();
						}
					}
					final Matcher am = AREA.matcher(line);
					if (am.find()) {
						final long areaId;
						try {
							areaId = Long.parseLong(am.group(2));
						} catch (Exception e) {
							continue;
						}
						final Operation op = catalog.getOperation(areaId);
						// area change resets the pull trackers
						deadKillTargets.clear();
						killedThisPull.clear();
						if (op != null) {
							currentAreaId = areaId;
							if (am.group(4) != null) {
								currentTier = normalizeTier(am.group(4));
							} else {
								currentTier = null;
							}
							currentSize = am.group(3) != null ? Integer.parseInt(am.group(3)) : 8;
							currentRuntime = getRuntime(op);
						} else {
							currentAreaId = 0;
							currentTier = null;
							currentRuntime = null;
						}
					}
					// first line also can carry character name (already captured)
					continue;
				}

				final boolean sourceIsSelf = character != null && isSourceLogger(line, character);

				if (isDiscipline) {
					if (sourceIsSelf) {
						final String style = parseCombatStyle(line);
						if (style != null && !style.isEmpty()) {
							styleSets.computeIfAbsent(character, key -> new LinkedHashSet<>()).add(style);
						}
					}
					continue;
				}

				if (isEnterExit && sourceIsSelf) {
					if (line.contains(ENTER_COMBAT)) {
						if (!inCombat) {
							inCombat = true;
							// a new pull begins
							deadKillTargets.clear();
							killedThisPull.clear();
						}
					} else if (line.contains(EXIT_COMBAT)) {
						inCombat = false;
					}
					continue;
				}

				if (isRevive && (sourceIsSelf || targetContainsLogger(line, character))) {
					final String bracket = sourceIsSelf ? getBracket(line, 1) : getBracket(line, 2);
					if (bracket != null) {
						final double[] hp = parseHp(bracket);
						// full-health revive is an out-of-combat respawn; partial is a battle rez
						if (hp != null && hp[1] > 0 && hp[0] / hp[1] >= 0.999) {
							inCombat = false;
							// new pull starts after respawn
							deadKillTargets.clear();
							killedThisPull.clear();
						}
					}
					continue;
				}

				if (isDeath) {
					if (targetContainsLogger(line, character) || (sourceIsSelf && "=".equals(getBracket(line, 2)))) {
						// own death: wait for revive before resetting anything
						continue;
					}
					final String targetBracket = getBracket(line, 2);
					if (targetBracket == null) {
						continue;
					}
					final long guid = parseNpcGuid(targetBracket);
					if (guid == 0) {
						continue;
					}
					// entity death triggers (e.g. Handler Murdok, Machine Core, Shelleigh)
					final List<TriggerRef> dts = deathTriggerIndex.get(guid);
					if (dts != null) {
						for (final TriggerRef ref : dts) {
							fireTrigger(ref.boss, tsUtc, currentAreaId, currentTier, currentSize, killedThisPull, kills);
						}
					}
					final KillRef kr = killIndex.get(guid);
					if (kr != null && currentAreaId == kr.boss.operation.areaId) {
						final Set<Long> dead = deadKillTargets.computeIfAbsent(kr.boss.key(), k -> new HashSet<>());
						dead.add(guid);
						checkKillGroups(kr.boss, dead, tsUtc, currentTier, currentSize, killedThisPull, kills);
					}
					continue;
				}

				if (currentRuntime == null || currentAreaId == 0 || currentTier == null) {
					continue;
				}

				if (isTargetSet) {
					final String targetBracket = getBracket(line, 2);
					final long guid = targetBracket != null ? parseNpcGuid(targetBracket) : 0;
					if (guid != 0) {
						for (final TriggerRef ref : currentRuntime.targetSetRefs) {
							if (ref.trigger.ids.contains(guid)) {
								fireTrigger(ref.boss, tsUtc, currentAreaId, currentTier, currentSize, killedThisPull, kills);
							}
						}
					}
					continue;
				}

				if (isRemove) {
					final long guid = parseRemoveEffectGuid(line);
					if (guid != 0) {
						for (final TriggerRef ref : currentRuntime.removeEffectRefs) {
							if (ref.trigger.ids.contains(guid)) {
								fireTrigger(ref.boss, tsUtc, currentAreaId, currentTier, currentSize, killedThisPull, kills);
							}
						}
					}
					continue;
				}

				if (isAbility) {
					final String abilityBracket = getBracket(line, 3);
					final long guid = abilityBracket != null ? parseNpcGuid(abilityBracket) : 0;
					if (guid != 0) {
						for (final TriggerRef ref : currentRuntime.abilityRefs) {
							if (ref.trigger.ids.contains(guid)) {
								fireTrigger(ref.boss, tsUtc, currentAreaId, currentTier, currentSize, killedThisPull, kills);
							}
						}
					}
					continue;
				}

				if (isNpc) {
					for (final TriggerRef ref : currentRuntime.npcAppearsRefs) {
						for (final Long id : ref.trigger.ids) {
							if (containsNpcId(line, id)) {
								fireTrigger(ref.boss, tsUtc, currentAreaId, currentTier, currentSize, killedThisPull, kills);
								break;
							}
						}
					}
					continue;
				}

				if (isHp) {
					final String targetBracket = getBracket(line, 2);
					final long guid = targetBracket != null ? parseNpcGuid(targetBracket) : 0;
					final double[] hp = targetBracket != null ? parseHp(targetBracket) : null;
					if (guid != 0 && hp != null && hp[1] > 0) {
						final double pct = hp[0] * 100.0 / hp[1];
						for (final TriggerRef ref : currentRuntime.hpBelowRefs) {
							if (ref.trigger.ids.contains(guid) && pct <= ref.trigger.hp) {
								fireTrigger(ref.boss, tsUtc, currentAreaId, currentTier, currentSize, killedThisPull, kills);
							}
						}
					}
					continue;
				}
			}
		} catch (Exception e) {
			// unreadable or partially written log: keep whatever was parsed so far
		}
		final Map<String, List<String>> styles = new LinkedHashMap<>();
		for (final Map.Entry<String, Set<String>> entry : styleSets.entrySet()) {
			styles.put(entry.getKey(), new ArrayList<>(entry.getValue()));
		}
		if ("he1".equals(serverId)) {
			for (final Map.Entry<String, Set<String>> entry : he1Abilities.entrySet()) {
				final String inferred = inferHe1Style(entry.getValue());
				if (inferred != null) {
					final List<String> list = styles.computeIfAbsent(entry.getKey(), k -> new ArrayList<>());
					if (!list.contains(inferred)) {
						list.add(inferred);
					}
				}
			}
		}
		return new ParseResult(lastSeen, kills, styles, characterGuids, serverId);
	}

	/** Extracts the Combat Style from a DisciplineChanged line: "Style {id}/Discipline {id}". */
	private static boolean isSelfPlayerSource(final String line, final String character) {
		if (character == null) {
			return false;
		}
		final String source = getBracket(line, 1);
		if (source == null || !source.startsWith("@" + character + "#")) {
			return false;
		}
		final int hash = source.indexOf('#');
		int i = hash + 1;
		while (i < source.length() && Character.isDigit(source.charAt(i))) {
			i++;
		}
		return i < source.length() && source.charAt(i) == '|';
	}

	private static String inferHe1Style(final Set<String> abilities) {
		if (abilities == null || abilities.isEmpty()) {
			return null;
		}
		final Set<String> candidates = new HashSet<>();
		String group = null;
		for (final Map.Entry<String, String> e : HE1_RECHARGE_GROUPS.entrySet()) {
			if (abilities.contains(e.getKey())) {
				group = e.getValue();
				final List<String> groupStyles = HE1_GROUP_STYLES.get(group);
				if (groupStyles != null) {
					candidates.addAll(groupStyles);
				}
			}
		}
		if (candidates.isEmpty()) {
			for (final Map.Entry<String, String> e : HE1_BUFF_GROUPS.entrySet()) {
				if (abilities.contains(e.getKey())) {
					group = e.getValue();
					final List<String> groupStyles = HE1_GROUP_STYLES.get(group);
					if (groupStyles != null) {
						candidates.addAll(groupStyles);
					}
				}
			}
		}
		if (candidates.isEmpty()) {
			return null;
		}
		String best = null;
		int bestScore = 0;
		boolean tied = false;
		for (final String style : candidates) {
			final List<String> signatures = HE1_STYLE_SIGNATURES.get(style);
			if (signatures == null) {
				continue;
			}
			int score = 0;
			for (final String sig : signatures) {
				if (abilities.contains(sig)) {
					score++;
				}
			}
			if (score > bestScore) {
				best = style;
				bestScore = score;
				tied = false;
			} else if (score == bestScore && score > 0) {
				tied = true;
			}
		}
		if (bestScore > 0 && !tied) {
			return best;
		}
		return group != null ? HE1_GROUP_FALLBACK.get(group) : null;
	}

	private static String parseCombatStyle(final String line) {
		final int marker = line.indexOf("DisciplineChanged {");
		if (marker < 0) {
			return null;
		}
		final int colon = line.indexOf(": ", marker);
		if (colon < 0) {
			return null;
		}
		int start = colon + 2;
		while (start < line.length() && line.charAt(start) == ' ') {
			start++;
		}
		final int brace = line.indexOf(" {", start);
		if (brace < 0) {
			return null;
		}
		return line.substring(start, brace).trim();
	}


	private void checkKillGroups(final Boss boss, final Set<Long> dead, final long tsUtc,
			final String tier, final int size, final Set<String> killedThisPull, final List<Kill> kills) {
		if (killedThisPull.contains(boss.key())) {
			return;
		}
		if (boss.killGroups.isEmpty()) {
			return;
		}
		if (boss.killGroups.size() == 1) {
			final KillGroup g = boss.killGroups.get(0);
			if (g.ids.size() > 12) {
				// council-style encounter: many spawned targets in one group
				final int required = size == 16 ? 16 : 8;
				if (dead.size() >= required) {
					recordKill(boss, tsUtc, tier, size, killedThisPull, kills);
				}
				return;
			}
			for (final Long id : dead) {
				if (g.ids.contains(id)) {
					recordKill(boss, tsUtc, tier, size, killedThisPull, kills);
					return;
				}
			}
			return;
		}
		for (final KillGroup g : boss.killGroups) {
			boolean groupDead = false;
			for (final Long id : dead) {
				if (g.ids.contains(id)) {
					groupDead = true;
					break;
				}
			}
			if (!groupDead) {
				return;
			}
		}
		recordKill(boss, tsUtc, tier, size, killedThisPull, kills);
	}

	private void fireTrigger(final Boss boss, final long tsUtc, final long currentAreaId,
			final String tier, final int size, final Set<String> killedThisPull, final List<Kill> kills) {
		if (boss.operation.areaId != currentAreaId) {
			return;
		}
		recordKill(boss, tsUtc, tier, size, killedThisPull, kills);
	}

	private void recordKill(final Boss boss, final long tsUtc, final String tier, final int size,
			final Set<String> killedThisPull, final List<Kill> kills) {
		if (tier == null || !boss.existsAt(tier, size)) {
			return;
		}
		if (!killedThisPull.add(boss.key())) {
			return;
		}
		kills.add(new Kill(activeCharacter != null ? activeCharacter : "", boss.operation.areaId, boss.index, boss.name, tier, size, tsUtc));
	}

	private static boolean containsNpcId(final String line, final long id) {
		final String s = Long.toString(id);
		return line.contains("{" + s + "}") || line.contains("{" + s + ":");
	}

	private static boolean isSourceLogger(final String line, final String character) {
		if (character == null) {
			return false;
		}
		final int idx = line.indexOf("] [@");
		return idx >= 0 && line.startsWith("@", idx + 3) && line.startsWith(character + "#", idx + 4);
	}

	private static boolean targetContainsLogger(final String line, final String character) {
		if (character == null) {
			return false;
		}
		final String target = getBracket(line, 2);
		return target != null && target.startsWith("@" + character + "#");
	}

	private static String getBracket(final String line, final int index) {
		int seen = 0;
		int i = 0;
		final int len = line.length();
		while (i < len) {
			if (line.charAt(i) == '[') {
				final int end = line.indexOf(']', i + 1);
				if (end < 0) {
					return null;
				}
				if (seen == index) {
					return line.substring(i + 1, end);
				}
				seen++;
				i = end + 1;
			} else {
				i++;
			}
		}
		return null;
	}

	private static long parseNpcGuid(final String bracket) {
		final int open = bracket.indexOf('{');
		if (open < 0) {
			return 0;
		}
		int end = open + 1;
		while (end < bracket.length() && Character.isDigit(bracket.charAt(end))) {
			end++;
		}
		if (end == open + 1) {
			return 0;
		}
		try {
			return Long.parseLong(bracket.substring(open + 1, end));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static long parseRemoveEffectGuid(final String line) {
		final int start = line.indexOf(REMOVE_EFFECT);
		if (start < 0) {
			return 0;
		}
		// [RemoveEffect {...}: Effect Name {guid}]
		final int lastOpen = line.lastIndexOf('{', line.indexOf(']', start));
		final int close = lastOpen >= 0 ? line.indexOf('}', lastOpen) : -1;
		if (lastOpen < 0 || close < 0) {
			return 0;
		}
		try {
			return Long.parseLong(line.substring(lastOpen + 1, close));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static double[] parseHp(final String bracket) {
		final int hp = bracket.lastIndexOf('|');
		if (hp < 0) {
			return null;
		}
		final String tail = bracket.substring(hp);
		final int open = tail.indexOf('(');
		final int slash = tail.indexOf('/');
		final int close = tail.indexOf(')');
		if (open < 0 || slash < 0 || close < 0) {
			return null;
		}
		try {
			return new double[]{Double.parseDouble(tail.substring(open + 1, slash)), Double.parseDouble(tail.substring(slash + 1, close))};
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static String normalizeTier(final String raw) {
		final String t = raw.trim().toLowerCase();
		if (t.contains("story")) {
			return "story";
		}
		if (t.contains("veteran") || t.contains("hard")) {
			return "veteran";
		}
		if (t.contains("master") || t.contains("nightmare")) {
			return "master";
		}
		return null;
	}
}
