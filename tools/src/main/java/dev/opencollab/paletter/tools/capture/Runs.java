package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.internal.data.VanillaData;
import java.nio.file.Path;

/** What the server runs gave; fields stay null when a step was impossible. */
public final class Runs {
    public Path dumpLog;
    public String dumpJson;
    /**
     * The items only the Script API dump with Education Edition content listed ({@code ScriptApiDump#educationOnly}): a
     * committed dump captured before that rerun is compared without them, and the experiment reruns are compared without them.
     */
    public java.util.Set<String> educationOnly = java.util.Set.of();
    public Integer protocol;
    public String bdsVersion;
    /** The protocol of the codec that decoded the captures when it is not {@link #protocol} (the library has none for it), else null. */
    public Integer codecProtocol;
    /** The Script API module versions of this build's docgen output (null if it wrote none). */
    public java.util.List<String> scriptModules;
    /** The schema this run's docgen output gave (null if it gave none): the spec add-ons of this run use it, not the committed file. */
    public dev.opencollab.paletter.tools.model.Schema schema;
    /** The format version of the add-on packs of this build: the model's, or the build's own if it is older. */
    public String formatVersion;
    boolean netherNet;
    public String existing;
    VanillaData reference;
    public String referenceName;
    public Path imported;
    public Path vanilla;
    public Path creative;
    /** The capture of the {@code /give} start ({@code block-items.json}), null without one. */
    public Path give;
    /** The sequential ids of the palette probe ({@code PaletteIds#FILE}), null without them. */
    public Path paletteIds;
    /** The bundled version this run's network data belongs to (null without a capture). */
    public String bundledName;
    /** Whether this run replaced the voxel shape captures of its build: the bundled voxel shapes follow. */
    public boolean voxelShapesWritten;
    public final ExperimentRun experiments = new ExperimentRun();
}
