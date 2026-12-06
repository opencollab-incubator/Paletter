package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.tools.pipeline.UpdateContext;
import dev.opencollab.paletter.tools.verify.Report;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.capture.bds.BdsDump;
import dev.opencollab.paletter.tools.acquire.BdsServer;
import dev.opencollab.paletter.tools.acquire.CapturePlatform;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.capture.client.GiveCapture;
import dev.opencollab.paletter.tools.capture.client.LevelDat;
import dev.opencollab.paletter.tools.capture.client.NetherNet;
import dev.opencollab.paletter.tools.capture.client.PaletteIds;
import dev.opencollab.paletter.tools.verify.OrderingCheck;
import dev.opencollab.paletter.tools.capture.addon.FixedAddons;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.capture.client.Capture;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The server runs: the vanilla, experiment and creative order probe worlds, each captured over the network (hashed and
 * sequential block ids). The add-on world of the spec capture is {@link SpecCapture}'s.
 */
public final class CaptureStage {
    private static final String VANILLA_WORLD = "paletter_vanilla";
    private static final String CAPTURE_PACK = "paletter_capture";
    private static final String GIVE_WORLD = "paletter_give";
    private static final String CREATIVE_WORLD = "paletter_creative";
    private static final String PALETTE_WORLD = "paletter_palette";

    private final UpdateContext ctx;
    private final ReferencePalette palette;

    public CaptureStage(UpdateContext ctx) {
        this.ctx = ctx;
        this.palette = new ReferencePalette(ctx);
    }

