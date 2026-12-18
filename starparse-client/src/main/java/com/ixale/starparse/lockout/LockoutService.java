package com.ixale.starparse.lockout;

import com.ixale.starparse.lockout.LockoutCatalog.Boss;
import com.ixale.starparse.lockout.LockoutCatalog.Operation;
import com.ixale.starparse.lockout.LockoutLogParser.Kill;
import com.ixale.starparse.lockout.LockoutLogParser.ParseResult;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Scans the SWTOR combat log directory for operation kills, caches the parsed
 * per-file summary and computes current lockouts using the same reset rules
 * as BARAS: weekly (Tuesday at the reset hour, UTC) for Veteran/Master and
 * daily at the reset hour for Story.
 */
public final class LockoutService {

	/** SWTOR weekly/daily reset hour, UTC (12:00 UTC). */
	public static final int RESET_HOUR_UTC = 12;
	public static final DayOfWeek WEEKLY_RESET_DAY = DayOfWeek.TUESDAY;

	private static final String CACHE_HEADER = "STARPARSE_LOCKOUTS_CACHE";
	private static final int CACHE_VERSION = 11;
	private static final String PTS_SERVER_ID = "he605";
	private static final long PTS_RETENTION_MS = 7L * 24 * 60 * 60 * 1000;

	public interface ProgressListener {
		void onProgress(int scanned, int total, String fileName);
	}

	public static final class Lockout {
		public final Operation operation;
		public final String tier;
		public final List<String> lockedBosses;
		public final int totalBosses;
		public final long expiresUtcMs;
		public final boolean manual;

		Lockout(final Operation operation, final String tier, final List<String> lockedBosses, final int totalBosses, final long expiresUtcMs, final boolean manual) {
			this.operation = operation;
			this.tier = tier;
			this.lockedBosses = lockedBosses;
			this.totalBosses = totalBosses;
			this.expiresUtcMs = expiresUtcMs;
			this.manual = manual;
		}

		public boolean isFull() {
			return totalBosses > 0 && lockedBosses.size() >= totalBosses;
		}
	}

	public static final class CharacterRow {
		public final String name;
		public final String serverId;
		public final String serverName;
		public final long lastSeenUtcMs;
		public final List<String> combatStyles;
		public final List<Lockout> lockouts;

		CharacterRow(final String name, final String serverId, final String serverName, final long lastSeenUtcMs,
				final List<String> combatStyles, final List<Lockout> lockouts) {
			this.name = name;
			this.serverId = serverId;
			this.serverName = serverName;
			this.lastSeenUtcMs = lastSeenUtcMs;
			this.combatStyles = combatStyles;
			this.lockouts = lockouts;
		}

		public Lockout lockout(final long areaId, final String tier) {
			for (final Lockout l : lockouts) {
				if (l.operation.areaId == areaId && l.tier.equals(tier)) {
					return l;
				}
			}
			return null;
		}
	}

	public static final class Snapshot {
		public final List<CharacterRow> rows;
		public final List<Operation> operations;
		public final long scannedAtUtcMs;
		public final int logFiles;
		public final String logDirectory;

		Snapshot(final List<CharacterRow> rows, final List<Operation> operations, final long scannedAtUtcMs, final int logFiles, final String logDirectory) {
			this.rows = rows;
			this.operations = operations;
			this.scannedAtUtcMs = scannedAtUtcMs;
			this.logFiles = logFiles;
			this.logDirectory = logDirectory;
		}
	}

	private static final class CacheEntry {
		final String path;
		final long length;
		final long modified;
		final String serverId;
		final Map<String, Long> lastSeen;
		final List<Kill> kills;
		final Map<String, List<String>> combatStyles;
		final Map<String, String> guids;

