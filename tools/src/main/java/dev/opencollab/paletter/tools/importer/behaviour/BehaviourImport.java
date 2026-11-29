package dev.opencollab.paletter.tools.importer.behaviour;

import dev.opencollab.paletter.tools.capture.behaviour.BehaviourDump;
import dev.opencollab.paletter.tools.capture.behaviour.BehaviourProbe;
import dev.opencollab.paletter.tools.generate.behaviour.BehaviourCode;
import dev.opencollab.paletter.tools.generate.behaviour.BehaviourGenerator;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;
import dev.opencollab.paletter.behaviour.BehaviourKey;
import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.behaviour.BlockShape;
import dev.opencollab.paletter.behaviour.ItemBehaviour;
import dev.opencollab.paletter.internal.behaviour.Provenance;
import dev.opencollab.paletter.block.BlockHashes;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.data.PaletteDataSource;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.internal.data.VanillaItem;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * Builds the capture store {@code data/behaviour/captures.nbt} from the sources that dump BDS: CloudburstMC/Data and
 * AllayMC/Allay (git checkouts, every commit of their dump files is read and identified by its block state hashes), and
 * Paletter's own Script API dumps in {@code data/bds}; then generates the library's behaviour data from it
 * ({@link BehaviourGenerator}). See {@link BehaviourStore} for the format and {@link BehaviourReport} for what it reports.
 * <p>
 * Ranking, strongest first: Paletter's own captures of BDS (native, Script API, the behaviour probe; the wire is ranked at
 * runtime), then CloudburstMC/Data, then Allay. Allay only decides what Data does not have (items). Third-party values the sources
 * disagree on without BDS evidence settling it are stored as disputes next to the value that is used, and values Data
 * says it post-processed are marked. The output has no timestamps: the same inputs give the same bytes.
 */
public final class BehaviourImport {
    /** A dump identifies a version when this share of its block states and the version's palette are the same states. */
    static final double MIN_SIMILARITY = 0.99;

    /** Where the importer writes the generated files, for the generated-by headers and the metadata. */
    static final String COMMAND = "./gradlew :tools:run --args=\"behaviour import --cloudburst-data <checkout of https://github.com/CloudburstMC/Data> "
        + "--allay <checkout of https://github.com/AllayMC/Allay>\"";

    /** The BDS default of a key for custom content, captured by a source named in {@code source}. */
    record CustomDefault(BehaviourKey<?> key, Object value, Provenance.Source source, String reference) {
    }

    /** The vanilla content of one bundled version. */
    public record Bundled(DataVersion version, Map<Integer, NbtMap> states, Set<String> items) {
    }

    /** What one source said about one version; {@code match} says how the version was identified. */
    record Capture(Provenance.Source source, String reference, String date, DataVersion version, String match,
                   Values<Integer> blocks, Values<String> items) {
    }

    private final List<Bundled> bundled;
    private final List<Capture> captures = new ArrayList<>();
    private final List<CustomDefault> customDefaults = new ArrayList<>();
    final List<String> log = new ArrayList<>();

    BehaviourImport(List<Bundled> bundled) {
        this.bundled = bundled;
    }

    /** @return the bundled versions of a resources directory, oldest first */
    public static List<Bundled> bundled(Path resources) throws IOException {
        PaletteDataSource source = PaletteDataSource.directory(resources);
        List<Bundled> result = new ArrayList<>();
        for (DataVersion version : source.versions()) {
            if (version.isPreview()) {
                continue;
            }
            VanillaData data = PaletteDataSource.loader(source).load(version);
            Map<Integer, NbtMap> states = new LinkedHashMap<>();
            data.blockStates().forEach(state -> states.put(BlockHashes.hash(state), state));
            Set<String> items = new HashSet<>();
            data.items().stream().map(VanillaItem::identifier).forEach(items::add);
            result.add(new Bundled(version, states, items));
        }
        return result;
    }

    /**
     * Reads every source and writes the capture store, the generated behaviour data and the report.
     *
     * @param cloudburstData a checkout of https://github.com/CloudburstMC/Data, or null
     * @param allay a checkout of https://github.com/AllayMC/Allay (a partial clone is enough), or null
     */
    public static void run(Path root, @Nullable Path cloudburstData, @Nullable Path allay) throws IOException {
        Path resources = root.resolve("paletter/src/main/resources/paletter");
        // The checkouts must be at the pins of data/behaviour/sources.json, which the recapture workflow fetches too
        Map<String, BehaviourSources.Source> pins = BehaviourSources.read(root);
        if (cloudburstData != null) {
            BehaviourSources.requirePinned(pins.get(BehaviourSources.CLOUDBURST_DATA), new GitHistory(cloudburstData).head());
        }
        if (allay != null) {
            BehaviourSources.requirePinned(pins.get(BehaviourSources.ALLAY), new GitHistory(allay).head());
        }
        BehaviourImport importer = new BehaviourImport(bundled(resources));
        importer.behaviourDumps(root.resolve("data/bds"));
        importer.scriptApi(root.resolve("data/bds"));
        importer.nativeCaptures(root.resolve("data/bds"));
        importer.probe(root.resolve("data/bds"));
        importer.customDefaults(root.resolve("data/bds"));
        if (cloudburstData != null) {
            importer.cloudburstData(new GitHistory(cloudburstData));
        }
        if (allay != null) {
            importer.allay(new GitHistory(allay));
        }
        // What retire did stays done, and the captures of a retired version stay when its palette is gone
        BehaviourStore store = importer.build(Files.exists(root.resolve(BehaviourGenerator.CAPTURES)) ? BehaviourGenerator.read(root) : null);
        BehaviourGenerator.write(root, store);
        BehaviourCode.Result code = BehaviourGenerator.generate(root, store);
        BehaviourGenerator.write(root, code, false);
        Path report = root.resolve("data/behaviour/REPORT.md");
        Files.createDirectories(report.getParent());
        Files.writeString(report, new BehaviourReport(importer.bundled, importer.captures, store, importer.log, importer.customDefaults,
            code.reportSection()).render());
        System.out.println(store);
        System.out.println("Wrote " + BehaviourGenerator.CAPTURES + " (" + Files.size(root.resolve(BehaviourGenerator.CAPTURES))
            + " bytes), the generated behaviour data and " + report);
    }

