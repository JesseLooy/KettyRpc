package org.nettyrpc.scan.server.utensil;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import io.netty.channel.Channel;
import org.common.utils.RpcRequest;
import org.common.utils.RpcResponse;
import org.junit.jupiter.api.Test;
import org.nettyrpc.annotation.server.EnableKettyRpcService;
import org.nettyrpc.annotation.server.KettyRpcService;
import org.nettyrpc.netty.client.RpcClientTransport;
import org.nettyrpc.netty.client.RpcSendRequest;
import org.nettyrpc.netty.tools.IpTools;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.ApplicationContextException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.lang.reflect.Proxy;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

public class RegistryServiceTest {
    private static final String SERVICE = "test-v1-echo";

    @Test
    void annotationScannerPassesServiceAliasesToTheLifecycleBean() {
        var naming = new NamingProbe();
        naming.expectedService = "test-v1-" + ScannedService.class.getName();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "kettyrpc.port", 0, "kettyrpc.advertise-ip", "127.0.0.1")));
            context.register(ServerConfig.class);
            context.addBeanFactoryPostProcessor(beans -> beans.getBeanDefinition("rpcServerInit")
                    .getConstructorArgumentValues().addIndexedArgumentValue(1,
                            (RegistryService.NamingClientFactory) address -> naming.client));

            context.refresh();

            assertInstanceOf(ScannedServiceImpl.class, context.getBean(naming.expectedService));
            assertTrue(context.getBean(RegistryService.class).isRunning());
            assertEquals(1, naming.registrations);
        }
        assertEquals(0, naming.deregistered.getCount());
    }

    @Test
    void registrationSeesAReadyServerAndShutdownDrainsAnAcceptedRequest() throws Exception {
        var transport = new RpcClientTransport();
        var echo = new EchoService();
        var naming = new NamingProbe();
        naming.onRegister = () -> {
            assertTrue(echo.initialized);
            Channel channel = transport.getChannel("127.0.0.1:" + naming.port);
            assertEquals("ready", call(channel, "ready").get(4, SECONDS).getData());
        };
        var closer = Executors.newSingleThreadExecutor();

        try (var context = context(echo, naming, 0, "192.0.2.42")) {
            context.refresh();
            assertEquals("192.0.2.42", naming.ip);
            assertTrue(naming.port > 0);
            Channel channel = transport.getChannel("127.0.0.1:" + naming.port);
            CompletableFuture<RpcResponse> pending = call(channel, "slow");
            assertTrue(echo.entered.await(4, SECONDS));

            try {
                var close = closer.submit(context::close);
                assertTrue(naming.deregistered.await(4, SECONDS));
                assertFalse(close.isDone());
                assertTrue(channel.isActive());
                echo.release.countDown();
                assertEquals("finished", pending.get(4, SECONDS).getData());
                close.get(4, SECONDS);
                assertTrue(naming.shutDown);
                assertTrue(channel.closeFuture().await(4, SECONDS));
            } finally {
                echo.release.countDown();
            }
        } finally {
            closer.shutdownNow();
            transport.destroy();
        }
    }

    @Test
    void aPortConflictFailsStartupBeforeAnyNacosRegistration() throws Exception {
        var naming = new NamingProbe();
        try (var occupied = new ServerSocket(0);
             var context = context(new EchoService(), naming, occupied.getLocalPort(), "127.0.0.1")) {
            assertThrows(ApplicationContextException.class, context::refresh);
            assertEquals(0, naming.registrations);
        }
    }

    @Test
    void failedPublicationRollsBackTheListenerAndUsesLocalIpWhenUnconfigured() throws Exception {
        var naming = new NamingProbe();
        naming.onRegister = () -> { throw new NacosException(500, "test registration failure"); };
        try (var context = context(new EchoService(), naming, 0, null)) {
            assertThrows(ApplicationContextException.class, context::refresh);
            assertEquals(IpTools.getLocalIp(), naming.ip);
            assertEquals(1, naming.registrations);
            assertEquals(0, naming.deregistered.getCount());
            assertTrue(naming.shutDown);
            try (var socket = new Socket()) {
                assertThrows(ConnectException.class,
                        () -> socket.connect(new InetSocketAddress("127.0.0.1", naming.port), 1000));
            }
        }
    }

    private static GenericApplicationContext context(EchoService echo, NamingProbe naming, int port, String ip) {
        var context = new GenericApplicationContext();
        Map<String, Object> properties = new HashMap<>();
        properties.put("kettyrpc.port", port);
        properties.put("kettyrpc.shutdown-timeout-ms", 5000L);
        if (ip != null) {
            properties.put("kettyrpc.advertise-ip", ip);
        }
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
        context.registerBean(SERVICE, EchoService.class, () -> echo);
        context.registerBean(RegistryService.class, () -> new RegistryService(Set.of(SERVICE), address -> naming.client));
        return context;
    }

    private static CompletableFuture<RpcResponse> call(Channel channel, String method) {
        var request = new RpcRequest("echo", method, new Class<?>[0], new Object[0], "test", "v1");
        request.setRequestId("lifecycle-" + method);
        var response = new CompletableFuture<RpcResponse>();
        RpcSendRequest.responseMap.put(request.getRequestId(), response);
        response.whenComplete((result, error) -> RpcSendRequest.responseMap.remove(request.getRequestId(), response));
        channel.writeAndFlush(request).addListener(write -> {
            if (!write.isSuccess()) {
                response.completeExceptionally(write.cause());
            }
        });
        return response.orTimeout(5, SECONDS);
    }

    public static class EchoService implements InitializingBean {
        private boolean initialized;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void afterPropertiesSet() {
            initialized = true;
        }

        public String ready() {
            return "ready";
        }

        public String slow() throws InterruptedException {
            entered.countDown();
            release.await();
            return "finished";
        }
    }

    @EnableKettyRpcService("org.nettyrpc.scan.server.utensil")
    static class ServerConfig {
    }

    public interface ScannedService {
        String ping();
    }

    @KettyRpcService(group = "test", version = "v1")
    public static class ScannedServiceImpl implements ScannedService {
        @Override
        public String ping() {
            return "pong";
        }
    }

    private static final class NamingProbe {
        private String expectedService = SERVICE;
        private int registrations;
        private String ip;
        private int port;
        private final CountDownLatch deregistered = new CountDownLatch(1);
        private boolean shutDown;
        private RegistrationAction onRegister = () -> {};
        private final NamingService client = (NamingService) Proxy.newProxyInstance(NamingService.class.getClassLoader(),
                new Class<?>[]{NamingService.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "registerInstance" -> {
                            registrations++;
                            assertEquals(expectedService, args[0]);
                            ip = (String) args[1];
                            port = (int) args[2];
                            onRegister.run();
                        }
                        case "deregisterInstance" -> {
                            assertEquals(expectedService, args[0]);
                            assertEquals(ip, args[1]);
                            assertEquals(port, args[2]);
                            deregistered.countDown();
                        }
                        case "shutDown" -> shutDown = true;
                        default -> throw new UnsupportedOperationException(method.getName());
                    }
                    return null;
                });
    }

    @FunctionalInterface
    private interface RegistrationAction {
        void run() throws Exception;
    }
}
