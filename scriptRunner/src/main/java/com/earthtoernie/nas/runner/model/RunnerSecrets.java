package com.earthtoernie.nas.runner.model;

public record RunnerSecrets(
        String sudoPassword,
        String luksPassphrase
) {
    public RunnerSecrets {
        sudoPassword = sudoPassword == null ? "" : sudoPassword;
        luksPassphrase = luksPassphrase == null ? "" : luksPassphrase;
    }

    public boolean hasSudoPassword() {
        return !sudoPassword.isEmpty();
    }

    public boolean hasLuksPassphrase() {
        return !luksPassphrase.isEmpty();
    }
}