		CacheEntry(final String path, final long length, final long modified, final String serverId,
				final Map<String, Long> lastSeen, final List<Kill> kills, final Map<String, List<String>> combatStyles,
				final Map<String, String> guids) {
			this.path = path;
			this.length = length;
			this.modified = modified;
			this.serverId = serverId;
			this.lastSeen = lastSeen;
			this.kills = kills;
			this.combatStyles = combatStyles;
			this.guids = guids == null ? Collections.emptyMap() : guids;
		}
	}

	private static final class Group {
		final long areaId;
		final String tier;
		int size = 8;
		long expiresUtcMs;
		final Set<Integer> killedBossIndices = new HashSet<>();

		Group(final long areaId, final String tier) {
			this.areaId = areaId;
			this.tier = tier;
		}
	}

	private final LockoutCatalog catalog = LockoutCatalog.get();
	private final LockoutLogParser parser = new LockoutLogParser(catalog);
	private final File cacheFile;
	private final String catalogFingerprint;
	private final Map<String, CacheEntry> cache = new HashMap<>();
	private boolean cacheLoaded = false;

	public LockoutService() {
		this(new File("starparse-lockouts.cache"));
	}

	public LockoutService(final File cacheFile) {
		this.cacheFile = cacheFile;
		this.catalogFingerprint = computeCatalogFingerprint();
	}

	private String computeCatalogFingerprint() {
		try (InputStream in = LockoutService.class.getResourceAsStream("/lockout-catalog.tsv")) {
			if (in == null) {
				return "missing";
			}
			final MessageDigest md = MessageDigest.getInstance("SHA-256");
			final byte[] buf = new byte[8192];
			int n;
			while ((n = in.read(buf)) > 0) {
				md.update(buf, 0, n);
			}
			final StringBuilder sb = new StringBuilder();
			for (final byte b : md.digest()) {
				sb.append(String.format("%02x", b));
			}
			return sb.toString();
		} catch (Exception e) {
			return "error";
		}
	}

	private static final byte[] ENTER_COMBAT_BYTES = "EnterCombat".getBytes(StandardCharsets.US_ASCII);

	/** Returns combat_*.txt logs that contain no EnterCombat event, sorted by name. */
	public static List<File> findLogsWithoutEnterCombat(final File logDirectory, final ProgressListener progress) {
		final List<File> out = new ArrayList<>();
		if (logDirectory == null || !logDirectory.isDirectory()) {
			return out;
		}
		final File[] list = logDirectory.listFiles();
		if (list == null) {
			return out;
		}
		final List<File> files = new ArrayList<>();
		for (final File f : list) {
			if (f.isFile() && f.getName().startsWith("combat_") && f.getName().endsWith(".txt")) {
				files.add(f);
			}
		}
		files.sort(Comparator.comparing(File::getName));
		int i = 0;
		for (final File f : files) {
			i++;
			if (!containsEnterCombat(f)) {
				out.add(f);
			}
			if (progress != null) {
				progress.onProgress(i, files.size(), f.getName());
			}
		}
		return out;
	}

	private static boolean containsEnterCombat(final File file) {
		final byte[] token = ENTER_COMBAT_BYTES;
		int matched = 0;
		try (InputStream in = new FileInputStream(file)) {
			final byte[] buf = new byte[1 << 20];
			int n;
			while ((n = in.read(buf)) > 0) {
				for (int i = 0; i < n; i++) {
					final byte b = buf[i];
					if (b == token[matched]) {
						matched++;
						if (matched == token.length) {
							return true;
						}
					} else {
						matched = b == token[0] ? 1 : 0;
					}
				}
			}
		} catch (Exception ignored) {
			return true;
		}
		return false;
	}

