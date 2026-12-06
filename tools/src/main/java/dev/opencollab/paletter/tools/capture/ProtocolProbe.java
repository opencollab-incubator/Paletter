package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.acquire.BdsServer;
import dev.opencollab.paletter.tools.capture.client.Capture;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The protocol of an extracted BDS, from one start on a world of its own (removed again): what {@code update} needs to
 * know before it captures anything, to tell a hotfix of a bundled build from a build that needs an import
 * ({@code UpdateContext#hotfixOf}).
 */
public final class ProtocolProbe {
    static final String WORLD = "paletter_protocol";

    private ProtocolProbe() {
    }

    /**
     * Starts BDS on {@code server} once and reads its protocol from the RakNet pong or NetherNet LAN discovery.
     *
     * @param log the console log of the start
     */
    public static int protocol(Path server, int port, Path log, int timeout) throws Exception {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("level-name", WORLD);
        properties.put("level-type", "FLAT");
        properties.put("level-seed", "0");
        properties.put("server-port", String.valueOf(port));
        properties.put("server-portv6", String.valueOf(port + 1));
        // Without LAN visibility the RakNet pong does not carry the protocol
        properties.put("enable-lan-visibility", "true");
        properties.put("online-mode", "false");
        properties.put("allow-list", "false");
        BdsServer.configure(server, properties);
        Path world = server.resolve("worlds").resolve(WORLD);
        BdsDistribution.deleteRecursively(world);
        Files.createDirectories(log.getParent());
        try (BdsServer bds = new BdsServer(server, false)) {
            bds.start(log);
            bds.awaitStarted(timeout);
            return Capture.requireProtocol(Capture.reachable(bds, new InetSocketAddress("127.0.0.1", port), 20));
        } finally {
            BdsDistribution.deleteRecursively(world);
        }
    }
}
