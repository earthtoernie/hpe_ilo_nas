package com.earthtoernie.nas.runner.model;

public record RunnerSecrets(
        String sudoPassword,
        String hddKey1Passphrase,
        String hddKey2Passphrase
) {
    public RunnerSecrets {
        sudoPassword = sudoPassword == null ? "" : sudoPassword;
        hddKey1Passphrase = hddKey1Passphrase == null ? "" : hddKey1Passphrase;
        hddKey2Passphrase = (hddKey2Passphrase == null || hddKey2Passphrase.isEmpty())
                ? hddKey1Passphrase
                : hddKey2Passphrase;
    }

    public RunnerSecrets(String sudoPassword, String sharedLuksPassphrase) {
        this(sudoPassword, sharedLuksPassphrase, sharedLuksPassphrase);
    }

    public String luksPassphrase() {
        return hddKey1Passphrase;
    }

    public String luksPassphraseFor(ConventionToken keyToken) {
        if (keyToken == ConventionToken.HDDKEY2) {
            return hddKey2Passphrase;
        }
        return hddKey1Passphrase;
    }

    public boolean hasSudoPassword() {
        return !sudoPassword.isEmpty();
    }

    public boolean hasLuksPassphrase() {
        return !hddKey1Passphrase.isEmpty() || !hddKey2Passphrase.isEmpty();
    }
}
