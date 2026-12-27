package com.earthtoernie.nas.gui.controller;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.ilo.config.ConfigStore;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.secrets.InMemorySecretStore;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.ilo.ssh.VspSession;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class FxmlBindingsTest {

    private static final Pattern FX_ID_PATTERN = Pattern.compile("fx:id=\"([^\"]+)\"");
    private static final Pattern ON_ACTION_PATTERN = Pattern.compile("onAction=\"#([^\"]+)\"");

    private static final AtomicBoolean FX_STARTED = new AtomicBoolean(false);

    @Test
    void mainWindowFxmlMatchesMainWindowControllerMembers() throws Exception {
        verifyFxmlMatchesController("/fxml/MainWindow.fxml", MainWindowController.class);
    }

    @Test
    void secretsWindowFxmlMatchesSecretsWindowControllerMembers() throws Exception {
        verifyFxmlMatchesController("/fxml/SecretsWindow.fxml", SecretsWindowController.class);
    }

    @Test
    void loadsSecretsAndMainFxmlViaFxmlLoaderWhenDisplayAvailable(@TempDir Path tempDir) throws Exception {
        boolean available = ensureJavaFxToolkit();
        Assumptions.assumeTrue(available, "No graphical display available for JavaFX toolkit");

        ConfigStore cfgStore = new ConfigStore(tempDir.resolve("config.properties"));
        InMemorySecretStore secStore = new InMemorySecretStore();
        try (NasManagerService svc = new NasManagerService(cfgStore, secStore, new VspSession())) {
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Throwable> error = new AtomicReference<>();

            Platform.runLater(() -> {
                try {
                    SecretsWindowController secretsCtrl = new SecretsWindowController(
                            svc, null, "SecretsWindow.fxml",
                            NasConfig.defaults(), NasCredentials.empty(), (c, cr) -> {}
                    );
                    FXMLLoader secretsLoader = new FXMLLoader(FxmlBindingsTest.class.getResource("/fxml/SecretsWindow.fxml"));
                    secretsLoader.setController(secretsCtrl);
                    Parent secretsRoot = secretsLoader.load();
                    assertNotNull(secretsRoot);
                    secretsCtrl.shutdown();

                    MainWindowController mainCtrl = new MainWindowController(svc, null, "MainWindow.fxml");
                    FXMLLoader mainLoader = new FXMLLoader(FxmlBindingsTest.class.getResource("/fxml/MainWindow.fxml"));
                    mainLoader.setController(mainCtrl);
                    Parent mainRoot = mainLoader.load();
                    assertNotNull(mainRoot);
                    mainCtrl.shutdown();
                } catch (Throwable t) {
                    error.set(t);
                } finally {
                    latch.countDown();
                }
            });

            assertTrue(latch.await(10, TimeUnit.SECONDS), "Timed out loading FXML on JavaFX thread");
            if (error.get() != null) {
                fail("FXMLLoader failed: " + error.get().getMessage(), error.get());
            }
        }
    }

    private static synchronized boolean ensureJavaFxToolkit() {
        if (FX_STARTED.get()) {
            return true;
        }
        try {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.startup(latch::countDown);
            if (latch.await(5, TimeUnit.SECONDS)) {
                FX_STARTED.set(true);
                return true;
            }
        } catch (IllegalStateException alreadyInitialized) {
            FX_STARTED.set(true);
            return true;
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    private static void verifyFxmlMatchesController(String resourcePath, Class<?> controllerClass) throws Exception {
        String xml;
        try (InputStream in = controllerClass.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing FXML resource: " + resourcePath);
            xml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        Matcher idMatcher = FX_ID_PATTERN.matcher(xml);
        int idCount = 0;
        while (idMatcher.find()) {
            String fxId = idMatcher.group(1);
            Field field = findField(controllerClass, fxId);
            assertNotNull(field, controllerClass.getSimpleName() + " is missing @FXML field '" + fxId + "' from " + resourcePath);
            idCount++;
        }
        assertTrue(idCount > 0, "Expected at least one fx:id in " + resourcePath);

        Matcher actionMatcher = ON_ACTION_PATTERN.matcher(xml);
        int actionCount = 0;
        while (actionMatcher.find()) {
            String methodName = actionMatcher.group(1);
            Method method = findActionMethod(controllerClass, methodName);
            assertNotNull(method, controllerClass.getSimpleName() + " is missing @FXML action method '" + methodName + "' from " + resourcePath);
            actionCount++;
        }
        assertTrue(actionCount > 0, "Expected at least one onAction in " + resourcePath);
    }

    private static Field findField(Class<?> clazz, String name) {
        Class<?> cur = clazz;
        while (cur != null) {
            try {
                return cur.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    private static Method findActionMethod(Class<?> clazz, String name) {
        Class<?> cur = clazz;
        while (cur != null) {
            try {
                return cur.getDeclaredMethod(name, ActionEvent.class);
            } catch (NoSuchMethodException ignored) {
                try {
                    return cur.getDeclaredMethod(name);
                } catch (NoSuchMethodException ignored2) {
                    cur = cur.getSuperclass();
                }
            }
        }
        return null;
    }
}
