package com.ixale.starparse.lockout;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Operation / boss / victory-trigger definitions used by the lockout tracker.
 * The data is generated from BARAS encounter definitions (see lockout-catalog.tsv).
 */
public final class LockoutCatalog {

	public static final class Trigger {
		public enum Type { ENTITY_DEATH, ABILITY_CAST, ABILITY, TARGET_SET, NPC_APPEARS, EFFECT_REMOVED, BOSS_HP_BELOW }

		public final Type type;
		public final Set<Long> ids;
		public final double hp;

		Trigger(final Type type, final Set<Long> ids, final double hp) {
			this.type = type;
			this.ids = ids;
			this.hp = hp;
		}
	}

	public static final class KillGroup {
		public final String name;
		public final Set<Long> ids;

		KillGroup(final String name, final Set<Long> ids) {
			this.name = name;
			this.ids = ids;
		}
	}

	public static final class Boss {
		public final Operation operation;
		public final int index;
		public final String name;
		public final boolean isFinal;
		public final Set<String> tiers;
		public final List<KillGroup> killGroups = new ArrayList<>();
		public final List<Trigger> triggers = new ArrayList<>();

		Boss(final Operation operation, final int index, final String name, final boolean isFinal, final Set<String> tiers) {
			this.operation = operation;
			this.index = index;
			this.name = name;
			this.isFinal = isFinal;
			this.tiers = tiers;
		}

		public boolean existsAt(final String tier, final int size) {
			if (tier == null) {
				return false;
			}
			final String t = tier.toLowerCase();
			for (final String token : tiers) {
				final String k = token.toLowerCase();
				if (k.equals(t)) {
					return true;
				}
				final int us = k.indexOf('_');
				if (us > 0 && k.substring(0, us).equals(t) && k.substring(us + 1).equals(String.valueOf(size))) {
					return true;
				}
			}
			return false;
		}

		public String key() {
			return operation.areaId + ":" + index;
		}

		@Override
		public String toString() {
			return operation.name + " - " + name;
		}
	}

	public static final class Operation {
		public final long areaId;
		public final String name;
		public final List<Boss> bosses = new ArrayList<>();

		Operation(final long areaId, final String name) {
			this.areaId = areaId;
			this.name = name;
		}

		public List<Boss> bossesAt(final String tier, final int size) {
			if (tier == null) {
				return Collections.emptyList();
			}
			final List<Boss> out = new ArrayList<>();
			for (final Boss b : bosses) {
				if (b.existsAt(tier, size)) {
					out.add(b);
				}
			}
			return out;
		}

		public List<String> tiers() {
			final List<String> out = new ArrayList<>();
			for (final String t : new String[]{"story", "veteran", "master"}) {
				for (final Boss b : bosses) {
					if (b.existsAt(t, 8)) {
						out.add(t);
						break;
					}
				}
			}
			return out;
		}
	}

	private static LockoutCatalog instance;

	private final List<Operation> operations = new ArrayList<>();
	private final Map<Long, Operation> byAreaId = new LinkedHashMap<>();

	private LockoutCatalog() {
	}

	public static synchronized LockoutCatalog get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public List<Operation> getOperations() {
		return operations;
	}

	public Operation getOperation(final long areaId) {
		return byAreaId.get(areaId);
	}

	private static LockoutCatalog load() {
		final LockoutCatalog catalog = new LockoutCatalog();
		final InputStream in = LockoutCatalog.class.getResourceAsStream("/lockout-catalog.tsv");
		if (in == null) {
			throw new IllegalStateException("Missing lockout-catalog.tsv resource");
		}
		try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
			final Map<String, Boss> bossesByKey = new HashMap<>();
			String line;
			while ((line = r.readLine()) != null) {
				if (line.isEmpty() || line.startsWith("#")) {
					continue;
				}
				final String[] p = line.split("\t", -1);
				switch (p[0]) {
					case "O": {
						final Operation op = new Operation(Long.parseLong(p[1]), p[2]);
						catalog.operations.add(op);
						catalog.byAreaId.put(op.areaId, op);
						break;
					}
					case "B": {
						final Operation op = catalog.byAreaId.get(Long.parseLong(p[1]));
						if (op == null) {
							break;
						}
						final int idx = Integer.parseInt(p[2]);
						final Set<String> tiers = new HashSet<>();
						if (p.length > 5 && !p[5].isEmpty()) {
							tiers.addAll(Arrays.asList(p[5].split(",")));
						}
						final Boss b = new Boss(op, idx, p[3], "1".equals(p[4]), tiers);
						op.bosses.add(b);
						bossesByKey.put(b.key(), b);
						break;
					}
					case "K": {
						final Boss b = bossesByKey.get(p[1] + ":" + p[2]);
						if (b != null) {
							b.killGroups.add(new KillGroup(p[3], parseIds(p[4])));
						}
						break;
					}
					case "T": {
						final Boss b = bossesByKey.get(p[1] + ":" + p[2]);
						if (b == null) {
							break;
						}
						final Map<String, String> params = new HashMap<>();
						for (final String kv : p[4].split("\\|")) {
							final int eq = kv.indexOf('=');
							if (eq > 0) {
								params.put(kv.substring(0, eq), kv.substring(eq + 1));
							}
						}
						final Trigger.Type type = mapTriggerType(p[3]);
						if (type == null) {
							break;
						}
						final double hp = params.containsKey("hp") ? Double.parseDouble(params.get("hp")) : 0;
						b.triggers.add(new Trigger(type, parseIds(params.get("ids")), hp));
						break;
					}
					default:
						break;
				}
			}
			for (final Operation op : catalog.operations) {
				op.bosses.sort(Comparator.comparingInt(b -> b.index));
			}
		} catch (Exception e) {
			throw new IllegalStateException("Unable to load lockout catalog", e);
		}
		return catalog;
	}

	private static Trigger.Type mapTriggerType(final String s) {
		switch (s) {
			case "entity_death":
				return Trigger.Type.ENTITY_DEATH;
			case "ability_cast":
				return Trigger.Type.ABILITY_CAST;
			case "ability":
				return Trigger.Type.ABILITY;
			case "target_set":
				return Trigger.Type.TARGET_SET;
			case "npc_appears":
				return Trigger.Type.NPC_APPEARS;
			case "effect_removed":
				return Trigger.Type.EFFECT_REMOVED;
			case "boss_hp_below":
				return Trigger.Type.BOSS_HP_BELOW;
			default:
				return null;
		}
	}

	private static Set<Long> parseIds(final String s) {
		final Set<Long> out = new HashSet<>();
		if (s == null || s.isEmpty()) {
			return out;
		}
		for (final String token : s.split(",")) {
			if (!token.isEmpty()) {
				out.add(Long.parseLong(token.trim()));
			}
		}
		return out;
	}
}
