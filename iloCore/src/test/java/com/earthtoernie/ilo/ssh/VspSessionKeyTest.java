package com.earthtoernie.ilo.ssh;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class VspSessionKeyTest {

    @Test
    void loadsUnencryptedAndEncryptedInMemoryPrivateKeys() throws Exception {
        JSch generator = new JSch();
        KeyPair kp = KeyPair.genKeyPair(generator, KeyPair.RSA, 2048);

        // 1. Unencrypted PEM without trailing newline
        ByteArrayOutputStream plainOut = new ByteArrayOutputStream();
        kp.writePrivateKey(plainOut);
        String plainPemTrimmed = plainOut.toString(StandardCharsets.UTF_8).strip();

        JSch targetPlain = new JSch();
        VspSession.addInMemoryIdentity(targetPlain, plainPemTrimmed, "");
        assertEquals(1, targetPlain.getIdentityNames().size());

        // 2. Passphrase-encrypted PEM
        ByteArrayOutputStream encOut = new ByteArrayOutputStream();
        kp.writePrivateKey(encOut, "my-key-passphrase".getBytes(StandardCharsets.UTF_8));
        String encPemTrimmed = encOut.toString(StandardCharsets.UTF_8).strip();
        kp.dispose();

        JSch targetEnc = new JSch();
        VspSession.addInMemoryIdentity(targetEnc, encPemTrimmed, "my-key-passphrase");
        assertEquals(1, targetEnc.getIdentityNames().size());
    }
}