    List<Capture> captures() {
        return captures;
    }

    List<CustomDefault> customDefaults() {
        return customDefaults;
    }

    /**
     * The defaults of custom blocks and items (what BDS uses when the component is absent): each default as the newest
     * {@code data/bds/<bds>/behaviour-probe/capture.json} that measured it has it, that capture being the reference. The
     * newest capture decides; an older one only fills a key the newer ones left undecided (the explosion test of a probe
     * is statistical, and a run can fall short of its threshold: {@code unverified_defaults}). The value is a number, a
     * boolean, a string, or a list of boxes of six coordinates for shapes. A key no probe measured stays unknown.
     */
    void customDefaults(Path bds) throws IOException {
        if (!Files.isDirectory(bds)) {
            return;
        }
        List<Path> probed;
        try (Stream<Path> dirs = Files.list(bds)) {
            probed = dirs.filter(dir -> Files.isRegularFile(dir.resolve(BehaviourProbe.DIRECTORY).resolve(BehaviourProbe.CAPTURE)))
                .sorted((a, b) -> compare(bdsOrder(b), bdsOrder(a))).toList();
        }
        Set<BehaviourKey<?>> decided = new HashSet<>();
        for (Path dir : probed) {
            Path file = dir.resolve(BehaviourProbe.DIRECTORY).resolve(BehaviourProbe.CAPTURE);
            JsonObject measured = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            JsonObject build = measured.getAsJsonObject("bds");
            String reference = "data/bds/" + dir.getFileName() + "/" + BehaviourProbe.DIRECTORY + "/" + BehaviourProbe.CAPTURE
                + " (BDS " + build.get("version").getAsString() + ", Build ID " + build.get("build").getAsString() + ")";
            if (dir.equals(probed.getFirst()) && measured.has("unverified_defaults")) {
                measured.getAsJsonObject("unverified_defaults").entrySet().forEach(entry -> log.add(Provenance.Source.BDS_PROBE + " "
                    + build.get("version").getAsString() + ": the default of " + entry.getKey() + " is unverified: " + entry.getValue().getAsString()));
            }
            for (JsonElement element : measured.getAsJsonArray("defaults")) {
                JsonObject entry = element.getAsJsonObject();
                String name = entry.get("key").getAsString();
                BehaviourKey<?> key = name.startsWith("block:") ? BlockBehaviour.key(name.substring(6))
                    : name.startsWith("item:") ? ItemBehaviour.key(name.substring(5)) : null;
                if (key == null) {
                    throw new IOException(file + ": unknown key " + name);
                }
                if (decided.add(key)) {
                    customDefaults.add(new CustomDefault(key, typed(key, entry.get("value"), file), Provenance.Source.BDS_PROBE, reference));
                }
            }
        }
    }

    private static Object typed(BehaviourKey<?> key, JsonElement value, Path file) throws IOException {
        if (key.type() == Float.class) {
            return (float) value.getAsDouble();
        } else if (key.type() == Integer.class) {
            return value.getAsInt();
        } else if (key.type() == Boolean.class) {
            return value.getAsBoolean();
        } else if (key.type() == String.class) {
            return value.getAsString();
        } else if (key.type() == BlockShape.class) {
            return shape(value.getAsJsonArray());
        }
        throw new IOException(file + ": defaults of " + key + " are not supported (type " + key.type().getSimpleName() + ")");
    }

    /** @param boxes a list of boxes, each {@code [minX, minY, minZ, maxX, maxY, maxZ]} */
    private static BlockShape shape(JsonArray boxes) {
        float[] coordinates = new float[boxes.size() * 6];
        for (int box = 0; box < boxes.size(); box++) {
            for (int i = 0; i < 6; i++) {
                coordinates[box * 6 + i] = boxes.get(box).getAsJsonArray().get(i).getAsFloat();
            }
        }
        return BlockShape.of(coordinates);
    }