	public synchronized Snapshot scan(final File logDirectory, final ProgressListener progress, final long nowUtcMs) {
		if (!cacheLoaded) {
			loadCache();
			cacheLoaded = true;
		}
		final List<File> files = new ArrayList<>();
		if (logDirectory != null && logDirectory.isDirectory()) {
			final File[] list = logDirectory.listFiles();
			if (list != null) {
				for (final File f : list) {
					if (f.isFile() && f.getName().startsWith("combat_") && f.getName().endsWith(".txt") && f.length() > 0) {
						files.add(f);
					}
				}
			}
		}
		files.sort(Comparator.comparing(File::getName));

		final Map<String, CacheEntry> next = new LinkedHashMap<>();
		final Set<String> seen = new HashSet<>();
		final long cutoff = nowUtcMs - PTS_RETENTION_MS;
		int scanned = 0;
		for (final File f : files) {
			final String path = f.getAbsolutePath();
			seen.add(path);
			final long len = f.length();
			final long mod = f.lastModified();
			CacheEntry entry = cache.get(path);
			if (entry == null || entry.length != len || entry.modified != mod) {
				final ParseResult res = parser.parse(f);
				if (isPtsServer(res.serverId) && isPtsLogExpired(res, f, cutoff)) {
					// Old Public Test Server logs are not added to the cache.
					entry = null;
				} else if (!res.lastSeen.isEmpty()) {
					final Map<String, Long> charSeen = new HashMap<>(res.lastSeen);
					for (final Kill k : res.kills) {
						if (k.character != null && !k.character.isEmpty()) {
							charSeen.merge(k.character, mod, Math::max);
						}
					}
					entry = new CacheEntry(path, len, mod, res.serverId, charSeen, res.kills, res.combatStyles, res.characterGuids);
					pruneExpiredPts(entry, cutoff);
					if (isEmptyEntry(entry)) {
						entry = null;
					}
				} else {
					entry = null;
				}
			} else if (entry != null) {
				pruneExpiredPts(entry, cutoff);
				if (isEmptyEntry(entry)) {
					entry = null;
				}
			}
			if (entry != null) {
				next.put(path, entry);
			}
			scanned++;
			if (progress != null) {
				progress.onProgress(scanned, files.size(), f.getName());
			}
		}
		cache.clear();
		cache.putAll(next);
		saveCache();

		return buildSnapshot(logDirectory, files.size(), nowUtcMs);
	}

	private static boolean isPtsServer(final String serverId) {
		return PTS_SERVER_ID.equalsIgnoreCase(serverId);
	}

	private static boolean isPtsLogExpired(final ParseResult res, final File file, final long cutoff) {
		long latest = Long.MIN_VALUE;
		for (final Long t : res.lastSeen.values()) {
			if (t != null) {
				latest = Math.max(latest, t);
			}
		}
		for (final Kill k : res.kills) {
			latest = Math.max(latest, k.timestampUtcMs);
		}
		if (latest == Long.MIN_VALUE) {
			latest = file.lastModified();
		}
		return latest < cutoff;
	}

	private static void pruneExpiredPts(final CacheEntry entry, final long cutoff) {
		if (entry == null || !isPtsServer(entry.serverId)) {
			return;
		}
		final Map<String, Long> latest = new HashMap<>(entry.lastSeen);
		final Set<String> names = new HashSet<>();
		names.addAll(entry.lastSeen.keySet());
		names.addAll(entry.combatStyles.keySet());
		for (final Kill k : entry.kills) {
			if (k.character != null) {
				names.add(k.character);
				latest.merge(k.character, k.timestampUtcMs, Math::max);
			}
		}
		for (final String name : names) {
			if (latest.getOrDefault(name, 0L) < cutoff) {
				entry.lastSeen.remove(name);
				entry.combatStyles.remove(name);
				entry.kills.removeIf(k -> name.equals(k.character));
			}
		}
	}

	private static boolean isEmptyEntry(final CacheEntry entry) {
		return entry == null || (entry.lastSeen.isEmpty() && entry.kills.isEmpty() && entry.combatStyles.isEmpty());
	}

	private static String rowKey(final String serverId, final String name) {
		return (serverId == null ? "" : serverId) + "\u0001" + (name == null ? "" : name);
	}

