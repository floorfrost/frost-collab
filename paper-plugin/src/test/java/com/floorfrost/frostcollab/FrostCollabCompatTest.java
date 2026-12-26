package com.floorfrost.frostcollab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.floorfrost.frostcollab.style.PresetRegistry;
import com.floorfrost.frostcollab.style.TagPreset;
import com.floorfrost.frostcollab.verify.VerifyClient;
import java.io.DataInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

final class FrostCollabCompatTest {
    @Test
    void pluginMetadataTargetsPaper12111ForForwardCompatibility() throws Exception {
        try (InputStream in = FrostCollabPlugin.class.getResourceAsStream("/plugin.yml")) {
            assertNotNull(in, "plugin.yml should be packaged on classpath");
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            YamlConfiguration pluginYaml = new YamlConfiguration();
            pluginYaml.loadFromString(raw);
            assertEquals("1.21.11", pluginYaml.getString("api-version"));
            assertEquals("1.4.0", pluginYaml.getString("version"));
        }
    }

    @Test
    void baselineCompiledClassesTargetJava21Bytecode() throws Exception {
        String resourcePath = "/" + FrostCollabPlugin.class.getName().replace('.', '/') + ".class";
        try (InputStream in = FrostCollabPlugin.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Compiled class resource missing");
            DataInputStream dis = new DataInputStream(in);
            assertEquals(0xCAFEBABE, dis.readInt());
            dis.readUnsignedShort(); // minor version
            int major = dis.readUnsignedShort();
            // Java 21 = classfile 65; runs on Java 21 (1.21.11) and Java 25+ (26.x).
            assertTrue(major <= 65, "Expected Java 21 or lower classfile major version, got " + major);
        }
    }

    @Test
    void presetRegistryAndParticlesResolveCleanlyOn12111And26x() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        try (InputStream in = FrostCollabPlugin.class.getResourceAsStream("/config.yml")) {
            assertNotNull(in, "config.yml missing");
            config.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }

        PresetRegistry registry = new PresetRegistry(config);
        PresetRegistry.ResolvedStyle dual = registry.resolve("dark", "owner");
        assertTrue(dual.isDual());
        assertEquals("fc_dark_owner", dual.teamName());
        assertEquals(Particle.SNOWFLAKE, registry.getDefaultFrost().primaryParticle());
        assertEquals(Particle.END_ROD, TagPreset.resolveParticle("NON_EXISTENT_PARTICLE", Particle.END_ROD));
        assertEquals(Color.fromARGB(135, 8, 34, 68), TagPreset.parseArgbHex("#87082244", Color.BLACK));
    }

    @Test
    void verifyClientNormalizesIpv6MappedIpv4AndHashesConsistently() throws Exception {
        assertEquals("127.0.0.1", VerifyClient.normalizeIp(InetAddress.getByName("::1")));
        assertEquals("203.0.113.5", VerifyClient.normalizeIp(InetAddress.getByName("203.0.113.5")));
        assertEquals(64, VerifyClient.hashIp("203.0.113.5", "salt").length());
    }
}