    public void captures(Path server, Path work, BdsDump dump, Runs runs) throws Exception {
        InetSocketAddress address = new InetSocketAddress("127.0.0.1", ctx.port);
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("level-type", "FLAT");
        properties.put("level-seed", "0");
        properties.put("gamemode", "creative");
        properties.put("server-port", String.valueOf(ctx.port));
        properties.put("server-portv6", String.valueOf(ctx.port + 1));
        properties.put("transport", "raknet");
        properties.put("enable-lan-visibility", "false");
        properties.put("online-mode", "false");
        properties.put("allow-list", "false");
        properties.put("view-distance", "4");
        properties.put("content-log-console-output-enabled", "true");
        properties.put("content-log-level", "warning");

        // Vanilla world
        freshWorld(server, VANILLA_WORLD, null);
        properties.put("level-name", VANILLA_WORLD);
        properties.put("block-network-ids-are-hashes", "true");
        properties.put("enable-lan-visibility", "true"); // otherwise the RakNet pong does not carry the protocol
        BdsServer.configure(server, properties);
        properties.put("enable-lan-visibility", "false");
        List<String> network = null;
        try (BdsServer bds = new BdsServer(server, false)) {
            bds.start(work.resolve("bds-vanilla.log"));
            bds.awaitStarted(ctx.timeout);
            Capture.Reachable reachable = Capture.reachable(bds, address, 20);
            boolean raknet = reachable != null && !reachable.netherNet();
            if (reachable == null) {
                network = bds.lines(line -> line.contains("Accepting clients") || line.contains("supported, port")
                    || line.contains("NetherNet"));
            } else {
                runs.netherNet = reachable.netherNet();
                runs.protocol = reachable.requireProtocol();
                ctx.report.header.put("Protocol", runs.protocol + (raknet ? " (RakNet pong: " : " (NetherNet LAN discovery: ")
                    + reachable.status() + ")");
                ctx.report.header.put("Transport", raknet ? "RakNet" : "NetherNet (HTTP signaling on server-port, WebRTC; "
                    + "self signed identity bound to the login chain)");
                runs.existing = ctx.against != null ? ctx.containingVersion(runs.protocol) : ctx.bundledName(runs.protocol, runs.bdsVersion);
                runs.reference = palette.reference(runs.existing, dump, runs);
                Capture.Summary summary = capture(address, runs, work.resolve("vanilla"), null, "vanilla capture");
                runs.vanilla = work.resolve("vanilla");
                // Toggles start game reports for a world without any are part of vanilla (1.26.70 previews:
                // data_driven_vanilla_blocks_and_items), not toggles to attribute
                runs.experiments.alwaysOn = summary.enabledExperiments();
                if (!runs.experiments.alwaysOn.isEmpty()) {
                    ctx.report.check(Report.Status.INFO, "Experiments: always on", runs.experiments.alwaysOn.size() + " toggles on in a world without experiments: treated as vanilla");
                    ctx.report.evidence("Toggles", runs.experiments.alwaysOn.stream().map(toggle -> "- `" + toggle + "`").toList());
                }
                hashCheck("vanilla", summary);
            }
        }
        if (network != null) {
            ctx.report.check(Report.Status.FAIL, "Network capture", Capture.NO_PROTOCOL + " (port " + ctx.port + ")");
            ctx.report.evidence("Network lines of the server", List.of("```", String.join("\n", network), "```"));
            return;
        }
        properties.put("block-network-ids-are-hashes", "false");
        BdsServer.configure(server, properties);
        try (BdsServer bds = new BdsServer(server, false)) {
            bds.start(work.resolve("bds-vanilla-sequential.log"));
            bds.awaitStarted(ctx.timeout);
            capture(address, runs, work.resolve("vanilla-sequential"), null, "vanilla capture (sequential ids)");
        }
        gives(server, work, address, runs, properties);

        // Experiments: discover the toggles, verify them, capture what each one adds
        runs.experiments.current = ExperimentDiscovery.recordedCurrent(ctx.bdsData, ctx.buildDirectory.getFileName().toString(),
            ExperimentDiscovery.previewProtocols(ctx.resources, ctx.preview));
        if (ctx.options.experiments() != null) {
            runs.experiments.source = "--experiments";
            runs.experiments.current = ctx.options.experiments().stream().sorted().toList();
        }
        try {
            new ExperimentStage(ctx, this).experiments(server, work, address, dump, runs, properties);
        } catch (Exception e) {
            ctx.report.fail("Experiments", e);
            ctx.report.action("check the toggles: the spec add-on world uses " + runs.experiments.current + " (" + runs.experiments.source + ")");
        }

        // Creative order probe: every kind of menu category placement, no experiments; hashed and sequential ids
        Path creativePack = work.resolve("creative-pack");
        FixedAddons.writeCreative(creativePack, runs.formatVersion);
        freshWorld(server, CREATIVE_WORLD, creativePack);
        properties.put("level-name", CREATIVE_WORLD);
        properties.put("block-network-ids-are-hashes", "true");
        BdsServer.configure(server, properties);
        try (BdsServer bds = new BdsServer(server, false)) {
            bds.start(work.resolve("bds-creative.log"));
            bds.awaitStarted(ctx.timeout);
            Capture.Summary summary = capture(address, runs, work.resolve("creative"), work.resolve("creative/custom"),
                "creative order probe capture");
            runs.creative = work.resolve("creative");
            hashCheck("creative order probe", summary);
        }
        properties.put("block-network-ids-are-hashes", "false");
        BdsServer.configure(server, properties);
        try (BdsServer bds = new BdsServer(server, false)) {
            bds.start(work.resolve("bds-creative-sequential.log"));
            bds.awaitStarted(ctx.timeout);
            capture(address, runs, work.resolve("creative-sequential"), null, "creative order probe capture (sequential ids)");
        }
        paletteIds(server, work, address, runs, properties);

        OrderingCheck ordering = new OrderingCheck();
        ordering.bundledOrder("reference palette " + runs.reference.version().name(), runs.reference.blockStates());
        ordering.sequential("vanilla", work.resolve("vanilla"), work.resolve("vanilla-sequential"));
        ordering.sequential("creative order probe", work.resolve("creative"), work.resolve("creative-sequential"));
        ordering.customBlockIds("creative order probe", work.resolve("creative"));
        if (runs.paletteIds != null) {
            // The whole palette, the states within each block too; SequentialIdsTest holds the committed captures to the bundled data
            PaletteIds.Comparison comparison = PaletteIds.compare(runs.reference.blockStates(), PaletteIds.read(runs.paletteIds));
            String palette = "the reference palette " + runs.reference.version().name();
            ctx.report.check(Report.Status.INFO, "Sequential ids (palette probe)", (comparison.wrong().isEmpty()
                ? "every block in the order of " + palette
                : comparison.wrong().size() + " blocks differ from " + palette)
                + "; " + comparison.offset().size() + " shifted, " + comparison.otherBlocks().size() + " not in it");
            if (!comparison.otherBlocks().isEmpty()) {
                ctx.report.evidence("Blocks the palette lacks", comparison.otherBlocks().stream().map(block -> "- `" + block + "`").toList());
            }
            if (!comparison.wrong().isEmpty()) {
                ctx.report.evidence("Blocks whose sequential ids differ from " + palette,
                    comparison.wrong().stream().limit(200).map(line -> "- " + line).toList());
            }
        }
        ordering.passes.forEach(pass -> ctx.report.check(Report.Status.PASS, "Block numbering", pass));
        // A history check numbers against the bundled data version of its window, which may lack states of this build and
        // of the build it is checked against alike: the states themselves are compared through the Script API dump
        ordering.failures.forEach(failure -> {
            if (ctx.against != null) {
                ctx.report.check(Report.Status.INFO, "Block numbering", failure + " (against bundled " + runs.reference.version().name()
                    + "; block states are compared through the Script API dump)");
                ctx.report.notCompared.add("Block numbering: " + failure + " (against bundled " + runs.reference.version().name()
                    + "); the block states themselves are compared through the Script API dump");
            } else {
                ctx.report.check(Report.Status.FAIL, "Block numbering", failure);
            }
        });
        if (!ordering.withinBlockOrder.isEmpty()) {
            ctx.report.decision("Block palette: " + ordering.withinBlockOrder.size() + " creative states of generated blocks sit elsewhere "
                + "within their block than generated; fix the state order of those blocks before importing", "States",
                ordering.withinBlockOrder.stream().map(state -> "- " + state).toList());
        }
    }

