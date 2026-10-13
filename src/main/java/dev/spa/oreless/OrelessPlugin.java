package dev.spa.oreless;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 設定した通常環境ワールドから自然生成鉱石を除去するPaperプラグインです。
 */
public final class OrelessPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final int REGION_HEADER_BYTES = 8192;
    private static final int REGION_CHUNK_COUNT = 32;
    private static final int CHUNKS_PER_TICK = 1;
    private static final int MAX_CHUNK_LOAD_ATTEMPTS = 5;
    private static final Pattern REGION_FILE_PATTERN = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");

    private static final Set<Material> ORE_MATERIALS = Set.of(
            Material.COAL_ORE,
            Material.DEEPSLATE_COAL_ORE,
            Material.COPPER_ORE,
            Material.DEEPSLATE_COPPER_ORE,
            Material.IRON_ORE,
            Material.DEEPSLATE_IRON_ORE,
            Material.GOLD_ORE,
            Material.DEEPSLATE_GOLD_ORE,
            Material.REDSTONE_ORE,
            Material.DEEPSLATE_REDSTONE_ORE,
            Material.EMERALD_ORE,
            Material.DEEPSLATE_EMERALD_ORE,
            Material.LAPIS_ORE,
            Material.DEEPSLATE_LAPIS_ORE,
            Material.DIAMOND_ORE,
            Material.DEEPSLATE_DIAMOND_ORE
    );

    private ExistingOreScanJob existingOreScanJob;
    private PluginSettings settings;
    private MigrationStateStore migrationState;
    private final Map<World, BlockPopulator> registeredPopulators = new HashMap<>();

    @Override
    public void onEnable() {
        try {
            saveDefaultConfig();
            settings = PluginSettings.load(getDataFolder().toPath().resolve("config.yml"));
            migrationState = MigrationStateStore.load(
                    getDataFolder().toPath().resolve("migration-state.yml"), settings.legacyBuildCompleted());
            for (World world : Bukkit.getWorlds()) {
                importLegacyState(world);
            }
        } catch (IOException | RuntimeException exception) {
            getLogger().log(java.util.logging.Level.SEVERE,
                    "Oreless configuration/state could not be loaded safely. The plugin is disabled; no scans will run.", exception);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        PluginCommand command = getCommand("oreless");
        if (command == null) {
            getLogger().severe("orelessコマンドを登録できませんでした。plugin.ymlを確認してください。");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        command.setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        for (World world : Bukkit.getWorlds()) {
            registerPopulator(world);
        }
    }

    @Override
    public void onDisable() {
        if (existingOreScanJob != null) {
            ExistingOreScanJob job = existingOreScanJob;
            job.cancel();
            existingOreScanJob = null;
            getLogger().warning(job.world.getName() + ": スキャンを中止しました。途中までの変更は残ります。完了扱いにはしません。");
        }
        // Remove only instances installed by this plugin instance, never other plugins' populators.
        registeredPopulators.forEach((world, populator) -> world.getPopulators().remove(populator));
        registeredPopulators.clear();
    }

    @EventHandler
    public void onWorldInit(WorldInitEvent event) {
        try {
            importLegacyState(event.getWorld());
        } catch (IOException exception) {
            getLogger().log(java.util.logging.Level.SEVERE, "旧buildスキャン状態を安全に移行できませんでした。", exception);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        registerPopulator(event.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        BlockPopulator populator = registeredPopulators.remove(event.getWorld());
        if (populator != null) {
            event.getWorld().getPopulators().remove(populator);
        }
    }

    private void importLegacyState(World world) throws IOException {
        if (world.getEnvironment() == World.Environment.NORMAL) {
            migrationState.importLegacyBuild(world.getUID(), world.getName());
        }
    }

    private void registerPopulator(World world) {
        if (!settings.targetWorlds().contains(world.getName())
                || world.getEnvironment() != World.Environment.NORMAL || registeredPopulators.containsKey(world)) {
            return;
        }
        BlockPopulator populator = new OreRemovalPopulator();
        world.getPopulators().add(populator);
        registeredPopulators.put(world, populator);
        getLogger().info(world.getName() + "ワールドの新規チャンクから自然生成鉱石を除去します。");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("oreless")) {
            return false;
        }
        if (!sender.hasPermission("oreless.scan")) {
            sender.sendMessage("このコマンドを実行する権限がありません。");
            return true;
        }
        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }
        String operation = args[0].toLowerCase(java.util.Locale.ROOT);
        if (operation.equals("cancel") && args.length == 1) {
            cancelExistingOreScan(sender);
            return true;
        }
        if (operation.equals("status") && args.length <= 2) {
            showStatus(sender, args.length == 2 ? args[1] : null);
            return true;
        }
        boolean scan = operation.equals("scan") || operation.equals("rescan");
        if ((!scan && !operation.equals("preview")) || args.length > (scan ? 3 : 2)) {
            sendUsage(sender);
            return true;
        }
        boolean confirmed = isConfirmedScan(args);
        int arguments = args.length - (confirmed ? 1 : 0);
        if (arguments > 2) {
            sendUsage(sender);
            return true;
        }
        World world = resolveTargetWorld(sender, arguments == 2 ? args[1] : null);
        if (world == null) {
            return true;
        }
        if (!scan || !confirmed) {
            previewExistingOreScan(world, sender, operation.equals("rescan") ? "rescan" : "scan");
            return true;
        }
        if (existingOreScanJob != null) {
            sender.sendMessage(existingOreScanJob.world.getName() + "ワールドをスキャン中です。/oreless status または /oreless cancel を使用してください。");
            return true;
        }
        if (operation.equals("scan") && migrationState.completed(world.getUID())) {
            sender.sendMessage(world.getName() + "ワールドは完了済みです。バックアップ後、/oreless rescan "
                    + world.getName() + " confirm で再実行できます。");
            return true;
        }
        beginExistingOreScan(world, sender);
        return true;
    }

    static boolean isConfirmedScan(String[] args) {
        // Always require an explicit world: a world named "confirm" must never turn a preview into a scan.
        return args.length == 3
                && (args[0].equalsIgnoreCase("scan") || args[0].equalsIgnoreCase("rescan"))
                && args[2].equalsIgnoreCase("confirm");
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage("使い方: /oreless preview [world] | scan <world> confirm | rescan <world> confirm | status [world] | cancel");
        sender.sendMessage("スキャン実行には常にワールド名とconfirmが必要です。設定: " + settings.targetWorlds());
    }

    private World resolveTargetWorld(CommandSender sender, String name) {
        try {
            name = settings.resolveTargetName(name);
        } catch (IllegalArgumentException exception) {
            sender.sendMessage(exception.getMessage());
            return null;
        }
        World world = Bukkit.getWorld(name);
        if (world == null || !settings.matchesLoadedWorld(name, world.getName())
                || world.getEnvironment() != World.Environment.NORMAL) {
            sender.sendMessage(name + " は読み込み済みの通常環境ワールドではありません。");
            return null;
        }
        return world;
    }

    private void showStatus(CommandSender sender, String name) {
        if (name != null && !settings.targetWorlds().contains(name)) {
            sender.sendMessage(name + " は target-worlds に設定されていません。");
            return;
        }
        if (settings.targetWorlds().isEmpty()) {
            sender.sendMessage("対象ワールドは設定されていません。");
            return;
        }
        for (String target : settings.targetWorlds()) {
            if (name != null && !target.equals(name)) {
                continue;
            }
            World world = Bukkit.getWorld(target);
            if (world == null || !settings.matchesLoadedWorld(target, world.getName())) {
                sender.sendMessage(target + ": 未読み込み（UUIDを確認できません）");
            } else if (world.getEnvironment() != World.Environment.NORMAL) {
                sender.sendMessage(target + ": 通常環境ではないため対象外");
            } else if (existingOreScanJob != null && existingOreScanJob.world.getUID().equals(world.getUID())) {
                ExistingOreScanJob job = existingOreScanJob;
                sender.sendMessage(target + ": 実行中 " + job.scannedChunks() + "/" + job.totalChunks()
                        + "チャンク、置換 " + job.replacedBlocks() + "ブロック。途中までの変更は残ります。");
            } else {
                sender.sendMessage(target + ": " + (migrationState.completed(world.getUID()) ? "完了済み" : "未完了"));
            }
        }
    }

    private void cancelExistingOreScan(CommandSender sender) {
        if (existingOreScanJob == null) {
            sender.sendMessage("実行中のスキャンはありません。");
            return;
        }
        ExistingOreScanJob job = existingOreScanJob;
        job.cancel();
        existingOreScanJob = null;
        String message = job.world.getName() + ": スキャンを中止しました（" + job.scannedChunks()
                + "/" + job.totalChunks() + "チャンク）。途中までの変更は残ります。完了扱いにはしません。";
        sender.sendMessage(message);
        if (sender != job.sender) {
            job.sendMessage(message);
        }
        getLogger().warning(message);
    }

    private ScanSelection selectExistingChunks(World world) throws IOException {
        List<ChunkCoordinate> indexed = ExistingChunkIndex.read(world);
        List<ChunkCoordinate> generated = indexed.stream()
                .filter(coordinate -> world.isChunkGenerated(coordinate.x(), coordinate.z()))
                .toList();
        if (generated.isEmpty() && !indexed.isEmpty()) {
            throw new IOException("Region files contain chunks, but none can be confirmed generated; retry later");
        }
        return new ScanSelection(indexed.size(), generated);
    }

    private void previewExistingOreScan(World world, CommandSender sender, String operation) {
        try {
            ScanSelection selection = selectExistingChunks(world);
            sender.sendMessage(world.getName() + ": 既存生成チャンク " + selection.chunks().size()
                    + "件（リージョン記録 " + selection.indexedChunks() + "件）。" + ChunkBounds.describe(selection.chunks()));
            sender.sendMessage("プレビューでは鉱石を変更しません。鉱石数は数えていません。実行時は設置済みを含む対象鉱石をすべて置換します。元に戻せません。先にワールドをバックアップしてください。");
            sender.sendMessage("実行するには /oreless " + operation + " " + world.getName() + " confirm");
        } catch (IOException | RuntimeException exception) {
            reportPreparationFailure(sender, world, exception);
        }
    }

    private void beginExistingOreScan(World world, CommandSender sender) {
        ScanSelection selection;
        Path coordinateFile;
        try {
            selection = selectExistingChunks(world);
            coordinateFile = writeExistingChunkSnapshot(world, selection.chunks());
            // Persist incomplete BEFORE any ore edits, including an explicitly requested rescan.
            migrationState.setCompleted(world.getUID(), world.getName(), false);
            ExistingOreScanJob job = new ExistingOreScanJob(world, selection.chunks(), sender);
            existingOreScanJob = job;
            try {
                job.start();
            } catch (RuntimeException exception) {
                existingOreScanJob = null;
                throw exception;
            }
        } catch (IOException | RuntimeException exception) {
            reportPreparationFailure(sender, world, exception);
            return;
        }
        sender.sendMessage(world.getName() + ": 既存生成チャンク " + selection.chunks().size()
                + "件（リージョン記録 " + selection.indexedChunks() + "件）。座標保存: " + coordinateFile.getFileName());
        sender.sendMessage(ChunkBounds.describe(selection.chunks()));
        sender.sendMessage("鉱石スキャンを開始しました。設置済み鉱石も置換します。/oreless status で進捗、/oreless cancel で中止できます（変更は残ります）。");
    }

    private void reportPreparationFailure(CommandSender sender, World world, Exception exception) {
        getLogger().log(java.util.logging.Level.SEVERE, world.getName() + ": スキャンを安全に準備できませんでした。", exception);
        sender.sendMessage(world.getName() + ": チャンク一覧または保存状態を安全に確認できませんでした。鉱石は変更していません。ログを確認してください。");
    }

    private void finishExistingOreScan(ExistingOreScanJob job) {
        if (existingOreScanJob != job) {
            return;
        }
        if (job.scannedChunks() != job.totalChunks()) {
            failExistingOreScan(job, new IllegalStateException("Not all selected chunks were scanned"));
            return;
        }
        try {
            job.world.save();
            migrationState.setCompleted(job.world.getUID(), job.world.getName(), true);
        } catch (IOException | RuntimeException exception) {
            failExistingOreScan(job, exception);
            return;
        }
        existingOreScanJob = null;
        job.sendMessage(job.world.getName() + ": スキャンが完了しました。対象/スキャン済み " + job.scannedChunks()
                + "チャンク、置換 " + job.replacedBlocks() + "ブロック。" + ChunkBounds.describe(job.bounds()));
    }

    private void failExistingOreScan(ExistingOreScanJob job, Exception exception) {
        if (existingOreScanJob != job) {
            return;
        }
        // The durable incomplete state was written before this job started.
        job.cancel();
        existingOreScanJob = null;
        getLogger().log(java.util.logging.Level.SEVERE, job.world.getName() + ": スキャンに失敗しました。完了扱いにはしません。", exception);
        job.sendMessage(job.world.getName() + ": スキャンに失敗しました。途中までの変更は残ります。完了扱いではありません。ログを確認後、再実行してください。");
    }

    private record ScanSelection(int indexedChunks, List<ChunkCoordinate> chunks) {
    }

    private static int replaceOresInChunk(Chunk chunk) {
        int replaced = 0;
        World world = chunk.getWorld();

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) {
                    Material material = chunk.getBlock(x, y, z).getType();
                    Material replacement = replacementFor(material);
                    if (replacement != null) {
                        chunk.getBlock(x, y, z).setType(replacement, false);
                        replaced++;
                    }
                }
            }
        }
        return replaced;
    }

    private static int countOresInChunk(Chunk chunk) {
        int remaining = 0;
        World world = chunk.getWorld();

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) {
                    if (ORE_MATERIALS.contains(chunk.getBlock(x, y, z).getType())) {
                        remaining++;
                    }
                }
            }
        }
        return remaining;
    }

    private static Material replacementFor(Material material) {
        if (!ORE_MATERIALS.contains(material)) {
            return null;
        }
        return material.name().startsWith("DEEPSLATE_") ? Material.DEEPSLATE : Material.STONE;
    }

    private Path writeExistingChunkSnapshot(World world, List<ChunkCoordinate> chunks) throws IOException {
        List<ChunkCoordinate> sorted = new ArrayList<>(chunks);
        sorted.sort(Comparator.comparingInt(ChunkCoordinate::x).thenComparingInt(ChunkCoordinate::z));
        // World names and config values are never used as filesystem path components.
        Path snapshot = getDataFolder().toPath().resolve("existing-chunks-" + world.getUID() + ".txt");
        StringBuilder content = new StringBuilder("# Oreless existing generated chunk snapshot\n# world-uuid=")
                .append(world.getUID()).append("\n# format=chunk_x,chunk_z\n");
        for (ChunkCoordinate coordinate : sorted) {
            content.append(coordinate.x()).append(',').append(coordinate.z()).append('\n');
        }
        AtomicFiles.write(snapshot, content.toString());
        return snapshot;
    }

    private record ChunkCoordinate(int x, int z) {
    }

    private record ChunkBounds(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ) {
        private static ChunkBounds from(List<ChunkCoordinate> chunks) {
            if (chunks.isEmpty()) {
                return null;
            }

            int minChunkX = Integer.MAX_VALUE;
            int maxChunkX = Integer.MIN_VALUE;
            int minChunkZ = Integer.MAX_VALUE;
            int maxChunkZ = Integer.MIN_VALUE;

            for (ChunkCoordinate chunk : chunks) {
                minChunkX = Math.min(minChunkX, chunk.x());
                maxChunkX = Math.max(maxChunkX, chunk.x());
                minChunkZ = Math.min(minChunkZ, chunk.z());
                maxChunkZ = Math.max(maxChunkZ, chunk.z());
            }
            return new ChunkBounds(minChunkX, maxChunkX, minChunkZ, maxChunkZ);
        }

        private int minBlockX() {
            return minChunkX * 16;
        }

        private int maxBlockX() {
            return maxChunkX * 16 + 15;
        }

        private int minBlockZ() {
            return minChunkZ * 16;
        }

        private int maxBlockZ() {
            return maxChunkZ * 16 + 15;
        }

        private static String describe(List<ChunkCoordinate> chunks) {
            return describe(from(chunks));
        }

        private static String describe(ChunkBounds bounds) {
            if (bounds == null) {
                return "生成済みチャンクはありません。";
            }
            return "チャンク範囲 X=" + bounds.minChunkX + ".." + bounds.maxChunkX
                    + ", Z=" + bounds.minChunkZ + ".." + bounds.maxChunkZ
                    + "（ブロック座標 X=" + bounds.minBlockX() + ".." + bounds.maxBlockX()
                    + ", Z=" + bounds.minBlockZ() + ".." + bounds.maxBlockZ() + "）。";
        }
    }

    private static final class ExistingChunkIndex {
        private ExistingChunkIndex() {
        }

        private static List<ChunkCoordinate> read(World world) throws IOException {
            Path regionDirectory = world.getWorldFolder().toPath().resolve("region");
            if (!Files.isDirectory(regionDirectory) || !Files.isReadable(regionDirectory)) {
                throw new IOException("Region directory is unavailable: " + regionDirectory);
            }
            List<ChunkCoordinate> chunks = new ArrayList<>();
            try (Stream<Path> files = Files.list(regionDirectory)) {
                List<Path> regionFiles = files
                        .filter(path -> path.getFileName().toString().endsWith(".mca"))
                        .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                        .toList();
                for (Path regionFile : regionFiles) {
                    Matcher matcher = REGION_FILE_PATTERN.matcher(regionFile.getFileName().toString());
                    if (!matcher.matches() || !Files.isRegularFile(regionFile) || !Files.isReadable(regionFile)) {
                        throw new IOException("Invalid or unreadable region file: " + regionFile);
                    }
                    try {
                        int regionX = Integer.parseInt(matcher.group(1));
                        int regionZ = Integer.parseInt(matcher.group(2));
                        readRegionHeader(regionFile, regionX, regionZ, chunks);
                    } catch (NumberFormatException exception) {
                        throw new IOException("Region coordinates are out of range: " + regionFile, exception);
                    }
                }
            }
            return chunks;
        }

        private static void readRegionHeader(
                Path regionFile,
                int regionX,
                int regionZ,
                List<ChunkCoordinate> chunks
        ) throws IOException {
            long fileBytes = Files.size(regionFile);
            if (fileBytes < REGION_HEADER_BYTES) {
                throw new IOException("Truncated region file: " + regionFile);
            }
            byte[] header;
            try (InputStream input = Files.newInputStream(regionFile)) {
                header = input.readNBytes(REGION_HEADER_BYTES);
            }
            if (header.length != REGION_HEADER_BYTES) {
                throw new IOException("Truncated region header: " + regionFile);
            }
            List<ChunkCoordinate> validated = new ArrayList<>();
            java.util.BitSet occupied = new java.util.BitSet();
            occupied.set(0, 2);
            try (java.nio.channels.FileChannel records = java.nio.channels.FileChannel.open(regionFile)) {
                for (int index = 0; index < REGION_CHUNK_COUNT * REGION_CHUNK_COUNT; index++) {
                    int headerOffset = index * 4;
                    int sectorOffset = ((header[headerOffset] & 0xff) << 16)
                            | ((header[headerOffset + 1] & 0xff) << 8)
                            | (header[headerOffset + 2] & 0xff);
                    int sectorCount = header[headerOffset + 3] & 0xff;
                    if (sectorOffset == 0 && sectorCount == 0) {
                        continue;
                    }
                    if (sectorOffset < 2 || sectorCount == 0) {
                        throw new IOException("Invalid chunk sector location at entry " + index + ": " + regionFile);
                    }
                    long recordStart = (long) sectorOffset * 4096;
                    if (recordStart + 5 > fileBytes) {
                        throw new IOException("Missing chunk record at entry " + index + ": " + regionFile);
                    }
                    java.nio.ByteBuffer prefix = java.nio.ByteBuffer.allocate(5);
                    while (prefix.hasRemaining()) {
                        int read = records.read(prefix, recordStart + prefix.position());
                        if (read < 0) {
                            throw new IOException("Truncated chunk record at entry " + index + ": " + regionFile);
                        }
                    }
                    prefix.flip();
                    int recordLength = prefix.getInt();
                    int compression = prefix.get() & 0xff;
                    boolean external = (compression & 0x80) != 0;
                    int compressionType = compression & 0x7f;
                    if (recordLength < 1 || compressionType < 1 || compressionType > 4
                            || (external && recordLength != 1)
                            || recordStart + 4L + recordLength > fileBytes
                            || (sectorCount != 255 && recordLength + 4L > sectorCount * 4096L)) {
                        throw new IOException("Invalid or truncated chunk payload at entry " + index + ": " + regionFile);
                    }
                    // Active region files need not have padding through the final allocated sector.
                    // Legacy oversized records use 255 as a sentinel; account for their full actual extent.
                    int occupiedSectors = sectorCount == 255
                            ? (int) ((recordLength + 4L + 4095) / 4096)
                            : sectorCount;
                    int nextOccupied = occupied.nextSetBit(sectorOffset);
                    if (nextOccupied >= 0 && nextOccupied < sectorOffset + occupiedSectors) {
                        throw new IOException("Overlapping chunk sectors at entry " + index + ": " + regionFile);
                    }
                    occupied.set(sectorOffset, sectorOffset + occupiedSectors);
                    try {
                        int x = Math.addExact(Math.multiplyExact(regionX, REGION_CHUNK_COUNT), index % REGION_CHUNK_COUNT);
                        int z = Math.addExact(Math.multiplyExact(regionZ, REGION_CHUNK_COUNT), index / REGION_CHUNK_COUNT);
                        // Bukkit block coordinates are ints; reject coordinates that would wrap when displaying bounds.
                        Math.addExact(Math.multiplyExact(x, 16), 15);
                        Math.addExact(Math.multiplyExact(z, 16), 15);
                        if (external) {
                            Path externalFile = regionFile.resolveSibling("c." + x + "." + z + ".mcc");
                            if (!Files.isRegularFile(externalFile) || !Files.isReadable(externalFile)
                                    || Files.size(externalFile) == 0) {
                                throw new IOException("External chunk payload is missing or unreadable: " + externalFile);
                            }
                        }
                        validated.add(new ChunkCoordinate(x, z));
                    } catch (ArithmeticException exception) {
                        throw new IOException("Region coordinates are out of range: " + regionFile, exception);
                    }
                }
            }
            // Do not expose a partial index if a later entry is invalid.
            chunks.addAll(validated);
        }
    }

    private final class ExistingOreScanJob {
        private final World world;
        private final List<ChunkCoordinate> chunks;
        private final ChunkBounds bounds;
        private final CommandSender sender;
        private final ArrayDeque<ChunkCoordinate> pendingChunks;
        private final Map<ChunkCoordinate, Integer> loadAttempts = new HashMap<>();
        private BukkitTask task;
        private int scannedChunks;
        private int lastReportedChunks;
        private long replacedBlocks;

        private ExistingOreScanJob(World world, List<ChunkCoordinate> chunks, CommandSender sender) {
            this.world = Objects.requireNonNull(world);
            this.chunks = List.copyOf(chunks);
            this.bounds = ChunkBounds.from(this.chunks);
            this.sender = Objects.requireNonNull(sender);
            this.pendingChunks = new ArrayDeque<>(this.chunks);
        }

        private void start() {
            task = getServer().getScheduler().runTaskTimer(OrelessPlugin.this, this::tick, 1L, 1L);
        }

        private void tick() {
            try {
                if (Bukkit.getWorld(world.getUID()) != world) {
                    throw new IllegalStateException("Target world was unloaded during the scan");
                }
                for (int i = 0; i < CHUNKS_PER_TICK && !pendingChunks.isEmpty(); i++) {
                    processChunk(pendingChunks.removeFirst());
                }
                if (pendingChunks.isEmpty()) {
                    cancel();
                    finishExistingOreScan(this);
                } else if (scannedChunks - lastReportedChunks >= 100) {
                    lastReportedChunks = scannedChunks;
                    sendMessage(world.getName() + ": スキャン中 " + scannedChunks + "/" + chunks.size() + "チャンク");
                }
            } catch (RuntimeException exception) {
                failExistingOreScan(this, exception);
            }
        }

        private void processChunk(ChunkCoordinate coordinate) {
            int attempts = loadAttempts.merge(coordinate, 1, Integer::sum);
            boolean wasLoaded = world.isChunkLoaded(coordinate.x(), coordinate.z());
            try {
                // Both calls explicitly forbid generation. A missing chunk must never be created by a scan.
                boolean loaded = wasLoaded || world.loadChunk(coordinate.x(), coordinate.z(), false);
                if (!loaded) {
                    if (attempts >= MAX_CHUNK_LOAD_ATTEMPTS) {
                        throw new IllegalStateException("チャンクを生成せずに読み込めませんでした: " + coordinate
                                + "（試行" + attempts + "回）");
                    }
                    pendingChunks.addLast(coordinate);
                    return;
                }
                Chunk chunk = world.getChunkAt(coordinate.x(), coordinate.z(), false);
                int replacedInChunk = replaceOresInChunk(chunk);
                replacedBlocks += replacedInChunk;
                int remainingOres = countOresInChunk(chunk);
                if (remainingOres != 0) {
                    throw new IllegalStateException("鉱石置換後も鉱石が残っています: " + coordinate
                            + "（残存" + remainingOres + "ブロック）");
                }
                scannedChunks++;
                loadAttempts.remove(coordinate);
            } finally {
                // Run for success, retry and exceptions, including a load that throws after loading.
                if (!wasLoaded) {
                    releaseJobLoadedChunk(coordinate);
                }
            }
        }

        private void releaseJobLoadedChunk(ChunkCoordinate coordinate) {
            try {
                if (world.isChunkLoaded(coordinate.x(), coordinate.z())
                        && !world.unloadChunk(coordinate.x(), coordinate.z(), true)) {
                    // Player/other-plugin tickets may prevent immediate unloading; do not force them out.
                    world.unloadChunkRequest(coordinate.x(), coordinate.z());
                    getLogger().fine("Deferred chunk unload: " + world.getName() + " " + coordinate);
                }
            } catch (RuntimeException exception) {
                getLogger().log(java.util.logging.Level.WARNING,
                        "Could not release job-loaded chunk: " + world.getName() + " " + coordinate, exception);
            }
        }

        private void cancel() {
            if (task != null) {
                task.cancel();
            }
        }

        private int totalChunks() {
            return chunks.size();
        }

        private int scannedChunks() {
            return scannedChunks;
        }

        private long replacedBlocks() {
            return replacedBlocks;
        }

        private ChunkBounds bounds() {
            return bounds;
        }

        private void sendMessage(String message) {
            sender.sendMessage("[Oreless] " + message);
        }
    }

    private static final class OreRemovalPopulator extends BlockPopulator {
        @Override
        public void populate(
                WorldInfo worldInfo,
                java.util.Random random,
                int chunkX,
                int chunkZ,
                LimitedRegion limitedRegion
        ) {
            int minX = chunkX << 4;
            int maxX = minX + 16;
            int minZ = chunkZ << 4;
            int maxZ = minZ + 16;

            for (int x = minX; x < maxX; x++) {
                for (int z = minZ; z < maxZ; z++) {
                    for (int y = worldInfo.getMinHeight(); y < worldInfo.getMaxHeight(); y++) {
                        Material material = limitedRegion.getType(x, y, z);
                        Material replacement = replacementFor(material);
                        if (replacement != null) {
                            limitedRegion.setType(x, y, z, replacement);
                        }
                    }
                }
            }
        }

    }
}