	private static final Map<String, Set<String>> HE1_FALLBACK_STYLES = Map.ofEntries(
			Map.entry("Sith Warrior", Set.of("Marauder", "Juggernaut")),
			Map.entry("Jedi Knight", Set.of("Sentinel", "Guardian")),
			Map.entry("Sith Inquisitor", Set.of("Assassin", "Sorcerer")),
			Map.entry("Jedi Consular", Set.of("Shadow", "Sage")),
			Map.entry("Bounty Hunter", Set.of("Mercenary", "Powertech")),
			Map.entry("Trooper", Set.of("Commando", "Vanguard")),
			Map.entry("Imperial Agent", Set.of("Operative", "Sniper")),
			Map.entry("Smuggler", Set.of("Scoundrel", "Gunslinger")));

	private static boolean isSupersededHe1Fallback(final String style, final List<String> styles) {
		final Set<String> group = HE1_FALLBACK_STYLES.get(style);
		if (group == null) {
			return false;
		}
		for (final String s : styles) {
			if (!s.equals(style) && group.contains(s)) {
				return true;
			}
		}
		return false;
	}

	private static String identityKey(final CacheEntry entry, final String serverId, final String name) {
		final String guid = entry.guids == null || name == null ? null : entry.guids.get(name);
		if (guid != null && !guid.isEmpty()) {
			return rowKey(serverId, "\u0002guid:" + guid);
		}
		return rowKey(serverId, "\u0002name:" + name);
	}

