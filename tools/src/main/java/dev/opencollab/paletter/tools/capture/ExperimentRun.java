package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.internal.data.ExperimentContent;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** What the experiment step found; see docs/data-pipeline.md, "Experiments". */
public final class ExperimentRun {
    /** discovered, --experiments, or fallback (discovery failed) */
    public String source = "fallback";
    public int candidates;
    public Set<String> uiKeys = new TreeSet<>();
    public Map<String, String> displayNames = new TreeMap<>();
    public Map<String, String> uiKeyOf = new TreeMap<>();
    /** Toggles BDS kept in level.dat (current and retired); empty when not discovered. */
    List<String> accepted = List.of();
    /** Codes of the "Experiment(s) active" line of the discovery start. */
    List<String> activeCodes;
    /** Toggles start game streamed: what the spec add-on world and the attribution use.
     * Until discovery has run: the current toggles of the newest committed record ({@link ExperimentDiscovery#recordedCurrent}). */
    public List<String> current = List.of();
    public List<String> retired = List.of();
    /** Toggles start game reports for a world without any: part of vanilla, never attributed. */
    public List<String> alwaysOn = List.of();
    public Map<String, String> codes = new TreeMap<>();
    public ExperimentAttribution.Diff all;
    public Map<String, ExperimentAttribution.Diff> each = new TreeMap<>();
    public Map<String, ExperimentContent> content = new TreeMap<>();
    /** Per toggle, the items of {@code itemsChanged} as the capture with the toggle has them ({@link ExperimentAttribution#changedItems}). */
    public Map<String, Map<String, org.cloudburstmc.nbt.NbtMap>> changedItems = new TreeMap<>();
    /** Per toggle the recipes it adds, removes or changes, by section; only toggles that touch recipes. */
    public Map<String, Map<String, List<String>>> recipes = new TreeMap<>();
    public List<String> unexplained = List.of();
    public String attribution = "none";
    public long millis;
}
