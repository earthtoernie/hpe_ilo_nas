package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.config.SshAuthMethod;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class VspSessionKeyTest {

    @Test
    void loadsUnencryptedAndEncryptedInMemoryPrivateKeys() throws Exception {
        JSch generator = new JSch();
        KeyPair kp = KeyPair.genKeyPair(generator, KeyPair.RSA, 2048);

        ByteArrayOutputStream plainOut = new ByteArrayOutputStream();
        kp.writePrivateKey(plainOut);
        String plainPemTrimmed = plainOut.toString(StandardCharsets.UTF_8).strip();

        JSch targetPlain = new JSch();
        VspSession.addInMemoryIdentity(targetPlain, plainPemTrimmed, "");
        assertEquals(1, targetPlain.getIdentityNames().size());

        ByteArrayOutputStream encOut = new ByteArrayOutputStream();
        kp.writePrivateKey(encOut, "my-key-passphrase".getBytes(StandardCharsets.UTF_8));
        String encPemTrimmed = encOut.toString(StandardCharsets.UTF_8).strip();
        kp.dispose();

        JSch targetEnc = new JSch();
        VspSession.addInMemoryIdentity(targetEnc, encPemTrimmed, "my-key-passphrase");
        assertEquals(1, targetEnc.getIdentityNames().size());
    }

    @Test
    void includesSshRsaCompatibilityForHpeIlo5AndPasswordFallbackConfig() {
        Properties props = SshSessionFactory.buildBaseSshProperties();
        assertTrue(props.getProperty("PubkeyAcceptedAlgorithms").endsWith(",ssh-rsa"),
                "HPE iLO 5 requires ssh-rsa in PubkeyAcceptedAlgorithms");
        assertTrue(props.getProperty("server_host_key").endsWith(",ssh-rsa"),
                "HPE iLO 5 requires ssh-rsa in server_host_key");
        assertTrue(props.getProperty("kex").contains("diffie-hellman-group14-sha1"));

        SshConnectionConfig keyWithFallback = new SshConnectionConfig(
                "ilo.localdomain", 22, "Administrator", SshAuthMethod.SSH_KEY_AGENT,
                null, null, null, null, "ilo-shared-pw", 15_000
        );
        SshConnectionConfig fallback = keyWithFallback.asPasswordFallbackSession();
        assertEquals(SshAuthMethod.PASSWORD, fallback.authMethod());
        assertEquals("ilo-shared-pw", fallback.password());
    }
}
