package cn.omix.util.node;

import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public record NodeRuntimeDescriptor(
        String version,
        NodePlatform platform,
        String distributionPath,
        String sha256,
        String archiveEntry
) {
    public static final String VERSION = "24.23.0";
    private static final URI OFFICIAL_ROOT = URI.create("https://nodejs.org/dist/v" + VERSION + "/");
    private static final Map<NodePlatform, NodeRuntimeDescriptor> DESCRIPTORS = createDescriptors();

    public URI downloadUri() {
        return OFFICIAL_ROOT.resolve(distributionPath);
    }

    public List<URI> downloadUris() {
        List<URI> result = new ArrayList<>();
        result.add(downloadUri());
        String mirror = System.getProperty("omix.music.nodeMirror", "").trim();
        if (!mirror.isEmpty()) {
            URI fallback = normalizeMirror(mirror).resolve(distributionPath);
            if (!fallback.equals(result.getFirst())) result.add(fallback);
        }
        return List.copyOf(result);
    }

    public String executableName() {
        return platform.windows() ? "node.exe" : "node";
    }

    public static NodeRuntimeDescriptor current() {
        return forPlatform(NodePlatform.current());
    }

    public static NodeRuntimeDescriptor forPlatform(NodePlatform platform) {
        NodeRuntimeDescriptor descriptor = DESCRIPTORS.get(platform);
        if (descriptor == null) {
            throw new IllegalStateException("No Node runtime descriptor for " + platform);
        }
        return descriptor;
    }

    public static Map<NodePlatform, NodeRuntimeDescriptor> all() {
        return Map.copyOf(DESCRIPTORS);
    }

    private static URI normalizeMirror(String value) {
        URI mirror = URI.create(value.endsWith("/") ? value : value + "/");
        if (!"https".equalsIgnoreCase(mirror.getScheme())) {
            throw new IllegalArgumentException("Node runtime mirror must use HTTPS");
        }
        return mirror;
    }

    private static Map<NodePlatform, NodeRuntimeDescriptor> createDescriptors() {
        Map<NodePlatform, NodeRuntimeDescriptor> values = new EnumMap<>(NodePlatform.class);
        values.put(NodePlatform.WINDOWS_X64, archive(
                NodePlatform.WINDOWS_X64,
                "node-v" + VERSION + "-win-x64.zip",
                "7f8cb5585b380e593928948c25f94dedea987f5f5a8d51fbbf3b2a1511cc8772",
                "node-v" + VERSION + "-win-x64/node.exe"
        ));
        values.put(NodePlatform.WINDOWS_ARM64, archive(
                NodePlatform.WINDOWS_ARM64,
                "node-v" + VERSION + "-win-arm64.zip",
                "aae1d7736df4a9ba8d29aa4e15690b067f3444d19c1988ffddc9edfa7e9fc348",
                "node-v" + VERSION + "-win-arm64/node.exe"
        ));
        values.put(NodePlatform.MACOS_X64, archive(
                NodePlatform.MACOS_X64,
                "node-v" + VERSION + "-darwin-x64.tar.gz",
                "fea7684ed898b204119a840a8283e7062eb61c5a185c1965996d2ebfc36ef666",
                "node-v" + VERSION + "-darwin-x64/bin/node"
        ));
        values.put(NodePlatform.MACOS_ARM64, archive(
                NodePlatform.MACOS_ARM64,
                "node-v" + VERSION + "-darwin-arm64.tar.gz",
                "fceeebf57c1f4f18aa6aa92114e60e3a55fa8a31210fffac52a2886b24a957c6",
                "node-v" + VERSION + "-darwin-arm64/bin/node"
        ));
        values.put(NodePlatform.LINUX_X64, archive(
                NodePlatform.LINUX_X64,
                "node-v" + VERSION + "-linux-x64.tar.gz",
                "87245483164e626bcc267117435d5642609c53df37a26cc51d9545cc9956b49a",
                "node-v" + VERSION + "-linux-x64/bin/node"
        ));
        values.put(NodePlatform.LINUX_ARM64, archive(
                NodePlatform.LINUX_ARM64,
                "node-v" + VERSION + "-linux-arm64.tar.gz",
                "bf65da170e4379961830989f2ae8e56cc537797ff836568da955ea66a267a7fd",
                "node-v" + VERSION + "-linux-arm64/bin/node"
        ));
        return values;
    }

    private static NodeRuntimeDescriptor archive(
            NodePlatform platform,
            String path,
            String sha256,
            String archiveEntry
    ) {
        return new NodeRuntimeDescriptor(VERSION, platform, path, sha256, archiveEntry);
    }
}
