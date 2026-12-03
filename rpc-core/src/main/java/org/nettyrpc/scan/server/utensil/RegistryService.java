package org.nettyrpc.scan.server.utensil;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.naming.NamingService;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.ImmediateEventExecutor;
import org.nettyrpc.netty.server.RequestHandler;
import org.nettyrpc.netty.server.RpcRequestDecoder;
import org.nettyrpc.netty.server.RpcResponseEncoder;
import org.nettyrpc.netty.tools.IpTools;
import org.nettyrpc.scan.client.utensil.NettyAdapterFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.SmartLifecycle;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public class RegistryService implements SmartLifecycle, ApplicationContextAware, DisposableBean {
    private static final Logger LOG = LoggerFactory.getLogger(RegistryService.class);

    private final Set<String> serviceNames;
    private final NamingClientFactory namingClientFactory;
    private final List<String> registrations = new ArrayList<>();
    private ApplicationContext context;
    private volatile boolean running;
    private NamingService namingService;
    private String advertisedIp;
    private int boundPort;
    private long drainTimeoutMillis;
    private Channel listener;
    private ChannelGroup clients;
    private RequestHandler requests;
    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;

    public RegistryService(Set<String> serviceNames) {
        this(serviceNames, NamingFactory::createNamingService);
    }

    RegistryService(Set<String> serviceNames, NamingClientFactory namingClientFactory) {
        this.serviceNames = Set.copyOf(serviceNames);
        this.namingClientFactory = namingClientFactory;
    }

    @Override
    public void setApplicationContext(ApplicationContext context) {
        this.context = context;
    }

    @Override
    public synchronized void start() {
        if (running || serviceNames.isEmpty()) {
            return;
        }
        var env = context.getEnvironment();
        int port = env.getProperty("kettyrpc.port", Integer.class, 8080);
        drainTimeoutMillis = env.getProperty("kettyrpc.shutdown-timeout-ms", Long.class, 5000L);
        if (drainTimeoutMillis < 0) {
            throw new IllegalArgumentException("kettyrpc.shutdown-timeout-ms must be non-negative");
        }
        // kettyrpc.port                RPC服务请求的端口
        // kettyrpc.shutdown-timeout-ms 请求超时时间
        // kettyrpc.advertise-ip        需要注册的本机IP到注册中心
        try {
            String configuredIp = env.getProperty("kettyrpc.advertise-ip", "").trim();
            advertisedIp = configuredIp.isEmpty() ? IpTools.getLocalIp() : configuredIp;
            Map<String, Object> services = new LinkedHashMap<>();
            serviceNames.forEach(name -> services.put(name, context.getBean(name)));

            bind(port, services);
            namingService = namingClientFactory.create(env.getProperty("nacos.addr", "127.0.0.1:8848"));
            for (String service : serviceNames) {
                // Also roll back a registration attempt whose result may be lost due to a network error.
                registrations.add(service);
                namingService.registerInstance(service, advertisedIp, boundPort);
            }
            running = true;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            stop();
            throw new IllegalStateException("Could not start and publish RPC server on port " + port, e);
        }
    }

    private void bind(int port, Map<String, Object> services) throws InterruptedException {
        var adapter = NettyAdapterFactory.getAdapter();
        bossGroup = adapter.createEventLoopGroup(1);
        workerGroup = adapter.createEventLoopGroup(8);
        requests = new RequestHandler(services);
        clients = new DefaultChannelGroup(ImmediateEventExecutor.INSTANCE, true);
        var handler = requests;
        var activeClients = clients;

        var bind = new ServerBootstrap()
                .group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.SO_KEEPALIVE, true)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel channel) {
                        channel.pipeline().addLast(new RpcResponseEncoder(), new RpcRequestDecoder(), handler);
                        activeClients.add(channel);
                    }
                })
                .bind(port);
        listener = bind.channel();
        bind.sync();
        boundPort = ((InetSocketAddress) listener.localAddress()).getPort();
    }

    @Override
    public synchronized void stop() {
        running = false;
        deregister();
        if (listener != null) {
            listener.close().awaitUninterruptibly();
            listener = null;
        }
        if (requests != null) {
            if (!requests.stopAndDrain(drainTimeoutMillis)) {
                LOG.warn("Timed out or interrupted while draining the RPC server on port {}", boundPort);
            }
            requests = null;
        }
        if (clients != null) {
            clients.close().awaitUninterruptibly();
            clients = null;
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS);
            workerGroup = null;
        }
        if (bossGroup != null) {
            bossGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS);
            bossGroup = null;
        }
        closeNamingClient();
    }

    private void deregister() {
        if (namingService == null) {
            return;
        }
        for (String service : registrations) {
            try {
                namingService.deregisterInstance(service, advertisedIp, boundPort);
            } catch (NacosException | RuntimeException e) {
                LOG.warn("Could not deregister RPC service {}", service, e);
            }
        }
        registrations.clear();
    }

    private void closeNamingClient() {
        if (namingService == null) {
            return;
        }
        try {
            namingService.shutDown();
        } catch (NacosException | RuntimeException e) {
            LOG.warn("Could not shut down the RPC server's Nacos client", e);
        } finally {
            namingService = null;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public void destroy() {
        stop();
    }

    @FunctionalInterface
    interface NamingClientFactory {
        NamingService create(String address) throws NacosException;
    }
}
