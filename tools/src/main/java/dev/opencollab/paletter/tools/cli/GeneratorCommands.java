package dev.opencollab.paletter.tools.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Callable;

/** The commands of the code generators and of the inspection of palettes: {@code constants}, {@code components}, {@code inspect}. */
final class GeneratorCommands {
    private GeneratorCommands() {
    }

    static final class Constants {

        @Command(name = "constants", description = "Writes the constants classes from the bundled data, the names and the history")
        static final class Generate extends Rooted implements Callable<Integer> {
            @Override
            public Integer call() throws IOException {
                return dev.opencollab.paletter.tools.generate.constants.Main.run(root(), false);
            }
        }

        @Command(name = "constants", description = "Exits with 1 if the committed constants differ from what generate writes")
        static final class Check extends Rooted implements Callable<Integer> {
            @Override
            public Integer call() throws IOException {
                return dev.opencollab.paletter.tools.generate.constants.Main.run(root(), true);
            }
        }
    }

    static final class Blocks {

        @Command(name = "blocks", description = "Writes the block definitions of the bundled palettes and the version files without block states")
        static final class Generate extends Rooted implements Callable<Integer> {
            @Override
            public Integer call() throws IOException {
                return dev.opencollab.paletter.tools.generate.blocks.BlockGenerator.run(root(), false);
            }
        }

        @Command(name = "blocks", description = "Exits with 1 if the committed block definitions differ from what generate writes, or a version "
            + "file still has its block states")
        static final class Check extends Rooted implements Callable<Integer> {
            @Override
            public Integer call() throws IOException {
                return dev.opencollab.paletter.tools.generate.blocks.BlockGenerator.run(root(), true);
            }
        }

        @Command(name = "blocks-export", description = "Writes the bundled data with the block states of every version (from the generated definitions) "
            + "into a directory: the palettes as data, to recover from or to compare")
        static final class Export extends Rooted implements Callable<Integer> {
            @Option(names = "--out", required = true, description = "The directory to write") Path out;

            @Override
            public Integer call() throws IOException {
                dev.opencollab.paletter.tools.generate.blocks.BlockGenerator.export(root(), out);
                return 0;
            }
        }
    }

    @Command(name = "inspect", description = "Explain what the bundled palettes do with a block state or an item variant")
    static final class InspectCommand implements Callable<Integer> {
        @Option(names = "--data-version", required = true, description = "The bundled data version, e.g. 26.60, or all") String version;
        @Option(names = "--block", description = "Block: identifier or identifier[key=value,...], e.g. 'minecraft:oak_stairs[upside_down_bit=true]'") String block;
        @Option(names = "--item", description = "Item: identifier or identifier:damage, e.g. minecraft:potion:5") String item;

        @Override
        public Integer call() {
            dev.opencollab.paletter.tools.verify.Inspect.run(dev.opencollab.paletter.Paletter.builder().build(), version, block, item, System.out);
            return 0;
        }
    }

    static final class Components {

        @Command(name = "components", description = "Writes the component API from data/model")
        static final class Generate extends Rooted implements Callable<Integer> {
            @Option(names = "--sources", description = "Write here instead of paletter/src/generated/java") Path sources;

            @Override
            public Integer call() throws Exception {
                return dev.opencollab.paletter.tools.generate.component.Main.report(root(),
                    sources != null ? sources : root().resolve(dev.opencollab.paletter.tools.generate.component.Main.SOURCES), false);
            }
        }

        @Command(name = "components", description = "Exits with 1 if the committed component API differs from what generate writes")
        static final class Check extends Rooted implements Callable<Integer> {
            @Override
            public Integer call() throws Exception {
                return dev.opencollab.paletter.tools.generate.component.Main.report(root(),
                    root().resolve(dev.opencollab.paletter.tools.generate.component.Main.SOURCES), true);
            }
        }
    }
}