	private Snapshot buildSnapshot(final File logDirectory, final int logFiles, final long nowUtcMs) {
		final Map<String, List<Kill>> killsByCharacter = new HashMap<>();
		final Map<String, Long> lastSeen = new HashMap<>();
		final Map<String, Set<String>> stylesByCharacter = new HashMap<>();
		final Map<String, String> latestName = new HashMap<>();
		final Map<String, Long> latestNameMs = new HashMap<>();
		final Map<String, String> fallbackName = new HashMap<>();
		final Map<String, String> serverByKey = new HashMap<>();
		for (final CacheEntry e : cache.values()) {
			final String serverId = e.serverId == null ? "" : e.serverId;
			for (final Map.Entry<String, Long> le : e.lastSeen.entrySet()) {
				final String key = identityKey(e, serverId, le.getKey());
				fallbackName.putIfAbsent(key, le.getKey());
				serverByKey.put(key, serverId);
				final long ts = le.getValue();
				lastSeen.merge(key, ts, Math::max);
				if (ts >= latestNameMs.getOrDefault(key, Long.MIN_VALUE)) {
					latestNameMs.put(key, ts);
					latestName.put(key, le.getKey());
				}
			}
			for (final Map.Entry<String, List<String>> se : e.combatStyles.entrySet()) {
				final String key = identityKey(e, serverId, se.getKey());
				fallbackName.putIfAbsent(key, se.getKey());
				serverByKey.put(key, serverId);
				final Set<String> set = stylesByCharacter.computeIfAbsent(key, k -> new LinkedHashSet<>());
				if (se.getValue() != null) {
					set.addAll(se.getValue());
				}
			}
			for (final Kill k : e.kills) {
				if (k.character != null && !k.character.isEmpty()) {
					final String key = identityKey(e, serverId, k.character);
					fallbackName.putIfAbsent(key, k.character);
					serverByKey.put(key, serverId);
					killsByCharacter.computeIfAbsent(key, kk -> new ArrayList<>()).add(k);
					lastSeen.merge(key, 0L, Math::max);
				}
			}
		}
		for (final String c : lastSeen.keySet()) {
			killsByCharacter.computeIfAbsent(c, key -> new ArrayList<>());
		}
		final List<CharacterRow> rows = new ArrayList<>();
		for (final Map.Entry<String, List<Kill>> entry : killsByCharacter.entrySet()) {
			final String characterKey = entry.getKey();
			final String character = latestName.getOrDefault(characterKey, fallbackName.getOrDefault(characterKey, characterKey));
			final String serverId = serverByKey.getOrDefault(characterKey, "");
			final Map<String, Group> groups = new LinkedHashMap<>();
			final List<Kill> kills = entry.getValue();
			kills.sort(Comparator.comparingLong(k -> k.timestampUtcMs));
			for (final Kill k : kills) {
				final String tier = k.tier == null ? null : k.tier.toLowerCase();
				if (tier == null || !(tier.equals("story") || tier.equals("veteran") || tier.equals("master"))) {
					continue;
				}
				final boolean weekly = !"story".equals(tier);
				final long expires = nextReset(k.timestampUtcMs, weekly, RESET_HOUR_UTC);
				if (expires <= nowUtcMs) {
					continue;
				}
				final Group g = groups.computeIfAbsent(k.areaId + "|" + tier, key -> new Group(k.areaId, tier));
				g.expiresUtcMs = Math.max(g.expiresUtcMs, expires);
				g.size = k.size > 0 ? k.size : g.size;
				g.killedBossIndices.add(k.bossIndex);
			}
			final List<Lockout> lockouts = new ArrayList<>();
			for (final Group g : groups.values()) {
				final Operation op = catalog.getOperation(g.areaId);
				if (op == null) {
					continue;
				}
				final List<Boss> order = new ArrayList<>(op.bossesAt(g.tier, g.size));
				if (order.isEmpty()) {
					continue;
				}
				int furthest = -1;
				for (final Boss b : order) {
					if (g.killedBossIndices.contains(b.index)) {
						furthest = Math.max(furthest, b.index);
					}
				}
				if (furthest < 0) {
					continue;
				}
				final List<String> locked = new ArrayList<>();
				for (final Boss b : order) {
					if (b.index <= furthest) {
						locked.add(b.name);
					}
				}
				if (!locked.isEmpty()) {
					lockouts.add(new Lockout(op, g.tier, locked, order.size(), g.expiresUtcMs, false));
				}
			}
			lockouts.sort(Comparator.comparingInt(l -> l.operation.areaId == 0 ? 0 : catalog.getOperations().indexOf(l.operation)));
			final List<String> styles = new ArrayList<>(stylesByCharacter.getOrDefault(characterKey, Collections.emptySet()));
			if ("he1".equalsIgnoreCase(serverId)) {
				styles.removeIf(style -> isSupersededHe1Fallback(style, styles));
			}
			rows.add(new CharacterRow(character, serverId, serverDisplayName(serverId), lastSeen.getOrDefault(characterKey, 0L), styles, lockouts));
		}
		rows.sort((a, b) -> {
			int c = a.name.compareToIgnoreCase(b.name);
			if (c != 0) {
				return c;
			}
			return a.serverName.compareToIgnoreCase(b.serverName);
		});
		return new Snapshot(rows, catalog.getOperations(), nowUtcMs, logFiles, logDirectory != null ? logDirectory.getAbsolutePath() : "");
	}

	private static final Map<String, String> SERVER_NAMES = new HashMap<>();
	static {
		SERVER_NAMES.put("he1", "SWTOR Classic");
		SERVER_NAMES.put("he605", "Public Test Server");
		SERVER_NAMES.put("he8000", "Shae Vizla");
		SERVER_NAMES.put("he3000", "Star Forge");
		SERVER_NAMES.put("he3001", "Satele Shan");
		SERVER_NAMES.put("he4000", "Darth Malgus");
		SERVER_NAMES.put("he4001", "Tulak Hord");
		SERVER_NAMES.put("he4002", "The Leviathan");
		SERVER_NAMES.put("he6124", "The Red Eclipse");
		SERVER_NAMES.put("he6127", "T3-M4");
		SERVER_NAMES.put("he6132", "Mantle of the Force");
		SERVER_NAMES.put("he1084", "Jedi Covenant");
		SERVER_NAMES.put("he1086", "Prophecy of the Five");
		SERVER_NAMES.put("he1093", "Shadowlands");
		SERVER_NAMES.put("he1096", "Jung Ma");
		SERVER_NAMES.put("he1098", "Ebon Hawk");
		SERVER_NAMES.put("he2000", "The Bastion");
		SERVER_NAMES.put("he2002", "Harbinger");
		SERVER_NAMES.put("he2006", "Begeren Colony");
	}

