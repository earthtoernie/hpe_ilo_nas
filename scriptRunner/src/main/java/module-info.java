module com.earthtoernie.scriptrunner {
    requires com.earthtoernie.ilocore;
    requires com.jcraft.jsch;
    requires org.slf4j;

    exports com.earthtoernie.nas.runner.config;
    exports com.earthtoernie.nas.runner.desktop;
    exports com.earthtoernie.nas.runner.model;
    exports com.earthtoernie.nas.runner.spi;
    exports com.earthtoernie.nas.runner.ubuntu;
}
