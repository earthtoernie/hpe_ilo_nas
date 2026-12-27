package com.earthtoernie.nas.runner.spi;

import com.earthtoernie.ilo.ssh.SshConnectionConfig;
import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.model.DriveLockStatus;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.RunnerSecrets;
import com.earthtoernie.nas.runner.model.ScriptExecutionResult;

import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Pluggable backend interface for host-specific NAS script/workflow runners.
 *
 * <p>Decouples the GUI Script Runner &amp; Toast notification engine from a specific storage
 * OS so additional host implementations (e.g. ZFS pool runner, TrueNAS API, Btrfs snapshots)
 * can be registered alongside {@code UbuntuConventionScriptBackend}.</p>
 */
public interface NasScriptBackend {

    String backendId();

    String displayName();

    List<RemoteScriptDescriptor> discoverScripts(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile
    ) throws IOException;

    List<DriveLockStatus> probeDriveStatuses(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile
    ) throws IOException;

    RunnerProfileConfig pullRemoteDrivesEnv(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig current
    ) throws IOException;

    void pushRemoteDrivesEnv(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile
    ) throws IOException;

    int deployBundledScripts(
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile,
            Consumer<String> onLog
    ) throws IOException;

    ScriptExecutionResult executeScript(
            RemoteScriptDescriptor script,
            SshConnectionConfig sshConfig,
            RunnerProfileConfig profile,
            RunnerSecrets secrets,
            Consumer<String> onLiveOutput,
            BooleanSupplier cancelled
    ) throws IOException;
}