	public static String serverDisplayName(final String serverId) {
		if (serverId == null || serverId.isEmpty()) {
			return "";
		}
		return SERVER_NAMES.getOrDefault(serverId.toLowerCase(Locale.ENGLISH), serverId);
	}

	/**
	 * First reset strictly after afterMs. Weekly lockouts reset Tuesday at hour UTC,
	 * Story lockouts reset daily at hour UTC.
	 */
	public static long nextReset(final long afterMs, final boolean weekly, final int hourUtc) {
		final ZonedDateTime after = Instant.ofEpochMilli(afterMs).atZone(ZoneOffset.UTC);
		ZonedDateTime at = after.toLocalDate().atTime(Math.max(0, Math.min(23, hourUtc)), 0).atZone(ZoneOffset.UTC);
		final long period = weekly ? 7 : 1;
		if (weekly) {
			final int ahead = (WEEKLY_RESET_DAY.getValue() - at.getDayOfWeek().getValue() + 7) % 7;
			at = at.plusDays(ahead);
		}
		if (!at.toInstant().isAfter(after.toInstant())) {
			at = at.plusDays(period);
		}
		return at.toInstant().toEpochMilli();
	}

	public static String formatRemaining(final long expiresUtcMs, final long nowUtcMs) {
		long left = expiresUtcMs - nowUtcMs;
		if (left <= 0) {
			return "now";
		}
		final long minute = 60_000L, hour = 60 * minute, day = 24 * hour;
		final long days = left / day;
		final long hours = (left % day) / hour;
		final long minutes = (left % hour) / minute;
		if (days >= 1) {
			return days + "d " + hours + "h";
		}
		if (hours >= 1) {
			return hours + "h " + minutes + "m";
		}
		return minutes + "m";
	}

	public static String tierLabel(final String tier) {
		if ("story".equalsIgnoreCase(tier)) {
			return "SM";
		}
		if ("veteran".equalsIgnoreCase(tier)) {
			return "VM";
		}
		if ("master".equalsIgnoreCase(tier)) {
			return "NiM";
		}
		return tier == null ? "" : tier.toUpperCase();
	}

	// ---- cache persistence ----