    /**
     * A start of its own for the palette probe ({@link PaletteIds}): sequential ids, the build's current toggles on (their blocks are
     * numbered too), the probe's script places every state next to the client, which stays until the script is done. Only ever INFO:
     * the ids are checked against the reference palette here and against the bundled data by a test, and a failure here does not fail
     * the run.
     */
    private void paletteIds(Path server, Path work, InetSocketAddress address, Runs runs, Map<String, String> properties) {
        Map<String, String> own = new LinkedHashMap<>(properties);
        own.put("level-name", PALETTE_WORLD);
        own.put("block-network-ids-are-hashes", "false");
        List<String> toggles = runs.experiments.current;
        try {
            Path pack = work.resolve("palette-pack");
            BdsDistribution.deleteRecursively(pack);
            copyTree(ctx.root.resolve(Layout.PALETTE_PROBE_ADDON), pack.resolve("behavior_pack"));
            freshWorld(server, PALETTE_WORLD, pack);
            BdsServer.configure(server, own);
            if (!toggles.isEmpty()) {
                // BDS writes the world's level.dat at its first start; the toggles go into it before the probe's start
                try (BdsServer bds = new BdsServer(server, false)) {
                    bds.start(work.resolve("bds-palette-create.log"));
                    bds.awaitStarted(ctx.timeout);
                }
                LevelDat.enableExperiments(server.resolve("worlds").resolve(PALETTE_WORLD).resolve("level.dat"), toggles);
            }
            try (BdsServer bds = new BdsServer(server, false)) {
                bds.start(work.resolve("bds-palette.log"));
                bds.awaitStarted(ctx.timeout);
                Map<String, Integer> updates = Capture.blockUpdates(address, runs.protocol, runs.netherNet,
                    () -> bds.sawLine(line -> line.contains(PaletteIds.MARKER + "-DONE") || line.contains(PaletteIds.MARKER + "-FAILED")), 600);
                List<String> failed = bds.lines(line -> line.contains(PaletteIds.MARKER + "-FAILED"));
                if (!failed.isEmpty() || !bds.sawLine(line -> line.contains(PaletteIds.MARKER + "-DONE"))) {
                    throw new IOException(failed.isEmpty() ? "the probe printed no " + PaletteIds.MARKER + "-DONE" : failed.getFirst().strip());
                }
                PaletteIds.Result result = PaletteIds.pair(bds.lines(line -> line.contains(PaletteIds.MARKER + " ")
                    || line.contains(PaletteIds.MARKER + "-UNSETTLED ")), updates);
                Path file = work.resolve("palette").resolve(PaletteIds.FILE);
                PaletteIds.write(file, PaletteIds.render(runs.bdsVersion, runs.protocol, toggles, result));
                runs.paletteIds = file;
                ctx.report.check(Report.Status.INFO, "Sequential ids (palette probe)", result.ids().size() + " states observed, "
                    + result.notObserved().size() + " not (their cell changed, or no block update)");
                ctx.report.evidence("Toggles", toggles.stream().map(toggle -> "- `" + toggle + "`").toList());
            }
        } catch (Exception e) {
            ctx.report.check(Report.Status.INFO, "Sequential ids (palette probe)", "not captured: " + e);
        }
    }

