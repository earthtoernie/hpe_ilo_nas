module com.earthtoernie.ilocore {
    requires java.net.http;
    requires com.fasterxml.jackson.databind;
    requires com.jcraft.jsch;
    requires org.slf4j;

    exports com.earthtoernie.ilo;
    exports com.earthtoernie.ilo.config;
    exports com.earthtoernie.ilo.model;
    exports com.earthtoernie.ilo.redfish;
    exports com.earthtoernie.ilo.secrets;
    exports com.earthtoernie.ilo.ssh;
}
