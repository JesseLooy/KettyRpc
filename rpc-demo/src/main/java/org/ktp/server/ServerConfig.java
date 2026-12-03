package org.ktp.server;

import org.nettyrpc.annotation.server.EnableKettyRpcService;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

@EnableKettyRpcService
public class ServerConfig {
    public static void main(String[] args) {
        var context = new AnnotationConfigApplicationContext(ServerConfig.class);
        context.registerShutdownHook();
    }
}