	private void loadCache() {
		cache.clear();
		if (cacheFile == null || !cacheFile.isFile()) {
			return;
		}
		try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(cacheFile), StandardCharsets.UTF_8))) {
			final String header = r.readLine();
			final String expectedPrefix = CACHE_HEADER + "\t" + CACHE_VERSION + "\t" + catalogFingerprint;
			if (header == null || !header.equals(expectedPrefix)) {
				return;
			}
			String line;
			while ((line = r.readLine()) != null) {
				final String[] p = line.split("\t", -1);
				if (p.length < 5 || !"F".equals(p[0])) {
					continue;
				}
				try {
					if (p.length < 6) {
						continue;
					}
					final String path = decode(p[1]);
					final long length = Long.parseLong(p[2]);
					final long modified = Long.parseLong(p[3]);
					final String serverId = decode(p[4]);
					final int n = Integer.parseInt(p[5]);
					if (p.length < 6 + n * 5) {
						continue;
					}
					final Map<String, Long> seen = new LinkedHashMap<>();
					final List<Kill> kills = new ArrayList<>();
					final Map<String, List<String>> styles = new LinkedHashMap<>();
					final Map<String, String> guids = new LinkedHashMap<>();
					for (int i = 0; i < n; i++) {
						final int base = 6 + i * 5;
						final String character = decode(p[base]);
						final long lastSeen = Long.parseLong(p[base + 1]);
						seen.put(character, lastSeen);
						final String encodedKills = p[base + 2];
						if (!encodedKills.isEmpty()) {
							for (final String token : encodedKills.split(";")) {
								if (token.isEmpty()) {
									continue;
								}
								final String[] kp = decode(token).split("\t", -1);
								if (kp.length >= 6) {
									kills.add(new Kill(character, Long.parseLong(kp[0]), Integer.parseInt(kp[1]), kp[2], kp[3], Integer.parseInt(kp[4]), Long.parseLong(kp[5])));
								}
							}
						}
						final List<String> characterStyles = new ArrayList<>();
						final String encodedStyles = p[base + 3];
						if (!encodedStyles.isEmpty()) {
							for (final String style : decode(encodedStyles).split("\t", -1)) {
								if (!style.isEmpty()) {
									characterStyles.add(style);
								}
							}
						}
						styles.put(character, characterStyles);
						final String encodedGuid = p[base + 4];
						if (!encodedGuid.isEmpty()) {
							guids.put(character, decode(encodedGuid));
						}
					}
					cache.put(path, new CacheEntry(path, length, modified, serverId, seen, kills, styles, guids));
				} catch (Exception ignored) {
				}
			}
		} catch (Exception ignored) {
			cache.clear();
		}
	}

	private void saveCache() {
		if (cacheFile == null) {
			return;
		}
		final File parent = cacheFile.getAbsoluteFile().getParentFile();
		if (parent != null && !parent.exists()) {
			parent.mkdirs();
		}
		final File tmp = new File(cacheFile.getAbsolutePath() + ".tmp");
		try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
			w.write(CACHE_HEADER + "\t" + CACHE_VERSION + "\t" + catalogFingerprint);
			w.newLine();
			for (final CacheEntry e : cache.values()) {
				final Map<String, List<Kill>> byChar = new LinkedHashMap<>();
				for (final String c : e.lastSeen.keySet()) {
					byChar.put(c, new ArrayList<>());
				}
				for (final Kill k : e.kills) {
					byChar.computeIfAbsent(k.character == null ? "" : k.character, key -> new ArrayList<>()).add(k);
				}
				final StringBuilder line = new StringBuilder();
				line.append("F\t").append(encode(e.path)).append('\t').append(e.length).append('\t').append(e.modified)
						.append('\t').append(encode(e.serverId == null ? "" : e.serverId)).append('\t').append(byChar.size());
				for (final Map.Entry<String, List<Kill>> ce : byChar.entrySet()) {
					final StringBuilder kb = new StringBuilder();
					for (final Kill k : ce.getValue()) {
						if (kb.length() > 0) {
							kb.append(';');
						}
						final String raw = k.areaId + "\t" + k.bossIndex + "\t" + k.bossName + "\t" + k.tier + "\t" + k.size + "\t" + k.timestampUtcMs;
						kb.append(encode(raw));
					}
					final List<String> styleList = e.combatStyles.get(ce.getKey());
					final String styles = styleList == null || styleList.isEmpty() ? "" : encode(String.join("\t", styleList));
					final String guid = e.guids == null ? "" : e.guids.getOrDefault(ce.getKey(), "");
					line.append('\t').append(encode(ce.getKey())).append('\t').append(e.lastSeen.getOrDefault(ce.getKey(), 0L))
							.append('\t').append(kb).append('\t').append(styles)
							.append('\t').append(guid == null || guid.isEmpty() ? "" : encode(guid));
				}
				w.write(line.toString());
				w.newLine();
			}
		} catch (Exception ignored) {
			return;
		}
		try {
			Files.move(tmp.toPath(), cacheFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception ignored) {
		}
	}

	private static String encode(final String s) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
	}

	private static String decode(final String s) {
		return new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8);
	}
}
