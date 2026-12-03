package org.nettyrpc.scan.client.utensil;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.listener.EventListener;
import com.alibaba.nacos.api.naming.listener.NamingEvent;
import com.alibaba.nacos.api.naming.pojo.Instance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class NacosServiceAddressTest {
    private final Map<String, List<Instance>> instances = new HashMap<>();
    private final Map<String, EventListener> listeners = new HashMap<>();
    private final AtomicInteger queries = new AtomicInteger();
    private final AtomicInteger subscriptions = new AtomicInteger();
    private Runnable onQuery = () -> {};
    private boolean shutDown;
    private final NacosServiceAddress discovery = new NacosServiceAddress((NamingService) Proxy.newProxyInstance(
            NamingService.class.getClassLoader(), new Class<?>[]{NamingService.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "subscribe" -> {
                        subscriptions.incrementAndGet();
                        listeners.put((String) args[0], (EventListener) args[1]);
                    }
                    case "selectInstances" -> {
                        queries.incrementAndGet();
                        onQuery.run();
                        return instances.getOrDefault((String) args[0], List.of());
                    }
                    case "unsubscribe" -> listeners.remove(args[0], args[1]);
                    case "shutDown" -> shutDown = true;
                    default -> throw new UnsupportedOperationException(method.getName());
                }
                return null;
            }));

    @AfterEach
    void closeDiscovery() {
        discovery.destroy();
    }

    @Test
    void concurrentCallsRotateOverTheCachedList() {
        instances.put("echo", List.of(instance(19001), instance(19002)));
        long first = IntStream.range(0, 100).parallel()
                .mapToObj(ignored -> discovery.getAddress("echo"))
                .filter("127.0.0.1:19001"::equals)
                .count();

        assertEquals(50, first);
        assertEquals(1, queries.get());
        assertEquals(1, subscriptions.get());
    }

    @Test
    void notificationsReplaceTheListIncludingEmptyResults() {
        instances.put("echo", List.of(instance(19001), instance(19002)));
        assertEquals("127.0.0.1:19001", discovery.getAddress("echo"));

        Instance unhealthy = instance(19003);
        unhealthy.setHealthy(false);
        Instance disabled = instance(19004);
        disabled.setEnabled(false);
        notifyInstances("echo", List.of(instance(19002), unhealthy, disabled));
        assertEquals("127.0.0.1:19002", discovery.getAddress("echo"));
        assertEquals("127.0.0.1:19002", discovery.getAddress("echo"));

        notifyInstances("echo", List.of());
        assertThrows(IllegalStateException.class, () -> discovery.getAddress("echo"));
        notifyInstances("echo", List.of(instance(19005)));
        assertEquals("127.0.0.1:19005", discovery.getAddress("echo"));
        assertEquals(1, queries.get());
    }

    @Test
    void updateDuringTheInitialLookupWinsAndShutdownUnsubscribes() {
        instances.put("echo", List.of(instance(19001)));
        onQuery = () -> notifyInstances("echo", List.of(instance(19002)));
        assertEquals("127.0.0.1:19002", discovery.getAddress("echo"));

        discovery.destroy();
        assertTrue(listeners.isEmpty());
        assertTrue(shutDown);
    }

    private void notifyInstances(String service, List<Instance> snapshot) {
        listeners.get(service).onEvent(new NamingEvent(service, snapshot));
    }

    private static Instance instance(int port) {
        var instance = new Instance();
        instance.setIp("127.0.0.1");
        instance.setPort(port);
        return instance;
    }
}
