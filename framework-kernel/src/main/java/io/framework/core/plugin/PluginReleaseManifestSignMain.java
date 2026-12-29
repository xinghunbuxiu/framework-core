package io.framework.core.plugin;

import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;

/**
 * CLI：对已有 {@code release-manifest.json} 写入 Ed25519 {@code release-manifest.sig}（ADR-0085）。
 *
 * <pre>
 * java ... PluginReleaseManifestSignMain &lt;releaseRoot&gt; &lt;privateKeyPkcs8Base64&gt;
 * java ... PluginReleaseManifestSignMain --generate-keypair
 * </pre>
 */
public final class PluginReleaseManifestSignMain {
    private static final String GENERATE_KEYPAIR_OPTION = "--generate-keypair";

    private PluginReleaseManifestSignMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && GENERATE_KEYPAIR_OPTION.equals(args[0])) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            KeyPair pair = generator.generateKeyPair();
            System.out.println(
                    "privateKeyPkcs8Base64="
                            + PluginReleaseManifestSignature.privateKeyBase64(pair.getPrivate()));
            System.out.println(
                    "publicKeyX509Base64="
                            + PluginReleaseManifestSignature.publicKeyBase64(pair.getPublic()));
            return;
        }
        if (args.length != 2)
            throw new IllegalArgumentException(
                    "Usage: PluginReleaseManifestSignMain <releaseRoot> <privateKeyPkcs8Base64>"
                            + " | PluginReleaseManifestSignMain --generate-keypair");
        Path root = Path.of(args[0]);
        PrivateKey privateKey = PluginReleaseManifestSignature.parsePrivateKey(args[1]);
        PluginReleaseManifestSignature.signAndWrite(root, privateKey);
        System.out.println("Wrote " + PluginReleaseManifestSignature.pathIn(root).toAbsolutePath());
    }
}
