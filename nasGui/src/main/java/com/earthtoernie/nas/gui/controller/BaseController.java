package com.earthtoernie.nas.gui.controller;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.nas.gui.view.ViewFactory;

public abstract class BaseController {
    private final NasManagerService nasManagerService;
    private final ViewFactory viewFactory;
    private final String fxmlName;

    protected BaseController(NasManagerService nasManagerService, ViewFactory viewFactory, String fxmlName) {
        this.nasManagerService = nasManagerService;
        this.viewFactory = viewFactory;
        this.fxmlName = fxmlName;
    }

    protected NasManagerService getNasManagerService() {
        return nasManagerService;
    }

    protected ViewFactory getViewFactory() {
        return viewFactory;
    }

    public String getFxmlName() {
        return fxmlName;
    }
}
