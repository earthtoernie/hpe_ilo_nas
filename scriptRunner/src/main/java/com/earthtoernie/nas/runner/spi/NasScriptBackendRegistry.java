package com.earthtoernie.nas.runner.spi;

import com.earthtoernie.nas.runner.ubuntu.UbuntuConventionScriptBackend;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Registry of available {@link NasScriptBackend} implementations.
 */
public final class NasScriptBackendRegistry {

    private final Map<String, NasScriptBackend> backends = new LinkedHashMap<>();

    public NasScriptBackendRegistry() {
        register(new UbuntuConventionScriptBackend());
    }

    public void register(NasScriptBackend backend) {
        backends.put(backend.backendId(), backend);
    }

    public Collection<NasScriptBackend> allBackends() {
        return List.copyOf(backends.values());
    }

    public NasScriptBackend resolve(String backendId) {
        if (backendId != null && backends.containsKey(backendId)) {
            return backends.get(backendId);
        }
        return backends.values().iterator().next();
    }
}
