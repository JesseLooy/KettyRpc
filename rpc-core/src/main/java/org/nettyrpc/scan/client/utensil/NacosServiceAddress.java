package org.nettyrpc.scan.client.utensil;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.listener.EventListener;
import com.alibaba.nacos.api.naming.listener.NamingEvent;
import com.alibaba.nacos.api.naming.pojo.Instance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class NacosServiceAddress implements EnvironmentAware, DisposableBean {
    private static final Logger LOG = LoggerFactory.getLogger(NacosServiceAddress.class);

    private final ConcurrentMap<String, ServiceInstances> services = new ConcurrentHashMap<>();
    private String nacosAddr = "127.0.0.1:8848";
    private NamingService namingService;
    private volatile boolean closed;

    public NacosServiceAddress() {
    }

    NacosServiceAddress(NamingService namingService) {
        this.namingService = namingService;
    }

    @Override
    public void setEnvironment(Environment environment) {
        nacosAddr = environment.getProperty("nacos.addr", nacosAddr);
    }

    public String getAddress(String serviceName) {
        if (closed) {
            throw new IllegalStateException("RPC service discovery is closed");
        }
        ServiceInstances service = services.get(serviceName);
        if (service == null) {
            service = subscribe(serviceName);
        }
        List<String> addresses = service.addresses.get();
        if (addresses.isEmpty()) {
            throw new IllegalStateException("No healthy RPC instance for " + serviceName);
        }
        return addresses.get(Math.floorMod(service.next.getAndIncrement(), addresses.size()));
    }

    private synchronized ServiceInstances subscribe(String serviceName) {
        if (closed) {
            throw new IllegalStateException("RPC service discovery is closed");
        }
        ServiceInstances existing = services.get(serviceName);
        if (existing != null) {
            return existing;
        }

        var service = new ServiceInstances();
        try {
            if (namingService == null) {
                namingService = NamingFactory.createNamingService(nacosAddr);
            }
            namingService.subscribe(serviceName, service.listener);
            // A notification arriving during the initial lookup takes precedence over the initial snapshot.
            service.addresses.compareAndSet(null, healthyAddresses(namingService.selectInstances(serviceName, true)));
            services.put(serviceName, service);
            return service;
        } catch (NacosException | RuntimeException e) {
            if (namingService != null) {
                unsubscribe(serviceName, service);
            }
            throw new IllegalStateException("Could not discover RPC service " + serviceName, e);
        }
    }

    private static List<String> healthyAddresses(List<Instance> instances) {
        return instances.stream()
                .filter(instance -> instance.isHealthy() && instance.isEnabled() && instance.getWeight() > 0)
                .map(instance -> instance.getIp() + ":" + instance.getPort())
                .distinct()
                .sorted()
                .toList();
    }

    @Override
    public synchronized void destroy() {
        if (closed) {
            return;
        }
        closed = true;
        if (namingService != null) {
            services.forEach(this::unsubscribe);
            services.clear();
            try {
                namingService.shutDown();
            } catch (NacosException | RuntimeException e) {
                LOG.warn("Could not shut down RPC service discovery", e);
            }
        }
    }

    private void unsubscribe(String serviceName, ServiceInstances service) {
        try {
            namingService.unsubscribe(serviceName, service.listener);
        } catch (NacosException | RuntimeException e) {
            LOG.warn("Could not unsubscribe from RPC service {}", serviceName, e);
        }
    }

    private static final class ServiceInstances {
        private final AtomicReference<List<String>> addresses = new AtomicReference<>();
        private final AtomicLong next = new AtomicLong();
        private final EventListener listener = event -> {
            if (event instanceof NamingEvent namingEvent) {
                addresses.set(healthyAddresses(namingEvent.getInstances()));
            }
        };
    }
}
