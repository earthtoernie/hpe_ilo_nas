package com.earthtoernie.ilo.ssh;

import com.earthtoernie.ilo.model.UnlockState;

public interface VspListener {

    void onStateChanged(UnlockState state, String detail);

    void onConsoleText(String text);

    void onLog(String message);

    static VspListener noop() {
        return new VspListener() {
            @Override
            public void onStateChanged(UnlockState state, String detail) {}

            @Override
            public void onConsoleText(String text) {}

            @Override
            public void onLog(String message) {}
        };
    }
}