    /**
     * {@code data/bds/<bds>/behaviour-probe/capture.json}: the collision of every door state, measured on BDS (see
     * {@link BehaviourProbe}). The probe measures the axis the panel is thin on; the panel's length and height are the
     * block's 0 to 1, which the capture does not measure and the note on every value says. Only for the bundled version
     * the BDS build is of.
     */
    void probe(Path bds) throws IOException {
        if (!Files.isDirectory(bds)) {
            return;
        }
        Map<DataVersion, Path> newest = new TreeMap<>();
        try (Stream<Path> dirs = Files.list(bds)) {
            for (Path dir : dirs.sorted((a, b) -> compare(bdsOrder(a), bdsOrder(b))).toList()) {
                Path experiments = dir.resolve("experiments.json");
                if (Files.isRegularFile(dir.resolve(BehaviourProbe.DIRECTORY).resolve(BehaviourProbe.CAPTURE)) && Files.isRegularFile(experiments)) {
                    DataVersion version = versionOfProtocol(JsonParser.parseString(Files.readString(experiments)).getAsJsonObject()
                        .get("protocol").getAsInt());
                    if (version != null) {
                        newest.put(version, dir);
                    }
                }
            }
        }
        for (Map.Entry<DataVersion, Path> entry : newest.entrySet()) {
            String bdsVersion = entry.getValue().getFileName().toString();
            JsonObject capture = JsonParser.parseString(Files.readString(entry.getValue().resolve(BehaviourProbe.DIRECTORY)
                .resolve(BehaviourProbe.CAPTURE))).getAsJsonObject();
            Values<Integer> blocks = new Values<>();
            Bundled bundled = bundled(entry.getKey());
            for (Map.Entry<String, JsonElement> door : capture.getAsJsonObject("doors").entrySet()) {
                for (JsonElement element : door.getValue().getAsJsonArray()) {
                    JsonObject panel = element.getAsJsonObject();
                    Integer hash = hashOf(bundled, door.getKey(), panel.getAsJsonObject("states"));
                    if (hash == null) {
                        log.add(Provenance.Source.BDS_PROBE + " " + bdsVersion + ": no " + door.getKey() + " state " + panel.get("states")
                            + " in " + entry.getKey().name());
                        continue;
                    }
                    float min = panel.get("min").getAsFloat();
                    float max = panel.get("max").getAsFloat();
                    blocks.put(BlockBehaviour.COLLISION_SHAPE, hash, panel.get("axis").getAsString().equals("x")
                        ? BlockShape.of(min, 0, 0, max, 1, 1) : BlockShape.of(0, 0, min, 1, 1, max));
                    blocks.postProcessed(BlockBehaviour.COLLISION_SHAPE, hash, "composed: the axis the panel is thin on is measured (bodies "
                        + "stopped at both faces); its length and height are the block's 0 to 1, not measured");
                }
            }
            String reference = "Paletter data/bds/" + bdsVersion + "/" + BehaviourProbe.DIRECTORY + "/" + BehaviourProbe.CAPTURE;
            String match = "BDS " + bdsVersion + ", Build ID " + capture.getAsJsonObject("bds").get("build").getAsString();
            captures.add(new Capture(Provenance.Source.BDS_PROBE, reference + " (doors)", "", entry.getKey(), match, blocks, new Values<>()));
            if (capture.has("climbing")) {
                captures.add(new Capture(Provenance.Source.BDS_PROBE, reference + " (climbing)", "", entry.getKey(), match,
                    climbing(capture.getAsJsonObject("climbing"), bundled, Provenance.Source.BDS_PROBE + " " + bdsVersion), new Values<>()));
            }
        }
    }

    /**
     * The climbing the probe measured ({@link BehaviourProbe#climbing}): every state of a probed block is climbable if the
     * probe's body climbed in it, else not; states after which the body was gone are not measured.
     */
    private Values<Integer> climbing(JsonObject climbing, Bundled bundled, String where) {
        Set<String> probed = new HashSet<>();
        climbing.getAsJsonArray("probed").forEach(block -> probed.add(block.getAsString()));
        JsonArray climbed = new JsonArray();
        for (Map.Entry<String, JsonElement> block : climbing.getAsJsonObject("climbing").entrySet()) {
            for (JsonElement states : block.getValue().getAsJsonObject().getAsJsonArray("climbing")) {
                JsonArray state = new JsonArray();
                state.add(block.getKey());
                state.add(states);
                climbed.add(state);
            }
        }
        Set<Integer> yes = new HashSet<>(java.util.Arrays.asList(ScriptApiValues.hashes(climbed, bundled.states(), log, where)));
        JsonArray lostStates = new JsonArray();
        if (climbing.has("lost")) {
            for (Map.Entry<String, JsonElement> block : climbing.getAsJsonObject("lost").entrySet()) {
                for (JsonElement states : block.getValue().getAsJsonArray()) {
                    JsonArray state = new JsonArray();
                    state.add(block.getKey());
                    state.add(states);
                    lostStates.add(state);
                }
            }
        }
        Set<Integer> lost = new HashSet<>(java.util.Arrays.asList(ScriptApiValues.hashes(lostStates, bundled.states(), log, where)));
        Values<Integer> values = new Values<>();
        bundled.states().forEach((hash, state) -> {
            if (probed.contains(state.getString("name")) && !lost.contains(hash)) {
                values.put(BlockBehaviour.CLIMBABLE, hash, yes.contains(hash));
            }
        });
        return values;
    }

    /** @return the state of a palette whose block is {@code block} and whose door states are the capture's, or null */
    private static Integer hashOf(Bundled bundled, String block, JsonObject states) {
        for (Map.Entry<Integer, NbtMap> state : bundled.states().entrySet()) {
            NbtMap map = state.getValue();
            if (!map.getString("name").equals(block)) {
                continue;
            }
            NbtMap values = map.getCompound("states");
            boolean same = true;
            for (Map.Entry<String, JsonElement> wanted : states.entrySet()) {
                same &= matches(values.get(wanted.getKey()), wanted.getValue().getAsJsonPrimitive());
            }
            if (same) {
                return state.getKey();
            }
        }
        return null;
    }

    /** A palette state value (a byte for bits, else a string or an int) against the capture's boolean, string or number. */
    private static boolean matches(Object actual, JsonPrimitive wanted) {
        if (actual == null) {
            return false;
        }
        return actual instanceof Byte bit && wanted.isBoolean() ? (bit != 0) == wanted.getAsBoolean() : actual.toString().equals(wanted.getAsString());
    }

