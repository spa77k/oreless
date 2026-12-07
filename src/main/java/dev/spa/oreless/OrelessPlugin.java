package dev.spa.oreless;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 設定した通常環境ワールドから鉱石を除去する。新しく生成されるチャンクは自動で、生成済みのチャンクは
 * {@code /oreless scan <world> confirm} で1回だけ置き換える。完了したワールドは state.yml に UUID で残す。
 */
public final class OrelessPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final Pattern REGION_FILE = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static final int REGION_HEADER_BYTES = 4096;

    private static final Set<Material> ORES = Set.of(
            Material.COAL_ORE, Material.DEEPSLATE_COAL_ORE,
            Material.COPPER_ORE, Material.DEEPSLATE_COPPER_ORE,
            Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE,
            Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE,
            Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE,
            Material.EMERALD_ORE, Material.DEEPSLATE_EMERALD_ORE,
            Material.LAPIS_ORE, Material.DEEPSLATE_LAPIS_ORE,
            Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE);

    private final Map<World, BlockPopulator> populators = new HashMap<>();
    private Set<String> targetWorlds;
    private File stateFile;
    private Set<String> completed;
    private ScanJob job;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        targetWorlds = new LinkedHashSet<>(getConfig().getStringList("target-worlds"));
        stateFile = new File(getDataFolder(), "state.yml");
        completed = new LinkedHashSet<>(YamlConfiguration.loadConfiguration(stateFile).getStringList("completed-worlds"));

        PluginCommand command = getCommand("oreless");
        if (command == null) {
            getLogger().severe("orelessコマンドを登録できませんでした。plugin.ymlを確認してください。");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        command.setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getWorlds().forEach(this::registerPopulator);
    }

    @Override
    public void onDisable() {
        if (job != null) {
            job.finish(job.world.getName() + ": スキャンを中止しました。途中までの変更は残ります。完了扱いにはしません。");
        }
        populators.forEach((world, populator) -> world.getPopulators().remove(populator));
        populators.clear();
    }

    @EventHandler
    public void onWorldInit(WorldInitEvent event) {
        registerPopulator(event.getWorld());
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        BlockPopulator populator = populators.remove(event.getWorld());
        if (populator != null) {
            event.getWorld().getPopulators().remove(populator);
        }
    }

    private boolean isTarget(World world) {
        return world != null && targetWorlds.contains(world.getName()) && world.getEnvironment() == World.Environment.NORMAL;
    }

    private void registerPopulator(World world) {
        if (!isTarget(world) || populators.containsKey(world)) {
            return;
        }
        BlockPopulator populator = new OreRemovalPopulator();
        world.getPopulators().add(populator);
        populators.put(world, populator);
        getLogger().info(world.getName() + "ワールドの新規チャンクから鉱石を除去します。");
    }

    // ---- コマンド ----

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("oreless.scan")) {
            sender.sendMessage("このコマンドを実行する権限がありません。");
            return true;
        }
        String operation = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (operation) {
            case "status" -> status(sender);
            case "cancel" -> {
                if (job == null) {
                    sender.sendMessage("実行中のスキャンはありません。");
                } else {
                    job.finish(job.world.getName() + ": スキャンを中止しました（" + job.checked + "/" + job.total
                            + "チャンク）。途中までの変更は残ります。完了扱いにはしません。");
                }
            }
            case "scan", "rescan" -> {
                if (args.length < 2 || args.length > 3) {
                    usage(sender);
                } else {
                    scan(sender, args[1], operation.equals("rescan"), isConfirmedScan(args));
                }
            }
            default -> usage(sender);
        }
        return true;
    }

    /** 書き換えを始めるのは「scan|rescan <ワールド名> confirm」のときだけ。 */
    static boolean isConfirmedScan(String[] args) {
        return args.length == 3
                && (args[0].equalsIgnoreCase("scan") || args[0].equalsIgnoreCase("rescan"))
                && args[2].equalsIgnoreCase("confirm");
    }

    private void usage(CommandSender sender) {
        sender.sendMessage("使い方: /oreless scan <world> [confirm] | rescan <world> [confirm] | status | cancel");
        sender.sendMessage("対象ワールド: " + targetWorlds);
    }

    private void status(CommandSender sender) {
        if (targetWorlds.isEmpty()) {
            sender.sendMessage("対象ワールドは設定されていません。");
        }
        for (String name : targetWorlds) {
            World world = Bukkit.getWorld(name);
            if (!isTarget(world)) {
                sender.sendMessage(name + ": 読み込まれていないか、通常環境ではありません");
            } else if (job != null && job.world.equals(world)) {
                sender.sendMessage(name + ": 実行中 " + job.checked + "/" + job.total + "チャンク、置換 " + job.replaced + "ブロック");
            } else {
                sender.sendMessage(name + ": " + (completed.contains(world.getUID().toString()) ? "完了済み" : "未完了"));
            }
        }
    }

    private void scan(CommandSender sender, String name, boolean rescan, boolean confirmed) {
        World world = Bukkit.getWorld(name);
        if (!targetWorlds.contains(name) || !isTarget(world)) {
            sender.sendMessage(name + " は target-worlds にある、読み込み済みの通常環境ワールドではありません。");
            return;
        }
        if (job != null) {
            sender.sendMessage(job.world.getName() + "をスキャン中です。/oreless status か /oreless cancel を使ってください。");
            return;
        }
        if (!rescan && completed.contains(world.getUID().toString())) {
            sender.sendMessage(name + "は完了済みです。もう一度行うときは /oreless rescan " + name + " confirm");
            return;
        }
        List<int[]> chunks;
        try {
            chunks = savedChunks(world);
        } catch (IOException e) {
            sender.sendMessage(name + ": 保存済みチャンクを調べられませんでした。鉱石は変えていません。" + e.getMessage());
            return;
        }
        if (!confirmed) {
            sender.sendMessage(name + ": 保存済みチャンク " + chunks.size() + "件（" + regionFolder(world) + "）。設置された鉱石も含めて置き換え、元に戻せません。先にワールドをバックアップしてください。");
            sender.sendMessage("実行するには /oreless " + (rescan ? "rescan " : "scan ") + name + " confirm");
            return;
        }
        // 書き換える前に未完了にしておく（途中で止まっても完了扱いにならない）。
        try {
            setCompleted(world, false);
        } catch (IOException e) {
            sender.sendMessage(name + ": state.yml に書けませんでした。鉱石は変えていません。" + e.getMessage());
            return;
        }
        job = new ScanJob(world, chunks, sender);
        sender.sendMessage(name + ": " + chunks.size() + "チャンクのスキャンを始めました。/oreless status で進み具合、/oreless cancel で中止（変更は残ります）。");
    }

    private void setCompleted(World world, boolean done) throws IOException {
        Set<String> next = new LinkedHashSet<>(completed);
        if (done) {
            next.add(world.getUID().toString());
        } else {
            next.remove(world.getUID().toString());
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("completed-worlds", new ArrayList<>(next));
        yaml.save(stateFile);
        completed = next;
    }

    /**
     * リージョンファイルに保存されているチャンクの座標。ファイルの見出しだけを読み、ワールドには触れない
     * （1チャンクずつ isChunkGenerated を呼ぶと、大きなワールドでメインスレッドが止まる）。
     */
    private static List<int[]> savedChunks(World world) throws IOException {
        File folder = regionFolder(world);
        File[] files = folder.listFiles();
        if (files == null) {
            throw new IOException("region フォルダを読めません: " + folder);
        }
        List<int[]> chunks = new ArrayList<>();
        for (File file : files) {
            int[] region = regionOf(file.getName());
            if (region == null) {
                continue;
            }
            byte[] header = new byte[REGION_HEADER_BYTES];
            int read;
            try (InputStream in = new FileInputStream(file)) {
                read = in.readNBytes(header, 0, header.length);
            }
            if (read < header.length) {
                continue;
            }
            for (int index : savedSlots(header)) {
                chunks.add(new int[]{region[0] * 32 + (index & 31), region[1] * 32 + (index >> 5)});
            }
        }
        return chunks;
    }

    /** 見出しの位置表（4バイト×1024）のうち、保存場所が入っている枠の番号（x + z × 32）。 */
    static List<Integer> savedSlots(byte[] header) {
        List<Integer> slots = new ArrayList<>();
        for (int index = 0; index < 1024; index++) {
            int at = index * 4;
            if ((header[at] | header[at + 1] | header[at + 2] | header[at + 3]) != 0) {
                slots.add(index);
            }
        }
        return slots;
    }

    /** ワールドの region フォルダ。Paper 26 以降は dimensions/<名前空間>/<キー>/region に置かれることがある。 */
    private static File regionFolder(World world) {
        File direct = new File(world.getWorldFolder(), "region");
        if (direct.isDirectory()) {
            return direct;
        }
        File dimension = new File(world.getWorldFolder(),
                "dimensions/" + world.getKey().getNamespace() + "/" + world.getKey().getKey() + "/region");
        return dimension.isDirectory() ? dimension : direct;
    }

    /** r.X.Z.mca なら [X, Z]、それ以外は null。 */
    static int[] regionOf(String fileName) {
        Matcher m = REGION_FILE.matcher(fileName);
        if (!m.matches()) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Material replacementFor(Material material) {
        if (!ORES.contains(material)) {
            return null;
        }
        return material.name().startsWith("DEEPSLATE_") ? Material.DEEPSLATE : Material.STONE;
    }

    /** 1 tick に1チャンクずつ置き換える。チャンクは生成せずに読み込む。 */
    private final class ScanJob {
        private final World world;
        private final CommandSender sender;
        private final ArrayDeque<int[]> pending;
        private final int total;
        private final BukkitTask task;
        private int checked;
        private int scanned;
        private long replaced;

        private ScanJob(World world, List<int[]> chunks, CommandSender sender) {
            this.world = world;
            this.sender = sender;
            this.pending = new ArrayDeque<>(chunks);
            this.total = chunks.size();
            this.task = getServer().getScheduler().runTaskTimer(OrelessPlugin.this, this::tick, 1L, 1L);
        }

        private void tick() {
            try {
                if (Bukkit.getWorld(world.getUID()) != world) {
                    throw new IllegalStateException("スキャン中にワールドが外されました");
                }
                if (!pending.isEmpty()) {
                    process(pending.removeFirst());
                    checked++;
                    if (checked % 100 == 0) {
                        sender.sendMessage("[Oreless] " + world.getName() + ": スキャン中 " + checked + "/" + total + "チャンク");
                    }
                    return;
                }
                world.save();
                setCompleted(world, true);
                finish(world.getName() + ": スキャンが完了しました。" + scanned + "チャンク（生成途中で飛ばした " + (checked - scanned) + "チャンクを除く）、置換 " + replaced + "ブロック。");
            } catch (IOException | RuntimeException e) {
                getLogger().log(java.util.logging.Level.SEVERE, world.getName() + ": スキャンに失敗しました。", e);
                finish(world.getName() + ": スキャンに失敗しました。途中までの変更は残ります。完了扱いではありません。ログを確認してください。");
            }
        }

        private void process(int[] at) {
            // 生成途中で保存されたチャンク（ワールドの端など）は読み込めないので飛ばす。確かめるのは1tickに1チャンクだけ。
            if (!world.isChunkGenerated(at[0], at[1])) {
                return;
            }
            boolean wasLoaded = world.isChunkLoaded(at[0], at[1]);
            if (!wasLoaded && !world.loadChunk(at[0], at[1], false)) {
                throw new IllegalStateException("チャンクを生成せずに読み込めませんでした: " + at[0] + "," + at[1]);
            }
            try {
                Chunk chunk = world.getChunkAt(at[0], at[1]);
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) {
                            Material replacement = replacementFor(chunk.getBlock(x, y, z).getType());
                            if (replacement != null) {
                                chunk.getBlock(x, y, z).setType(replacement, false);
                                replaced++;
                            }
                        }
                    }
                }
                scanned++;
            } finally {
                if (!wasLoaded) {
                    world.unloadChunkRequest(at[0], at[1]);
                }
            }
        }

        private void finish(String message) {
            task.cancel();
            job = null;
            if (!(sender instanceof ConsoleCommandSender)) {
                sender.sendMessage("[Oreless] " + message);
            }
            getLogger().info(message);
        }
    }

    private static final class OreRemovalPopulator extends BlockPopulator {
        @Override
        public void populate(WorldInfo info, Random random, int chunkX, int chunkZ, LimitedRegion region) {
            int minX = chunkX << 4;
            int minZ = chunkZ << 4;
            for (int x = minX; x < minX + 16; x++) {
                for (int z = minZ; z < minZ + 16; z++) {
                    for (int y = info.getMinHeight(); y < info.getMaxHeight(); y++) {
                        Material replacement = replacementFor(region.getType(x, y, z));
                        if (replacement != null) {
                            region.setType(x, y, z, replacement);
                        }
                    }
                }
            }
        }
    }
}
