package com.ixale.starparse.gui.main;

import com.ixale.starparse.gui.Config;
import com.ixale.starparse.lockout.LockoutCatalog;
import com.ixale.starparse.lockout.LockoutCatalog.Operation;
import com.ixale.starparse.lockout.LockoutService;
import com.ixale.starparse.lockout.LockoutService.CharacterRow;
import com.ixale.starparse.lockout.LockoutService.Lockout;
import com.ixale.starparse.lockout.LockoutService.Snapshot;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.net.URL;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.TimeZone;

/**
 * Lockouts tab: character roster x operation matrix, one segmented bar per
 * boss in each cell, filled up to the furthest boss killed in the current
 * lockout window. Lockouts are derived from the combat logs in the configured
 * log directory, using BARAS encounter definitions and reset rules.
 */
public class LockoutPresenter implements Initializable {

	private static final Logger logger = LoggerFactory.getLogger(LockoutPresenter.class);

	private static final List<String> TIERS = Arrays.asList("story", "veteran", "master");
	private static final String SORT_ASC_ARROW = "\u25B2";
	private static final String SORT_DESC_ARROW = "\u25BC";
	private static final double CHAR_WIDTH = 200;
	private static final double OP_WIDTH = 140;
	private static final Map<String, String> STYLE_MIRRORS = Map.ofEntries(
			Map.entry("assassin", "Shadow"),
			Map.entry("shadow", "Assassin"),
			Map.entry("sorcerer", "Sage"),
			Map.entry("sage", "Sorcerer"),
			Map.entry("juggernaut", "Guardian"),
			Map.entry("guardian", "Juggernaut"),
			Map.entry("marauder", "Sentinel"),
			Map.entry("sentinel", "Marauder"),
			Map.entry("powertech", "Vanguard"),
			Map.entry("vanguard", "Powertech"),
			Map.entry("mercenary", "Commando"),
			Map.entry("commando", "Mercenary"),
			Map.entry("operative", "Scoundrel"),
			Map.entry("scoundrel", "Operative"),
			Map.entry("sniper", "Gunslinger"),
			Map.entry("gunslinger", "Sniper"));
	private static final DateTimeFormatter LAST_SEEN_FMT = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH);
	private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
	private static final DateTimeFormatter RESET_LOCAL_FMT = DateTimeFormatter.ofPattern("EEE h:mm a z", Locale.ENGLISH);
	private static final DateTimeFormatter RESET_UTC_TOOLTIP_FMT = DateTimeFormatter.ofPattern("EEE MMM d, HH:mm", Locale.ENGLISH);
	private static final DateTimeFormatter RESET_LOCAL_TOOLTIP_FMT = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a z", Locale.ENGLISH);

	@FXML
	private VBox root;
	@FXML
	private ToggleButton storyToggle, veteranToggle, masterToggle;
	@FXML
	private CheckBox showAllCheck;
	@FXML
	private MenuButton serverFilterButton;
	@FXML
	private TextField searchField;
	@FXML
	private Button cleanupButton;
	@FXML
	private Button refreshButton;
	@FXML
	private Label resetLabel, statusLabel;
	@FXML
	private StackPane headerPane;
	@FXML
	private GridPane headerGrid;
	@FXML
	private ScrollPane matrixScroll;
	@FXML
	private GridPane matrixGrid;
	private final Rectangle headerClip = new Rectangle();
	private final List<Region> fixedCharCells = new ArrayList<>();
	private Region fixedCharHeader;

	private final LockoutService service = new LockoutService();
	private Config config;
	private Snapshot snapshot;
	private boolean scannedOnce = false;
	private boolean cleaning = false;
	private boolean scanning = false;
	private Timeline clock;
	private Long sortOperationAreaId = null;
	private boolean sortByLastSeen = false;
	private boolean sortAscending = true;
	private String selectedServerId = null;
	private final List<ServerOption> serverOptions = new ArrayList<>();

	private static final class ServerOption {
		final String id;
		final String name;

		ServerOption(final String id, final String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Override
	public void initialize(final URL url, final ResourceBundle resourceBundle) {
		storyToggle.setOnAction(e -> handleTierToggle(storyToggle));
		veteranToggle.setOnAction(e -> handleTierToggle(veteranToggle));
		masterToggle.setOnAction(e -> handleTierToggle(masterToggle));
		showAllCheck.setOnAction(e -> rebuildMatrix());
		serverFilterButton.setDisable(true);
		searchField.textProperty().addListener((obs, o, n) -> rebuildMatrix());
		refreshButton.setOnAction(e -> refresh());
		if (cleanupButton != null) {
			cleanupButton.setOnAction(e -> cleanupLogs());
			Tooltip.install(cleanupButton, new Tooltip("Remove combat logs that contain no EnterCombat event"));
		}

		updateResetClock();
		clock = new Timeline(new KeyFrame(Duration.seconds(30), e -> updateResetClock()));
		clock.setCycleCount(Timeline.INDEFINITE);
		clock.play();
		if (headerPane != null) {
			headerPane.setClip(headerClip);
			headerClip.widthProperty().bind(headerPane.widthProperty());
			headerClip.heightProperty().bind(headerPane.heightProperty());
		}
		if (matrixScroll != null) {
			matrixScroll.viewportBoundsProperty().addListener((obs, oldBounds, newBounds) -> {
				updateMatrixWidth();
				syncHeaderScroll();
			});
			matrixScroll.hvalueProperty().addListener((obs, oldValue, newValue) -> syncHeaderScroll());
		}

		showPlaceholder("Select the Lockouts tab to scan your combat logs.");
	}

	public Node getView() {
		return root;
	}

	public void setConfig(final Config config) {
		this.config = config;
	}

	/** Called when the Lockouts tab becomes visible. Starts the first scan lazily. */
	public void onShown() {
		updateResetClock();
		if (!scannedOnce && !scanning) {
			refresh();
		}
	}

	private void handleTierToggle(final ToggleButton clicked) {
		if (!clicked.isSelected()) {
			final boolean othersStillSelected = (clicked != storyToggle && storyToggle.isSelected())
					|| (clicked != veteranToggle && veteranToggle.isSelected())
					|| (clicked != masterToggle && masterToggle.isSelected());
			if (othersStillSelected) {
				// All modes were on; the click turned one off. Isolate the clicked mode instead.
				selectOnly(clicked);
			} else {
				// The isolated mode was clicked again; restore all modes.
				storyToggle.setSelected(true);
				veteranToggle.setSelected(true);
				masterToggle.setSelected(true);
			}
		} else {
			// Selecting a different mode while another is isolated filters to the clicked mode.
			selectOnly(clicked);
		}
		rebuildMatrix();
	}

	private void selectOnly(final ToggleButton only) {
		storyToggle.setSelected(only == storyToggle);
		veteranToggle.setSelected(only == veteranToggle);
		masterToggle.setSelected(only == masterToggle);
	}

	private List<String> selectedTiers() {
		final List<String> out = new ArrayList<>();
		if (storyToggle.isSelected()) {
			out.add("story");
		}
		if (veteranToggle.isSelected()) {
			out.add("veteran");
		}
		if (masterToggle.isSelected()) {
			out.add("master");
		}
		return out;
	}

	private void refreshServerMenu() {
		serverOptions.clear();
		if (snapshot != null) {
			final Map<String, String> byId = new LinkedHashMap<>();
			for (final CharacterRow row : snapshot.rows) {
				if (row.serverId != null && !row.serverId.isEmpty()) {
					final String name = row.serverName == null || row.serverName.isEmpty() ? row.serverId : row.serverName;
					byId.putIfAbsent(row.serverId, name);
				}
			}
			for (final Map.Entry<String, String> e : byId.entrySet()) {
				serverOptions.add(new ServerOption(e.getKey(), e.getValue()));
			}
			serverOptions.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
		}
		if (selectedServerId != null) {
			boolean stillPresent = false;
			for (final ServerOption opt : serverOptions) {
				if (opt.id.equals(selectedServerId)) {
					stillPresent = true;
					break;
				}
			}
			if (!stillPresent) {
				selectedServerId = null;
			}
		}
		serverFilterButton.getItems().clear();
		for (final ServerOption opt : serverOptions) {
			final CheckMenuItem item = new CheckMenuItem(opt.name);
			item.setSelected(selectedServerId == null || selectedServerId.equals(opt.id));
			item.setOnAction(e -> handleServerFilterItem(item, opt.id));
			serverFilterButton.getItems().add(item);
		}
		serverFilterButton.setDisable(serverOptions.isEmpty());
		updateServerFilterButtonText();
	}

	private void handleServerFilterItem(final CheckMenuItem item, final String serverId) {
		if (item.isSelected()) {
			selectedServerId = serverId;
		} else if (selectedServerId == null) {
			// All servers were selected; clicking one filters to that server instead.
			selectedServerId = serverId;
		} else if (selectedServerId.equals(serverId)) {
			// Clicked the isolated server again; show all servers.
			selectedServerId = null;
		} else {
			selectedServerId = serverId;
		}
		for (int i = 0; i < serverOptions.size() && i < serverFilterButton.getItems().size(); i++) {
			if (serverFilterButton.getItems().get(i) instanceof CheckMenuItem) {
				((CheckMenuItem) serverFilterButton.getItems().get(i))
						.setSelected(selectedServerId == null || selectedServerId.equals(serverOptions.get(i).id));
			}
		}
		updateServerFilterButtonText();
		rebuildMatrix();
	}

	private void updateServerFilterButtonText() {
		if (selectedServerId == null) {
			serverFilterButton.setText("All Servers");
			return;
		}
		for (final ServerOption opt : serverOptions) {
			if (opt.id.equals(selectedServerId)) {
				serverFilterButton.setText(opt.name);
				return;
			}
		}
		serverFilterButton.setText("All Servers");
	}

	private void refresh() {
		if (scanning || cleaning) {
			return;
		}
		if (config == null) {
			statusLabel.setText("Configuration not loaded");
			return;
		}
		final String dir = config.getLogDirectory();
		final File logDir = dir != null ? new File(dir) : null;
		scanning = true;
		refreshButton.setDisable(true);
		if (cleanupButton != null) {
			cleanupButton.setDisable(true);
		}
		statusLabel.setText("Scanning combat logs...");
		showPlaceholder("Scanning combat logs...");

		final Thread t = new Thread(() -> {
			try {
				final long now = System.currentTimeMillis();
				final Snapshot result = service.scan(logDir, (scanned, total, fileName) -> Platform.runLater(() -> {
					if (scanning) {
						statusLabel.setText("Scanning combat logs " + scanned + "/" + total + "...");
					}
				}), now);
				Platform.runLater(() -> {
					snapshot = result;
					scannedOnce = true;
					scanning = false;
					refreshButton.setDisable(false);
					if (cleanupButton != null) {
						cleanupButton.setDisable(false);
					}
					refreshServerMenu();
					final ZonedDateTime at = Instant.ofEpochMilli(result.scannedAtUtcMs).atZone(configuredZone());
					statusLabel.setText(result.logFiles + " logs");
					Tooltip.install(statusLabel, new Tooltip("Scanned " + result.logFiles + " combat logs from " + result.logDirectory + " at " + CLOCK_FMT.format(at)));
					updateResetClock();
					rebuildMatrix();
				});
			} catch (Exception ex) {
				logger.warn("Lockout scan failed: " + ex.getMessage(), ex);
				Platform.runLater(() -> {
					scanning = false;
					refreshButton.setDisable(false);
					if (cleanupButton != null) {
						cleanupButton.setDisable(false);
					}
					statusLabel.setText("Scan failed: " + ex.getMessage());
					showPlaceholder("Unable to scan combat logs.");
				});
			}
		}, "LockoutScanner");
		t.setDaemon(true);
		t.start();
	}

	private void cleanupLogs() {
		if (scanning || cleaning) {
			return;
		}
		if (config == null) {
			statusLabel.setText("Configuration not loaded");
			return;
		}
		final String dir = config.getLogDirectory();
		final File logDir = dir != null ? new File(dir) : null;
		if (logDir == null || !logDir.isDirectory()) {
			statusLabel.setText("Log directory not found");
			return;
		}
		cleaning = true;
		if (cleanupButton != null) {
			cleanupButton.setDisable(true);
		}
		refreshButton.setDisable(true);
		statusLabel.setText("Checking combat logs...");
		final Thread t = new Thread(() -> {
			try {
				final List<File> candidates = LockoutService.findLogsWithoutEnterCombat(logDir, (scanned, total, fileName) ->
						Platform.runLater(() -> {
							if (cleaning) {
								statusLabel.setText("Checking combat logs " + scanned + "/" + total + "...");
							}
						}));
				long bytes = 0;
				for (final File f : candidates) {
					bytes += Math.max(0L, f.length());
				}
				final long totalBytes = bytes;
				Platform.runLater(() -> confirmCleanup(candidates, totalBytes));
			} catch (Exception ex) {
				logger.warn("Lockout cleanup check failed: " + ex.getMessage(), ex);
				Platform.runLater(() -> {
					finishCleanupUi();
					statusLabel.setText("Cleanup check failed: " + ex.getMessage());
				});
			}
		}, "LockoutCleanupCheck");
		t.setDaemon(true);
		t.start();
	}

	private void confirmCleanup(final List<File> candidates, final long totalBytes) {
		if (candidates.isEmpty()) {
			finishCleanupUi();
			statusLabel.setText("No combat logs to clean up");
			return;
		}
		final Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
		alert.setTitle("Cleanup combat logs");
		alert.setHeaderText("Delete " + candidates.size() + " combat log" + (candidates.size() == 1 ? "" : "s") + " with no EnterCombat?");
		alert.setContentText("This permanently removes " + formatBytes(totalBytes) + " from:\n" + config.getLogDirectory() + "\n\nThis cannot be undone.");
		alert.getButtonTypes().setAll(ButtonType.CANCEL, ButtonType.OK);
		if (alert.getDialogPane().lookupButton(ButtonType.OK) instanceof Button) {
			((Button) alert.getDialogPane().lookupButton(ButtonType.OK)).setText("Cleanup");
		}
		final Optional<ButtonType> result = alert.showAndWait();
		if (result.isPresent() && result.get() == ButtonType.OK) {
			deleteCleanupCandidates(candidates);
		} else {
			finishCleanupUi();
			statusLabel.setText(snapshot != null ? snapshot.logFiles + " logs" : "Cleanup cancelled");
		}
	}

	private void deleteCleanupCandidates(final List<File> candidates) {
		statusLabel.setText("Removing " + candidates.size() + " combat logs...");
		final Thread t = new Thread(() -> {
			int deleted = 0;
			int failed = 0;
			for (final File f : candidates) {
				if (f.delete()) {
					deleted++;
				} else {
					failed++;
				}
			}
			final int deletedCount = deleted;
			final int failedCount = failed;
			Platform.runLater(() -> {
				cleaning = false;
				if (cleanupButton != null) {
					cleanupButton.setDisable(false);
				}
				if (failedCount > 0) {
					statusLabel.setText("Removed " + deletedCount + " logs; " + failedCount + " could not be deleted");
				}
				refresh();
			});
		}, "LockoutCleanupDelete");
		t.setDaemon(true);
		t.start();
	}

	private void finishCleanupUi() {
		cleaning = false;
		if (cleanupButton != null) {
			cleanupButton.setDisable(false);
		}
		refreshButton.setDisable(false);
	}

	private static String formatBytes(final long bytes) {
		if (bytes >= 1024L * 1024L) {
			return String.format(Locale.ENGLISH, "%.1f MB", bytes / (1024.0 * 1024.0));
		}
		if (bytes >= 1024L) {
			return String.format(Locale.ENGLISH, "%.1f KB", bytes / 1024.0);
		}
		return bytes + " B";
	}

	private ZoneId configuredZone() {
		if (config != null) {
			final String id = config.getTimezone();
			if (id != null && !id.isEmpty()) {
				try {
					return ZoneId.of(id);
				} catch (Exception ignored) {
					try {
						return TimeZone.getTimeZone(id).toZoneId();
					} catch (Exception ignoredAgain) {
					}
				}
			}
		}
		return ZoneId.systemDefault();
	}

	private void updateResetClock() {
		final long now = System.currentTimeMillis();
		final long weekly = LockoutService.nextReset(now, true, LockoutService.RESET_HOUR_UTC);
		final long daily = LockoutService.nextReset(now, false, LockoutService.RESET_HOUR_UTC);
		final ZoneId zone = configuredZone();
		final ZonedDateTime weeklyLocal = Instant.ofEpochMilli(weekly).atZone(zone);
		final ZonedDateTime dailyLocal = Instant.ofEpochMilli(daily).atZone(zone);
		resetLabel.setText("Weekly reset (VM/NiM): " + RESET_LOCAL_FMT.format(weeklyLocal)
				+ " [" + zone.getId() + "] - in " + LockoutService.formatRemaining(weekly, now)
				+ "\nDaily reset (Story): " + RESET_LOCAL_FMT.format(dailyLocal)
				+ " [" + zone.getId() + "] - in " + LockoutService.formatRemaining(daily, now));
		Tooltip.install(resetLabel, new Tooltip("Reset times are shown in " + zone.getId()
				+ ", the timezone selected in Settings -> Timezone."));
	}

	private void showPlaceholder(final String message) {
		matrixGrid.getChildren().clear();
		matrixGrid.getColumnConstraints().clear();
		matrixGrid.getRowConstraints().clear();
		if (headerGrid != null) {
			headerGrid.getChildren().clear();
			headerGrid.getColumnConstraints().clear();
			headerGrid.getRowConstraints().clear();
		}
		final Label label = new Label(message);
		label.getStyleClass().add("lockout-empty");
		matrixGrid.add(label, 0, 0);
	}

	private static List<Operation> operations() {
		return LockoutCatalog.get().getOperations();
	}

	private void rebuildMatrix() {
		if (snapshot == null) {
			return;
		}
		final List<String> tiers = selectedTiers();
		final List<Operation> ops = new ArrayList<>(snapshot.operations);
		ops.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
		final String query = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ENGLISH);
		final boolean showAll = showAllCheck.isSelected();

		final List<CharacterRow> rows = new ArrayList<>();
		for (final CharacterRow row : snapshot.rows) {
			if (selectedServerId != null && !selectedServerId.equals(row.serverId)) {
				continue;
			}
			final boolean hasSelectedLockout = row.lockouts.stream().anyMatch(l -> tiers.contains(l.tier));
			if (!showAll && !hasSelectedLockout) {
				continue;
			}
			if (!query.isEmpty() && !matchesQuery(row, ops, tiers, query)) {
				continue;
			}
			rows.add(row);
		}

		Operation sortOperation = null;
		if (sortOperationAreaId != null) {
			for (final Operation op : ops) {
				if (sortOperationAreaId.equals(op.areaId)) {
					sortOperation = op;
					break;
				}
			}
		}
		final Operation activeSortOperation = sortOperation;
		rows.sort((a, b) -> compareRows(a, b, activeSortOperation, tiers));

		fixedCharCells.clear();
		fixedCharHeader = null;
		matrixGrid.getChildren().clear();
		matrixGrid.getColumnConstraints().clear();
		matrixGrid.getRowConstraints().clear();
		headerGrid.getChildren().clear();
		headerGrid.getColumnConstraints().clear();
		headerGrid.getRowConstraints().clear();

		final double charWidth = CHAR_WIDTH;
		final double opWidth = OP_WIDTH;
		for (final GridPane grid : new GridPane[]{headerGrid, matrixGrid}) {
			grid.getColumnConstraints().add(fixedColumn(charWidth));
			for (int i = 0; i < ops.size(); i++) {
				grid.getColumnConstraints().add(fixedColumn(opWidth));
			}
			final ColumnConstraints fillerColumn = new ColumnConstraints();
			fillerColumn.setMinWidth(0);
			fillerColumn.setHgrow(Priority.ALWAYS);
			grid.getColumnConstraints().add(fillerColumn);
		}

		// header row
		final boolean charSortActive = sortOperationAreaId == null;
		final Label charHeader = new Label("CHARACTER"
				+ (charSortActive ? " " + (sortByLastSeen ? "LAST SEEN " : "") + sortArrow() : ""));
		charHeader.getStyleClass().addAll("lockout-header-cell", "lockout-header-clickable");
		charHeader.setMinWidth(charWidth);
		charHeader.setPrefWidth(charWidth);
		charHeader.setMaxWidth(charWidth);
		charHeader.setCursor(Cursor.HAND);
		charHeader.setAlignment(Pos.TOP_LEFT);
		charHeader.setMaxHeight(Double.MAX_VALUE);
		charHeader.setOnMouseClicked(e -> handleCharacterSort(e.isShiftDown()));
		Tooltip.install(charHeader, new Tooltip("Click to sort by character name (A-Z / Z-A)\nShift+click to sort by last seen date (newest / oldest)"));
		headerGrid.add(charHeader, 0, 0);
		final Label headerFiller = new Label();
		headerFiller.getStyleClass().add("lockout-header-cell");
		headerFiller.setMinWidth(0);
		headerFiller.setMaxWidth(Double.MAX_VALUE);
		headerFiller.setMaxHeight(Double.MAX_VALUE);
		GridPane.setHgrow(headerFiller, Priority.ALWAYS);
		GridPane.setFillWidth(headerFiller, true);
		GridPane.setFillHeight(headerFiller, true);
		headerGrid.add(headerFiller, ops.size() + 1, 0);

		final int[] lockedCounts = new int[ops.size()];
		for (int oi = 0; oi < ops.size(); oi++) {
			final Operation op = ops.get(oi);
			for (final CharacterRow row : rows) {
				for (final String tier : tiers) {
					if (row.lockout(op.areaId, tier) != null) {
						lockedCounts[oi]++;
						break;
					}
				}
			}
		}

		for (int oi = 0; oi < ops.size(); oi++) {
			final Operation op = ops.get(oi);
			final boolean opSortActive = sortOperationAreaId != null && sortOperationAreaId.equals(op.areaId);
			final VBox cell = new VBox(1);
			cell.getStyleClass().addAll("lockout-header-cell", "lockout-header-clickable");
			cell.setMinWidth(opWidth);
			cell.setPrefWidth(opWidth);
			cell.setMaxWidth(opWidth);
			cell.setMaxHeight(Double.MAX_VALUE);
			cell.setAlignment(Pos.TOP_LEFT);
			cell.setCursor(Cursor.HAND);
			cell.setOnMouseClicked(e -> handleOperationSort(op));
			final HBox top = new HBox(4);
			top.setAlignment(Pos.TOP_LEFT);
			final Label name = new Label(op.name + (opSortActive ? " " + sortArrow() : ""));
			name.getStyleClass().add("lockout-header-name");
			name.setWrapText(true);
			final double nameWidth = opWidth - 24 - (lockedCounts[oi] > 0 ? 22 : 0);
			name.setMinWidth(0);
			name.setPrefWidth(nameWidth);
			name.setMaxWidth(nameWidth);
			top.getChildren().add(name);
			if (lockedCounts[oi] > 0) {
				final Label count = new Label(String.valueOf(lockedCounts[oi]));
				count.getStyleClass().add("lockout-header-count");
				count.setMinWidth(Region.USE_PREF_SIZE);
				top.getChildren().add(count);
			}
			final Label sub = new Label(op.bossesAt("story", 8).isEmpty() ? "" : operationModeSummary(op));
			sub.getStyleClass().add("lockout-header-sub");
			cell.getChildren().addAll(top, sub);
			final Tooltip tip = new Tooltip(operationTooltip(op) + "\nClick to sort by full/empty lockouts");
			Tooltip.install(cell, tip);
			headerGrid.add(cell, oi + 1, 0);
		}
		fixedCharHeader = charHeader;
		charHeader.toFront();

		if (rows.isEmpty()) {
			final Label empty = new Label(ops.isEmpty()
					? "No operation definitions loaded."
					: (snapshot.rows.isEmpty()
							? "No character combat logs found in " + snapshot.logDirectory
							: "No active lockouts" + (query.isEmpty() ? " for the selected modes." : " match your search.")));
			empty.getStyleClass().add("lockout-empty");
			empty.setPadding(new Insets(28, 16, 28, 16));
			matrixGrid.add(empty, 0, 0, ops.size() + 1, 1);
			updateMatrixWidth();
			return;
		}

		for (int ri = 0; ri < rows.size(); ri++) {
			final CharacterRow row = rows.get(ri);
			final int gridRow = ri;

			final VBox charCell = new VBox(1);
			charCell.getStyleClass().add("lockout-char-cell");
			charCell.setMinWidth(charWidth);
			charCell.setPrefWidth(charWidth);
			charCell.setMaxWidth(charWidth);
			charCell.setMaxHeight(Double.MAX_VALUE);
			final Label name = new Label(row.name);
			name.getStyleClass().add("lockout-char-name");
			charCell.getChildren().add(name);
			final List<String> subParts = new ArrayList<>();
			if (row.combatStyles != null && !row.combatStyles.isEmpty()) {
				final List<String> shownStyles = row.combatStyles.size() > 2 ? row.combatStyles.subList(0, 2) : row.combatStyles;
				subParts.add(String.join(" / ", shownStyles));
			}
			if (row.serverName != null && !row.serverName.isEmpty()) {
				subParts.add(row.serverName);
			}
			if (!subParts.isEmpty()) {
				final Label info = new Label(String.join(" \u00B7 ", subParts));
				info.getStyleClass().add("lockout-char-style");
				final StringBuilder tip = new StringBuilder();
				if (row.serverName != null && !row.serverName.isEmpty()) {
					tip.append("Server: ").append(row.serverName);
					if (row.serverId != null && !row.serverId.isEmpty()) {
						tip.append(" (").append(row.serverId).append(")");
					}
				}
				if (row.combatStyles != null && !row.combatStyles.isEmpty()) {
					if (tip.length() > 0) {
						tip.append("\n");
					}
					if (row.combatStyles.size() == 1) {
						tip.append("Combat style seen: ").append(row.combatStyles.get(0)).append(" (second combat style not seen yet)");
					} else {
						tip.append("Combat styles seen: ").append(String.join(", ", row.combatStyles));
					}
				}
				Tooltip.install(info, new Tooltip(tip.toString()));
				charCell.getChildren().add(info);
			}
			final Label seen = new Label(row.lastSeenUtcMs > 0
					? "Last seen " + LAST_SEEN_FMT.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(row.lastSeenUtcMs), configuredZone()))
					: "Never logged");
			seen.getStyleClass().add("lockout-last-seen");
			charCell.getChildren().add(seen);
			final int totalLockouts = (int) row.lockouts.stream().filter(l -> tiers.contains(l.tier)).count();
			if (totalLockouts > 0) {
				final String serverSuffix = row.serverName != null && !row.serverName.isEmpty() ? " (" + row.serverName + ")" : "";
				Tooltip.install(charCell, new Tooltip(row.name + serverSuffix + " - " + totalLockouts + " active lockout" + (totalLockouts == 1 ? "" : "s")));
			}
			matrixGrid.add(charCell, 0, gridRow);
			fixedCharCells.add(charCell);

			for (int oi = 0; oi < ops.size(); oi++) {
				final Operation op = ops.get(oi);
				final VBox cell = new VBox(3);
				cell.getStyleClass().add("lockout-cell");
				cell.setMinWidth(opWidth);
				cell.setPrefWidth(opWidth);
				cell.setMaxWidth(opWidth);
				cell.setMaxHeight(Double.MAX_VALUE);
				cell.setAlignment(Pos.CENTER_LEFT);
				boolean any = false;
				for (final String tier : tiers) {
					final Lockout lock = row.lockout(op.areaId, tier);
					if (lock != null && !lock.lockedBosses.isEmpty()) {
						cell.getChildren().add(createLockBar(lock));
						any = true;
					}
				}
				if (!any) {
					final Label dot = new Label("|");
					dot.getStyleClass().add("lockout-cell-empty");
					cell.getChildren().add(dot);
				}
				matrixGrid.add(cell, oi + 1, gridRow);
			}
		}
		for (final Region cell : fixedCharCells) {
			cell.toFront();
		}
		updateMatrixWidth();
	}

	private void updateMatrixWidth() {
		if (matrixGrid == null || matrixScroll == null || snapshot == null) {
			return;
		}
		final double contentWidth = CHAR_WIDTH + snapshot.operations.size() * OP_WIDTH;
		final double viewportWidth = matrixScroll.getViewportBounds() != null ? matrixScroll.getViewportBounds().getWidth() : 0;
		final double width = Math.max(contentWidth, viewportWidth);
		for (final GridPane grid : new GridPane[]{headerGrid, matrixGrid}) {
			if (grid != null && (Math.abs(grid.getPrefWidth() - width) > 0.5 || Math.abs(grid.getMinWidth() - width) > 0.5)) {
				grid.setMinWidth(width);
				grid.setPrefWidth(width);
				if (grid == headerGrid) {
					grid.setMaxWidth(width);
				}
			}
		}
		syncHeaderScroll();
	}

	private void syncHeaderScroll() {
		if (headerGrid == null || matrixGrid == null || matrixScroll == null) {
			return;
		}
		final double contentWidth = Math.max(matrixGrid.getPrefWidth(), matrixGrid.getMinWidth());
		final double viewportWidth = matrixScroll.getViewportBounds() != null ? matrixScroll.getViewportBounds().getWidth() : 0;
		final double scrollable = Math.max(0, contentWidth - viewportWidth);
		final double offset = matrixScroll.getHvalue() * scrollable;
		headerGrid.setTranslateX(-offset);
		if (fixedCharHeader != null) {
			fixedCharHeader.setTranslateX(offset);
		}
		for (final Region cell : fixedCharCells) {
			cell.setTranslateX(offset);
		}
	}

	private void handleCharacterSort(final boolean shiftDown) {
		if (shiftDown) {
			if (sortOperationAreaId == null && sortByLastSeen) {
				sortAscending = !sortAscending;
			} else {
				sortOperationAreaId = null;
				sortByLastSeen = true;
				sortAscending = false; // Most recently seen first.
			}
		} else if (sortOperationAreaId == null && !sortByLastSeen) {
			sortAscending = !sortAscending;
		} else {
			sortOperationAreaId = null;
			sortByLastSeen = false;
			sortAscending = true;
		}
		rebuildMatrix();
	}

	private void handleOperationSort(final Operation op) {
		if (sortOperationAreaId != null && sortOperationAreaId.equals(op.areaId)) {
			sortAscending = !sortAscending;
		} else {
			sortOperationAreaId = op.areaId;
			sortByLastSeen = false;
			sortAscending = false;
		}
		rebuildMatrix();
	}

	private String sortArrow() {
		return sortAscending ? SORT_ASC_ARROW : SORT_DESC_ARROW;
	}

	private int compareRows(final CharacterRow a, final CharacterRow b, final Operation sortOperation, final List<String> tiers) {
		int cmp;
		if (sortOperation == null) {
			if (sortByLastSeen) {
				final boolean aNeverSeen = a.lastSeenUtcMs <= 0;
				final boolean bNeverSeen = b.lastSeenUtcMs <= 0;
				if (aNeverSeen != bNeverSeen) {
					// Keep "Never logged" rows at the bottom in both directions.
					return aNeverSeen ? 1 : -1;
				}
				if (!aNeverSeen) {
					cmp = Long.compare(a.lastSeenUtcMs, b.lastSeenUtcMs);
					if (!sortAscending) {
						cmp = -cmp;
					}
					if (cmp != 0) {
						return cmp;
					}
				}
				cmp = a.name.compareToIgnoreCase(b.name);
				if (cmp == 0) {
					cmp = a.serverName.compareToIgnoreCase(b.serverName);
				}
				return cmp;
			}
			cmp = a.name.compareToIgnoreCase(b.name);
			if (cmp == 0) {
				cmp = a.serverName.compareToIgnoreCase(b.serverName);
			}
			if (!sortAscending) {
				cmp = -cmp;
			}
			return cmp;
		}
		cmp = Double.compare(operationProgress(a, sortOperation, tiers), operationProgress(b, sortOperation, tiers));
		if (!sortAscending) {
			cmp = -cmp;
		}
		if (cmp == 0) {
			cmp = a.name.compareToIgnoreCase(b.name);
			if (cmp == 0) {
				cmp = a.serverName.compareToIgnoreCase(b.serverName);
			}
		}
		return cmp;
	}

	private double operationProgress(final CharacterRow row, final Operation op, final List<String> tiers) {
		double best = 0;
		for (final String tier : tiers) {
			final Lockout lock = row.lockout(op.areaId, tier);
			if (lock == null) {
				continue;
			}
			final int total = Math.max(lock.totalBosses, lock.lockedBosses.size());
			if (total <= 0) {
				continue;
			}
			final double progress = lock.isFull() ? 1.0 : (double) lock.lockedBosses.size() / total;
			if (progress > best) {
				best = progress;
			}
		}
		return best;
	}

	private static ColumnConstraints fixedColumn(final double width) {
		final ColumnConstraints cc = new ColumnConstraints(width);
		cc.setMinWidth(width);
		cc.setPrefWidth(width);
		cc.setMaxWidth(width);
		cc.setHgrow(Priority.NEVER);
		return cc;
	}

	private static String baseStyleName(final String style) {
		if (style == null) {
			return "";
		}
		final String trimmed = style.trim();
		final String lower = trimmed.toLowerCase(Locale.ENGLISH);
		if (lower.startsWith("expert ")) {
			return trimmed.substring(7);
		}
		if (lower.startsWith("classic ")) {
			return trimmed.substring(8);
		}
		return trimmed;
	}

	private boolean matchesQuery(final CharacterRow row, final List<Operation> ops, final List<String> tiers, final String query) {
		if (row.name.toLowerCase(Locale.ENGLISH).contains(query)
				|| (row.serverName != null && row.serverName.toLowerCase(Locale.ENGLISH).contains(query))
				|| (row.serverId != null && row.serverId.toLowerCase(Locale.ENGLISH).contains(query))) {
			return true;
		}
		if (row.combatStyles != null) {
			final boolean allowMirrors = row.serverId == null || !"he1".equalsIgnoreCase(row.serverId);
			for (final String style : row.combatStyles) {
				if (style == null) {
					continue;
				}
				if (style.toLowerCase(Locale.ENGLISH).contains(query)) {
					return true;
				}
				if (allowMirrors) {
					final String mirror = STYLE_MIRRORS.get(baseStyleName(style).toLowerCase(Locale.ENGLISH));
					if (mirror != null && mirror.toLowerCase(Locale.ENGLISH).contains(query)) {
						return true;
					}
				}
			}
		}
		for (final Lockout l : row.lockouts) {
			if (!tiers.contains(l.tier)) {
				continue;
			}
			if (l.operation.name.toLowerCase(Locale.ENGLISH).contains(query)
					|| LockoutService.tierLabel(l.tier).toLowerCase(Locale.ENGLISH).contains(query)
					|| l.tier.contains(query)) {
				return true;
			}
		}
		return false;
	}

	private HBox createLockBar(final Lockout lock) {
		final HBox bar = new HBox(3);
		bar.setAlignment(Pos.CENTER_LEFT);
		bar.getStyleClass().add("lockout-bar");

		final Label tag = new Label(LockoutService.tierLabel(lock.tier));
		tag.getStyleClass().addAll("lockout-tier-tag", "tier-" + lock.tier);
		tag.setMinWidth(24);
		bar.getChildren().add(tag);

		final HBox segments = new HBox(2);
		segments.setAlignment(Pos.CENTER_LEFT);
		final int total = Math.max(lock.totalBosses, lock.lockedBosses.size());
		for (int i = 0; i < total; i++) {
			final Region seg = new Region();
			seg.getStyleClass().add("lockout-seg");
			if (i < lock.lockedBosses.size()) {
				seg.getStyleClass().add("on");
				seg.getStyleClass().add("tier-" + lock.tier);
			}
			segments.getChildren().add(seg);
		}
		bar.getChildren().add(segments);

		final String tierName = "story".equals(lock.tier) ? "Story" : ("veteran".equals(lock.tier) ? "Veteran" : "Master");
		final ZonedDateTime expiryUtc = ZonedDateTime.ofInstant(Instant.ofEpochMilli(lock.expiresUtcMs), ZoneOffset.UTC);
		final ZonedDateTime expiryLocal = ZonedDateTime.ofInstant(Instant.ofEpochMilli(lock.expiresUtcMs), configuredZone());
		final String tip = lock.operation.name + " | " + tierName + "\n"
				+ lock.lockedBosses.size() + "/" + lock.totalBosses + " locked: " + String.join(", ", lock.lockedBosses) + "\n"
				+ "Resets in " + LockoutService.formatRemaining(lock.expiresUtcMs, System.currentTimeMillis())
				+ " (" + RESET_UTC_TOOLTIP_FMT.format(expiryUtc) + " UTC = " + RESET_LOCAL_TOOLTIP_FMT.format(expiryLocal) + ")";
		Tooltip.install(bar, new Tooltip(tip));
		return bar;
	}

	private static String operationModeSummary(final Operation op) {
		final List<String> parts = new ArrayList<>();
		for (final String t : TIERS) {
			final List<?> bosses = op.bossesAt(t, 8);
			if (!bosses.isEmpty()) {
				parts.add(LockoutService.tierLabel(t));
			}
		}
		return String.join(" / ", parts);
	}

	private static String operationTooltip(final Operation op) {
		final StringBuilder sb = new StringBuilder(op.name);
		for (final String t : TIERS) {
			final List<?> bosses = op.bossesAt(t, 8);
			if (!bosses.isEmpty()) {
				sb.append("\n").append(LockoutService.tierLabel(t)).append(": ").append(bosses.size()).append(" bosses");
			}
		}
		return sb.toString();
	}
}