    // ---- Sources ----

    /** The newest behaviour dump of each version, read by {@link #behaviourDumps}. */
    private final Map<DataVersion, Path> behaviourDumps = new TreeMap<>();

    /**
     * {@code data/bds/<bds>/behaviour-dump.json.gz} ({@link BehaviourDump}): every key whose source is a Script API property,
     * for the newest build of each version. One capture per set of ids the keys cover ({@link ScriptApiValues}).
     */
    void behaviourDumps(Path bds) throws IOException {
        behaviourDumps.putAll(newestPerVersion(bds, BehaviourDump.FILE));
        for (Map.Entry<DataVersion, Path> entry : behaviourDumps.entrySet()) {
            String bdsVersion = entry.getValue().getFileName().toString();
            JsonObject dump = BehaviourDump.read(entry.getValue().resolve(BehaviourDump.FILE));
            Bundled bundled = bundled(entry.getKey());
            String where = Provenance.Source.SCRIPT_API + " " + bdsVersion;
            ScriptApiValues values = new ScriptApiValues(dump, log);
            String reference = "Paletter data/bds/" + bdsVersion + "/" + BehaviourDump.FILE;
            for (Values<Integer> blocks : values.blocks(bundled.states(), where)) {
                captures.add(new Capture(Provenance.Source.SCRIPT_API, reference + " (" + names(blocks) + ")", "", entry.getKey(),
                    "BDS " + bdsVersion, blocks, new Values<>()));
            }
            for (Values<String> items : values.items(bundled.items(), where)) {
                captures.add(new Capture(Provenance.Source.SCRIPT_API, reference + " (" + names(items) + ")", "", entry.getKey(),
                    "BDS " + bdsVersion, new Values<>(), items));
            }
        }
    }

    /**
     * {@code data/bds/<bds>/native.json} ({@link NativeCapture}) of the newest build of each version. A build the dumper
     * does not support is logged as not captured, and its keys stay as unverified as before.
     */
    void nativeCaptures(Path bds) throws IOException {
        for (Map.Entry<DataVersion, Path> entry : newestPerVersion(bds, NativeCapture.FILE).entrySet()) {
            String bdsVersion = entry.getValue().getFileName().toString();
            NativeCapture capture = NativeCapture.read(entry.getValue().resolve(NativeCapture.FILE), bdsVersion);
            if (!capture.captured()) {
                log.add("NATIVE " + bdsVersion + ": not captured (" + capture.notCapturedReason + ")");
                continue;
            }
            Bundled bundled = bundled(entry.getKey());
            String reference = "Paletter data/bds/" + bdsVersion + "/" + NativeCapture.FILE + " (" + capture.dumper + ", " + capture.campaign + ")";
            for (Values<Integer> blocks : capture.blocks(bundled.states(), log)) {
                captures.add(new Capture(Provenance.Source.NATIVE, reference + " (" + names(blocks) + ")", "", entry.getKey(),
                    "BDS " + bdsVersion, blocks, new Values<>()));
            }
            for (Values<String> items : capture.items(bundled.items(), log)) {
                captures.add(new Capture(Provenance.Source.NATIVE, reference + " (" + names(items) + ")", "", entry.getKey(),
                    "BDS " + bdsVersion, new Values<>(), items));
            }
        }
    }

    private static String names(Values<?> values) {
        return String.join(", ", values.byKey.keySet().stream().map(BehaviourKey::name).toList());
    }

    /** @return per bundled version the newest {@code data/bds/<bds>} that has the file, the version from the BDS protocol */
    private Map<DataVersion, Path> newestPerVersion(Path bds, String file) throws IOException {
        Map<DataVersion, Path> newest = new TreeMap<>();
        if (!Files.isDirectory(bds)) {
            return newest;
        }
        try (Stream<Path> dirs = Files.list(bds)) {
            for (Path dir : dirs.sorted((a, b) -> compare(bdsOrder(a), bdsOrder(b))).toList()) {
                Path experiments = dir.resolve("experiments.json");
                if (Files.isRegularFile(dir.resolve(file)) && Files.isRegularFile(experiments)) {
                    DataVersion version = versionOfProtocol(JsonParser.parseString(Files.readString(experiments)).getAsJsonObject()
                        .get("protocol").getAsInt());
                    if (version != null) {
                        newest.put(version, dir);
                    }
                }
            }
        }
        return newest;
    }