    private static void copyTree(Path source, Path target) throws IOException {
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.toList()) {
                Path copy = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(copy);
                } else {
                    Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /**
     * A start of its own for {@code /give} ({@link GiveCapture}): the player has to run commands there, which the vanilla start, the
     * reference of the palette and of start game, does not allow. The settings stay local to this start; a failure is only INFO.
     */
    private void gives(Path server, Path work, InetSocketAddress address, Runs runs, Map<String, String> properties) {
        Map<String, String> own = new LinkedHashMap<>(properties);
        own.put("level-name", GIVE_WORLD);
        own.put("default-player-permission-level", "operator");
        own.put("allow-cheats", "true");
        own.put("block-network-ids-are-hashes", "true");
        try {
            freshWorld(server, GIVE_WORLD, null);
            BdsServer.configure(server, own);
            try (BdsServer bds = new BdsServer(server, false)) {
                bds.start(work.resolve("bds-give.log"));
                bds.awaitStarted(ctx.timeout);
                capture(address, runs, work.resolve("give"), null, "block item capture (/give)", true);
                runs.give = work.resolve("give");
            }
        } catch (Exception e) {
            ctx.report.check(Report.Status.INFO, "Block items (/give)", "not captured: " + e);
        } finally {
            // server.properties keeps what this start wrote: the next starts write the defaults again
            properties.put("default-player-permission-level", "member");
            properties.put("allow-cheats", "false");
        }
    }

    Capture.Summary capture(InetSocketAddress address, Runs runs, Path out, Path customOut, String what) throws Exception {
        return capture(address, runs, out, customOut, what, false);
    }

    Capture.Summary capture(InetSocketAddress address, Runs runs, Path out, Path customOut, String what, boolean give) throws Exception {
        Capture.Summary summary = Capture.capture(address, runs.protocol, runs.reference, runs.bdsVersion, CapturePlatform.host(), out, customOut,
            give ? 300 : 90, runs.netherNet, give);
        ctx.report.check(Report.Status.PASS, what, (summary.blockNetworkIdsHashed() ? "hashed" : "sequential") + " block ids; protocol "
            + summary.protocol() + (summary.nativeCodec() ? "" : ", decoded with the " + summary.codecProtocol() + " codec"));
        if (ctx.report.versionLine == null) {
            // Once: every capture of the run decodes with the same codec
            ctx.report.versionLine = versionLine(runs.bdsVersion, summary.protocol(), summary.codecProtocol());
            if (!summary.nativeCodec()) {
                runs.codecProtocol = summary.codecProtocol();
            }
        }
        return summary;
    }

    /** The first line of the report: the build, its protocol and the codec the captures were decoded with. */
    public static String versionLine(String build, int protocol, int codecProtocol) {
        return "Version " + build + " · protocol " + protocol + " · Cloudburst codec used: " + codecProtocol
            + (protocol == codecProtocol ? "" : " (newer codec missing)");
    }

    void hashCheck(String label, Capture.Summary summary) {
        if (!summary.traitStatesUnknown().isEmpty()) {
            // BDS accepts enabled_states values the docs name no state for; the inference derives their states from BDS's
            // block states and checks them against the hashes BDS sent for these blocks
            ctx.report.check(Report.Status.INFO, "Trait states (" + label + ")", "BDS accepts enabled_states the trait state table "
                + "has no states for yet, " + summary.traitStatesUnknown() + ": their blocks' creative block ids are checked by the mapping "
                + "inference (TraitStateTable), not here");
            ctx.report.action("infer the mappings and run :tools:generateComponentApi (the trait state table gains "
                + summary.traitStatesUnknown() + ")");
        }
        if (!summary.traitStatesUnsupportedBlocks().isEmpty()) {
            // BDS's own data defines no state set for these values in this protocol (BDS 1.26.36.1's sixteen_way_rotation): Paletter
            // leaves them out, so the states of these blocks are not Paletter's to check; the inference checked BDS's hashes
            ctx.report.check(Report.Status.INFO, "Trait states (" + label + ")", "the creative block ids of "
                + summary.traitStatesUnsupportedBlocks().size() + " blocks are unverified: the trait state table marks enabled_states "
                + "unsupported in protocol " + summary.protocol() + ", " + summary.traitStatesUnsupported() + "; blocks: "
                + summary.traitStatesUnsupportedBlocks());
            ctx.report.notCompared.add("Block hashes (" + label + "): the creative block ids of " + summary.traitStatesUnsupportedBlocks().size()
                + " blocks with enabled_states the trait state table marks unsupported in protocol " + summary.protocol());
        }
        if (!summary.experimentBlocksUnverified().isEmpty()) {
            // The bundled data version marks these blocks as experiment content but has no states for them
            ctx.report.check(Report.Status.INFO, "Experiment block hashes (" + label + ")", "the creative block ids of "
                + summary.experimentBlocksUnverified().size() + " experiment blocks are unverified: the reference palette marks them "
                + "as experiment content without states: " + summary.experimentBlocksUnverified());
            ctx.report.notCompared.add("Block hashes (" + label + "): the creative block ids of " + summary.experimentBlocksUnverified().size()
                + " experiment blocks the reference palette has no states for");
        }
        if (summary.unresolvedHashes() == 0) {
            ctx.report.check(Report.Status.PASS, "Block hashes (" + label + ")", "all " + summary.resolvedHashes()
                + " creative block ids are FNV-1a 32 hashes of palette states");
        } else if (ctx.against != null) {
            // A history check: the bundled data version of the window lacks states this build sends (and maybe the build it
            // is checked against too); the states themselves are compared through the Script API dump
            ctx.report.check(Report.Status.INFO, "Block hashes (" + label + ")", summary.unresolvedHashes() + " creative block ids match no "
                + "state of the reference palette (" + summary.resolvedHashes() + " do): this build has states the bundled data version "
                + "lacks; block states are compared through the Script API dump");
            ctx.report.notCompared.add("Block hashes (" + label + "): " + summary.unresolvedHashes() + " creative block ids match no state "
                + "of the bundled data version; the block states themselves are compared through the Script API dump");
        } else {
            ctx.report.check(Report.Status.FAIL, "Block hashes (" + label + ")", summary.unresolvedHashes() + " creative block ids match no "
                + "palette state (" + summary.resolvedHashes() + " do): the palette lacks states this version has; by the item of their "
                + "creative stack: " + summary.unresolvedBlocks());
            ctx.report.action("add those states to the palette (`creativeBlockIdsUnresolved` in capture.json)");
        }
    }

    void freshWorld(Path server, String world, Path addon) throws IOException {
        Path directory = server.resolve("worlds").resolve(world);
        BdsDistribution.deleteRecursively(directory);
        Files.createDirectories(directory);
        if (addon == null) {
            return;
        }
        String[] packs = {"behavior", "resource"};
        for (String kind : packs) {
            Path source = addon.resolve(kind + "_pack");
            Path target = server.resolve(kind + "_packs").resolve(CAPTURE_PACK);
            BdsDistribution.deleteRecursively(target);
            if (!Files.isDirectory(source)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(source)) {
                for (Path file : files.toList()) {
                    Path copy = target.resolve(source.relativize(file).toString());
                    if (Files.isDirectory(file)) {
                        Files.createDirectories(copy);
                    } else {
                        Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            JsonObject header = JsonParser.parseString(Files.readString(source.resolve("manifest.json")))
                .getAsJsonObject().getAsJsonObject("header");
            Files.writeString(directory.resolve("world_" + kind + "_packs.json"), "[{\"pack_id\": \""
                + header.get("uuid").getAsString() + "\", \"version\": " + header.get("version") + "}]\n");
        }
    }

    /** Whether start game reported exactly the requested toggles; retired ones are kept but never streamed. */
    void appliedCheck(ExperimentRun run, String what, List<String> requested, Capture.Summary summary) {
        List<String> echoed = summary.enabledExperiments().stream().filter(t -> !run.alwaysOn.contains(t)).toList();
        List<String> retired = run.retired;
        List<String> expected = requested.stream().filter(t -> !retired.contains(t)).sorted().toList();
        boolean ok = echoed.equals(expected);
        ctx.report.check(ok ? Report.Status.PASS : Report.Status.FAIL, "Experiments applied (" + what + ")",
            ok ? (echoed.size() > 2 ? "start game reports all " + echoed.size() + " toggles" : "start game reports " + echoed) : "requested " + expected + ", start game reports " + echoed
                + (requested.stream().anyMatch(t -> !echoed.contains(t)) ? " (BDS dropped or retired toggles)" : ""));
    }
}
