package dev.opencollab.paletter.tools.verify.whitebox;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxCoverage.Gap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * What {@code update} does with a build's binary: the facts, whether they pass {@link WhiteboxChecks}, what changed
 * against the build before, and which coverage gaps are new. Nothing is written; {@code update} stages the files.
 *
 * @param problems what the self-checks found; when there is any, the facts are not to be used and nothing else is set
 * @param changes the diff to the build before: {@code !} lines change the serialisation, {@code ~} lines only the code
 * @param open the {@code !} changes that no capture of the build covers, for the table of the report
 * @param coverage the report of {@code whitebox-coverage}, or null if the build has no captures yet
 * @param newGaps the gaps of the build that the committed report of the build (or the one before) does not list
 */
public record WhiteboxRun(JsonObject facts, List<String> problems, List<String> changes, List<WhiteboxAttention.Row> open, String coverage, List<Gap> gaps, List<Gap> newGaps) {
    public static WhiteboxRun of(Path binary, Path root, String build) throws IOException {
        Path bds = root.resolve(Layout.BDS);
        Path buildData = bds.resolve(build);
        JsonObject facts = Whitebox.discover(binary, build);
        Path previousFile = Layout.previousBuildWith(bds, build, Whitebox.FILE);
        JsonObject previous = previousFile == null ? null : Whitebox.parse(previousFile);
        boolean captured = Files.isDirectory(buildData);
        WhiteboxCoverage.Captured captures = captured ? WhiteboxCoverage.captured(buildData) : new WhiteboxCoverage.Captured();
        List<String> problems = WhiteboxChecks.problems(facts, previous, captures);
        if (!problems.isEmpty()) {
            return new WhiteboxRun(null, problems, List.of(), List.of(), null, List.of(), List.of());
        }
        List<WhiteboxDiff.Change> diff = previous == null ? List.of() : WhiteboxDiff.changes(previous, facts);
        List<String> changes = diff.stream().map(WhiteboxDiff.Change::line).toList();
        JsonObject mappings = JsonParser.parseString(Files.readString(root.resolve(Layout.MODEL).resolve("mappings.json"))).getAsJsonObject();
        List<WhiteboxAttention.Row> open = WhiteboxAttention.open(diff, captures, mappings, build);
        if (!captured) {
            return new WhiteboxRun(facts, problems, changes, open, null, List.of(), List.of());
        }
        List<Gap> gaps = WhiteboxCoverage.gaps(facts, captures, mappings);
        Path report = Files.isRegularFile(buildData.resolve(WhiteboxCoverage.FILE)) || previousFile == null
            ? buildData.resolve(WhiteboxCoverage.FILE) : previousFile.resolveSibling(WhiteboxCoverage.FILE);
        Set<Gap> known = WhiteboxCoverage.read(report);
        return new WhiteboxRun(facts, problems, changes, open, WhiteboxCoverage.report(build, gaps), gaps, gaps.stream().filter(gap -> !known.contains(gap)).toList());
    }
}