    /** {@code data/bds/<bds>/dump.json.gz}: max stack size and durability per item; the version from the BDS protocol. */
    void scriptApi(Path bds) throws IOException {
        if (!Files.isDirectory(bds)) {
            return;
        }
        Map<DataVersion, Path> newest = new TreeMap<>();
        try (Stream<Path> dirs = Files.list(bds)) {
            for (Path dir : dirs.sorted((a, b) -> compare(bdsOrder(a), bdsOrder(b))).toList()) {
                Path dump = dir.resolve("dump.json.gz");
                Path experiments = dir.resolve("experiments.json");
                if (Files.isRegularFile(dump) && Files.isRegularFile(experiments)) {
                    int protocol = JsonParser.parseString(Files.readString(experiments)).getAsJsonObject().get("protocol").getAsInt();
                    DataVersion version = versionOfProtocol(protocol);
                    if (version != null) {
                        newest.put(version, dir);
                    }
                }
            }
        }
        newest.forEach((version, dir) -> {
            if (behaviourDumps.containsKey(version)) {
                // the behaviour dump of the version has these too, and every other Script API property
                return;
            }
            Values<String> items = new Values<>();
            try (Reader reader = new InputStreamReader(new GZIPInputStream(Files.newInputStream(dir.resolve("dump.json.gz"))), StandardCharsets.UTF_8)) {
                JsonObject all = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("items");
                for (Map.Entry<String, JsonElement> item : all.entrySet()) {
                    JsonObject fields = item.getValue().getAsJsonObject();
                    items.put(ItemBehaviour.MAX_STACK_SIZE, item.getKey(), fields.get("max_stack").getAsInt());
                    items.put(ItemBehaviour.MAX_DAMAGE, item.getKey(), fields.has("max_durability") ? fields.get("max_durability").getAsInt() : 0);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            String bdsVersion = dir.getFileName().toString();
            captures.add(new Capture(Provenance.Source.SCRIPT_API, "Paletter data/bds/" + bdsVersion + "/dump.json.gz", "",
                version, "BDS " + bdsVersion, new Values<>(), items));
        });
    }

    private static List<Integer> bdsOrder(Path dir) {
        List<Integer> parts = new ArrayList<>();
        for (String part : dir.getFileName().toString().split("\\.")) {
            parts.add(part.chars().allMatch(Character::isDigit) && !part.isEmpty() ? Integer.parseInt(part) : -1);
        }
        return parts;
    }

    private static int compare(List<Integer> a, List<Integer> b) {
        for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
            int c = Integer.compare(a.get(i), b.get(i));
            if (c != 0) {
                return c;
            }
        }
        return Integer.compare(a.size(), b.size());
    }

    /** {@code blocks.json}, before October 2026 {@code block_properties.json}; no items. */
    void cloudburstData(GitHistory git) {
        walk(git, Provenance.Source.CLOUDBURST_DATA, List.of("blocks.json", "block_properties.json"), null);
    }

    /** {@code data/resources/unpacked/block_states_raw.json} and {@code items_raw.json} of the same commit. */
    void allay(GitHistory git) {
        walk(git, Provenance.Source.ALLAY_DATA, List.of("data/resources/unpacked/block_states_raw.json"),
            "data/resources/unpacked/items_raw.json");
    }

    /**
     * Reads the commits of a source newest first; the newest commit of each version wins. History before the first
     * commit that identifies no version after one that did is older than every bundled version and is not read.
     */
    private void walk(GitHistory git, Provenance.Source source, List<String> blockFiles, @Nullable String itemFile) {
        Set<DataVersion> found = new HashSet<>();
        for (GitHistory.Commit commit : git.commits(blockFiles.toArray(String[]::new))) {
            Values<Integer> blocks = null;
            String file = null;
            for (String candidate : blockFiles) {
                if (git.exists(commit, candidate)) {
                    String text = git.text(commit, candidate);
                    if (isBlockDump(text)) {
                        blocks = parse(() -> EndstoneDump.blocks(new StringReader(text)));
                        file = candidate;
                        break;
                    }
                }
            }
            if (blocks == null) {
                log.add(source + " " + commit.shortHash() + " (" + commit.subject() + "): no block dump");
                continue;
            }
            Identified identified = identify(blocks.ids);
            if (identified == null) {
                log.add(source + " " + commit.shortHash() + " " + commit.date() + " (" + commit.subject() + "): matches no bundled version");
                if (!found.isEmpty()) {
                    break;
                }
                continue;
            }
            String match = file + ", " + identified.describe();
            if (!found.add(identified.version())) {
                log.add(source + " " + commit.shortHash() + " " + commit.date() + " (" + commit.subject() + "): " + identified.version().name()
                    + ", older than the commit used");
                continue;
            }
            Values<String> items = itemFile != null && git.exists(commit, itemFile)
                ? EndstoneDump.items(new StringReader(git.text(commit, itemFile))) : new Values<>();
            captures.add(new Capture(source, git.reference(commit), commit.date(), identified.version(), match, blocks, items));
            log.add(source + " " + commit.shortHash() + " " + commit.date() + " (" + commit.subject() + "): " + identified.version().name() + ", " + match);
        }
    }

    private static boolean isBlockDump(String text) {
        try {
            return EndstoneDump.isBlockDump(new StringReader(text));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private interface Parse<T> {
        T get() throws IOException;
    }

    private static <T> T parse(Parse<T> parse) {
        try {
            return parse.get();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- Version identification ----

    record Identified(DataVersion version, double similarity, int onlyInDump, int onlyInPalette) {
        String describe() {
            return similarity == 1 ? "same block states" : String.format(java.util.Locale.ROOT,
                "%.4f of the block states (%d only in the dump, %d only in the palette)", similarity, onlyInDump, onlyInPalette);
        }
    }

    /** @return the bundled version whose block states are the dump's, or the most similar one above {@link #MIN_SIMILARITY} */
    @Nullable Identified identify(Set<Integer> hashes) {
        Identified best = null;
        for (Bundled version : bundled) {
            Set<Integer> palette = version.states().keySet();
            int common = (int) hashes.stream().filter(palette::contains).count();
            double similarity = (double) common / (hashes.size() + palette.size() - common);
            if (best == null || similarity > best.similarity()) {
                best = new Identified(version.version(), similarity, hashes.size() - common, palette.size() - common);
            }
        }
        return best != null && best.similarity() >= MIN_SIMILARITY ? best : null;
    }

    private @Nullable DataVersion versionOfProtocol(int protocol) {
        DataVersion result = null;
        for (Bundled version : bundled) {
            if (version.version().protocolVersion() <= protocol) {
                result = version.version();
            }
        }
        return result;
    }

    Bundled bundled(DataVersion version) {
        return bundled.stream().filter(b -> b.version().equals(version)).findFirst().orElseThrow();
    }

    // ---- Store ----

    /**
     * Stores the captures in application order: by version, and within a version the weakest source first, so the
     * strongest decides every id it covers and the others only fill the ids it lacks.
     */
    BehaviourStore build() {
        return build(null);
    }

    /**
     * @param previous the store written before, or null: the captures of its retired versions whose palettes are no longer
     *                 bundled are taken over as they are (they cannot be read again without the palette, and newer versions
     *                 inherit from them), and every version it retired stays retired
     */
    BehaviourStore build(@Nullable BehaviourStore previous) {
        if (previous != null) {
            carry(previous);
        }
        captures.sort(Comparator.comparing((Capture c) -> c.version())
            .thenComparing(c -> -c.source().ordinal()));
        List<DataVersion> versions = new ArrayList<>(bundled.stream().map(Bundled::version).toList());
        carriedOrder.keySet().stream().map(Capture::version).filter(v -> !versions.contains(v)).distinct().forEach(versions::add);
        BehaviourStore.Builder builder = new BehaviourStore.Builder(versions);
        List<Set<Integer>> coveredBlocks = new ArrayList<>();
        List<Set<String>> coveredItems = new ArrayList<>();
        for (Capture capture : captures) {
            List<Integer> carried = carriedOrder.get(capture);
            Set<Integer> blocks = covered(capture, carried != null ? new java.util.LinkedHashSet<>(carried) : bundled(capture.version()).states().keySet(),
                Capture::blocks);
            Set<String> items = covered(capture, carried != null ? capture.items().ids : bundled(capture.version()).items(), Capture::items);
            int index = builder.capture(capture.version(), capture.source(), capture.reference(), blocks, items);
            coveredBlocks.add(blocks);
            coveredItems.add(items);
            capture.blocks().byKey.forEach((key, values) -> builder.blocks(raw(key), index, restrict(values, blocks)));
            capture.items().byKey.forEach((key, values) -> builder.items(raw(key), index, restrict(values, items)));
        }
        marks(builder, coveredBlocks, Capture::blocks);
        marks(builder, coveredItems, Capture::items);
        for (CustomDefault custom : customDefaults) {
            builder.defaultOf(raw(custom.key()), custom.value(), custom.source(), custom.reference());
        }
        BehaviourStore store = builder.metadata(metadata()).build();
        if (previous != null) {
            for (String retired : previous.retired()) {
                if (store.versions().contains(retired)) {
                    store = store.retire(retired);
                }
            }
        }
        return store;
    }

    /** The captures taken over from the store before, with the order of the block states they covered there. */
    private final Map<Capture, List<Integer>> carriedOrder = new LinkedHashMap<>();
    /** The captures taken over, with their index in the store before ({@link #previous}). */
    private final Map<Capture, Integer> carriedFrom = new LinkedHashMap<>();
    private @Nullable BehaviourStore previous;

    /** Puts the disputes the store before had for a capture taken over, the other captures by their index here. */
    @SuppressWarnings("unchecked")
    private <I> void seed(Map<BehaviourKey<?>, Map<I, Map<Integer, Object>>> disputed, Capture capture, Values<I> own) {
        previous.disputesOf(carriedFrom.get(capture)).forEach((key, byId) -> byId.forEach((id, alternatives) -> {
            if (!own.byKey.getOrDefault(key, Map.of()).containsKey((I) id)) {
                return; // an id of the other kind (items vs. blocks)
            }
            alternatives.forEach((old, value) -> carriedFrom.entrySet().stream().filter(e -> e.getValue() == old.intValue()).findFirst()
                .ifPresent(e -> disputed.computeIfAbsent(key, k -> new LinkedHashMap<>()).computeIfAbsent((I) id, k -> new LinkedHashMap<>())
                    .put(captures.indexOf(e.getKey()), value)));
        }));
    }

    /**
     * Takes over the captures of the versions the store before retired whose palettes are no longer bundled: read back from
     * the store as the sources gave them, so they take part in the ranking, disputes and carries as before.
     */
    private void carry(BehaviourStore previous) {
        this.previous = previous;
        for (BehaviourStore.Capture old : previous.captures()) {
            String version = old.version().name();
            if (!previous.retired().contains(version) || bundled.stream().anyMatch(b -> b.version().name().equals(version))) {
                continue;
            }
            Values<Integer> blocks = new Values<>();
            previous.blockValues(old.index()).forEach((key, values) -> values.forEach((id, value) -> blocks.put(key, id, value)));
            Values<String> items = new Values<>();
            previous.itemValues(old.index()).forEach((key, values) -> values.forEach((id, value) -> items.put(key, id, value)));
            previous.notes(old.index()).forEach((key, notes) -> notes.forEach((id, note) -> {
                if (id instanceof Integer hash) {
                    blocks.postProcessed(key, hash, note);
                    blocks.reportsPostProcessing.add(key);
                } else {
                    items.postProcessed(key, (String) id, note);
                    items.reportsPostProcessing.add(key);
                }
            }));
            Capture capture = new Capture(old.source(), old.reference(), "", old.version(), "taken over from " + BehaviourGenerator.CAPTURES
                + " (retired " + version + ")", blocks, items);
            captures.add(capture);
            carriedOrder.put(capture, java.util.Arrays.stream(old.order()).boxed().toList());
            carriedFrom.put(capture, old.index());
        }
    }

    /** Capture {@code i} of {@link #captures} is capture {@code i} of the builder. */
    private <I> void marks(BehaviourStore.Builder builder, List<Set<I>> covered, java.util.function.Function<Capture, Values<I>> values) {
        int n = captures.size();
        // Own observations: [capture] -> key -> id -> (alternative capture -> its value), and -> note
        List<Map<BehaviourKey<?>, Map<I, Map<Integer, Object>>>> disputes = new ArrayList<>();
        List<Map<BehaviourKey<?>, Map<I, String>>> notes = new ArrayList<>();
        for (int a = 0; a < n; a++) {
            Map<BehaviourKey<?>, Map<I, Map<Integer, Object>>> disputed = new LinkedHashMap<>();
            Map<BehaviourKey<?>, Map<I, String>> noted = new LinkedHashMap<>();
            disputes.add(disputed);
            notes.add(noted);
            Capture capture = captures.get(a);
            Values<I> own = values.apply(capture);
            int self = a;
            own.postProcessed.forEach((key, byId) -> byId.forEach((id, note) -> {
                if (covered.get(self).contains(id) && own.byKey.getOrDefault(key, Map.of()).containsKey(id)) {
                    noted.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(id, note);
                }
            }));
            if (carriedFrom.containsKey(capture)) {
                // Taken over: its disputes are the store's, which the sources can no longer be asked for
                seed(disputed, capture, own);
                continue;
            }
            if (!capture.source().thirdParty()) {
                continue;
            }
            for (int b = 0; b < n; b++) {
                Capture other = captures.get(b);
                if (b == a || !other.version().equals(capture.version()) || !other.source().thirdParty()
                    || other.source().ordinal() <= capture.source().ordinal()) {
                    continue;
                }
                Values<I> weaker = values.apply(other);
                int alternative = b;
                own.byKey.forEach((key, byId) -> {
                    Map<I, Object> theirs = weaker.byKey.get(key);
                    if (theirs == null) {
                        return;
                    }
                    byId.forEach((id, value) -> {
                        Object alt = theirs.get(id);
                        // The capture must decide the id: no stronger capture of the version has the key for it (a
                        // direct one would settle it: the sources are only cross-checked then)
                        if (alt != null && !alt.equals(value) && covered.get(self).contains(id) && !strongerHas(capture, key, id, values)) {
                            disputed.computeIfAbsent(key, k -> new LinkedHashMap<>()).computeIfAbsent(id, k -> new LinkedHashMap<>())
                                .put(alternative, alt);
                        }
                    });
                });
            }
        }
        // Carry: a source's value that no other source of its version could be checked against, and that is the same
        // as in a version where it was disputed or post-processed, is disputed / post-processed in the same way. Only
        // what a source's capture itself observed is carried, never what was carried: applied after the loop
        List<Runnable> carried = new ArrayList<>();
        for (int a = 0; a < n; a++) {
            int self = a;
            Capture capture = captures.get(a);
            if (!capture.source().thirdParty()) {
                continue;
            }
            Values<I> own = values.apply(capture);
            for (Map.Entry<BehaviourKey<?>, Map<I, Object>> entry : own.byKey.entrySet()) {
                BehaviourKey<?> key = entry.getKey();
                for (Map.Entry<I, Object> value : entry.getValue().entrySet()) {
                    I id = value.getKey();
                    if (!covered.get(a).contains(id)) {
                        continue;
                    }
                    if (!checkedAgainstAnother(a, key, id, values)) {
                        for (int c : nearest(a)) {
                            Map<Integer, Object> alts = disputes.get(c).getOrDefault(key, Map.of()).get(id);
                            if (alts != null && Objects.equals(values.apply(captures.get(c)).byKey.get(key).get(id), value.getValue())) {
                                carried.add(() -> disputes.get(self).computeIfAbsent(key, k -> new LinkedHashMap<>())
                                    .computeIfAbsent(id, k -> new LinkedHashMap<>()).putAll(alts));
                                break;
                            }
                        }
                    }
                    if (!own.reportsPostProcessing.contains(key) && !notes.get(a).getOrDefault(key, Map.of()).containsKey(id)) {
                        for (int c : nearest(a)) {
                            String note = notes.get(c).getOrDefault(key, Map.of()).get(id);
                            if (note != null && Objects.equals(values.apply(captures.get(c)).byKey.get(key).get(id), value.getValue())) {
                                String carriedNote = note + " (carried from " + captures.get(c).version().name() + ": the value is the same)";
                                carried.add(() -> notes.get(self).computeIfAbsent(key, k -> new LinkedHashMap<>()).put(id, carriedNote));
                                break;
                            }
                        }
                    }
                }
            }
        }
        carried.forEach(Runnable::run);
        emit(builder, disputes, notes);
    }

    private <I> boolean strongerHas(Capture capture, BehaviourKey<?> key, I id, java.util.function.Function<Capture, Values<I>> values) {
        for (Capture other : captures) {
            if (other != capture && other.version().equals(capture.version()) && other.source().ordinal() < capture.source().ordinal()
                && values.apply(other).byKey.getOrDefault(key, Map.of()).containsKey(id)) {
                return true;
            }
        }
        return false;
    }

    /** @return true if another third-party capture of the version has a value for the key and id, equal or not */
    private <I> boolean checkedAgainstAnother(int a, BehaviourKey<?> key, I id, java.util.function.Function<Capture, Values<I>> values) {
        Capture capture = captures.get(a);
        for (int b = 0; b < captures.size(); b++) {
            Capture other = captures.get(b);
            if (b != a && other.version().equals(capture.version()) && other.source().thirdParty()
                && values.apply(other).byKey.getOrDefault(key, Map.of()).containsKey(id)) {
                return true;
            }
        }
        return false;
    }

    /** @return the other captures of the source of capture {@code a}, the nearest version first, older before newer */
    private List<Integer> nearest(int a) {
        Capture capture = captures.get(a);
        int at = versionIndex(capture.version());
        List<Integer> same = new ArrayList<>();
        for (int c = 0; c < captures.size(); c++) {
            if (c != a && captures.get(c).source() == capture.source()) {
                same.add(c);
            }
        }
        same.sort(Comparator.comparingInt((Integer c) -> Math.abs(versionIndex(captures.get(c).version()) - at))
            .thenComparingInt(c -> versionIndex(captures.get(c).version())));
        return same;
    }

    /** @return the position of a version among the bundled ones and those of captures taken over, oldest first */
    private int versionIndex(DataVersion version) {
        List<DataVersion> all = new ArrayList<>(bundled.stream().map(Bundled::version).toList());
        carriedOrder.keySet().stream().map(Capture::version).filter(v -> !all.contains(v)).distinct().forEach(all::add);
        all.sort(null);
        int index = all.indexOf(version);
        if (index < 0) {
            throw new IllegalArgumentException(version.toString());
        }
        return index;
    }

    private <I> void emit(BehaviourStore.Builder builder, List<Map<BehaviourKey<?>, Map<I, Map<Integer, Object>>>> disputes,
                          List<Map<BehaviourKey<?>, Map<I, String>>> notes) {
        for (int a = 0; a < disputes.size(); a++) {
            int capture = a;
            disputes.get(a).forEach((key, byId) -> {
                Map<Integer, Map<I, Object>> byAlternative = new TreeMap<>();
                byId.forEach((id, alts) -> alts.forEach((alt, value) ->
                    byAlternative.computeIfAbsent(alt, k -> new LinkedHashMap<>()).put(id, value)));
                byAlternative.forEach((alt, values) -> builder.dispute(raw(key), capture, alt, values));
            });
            notes.get(a).forEach((key, byId) -> {
                Map<String, List<I>> byNote = new TreeMap<>();
                byId.forEach((id, note) -> byNote.computeIfAbsent(note, k -> new ArrayList<>()).add(id));
                byNote.forEach((note, ids) -> builder.postProcessed(key, capture, ids, note));
            });
        }
    }

    /**
     * @return what the file says about how it was generated: the command, the ranking, and every capture with its
     * repository, licence and commit. No timestamps, so the same inputs give the same file.
     */
    private NbtMap metadata() {
        List<NbtMap> sources = new ArrayList<>();
        for (Capture capture : captures) {
            sources.add(NbtMap.builder()
                .putString("source", capture.source().name())
                .putString("kind", capture.source().thirdParty() ? "third-party dump of BDS" : "Paletter capture of BDS")
                .putString("what", describe(capture.source()))
                .putString("reference", capture.reference())
                .putString("version", capture.version().name())
                .putString("date", capture.date())
                .putString("identified_by", capture.match())
                .build());
        }
        return NbtMap.builder()
            .putString("command", COMMAND)
            .putString("reproducible", "The same sources at the same commits give the same bytes: no timestamps, ordered output")
            .putString("ranking", "Direct BDS evidence (native capture, Script API, behaviour probe, wire) > CloudburstMC/Data > Allay")
            .putList("bundled_versions", org.cloudburstmc.nbt.NbtType.STRING, bundled.stream().map(b -> b.version().name()).toList())
            .putList("sources", org.cloudburstmc.nbt.NbtType.COMPOUND, sources)
            .putInt("custom_defaults", customDefaults.size())
            .build();
    }

    static String describe(Provenance.Source source) {
        return switch (source) {
            case CLOUDBURST_DATA -> "https://github.com/CloudburstMC/Data (Apache-2.0): native BDS dump; post-processes some values (shapeSource)";
            case ALLAY_DATA -> "https://github.com/AllayMC/Allay data/ (MIT): raw Endstone DevTools dump of BDS";
            case NATIVE -> "Paletter data/bds: BDS members dumped by a native mod (native.json)";
            case SCRIPT_API -> "Paletter data/bds: BDS Script API dumps (behaviour-dump.json.gz; dump.json.gz before)";
            case BDS_PROBE -> "Paletter data/bds: experiments on BDS (behaviour-probe): door collision, climbing";
            default -> source.name();
        };
    }

    /**
     * @return the ids of the palette the capture covers, without those a stronger capture of the same version covers
     * with every key of this one (they would never decide anything), in palette order
     */
    private <I> Set<I> covered(Capture capture, Set<I> palette, java.util.function.Function<Capture, Values<I>> values) {
        Set<I> ids = new java.util.LinkedHashSet<>(palette); // palette order
        ids.retainAll(values.apply(capture).ids);
        for (Capture stronger : captures) {
            if (stronger.version().equals(capture.version()) && stronger.source().ordinal() < capture.source().ordinal()
                && values.apply(stronger).byKey.keySet().containsAll(values.apply(capture).byKey.keySet())) {
                ids.removeAll(values.apply(stronger).ids);
            }
        }
        return ids;
    }

    @SuppressWarnings("unchecked")
    private static BehaviourKey<Object> raw(BehaviourKey<?> key) {
        return (BehaviourKey<Object>) key;
    }

    private static <I> Map<I, Object> restrict(Map<I, Object> values, Set<I> ids) {
        Map<I, Object> result = new LinkedHashMap<>();
        values.forEach((id, value) -> {
            if (ids.contains(id)) {
                result.put(id, value);
            }
        });
        return result;
    }
}
